package com.example

import com.example.data.db.DatasetScopes
import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.prefs.UserPrefsState
import com.example.data.seed.JeeSyllabusCatalog
import com.example.ml.BacktestEngine
import com.example.ml.DocumentParser
import com.example.ml.LocalSemanticClassifier
import com.example.ml.ModelNames
import com.example.ml.PaperGenerator
import com.example.ml.PredictionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class PredictionEngineTest {

    @Test
    fun discontinuedTopicsAreExcludedFor2026ButActiveFor2022() {
        val mainTopics = JeeSyllabusCatalog.mainTopics()
        val comm = mainTopics.first { it.id == "jm_p_disc1" }
        assertFalse(PredictionEngine.isTopicActiveForYear(comm, 2026))
        assertFalse(PredictionEngine.isTopicActiveForYear(comm, 2024))
        assertTrue(PredictionEngine.isTopicActiveForYear(comm, 2022))

        val electro = mainTopics.first { it.id == "jm_p_es1" }
        assertTrue(PredictionEngine.isTopicActiveForYear(electro, 2026))
    }

    @Test
    fun chronologicalBacktestRunsWithoutLeakageAndSupportsUnseenSession() {
        val syllabus = JeeSyllabusCatalog.mainTopics().take(12)
        val (papers, questions) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.JEE_MAIN,
            years = listOf(2021, 2022, 2023, 2024),
            syllabus = syllabus,
        )

        val btLoyo = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            papers = papers,
            questions = questions,
            evaluationMode = "LEAVE_ONE_YEAR_OUT",
        )

        // First year (2021) MUST be training-only, never held out
        assertFalse(btLoyo.heldOutYears.contains(2021))
        assertEquals(listOf(2022, 2023, 2024), btLoyo.heldOutYears)
        assertTrue(btLoyo.aggregateByModel.isNotEmpty())
        btLoyo.aggregateByModel.forEach { m ->
            assertTrue("Brier out of bounds: ${m.brierScore}", m.brierScore in 0.0..1.0)
            assertTrue("F1 out of bounds: ${m.f1Score}", m.f1Score in 0.0..1.0)
            assertTrue("ECE out of bounds: ${m.ece}", m.ece in 0.0..1.0)
            if (m.modelName == ModelNames.BAYESIAN_BETA || m.modelName == ModelNames.ENSEMBLE_HYBRID || m.modelName == ModelNames.LOGISTIC_ML) {
                assertTrue("CI90 coverage out of bounds for ${m.modelName}: ${m.ci90Coverage}", m.ci90Coverage in 0.0..1.0)
            } else {
                assertEquals(
                    "Point-only model ${m.modelName} must report CI_NOT_APPLICABLE",
                    BacktestEngine.CI_NOT_APPLICABLE,
                    m.ci90Coverage,
                    1e-6,
                )
            }
        }
        assertTrue(btLoyo.calibrationBins.isNotEmpty())

        // Add Session 2 papers for UNSEEN_SESSION mode
        val s2Papers = papers.map { p ->
            p.copy(id = p.id + 100L, session = "Session 2", fileHash = "${p.fileHash}_s2", paperCode = "${p.paperCode}-S2")
        }
        val s2Qs = questions.map { q ->
            q.copy(paperId = q.paperId + 100L, questionText = "${q.questionText} variant session 2")
        }
        val btSession = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            papers = papers + s2Papers,
            questions = questions + s2Qs,
            evaluationMode = "UNSEEN_SESSION",
        )
        assertEquals("UNSEEN_SESSION", btSession.evaluationMode)
        assertTrue(btSession.aggregateByModel.isNotEmpty())
    }

    @Test
    fun backtestExcludesNearDuplicateQuestionsAcrossTrainAndTestFolds() {
        val syllabus = JeeSyllabusCatalog.mainTopics().take(8)
        val (papers, questions) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.JEE_MAIN,
            years = listOf(2022, 2023, 2024),
            syllabus = syllabus,
        )
        val targetTopic = syllabus.first()
        val trainPaperId = papers.first { it.year == 2022 }.id
        val testPaperId = papers.first { it.year == 2024 }.id
        val exactText = "A parallel plate capacitor of capacitance 10 uF is charged to 200 V and then disconnected from the battery."
        val dupTrainQ = QuestionEntity(
            paperId = trainPaperId, examType = ExamTypes.JEE_MAIN, subject = targetTopic.subject,
            questionNumber = 99, questionText = exactText, questionType = "MCQ",
            archetype = "Direct formula application", difficulty = "Moderate",
            chapterName = targetTopic.chapterName, topicId = targetTopic.id, isVerified = true,
        )
        val dupTestQ = dupTrainQ.copy(paperId = testPaperId, questionNumber = 99)

        // Distinct fileHash & distinct (year, session, shift) -> genuine official repeat retained
        val btDistinct = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            papers = papers,
            questions = questions + dupTrainQ + dupTestQ,
            evaluationMode = "LEAVE_ONE_YEAR_OUT",
        )
        assertTrue("Distinct-exam exact repeat must be retained as genuineExactRepeatCount", btDistinct.genuineExactRepeatCount >= 1)
        assertEquals("Distinct-exam repeat must not be miscounted as copied-source duplicate", 0, btDistinct.excludedDuplicates)

        // Matching fileHash across train/test -> copied source upload MUST be excluded
        val trainHash = papers.first { it.id == trainPaperId }.fileHash
        val copiedPapers = papers.map { p -> if (p.id == testPaperId) p.copy(fileHash = trainHash) else p }
        val btCopied = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            papers = copiedPapers,
            questions = questions + dupTrainQ + dupTestQ,
            evaluationMode = "LEAVE_ONE_YEAR_OUT",
        )
        assertTrue("Expected copied-source duplicate filter to strip at least 1 duplicate question", btCopied.excludedDuplicates >= 1)
    }

    @Test
    fun semanticClassifierHandlesBm25MultiConceptAndNearDuplicates() {
        val syllabus = JeeSyllabusCatalog.mainTopics()
        val multiText = "A charged dipole is placed inside a uniform electric field and connected to a parallel plate capacitor network with dielectric slab to find work done and potential energy."
        val res = LocalSemanticClassifier.classify(multiText, syllabus, listOf("Physics", "Chemistry", "Mathematics"))
        assertEquals("Physics", res.primaryTopic?.subject ?: res.guessedSubject)
        assertTrue("Expected calibrated confidence > 0.25", res.confidence > 0.25)

        val existing = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Find the equivalent capacitance of two 4 uF capacitors connected in series across a 20 V DC battery.",
            questionType = "MCQ", archetype = "Numerical", difficulty = "Easy", chapterName = "Electrostatics", topicId = "jm_p_es2",
        )
        val dupCheck = LocalSemanticClassifier.findNearDuplicate(
            "Find equivalent capacitance of two 4 uF capacitors connected in series across a 20 V DC battery.",
            listOf(existing),
        )
        assertTrue("Expected near duplicate to be flagged", dupCheck != null && dupCheck.similarity >= 0.72)
    }

    @Test
    fun twoPassMetadataDetectionSeparatesMixedExamsBeforeSyllabusLookup() {
        val apMeta = DocumentParser.detectMetadataOnly(
            filename = "AP_EAPCET_2025_SetB.pdf",
            rawText = "AP EAPCET 2025 Engineering Stream Question Paper Set B",
            defaultExamType = ExamTypes.JEE_MAIN,
        )
        assertEquals(ExamTypes.AP_EAPCET, apMeta.examType)
        assertEquals(2025, apMeta.year)
        assertEquals("Set B", apMeta.paperSet)

        val advMeta = DocumentParser.detectMetadataOnly(
            filename = "IIT_2024_Paper2.pdf",
            rawText = "JEE Advanced 2024 Paper 2 Section Multiple Correct",
            defaultExamType = ExamTypes.JEE_MAIN,
        )
        assertEquals(ExamTypes.JEE_ADVANCED, advMeta.examType)
        assertEquals(2024, advMeta.year)

        val cbse10Meta = DocumentParser.detectMetadataOnly(
            filename = "CBSE_Class10_Science_2025.pdf",
            rawText = "CBSE Class 10 Science Board Examination 2025 Section A",
            defaultExamType = ExamTypes.JEE_MAIN,
        )
        assertEquals(ExamTypes.CBSE_10, cbse10Meta.examType)
        assertEquals(2025, cbse10Meta.year)
    }

    @Test
    fun paperGeneratorUsesExamSpecificMarkingSchemesAndNonPcmSubjects() {
        val categories = JeeSyllabusCatalog.builtInExamCategories().associateBy { it.id }

        // 1. AP EAPCET: +1 / 0 (no negative marking)
        val apSyllabus = JeeSyllabusCatalog.allTopics().filter { it.examType == ExamTypes.AP_EAPCET }
        val (apPapers, apQs) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.AP_EAPCET,
            years = listOf(2023, 2024),
            syllabus = apSyllabus.take(10),
        )
        val (apPreds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.AP_EAPCET,
            targetYear = 2026,
            syllabus = apSyllabus,
            papers = apPapers,
            questions = apQs,
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
        )
        val (apPaper, apGenQs) = PaperGenerator.generatePaper(
            examType = ExamTypes.AP_EAPCET,
            targetYear = 2026,
            targetSession = "Session 1",
            subjectScope = "All",
            difficultyPreference = "Balanced",
            questionCount = 12,
            syllabusVersion = categories[ExamTypes.AP_EAPCET]!!.syllabusVersion,
            topicPredictions = apPreds,
            historicalQuestions = apQs,
            category = categories[ExamTypes.AP_EAPCET],
            seed = 7L,
        )
        assertTrue(apPaper.disclaimer.contains("AP EAPCET"))
        assertTrue(apGenQs.all { it.marks == 1 && it.negativeMarks == 0 })

        // 2. CBSE Class 10 (non-PCM subjects: Science, Social Studies, English, Mathematics)
        val cbse10Cat = categories[ExamTypes.CBSE_10]!!
        val cbse10Syllabus = JeeSyllabusCatalog.allTopics().filter { it.examType == ExamTypes.CBSE_10 }
        val (cPapers, cQs) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.CBSE_10,
            years = listOf(2023, 2024),
            syllabus = cbse10Syllabus,
        )
        val (cPreds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.CBSE_10,
            targetYear = 2026,
            syllabus = cbse10Syllabus,
            papers = cPapers,
            questions = cQs,
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
        )
        val dists = PredictionEngine.computeDistributions(cPapers, cQs, cbse10Cat.subjectList())
        assertTrue("Expected non-PCM subjects in CBSE 10 distributions", dists.containsKey("Science") || dists.containsKey("Social Studies"))
        val (_, cGenQs) = PaperGenerator.generatePaper(
            examType = ExamTypes.CBSE_10,
            targetYear = 2026,
            targetSession = "Annual Exam",
            subjectScope = "All",
            difficultyPreference = "Balanced",
            questionCount = 12,
            syllabusVersion = cbse10Cat.syllabusVersion,
            topicPredictions = cPreds,
            historicalQuestions = cQs,
            category = cbse10Cat,
            seed = 11L,
        )
        assertTrue(cGenQs.all { it.negativeMarks == 0 })
        assertTrue(cGenQs.any { it.subject in listOf("Science", "Social Studies", "English", "Mathematics") })

        // 3. AP Inter 1st Year: VSAQ/SAQ/LAQ (2/4/8 marks, zero negative)
        val interCat = categories[ExamTypes.AP_INTER_1]!!
        val interSyllabus = JeeSyllabusCatalog.allTopics().filter { it.examType == ExamTypes.AP_INTER_1 }
        val (iPapers, iQs) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.AP_INTER_1,
            years = listOf(2023, 2024),
            syllabus = interSyllabus.take(9),
        )
        val (iPreds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.AP_INTER_1,
            targetYear = 2026,
            syllabus = interSyllabus,
            papers = iPapers,
            questions = iQs,
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
        )
        val (_, iGenQs) = PaperGenerator.generatePaper(
            examType = ExamTypes.AP_INTER_1,
            targetYear = 2026,
            targetSession = "Annual Exam",
            subjectScope = "All",
            difficultyPreference = "Balanced",
            questionCount = 9,
            syllabusVersion = interCat.syllabusVersion,
            topicPredictions = iPreds,
            historicalQuestions = iQs,
            category = interCat,
            seed = 13L,
        )
        assertTrue(iGenQs.all { it.negativeMarks == 0 && it.marks in listOf(2, 4, 8) })
    }

    @Test
    fun mainAndAdvancedPipelinesStayStrictlyIndependent() {
        val mainIds = JeeSyllabusCatalog.mainTopics().map { it.id }.toSet()
        val advIds = JeeSyllabusCatalog.advancedTopics().map { it.id }.toSet()
        assertTrue(mainIds.intersect(advIds).isEmpty())
    }

    @Test
    fun documentParserDetectsDuplicateHashMissingGapsAndZipEntries() {
        val text = "Q1. Two capacitors of 4 uF are connected in series across 20 V supply. Find energy. A) 100 B) 200 C) 400 D) 800 Ans: C\nQ4. Fourth kinematics velocity problem. Ans: 5"
        val bytes = text.toByteArray()
        val hash = DocumentParser.sha256(bytes)
        val existingPaper = UploadedPaperEntity(
            id = 99L,
            examType = ExamTypes.JEE_MAIN,
            year = 2025,
            session = "Session 1",
            shift = "Shift 1",
            paperCode = "JM-2025-S1",
            filename = "existing.txt",
            fileHash = hash,
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
            verificationStatus = VerificationStatuses.VERIFIED,
        )
        val result = DocumentParser.parseDocument(
            filename = "JM_2025_Session1_Shift1.txt",
            bytes = bytes,
            mimeType = "text/plain",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics(),
            existingPapers = listOf(existingPaper),
            existingQuestions = emptyList(),
        )
        assertTrue(result.isFileDuplicate)
        assertEquals(2025, result.detectedYear)
        assertEquals("Session 1", result.detectedSession)
        assertEquals(2, result.missingQuestionCount)
        assertTrue(result.drafts.size >= 2)

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("JM_2024_S1.txt"))
            zos.write(bytes)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("ignored.exe"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()
        }
        val entries = DocumentParser.extractZipEntries(baos.toByteArray())
        assertEquals(1, entries.size)
        assertEquals("JM_2024_S1.txt", entries.first().filename)
    }

    @Test
    fun builtInExamCategoriesCoverAllTenExamsAndDefaultPrefsExcludeReference() {
        val categories = JeeSyllabusCatalog.builtInExamCategories().map { it.id }.toSet()
        assertEquals(10, categories.size)
        assertTrue(categories.contains(ExamTypes.JEE_MAIN))
        assertTrue(categories.contains(ExamTypes.JEE_ADVANCED))
        assertTrue(categories.contains(ExamTypes.AP_EAPCET))
        assertTrue(categories.contains(ExamTypes.TG_EAPCET))
        assertTrue(categories.contains(ExamTypes.AP_INTER_1))
        assertTrue(categories.contains(ExamTypes.AP_INTER_2))
        assertTrue(categories.contains(ExamTypes.TG_INTER_1))
        assertTrue(categories.contains(ExamTypes.TG_INTER_2))
        assertTrue(categories.contains(ExamTypes.CBSE_10))
        assertTrue(categories.contains(ExamTypes.CBSE_12))

        val defaultPrefs = UserPrefsState()
        assertEquals(DatasetScopes.VERIFIED_UPLOADED_ONLY, defaultPrefs.datasetScope)
        assertFalse(defaultPrefs.includeReferenceData)
    }

    @Test
    fun recallAtKUsesTotalRelevantTopicsNotMinKAndReportsPrecisionSeparately() {
        // Select 25 topics that are genuinely active across all test years (2022–2024).
        val syllabus = JeeSyllabusCatalog.mainTopics().filter {
            PredictionEngine.isTopicActiveForYear(it, 2022) &&
                PredictionEngine.isTopicActiveForYear(it, 2023) &&
                PredictionEngine.isTopicActiveForYear(it, 2024)
        }.take(25)
        assertEquals(25, syllabus.size)

        val p2022 = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2022, session = "Session 1", shift = "Shift 1",
            paperCode = "JM-22", filename = "jm22.pdf", fileHash = "h22",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
            verificationStatus = VerificationStatuses.VERIFIED,
        )
        val p2023 = p2022.copy(id = 2L, year = 2023, paperCode = "JM-23", fileHash = "h23")
        val p2024 = p2022.copy(id = 3L, year = 2024, paperCode = "JM-24", fileHash = "h24")

        // Train papers contain 4 topics that DO appear in held-out papers (indices 0..3)
        // plus 1 topic that does NOT appear in held-out papers (index 24),
        // giving Historical Frequency EXACTLY 4 hits in its Top-5 out of 20 actual topics:
        //   Recall@5    = 4 / 20 = 0.20  (NOT inflated 4/5 = 0.80!)
        //   Precision@5 = 4 / 5  = 0.80
        val top5TrainTopics = listOf(syllabus[0], syllabus[1], syllabus[2], syllabus[3], syllabus[24])
        val q2022 = top5TrainTopics.mapIndexed { idx, t ->
            QuestionEntity(
                paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = t.subject,
                questionNumber = idx + 1,
                questionText = "Calculate equilibrium value for copper rod experiment number ${idx * 7 + 3} inside a magnetic chamber of length ${idx + 12} meters.",
                questionType = "MCQ", archetype = "Conceptual MCQ", difficulty = "Moderate",
                chapterName = t.chapterName, topicId = t.id, isVerified = true,
            )
        }
        val q2023 = syllabus.take(20).mapIndexed { idx, t ->
            QuestionEntity(
                paperId = 2L, examType = ExamTypes.JEE_MAIN, subject = t.subject,
                questionNumber = idx + 1,
                questionText = "Evaluate thermodynamic entropy change when ${idx + 2} moles of argon gas expand isothermally from vessel P${idx} to tank Q${idx}.",
                questionType = "MCQ", archetype = "Conceptual MCQ", difficulty = "Moderate",
                chapterName = t.chapterName, topicId = t.id, isVerified = true,
            )
        }
        val q2024 = syllabus.take(20).mapIndexed { idx, t ->
            QuestionEntity(
                paperId = 3L, examType = ExamTypes.JEE_MAIN, subject = t.subject,
                questionNumber = idx + 1,
                questionText = "Determine maximum angular speed of rotating flywheel disk labeled W${idx * 5 + 1} subjected to external braking torque ${idx + 19} newton.",
                questionType = "MCQ", archetype = "Conceptual MCQ", difficulty = "Moderate",
                chapterName = t.chapterName, topicId = t.id, isVerified = true,
            )
        }

        val bt = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            papers = listOf(p2022, p2023, p2024),
            questions = q2022 + q2023 + q2024,
            evaluationMode = "LEAVE_ONE_YEAR_OUT",
        )
        assertEquals("Test fixture questions must not collide under duplicate-leakage filter", 0, bt.excludedDuplicates)
        assertTrue(bt.aggregateByModel.isNotEmpty())
        val freq2023 = bt.metrics.first {
            it.modelName == ModelNames.BASELINE_FREQ && it.heldOutYear == 2023 && it.subject == "All"
        }
        assertEquals("2023 fold (4 hits in top 5, 20 actual topics): Recall@5 must be 0.20", 0.20, freq2023.top5Recall, 1e-6)
        assertEquals("2023 fold (4 hits in top 5): Precision@5 must be 0.80", 0.80, freq2023.top5Precision, 1e-6)

        bt.aggregateByModel.forEach { m ->
            assertTrue(
                "Recall@5 must be <= 0.25 when paper has 20 relevant topics (got ${m.top5Recall} for ${m.modelName})",
                m.top5Recall <= 0.25 + 1e-6,
            )
            assertEquals(
                "Recall@5 and Precision@5 must satisfy Recall@5 = Precision@5 * 5/20 for ${m.modelName}",
                m.top5Precision * (5.0 / 20.0),
                m.top5Recall,
                1e-6,
            )
            assertTrue("Recall@10 must be <= 0.50 (got ${m.top10Recall})", m.top10Recall <= 0.50 + 1e-6)
            assertEquals(
                "Recall@10 and Precision@10 must satisfy Recall@10 = Precision@10 * 10/20 for ${m.modelName}",
                m.top10Precision * (10.0 / 20.0),
                m.top10Recall,
                1e-6,
            )
        }
    }

    @Test
    fun chronologicalSessionAndShiftOrderingHandlesNumericAndNamedLabels() {
        val s2 = BacktestEngine.parseChronologicalSessionKey("Session 2")
        val s10 = BacktestEngine.parseChronologicalSessionKey("Session 10")
        assertTrue("Session 2 must sort before Session 10", compareValuesBy(s2, s10, { it.first }, { it.second }) < 0)

        val jan = BacktestEngine.parseChronologicalSessionKey("January 2025")
        val apr = BacktestEngine.parseChronologicalSessionKey("April 2025")
        assertTrue("January must sort before April", compareValuesBy(jan, apr, { it.first }, { it.second }) < 0)

        val sh2 = BacktestEngine.parseChronologicalShiftKey("Shift 2")
        val sh10 = BacktestEngine.parseChronologicalShiftKey("Shift 10")
        assertTrue("Shift 2 must sort before Shift 10", compareValuesBy(sh2, sh10, { it.first }, { it.second }) < 0)

        val morn = BacktestEngine.parseChronologicalShiftKey("Morning Shift")
        val aft = BacktestEngine.parseChronologicalShiftKey("Afternoon Shift")
        val eve = BacktestEngine.parseChronologicalShiftKey("Evening Shift")
        assertTrue("Morning < Afternoon", compareValuesBy(morn, aft, { it.first }, { it.second }, { it.third }) < 0)
        assertTrue("Afternoon < Evening", compareValuesBy(aft, eve, { it.first }, { it.second }, { it.third }) < 0)
    }

    @Test
    fun innerFoldWeightLearningDropsNearDuplicateValidationQuestions() {
        val syllabus = JeeSyllabusCatalog.mainTopics().take(6)
        val activeSubjects = syllabus.map { it.subject }.distinct()
        val mlModels = listOf(ModelNames.RECENCY_DECAY, ModelNames.BAYESIAN_BETA, ModelNames.LOGISTIC_ML)

        val p2022 = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2022, session = "Session 1", shift = "Shift 1",
            paperCode = "JM-22", filename = "jm22.pdf", fileHash = "h22",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
            verificationStatus = VerificationStatuses.VERIFIED,
        )
        val p2023Copied = p2022.copy(id = 2L, year = 2023, paperCode = "JM-23", fileHash = "h22")
        val p2023Distinct = p2022.copy(id = 2L, year = 2023, paperCode = "JM-23", fileHash = "h23")

        val sharedText = "A particle moves along a straight line with constant acceleration 4 m/s2 starting from rest; find distance in 5 s."
        val qTrain = listOf(
            QuestionEntity(
                paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = syllabus[0].subject, questionNumber = 1,
                questionText = sharedText, questionType = "MCQ", archetype = "Numerical",
                difficulty = "Easy", chapterName = syllabus[0].chapterName, topicId = syllabus[0].id, isVerified = true,
            ),
            QuestionEntity(
                paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = syllabus[1].subject, questionNumber = 2,
                questionText = "Calculate total magnetic flux through a circular coil of radius 10 cm in a uniform field 0.5 T.",
                questionType = "MCQ", archetype = "Numerical", difficulty = "Moderate",
                chapterName = syllabus[1].chapterName, topicId = syllabus[1].id, isVerified = true,
            ),
        )
        val uniqueValQ = QuestionEntity(
            paperId = 2L, examType = ExamTypes.JEE_MAIN, subject = syllabus[2].subject, questionNumber = 1,
            questionText = "Find the pH of a 0.01 M aqueous solution of a strong monoprotic acid at 298 K.",
            questionType = "MCQ", archetype = "Conceptual MCQ", difficulty = "Easy",
            chapterName = syllabus[2].chapterName, topicId = syllabus[2].id, isVerified = true,
        )
        val dupValQ = qTrain.first().copy(paperId = 2L, questionNumber = 2, topicId = syllabus[0].id)

        val wWithoutDup = BacktestEngine.learnInnerFoldWeights(
            syllabus = syllabus,
            trainPapers = listOf(p2022, p2023Copied),
            trainQuestions = qTrain + uniqueValQ,
            activeSubjects = activeSubjects,
            enabledMlModels = mlModels,
        )
        val wWithCopiedDup = BacktestEngine.learnInnerFoldWeights(
            syllabus = syllabus,
            trainPapers = listOf(p2022, p2023Copied),
            trainQuestions = qTrain + uniqueValQ + dupValQ,
            activeSubjects = activeSubjects,
            enabledMlModels = mlModels,
        )
        assertEquals("Inner validation copied-source duplicate (same fileHash) must be ignored so weights stay identical", wWithoutDup, wWithCopiedDup)

        val wWithDistinctRepeat = BacktestEngine.learnInnerFoldWeights(
            syllabus = syllabus,
            trainPapers = listOf(p2022, p2023Distinct),
            trainQuestions = qTrain + uniqueValQ + dupValQ,
            activeSubjects = activeSubjects,
            enabledMlModels = mlModels,
        )
        assertTrue("Weights should reflect retained genuine repeat across distinct fileHash & year", wWithDistinctRepeat.isNotEmpty())
    }

    @Test
    fun temporalSyllabusEligibilityRespectsEffectiveFromYearEvenWhenStatusIsActive() {
        val base = JeeSyllabusCatalog.mainTopics().first()
        val added2022 = base.copy(id = "t_2022", syllabusStatus = SyllabusStatuses.ACTIVE, effectiveFromYear = 2022, discontinuedYear = null)
        val added2024 = base.copy(id = "t_2024", syllabusStatus = SyllabusStatuses.ACTIVE, effectiveFromYear = 2024, discontinuedYear = null)
        val added2026 = base.copy(id = "t_2026", syllabusStatus = SyllabusStatuses.ACTIVE, effectiveFromYear = 2026, discontinuedYear = null)

        assertFalse(PredictionEngine.isTopicActiveForYear(added2022, 2021))
        assertTrue(PredictionEngine.isTopicActiveForYear(added2022, 2022))

        assertFalse(PredictionEngine.isTopicActiveForYear(added2024, 2023))
        assertTrue(PredictionEngine.isTopicActiveForYear(added2024, 2024))

        assertFalse(PredictionEngine.isTopicActiveForYear(added2026, 2025))
        assertTrue(PredictionEngine.isTopicActiveForYear(added2026, 2026))
    }

    @Test
    fun topicSpecificExposureDenominatorExcludesMismatchedSubjectScopePapers() {
        val physTopic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2023 }
        val chemTopic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Chemistry" && it.effectiveFromYear <= 2023 }
        val mathTopic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Mathematics" && it.effectiveFromYear <= 2023 }

        val pPhys = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "S1", shift = "Sh1",
            subjectScope = "Physics", paperCode = "P1", filename = "p.pdf", fileHash = "hp",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val pChem = pPhys.copy(id = 2L, subjectScope = "Chemistry", paperCode = "C1", fileHash = "hc")
        val pMath = pPhys.copy(id = 3L, subjectScope = "Mathematics", paperCode = "M1", fileHash = "hm")
        val pAll = pPhys.copy(id = 4L, subjectScope = "All", paperCode = "A1", fileHash = "ha")

        val feats = PredictionEngine.computeTopicFeatures(
            syllabus = listOf(physTopic, chemTopic, mathTopic),
            papers = listOf(pPhys, pChem, pMath, pAll),
            questions = emptyList(),
        )
        assertEquals(2, feats.first { it.topicId == physTopic.id }.samplePapers)
        assertEquals(2, feats.first { it.topicId == chemTopic.id }.samplePapers)
        assertEquals(2, feats.first { it.topicId == mathTopic.id }.samplePapers)
    }

    @Test
    fun sameYearShiftClusteringReducesEffectiveSampleSizeAndWidensBetaCi() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2020 }
        val clusteredPapers = (1..10).map { i ->
            UploadedPaperEntity(
                id = i.toLong(), examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift $i",
                paperCode = "C-$i", filename = "c$i.pdf", fileHash = "ch$i",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            )
        }
        val spreadPapers = (1..10).map { i ->
            UploadedPaperEntity(
                id = (100 + i).toLong(), examType = ExamTypes.JEE_MAIN, year = 2019 + (i - 1) / 2, session = "Session 1", shift = "Shift ${(i % 2) + 1}",
                paperCode = "S-$i", filename = "s$i.pdf", fileHash = "sh$i",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            )
        }

        val nEffClustered = PredictionEngine.computeEffectiveSampleSize(clusteredPapers)
        val nEffSpread = PredictionEngine.computeEffectiveSampleSize(spreadPapers)
        assertTrue("Expected clustered nEff ($nEffClustered) < spread nEff ($nEffSpread)", nEffClustered < nEffSpread)

        val fClustered = PredictionEngine.computeTopicFeatures(listOf(topic), clusteredPapers, emptyList()).single()
        val fSpread = PredictionEngine.computeTopicFeatures(listOf(topic), spreadPapers, emptyList()).single()
        val (cLo, cHi) = PredictionEngine.computeCredibleInterval90(fClustered, 0.4)
        val (sLo, sHi) = PredictionEngine.computeCredibleInterval90(fSpread, 0.4)
        assertTrue("Expected wider CI for same-year clustered papers (${cHi - cLo} vs ${sHi - sLo})", (cHi - cLo) > (sHi - sLo))

        // Year-level coverage with 1 year must be unavailable (< 0)
        val (tPreds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = listOf(topic),
            papers = clusteredPapers,
            questions = emptyList(),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
        )
        assertFalse(tPreds.single().yearCoverageAvailable)
        assertTrue(tPreds.single().yearCoverageProbability < 0.0)
    }

    @Test
    fun multiConceptFractionalAllocationSumsToOneNotTwo() {
        val topics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2023 }.take(2)
        val paper = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "MC-1", filename = "mc.pdf", fileHash = "hmc",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val multiQ = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Multi concept physics problem.", questionType = "MCQ", archetype = "Conceptual MCQ",
            difficulty = "Moderate", chapterName = topics[0].chapterName, topicId = topics[0].id,
            secondaryTopicId = topics[1].id, isMultiConcept = true, isVerified = true,
        )
        val feats = PredictionEngine.computeTopicFeatures(topics, listOf(paper), listOf(multiQ))
        val allocSum = feats.sumOf { it.allocatedQuestionCount }
        assertEquals("Fractional multi-concept allocation must sum to 1.0", 1.0, allocSum, 1e-6)
        assertEquals(1, feats[0].papersWithTopic)
        assertEquals(1, feats[1].papersWithTopic)
    }

    @Test
    fun untrainedLogisticRegressionReturnsFalseAndNullProbability() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.effectiveFromYear <= 2023 }
        val singlePaper = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "LR-1", filename = "lr.pdf", fileHash = "hlr",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val model = PredictionEngine.trainLogisticRegression(listOf(topic), listOf(singlePaper), emptyList())
        assertFalse(model.isTrained)
        val f = PredictionEngine.computeTopicFeatures(listOf(topic), listOf(singlePaper), emptyList()).single()
        val prob = PredictionEngine.predictProbabilityOrNull(ModelNames.LOGISTIC_ML, f, 0.3, model)
        assertEquals(null, prob)
    }

    @Test
    fun classifierAbstainsOnWeakInputsAndEnforcesAllowedSubjects() {
        val syllabus = JeeSyllabusCatalog.mainTopics()
        val weak = LocalSemanticClassifier.classify("lorem ipsum foo bar baz", syllabus, listOf("Physics", "Chemistry", "Mathematics"))
        assertTrue("Weak non-domain text must abstain", weak.isAbstained)
        assertEquals(null, weak.primaryTopic)

        // Physics query restricted strictly to Chemistry must never return a Physics topic
        val restricted = LocalSemanticClassifier.classify(
            "A parallel plate capacitor of 10 uF is charged to 200 V in an electric field.",
            syllabus,
            listOf("Chemistry"),
        )
        if (!restricted.isAbstained && restricted.primaryTopic != null) {
            assertEquals("Chemistry", restricted.primaryTopic.subject)
        }
    }

    @Test
    fun parserPreservesLongQuestionTextDetectsOver500TruncationAndIntraDuplicates() {
        val longBody = "Two capacitors connected in series across a battery store electrostatic energy. " +
            "Additional explanation phrase repeated safely for testing long stem preservation. ".repeat(14)
        assertTrue(longBody.length > 900)
        val parsedLong = DocumentParser.parseDocument(
            filename = "long_stem.txt",
            bytes = "Q1. $longBody".toByteArray(),
            mimeType = "text/plain",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics(),
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertTrue(
            "Expected question text > 700 chars without silent truncation (got ${parsedLong.drafts.first().questionText.length})",
            parsedLong.drafts.first().questionText.length > 900,
        )

        val dupText = "Q1. Find the equivalent capacitance of two 4 uF capacitors connected in series across a 20 V battery.\n" +
            "Q2. Find the equivalent capacitance of two 4 uF capacitors connected in series across a 20 V battery."
        val parsedDup = DocumentParser.parseDocument(
            filename = "intra_dup.txt",
            bytes = dupText.toByteArray(),
            mimeType = "text/plain",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics(),
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(1, parsedDup.drafts.count { it.isDuplicateSuspect })

        val manyQs = (1..520).joinToString("\n") { i ->
            "Q$i. Sample physics problem number $i measuring electric potential difference across capacitor $i."
        }
        val parsedMany = DocumentParser.parseDocument(
            filename = "over500.txt",
            bytes = manyQs.toByteArray(),
            mimeType = "text/plain",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics(),
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(500, parsedMany.drafts.size)
        assertEquals(20, parsedMany.truncatedQuestionCount)
        assertTrue(parsedMany.extractionNote.contains("TRUNCATED"))
    }

    @Test
    fun paperGeneratorExcludesUnverifiedHistoryAndGroupsSectionsContiguously() {
        val syllabus = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" }.take(3)
        val paperEntity = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "REF-1", filename = "ref.pdf", fileHash = "href",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val unverifiedQ = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Unverified source question.", questionType = "MCQ", archetype = "Conceptual MCQ",
            difficulty = "Moderate", chapterName = syllabus[0].chapterName, topicId = syllabus[0].id,
            isVerified = false, sourceReference = "SHOULD_NOT_APPEAR",
        )
        val (preds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = syllabus,
            papers = listOf(paperEntity),
            questions = listOf(unverifiedQ),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
        )
        val (_, genQs) = PaperGenerator.generatePaper(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            targetSession = "Session 1",
            subjectScope = "Physics",
            difficultyPreference = "Balanced",
            questionCount = 10,
            syllabusVersion = "2026",
            topicPredictions = preds,
            historicalQuestions = listOf(unverifiedQ),
            seed = 9L,
        )
        assertTrue("Unverified questions must never appear as source references", genQs.none { it.sourcePaperRefs.contains("SHOULD_NOT_APPEAR") })

        val slots = PaperGenerator.buildSectionGroupedSlots(ExamTypes.JEE_MAIN, 10, 4, 1, observedNumericalRatio = null)
        val firstNumIdx = slots.indexOfFirst { it.first == "Numerical" }
        val lastMcqIdx = slots.indexOfLast { it.first == "MCQ" }
        assertTrue("All Section A MCQs must precede Section B Numericals", lastMcqIdx < firstNumIdx)
    }

    @Test
    fun partialPaperNeverCountsAsNegativeEvidenceButTracksPositiveHits() {
        val topics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2023 }.take(2)
        val tHit = topics[0]
        val tUnobserved = topics[1]
        val fullPaper = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "FULL-1", filename = "full.pdf", fileHash = "hfull",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 4, processedPages = 4, totalQuestions = 2,
        )
        val partialPaper = UploadedPaperEntity(
            id = 2L, examType = ExamTypes.JEE_MAIN, year = 2025, session = "Session 1", shift = "Shift 1",
            paperCode = "PART-1", filename = "part.pdf", fileHash = "hpart",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 6, processedPages = 3, missingPagesCsv = "4,5,6", partialCoverageConfirmed = true, totalQuestions = 1,
        )
        val qHitInPartial = QuestionEntity(
            paperId = 2L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Electric flux through closed Gaussian surface.", questionType = "MCQ", archetype = "Conceptual MCQ",
            difficulty = "Moderate", chapterName = tHit.chapterName, topicId = tHit.id, isVerified = true,
        )
        val qUnobservedInFull = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Momentum and impulse conservation collision.", questionType = "MCQ", archetype = "Conceptual MCQ",
            difficulty = "Moderate", chapterName = tUnobserved.chapterName, topicId = tUnobserved.id, isVerified = true,
        )

        assertTrue(PredictionEngine.isPaperStructurallyIncomplete(partialPaper))
        assertFalse(PredictionEngine.isPaperEligibleForAbsence(partialPaper, tUnobserved))
        assertTrue(PredictionEngine.isPaperEligibleForAbsence(fullPaper, tUnobserved))

        val feats = PredictionEngine.computeTopicFeatures(listOf(tHit, tUnobserved), listOf(fullPaper, partialPaper), listOf(qHitInPartial, qUnobservedInFull))
        val fHit = feats.first { it.topicId == tHit.id }
        val fUnobs = feats.first { it.topicId == tUnobserved.id }
        assertEquals("Partial paper positive hit must be tracked in positiveOnlyPapers", 1, fHit.positiveOnlyPapers)
        assertEquals("Only complete paper may count toward absenceEligiblePapers", 1, fUnobs.absenceEligiblePapers)
        assertEquals("Unobserved topic must have 100% rate over its 1 complete eligible paper", 1.0, fUnobs.yearWeightedRate, 1e-6)
    }

    @Test
    fun equalYearWeightingPreventsManyShiftYearFromDominatingAndRhoGridVaries() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2022 }
        val year2022Single = listOf(
            UploadedPaperEntity(
                id = 1L, examType = ExamTypes.JEE_MAIN, year = 2022, session = "Session 1", shift = "Shift 1",
                paperCode = "Y22-1", filename = "y22.pdf", fileHash = "h22",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            )
        )
        // 10 shifts in 2024 where topic never appears
        val year2024Many = (1..10).map { idx ->
            UploadedPaperEntity(
                id = (idx + 1).toLong(), examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift $idx",
                paperCode = "Y24-$idx", filename = "y24_$idx.pdf", fileHash = "h24_$idx",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            )
        }
        val q2022 = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Single appearance in 2022.", questionType = "MCQ", archetype = "Conceptual MCQ",
            difficulty = "Moderate", chapterName = topic.chapterName, topicId = topic.id, isVerified = true,
        )
        val feat = PredictionEngine.computeTopicFeatures(listOf(topic), year2022Single + year2024Many, listOf(q2022)).single()
        // Equal year weight: mean(1.0 in 2022, 0.0 in 2024) = 0.50; pooled paper rate = 1/11 ≈ 0.091
        assertEquals(0.50, feat.yearWeightedRate, 1e-6)
        assertEquals(1.0 / 11.0, feat.paperPooledRate, 1e-6)
        assertTrue(feat.yearWeightedRate > feat.paperPooledRate * 4.0)

        val rhoSummary = PredictionEngine.computeRhoSensitivitySummary(year2022Single + year2024Many)
        assertTrue("Rho sensitivity summary should span 0.0 and 0.75", rhoSummary.contains("0.00") && rhoSummary.contains("0.75"))
    }

    @Test
    fun wilsonIntervalBoundsAndLshDetectsDuplicatePastIndex450() {
        val (lo, hi) = BacktestEngine.wilsonInterval95(9, 10)
        assertTrue("Expected lo in (0.55, 0.65), got $lo", lo in 0.55..0.65)
        assertTrue("Expected hi in (0.95, 1.0), got $hi", hi in 0.95..1.0)

        // Build 520 distinct filler questions; place exact/near duplicate at index 480 (> 400 cap!)
        val corpus = (0 until 520).map { i ->
            val text = if (i == 480) {
                "Calculate the stopping potential when monochromatic radiation of photon energy 7 eV strikes a metal plate with work function 3 eV."
            } else {
                "Synthetic distinct physics test item number $i involving unique coefficient alpha${i}beta${i * 3} and mass ${i + 11} kg on inclined ramp ${i % 17}."
            }
            QuestionEntity(
                id = (i + 1).toLong(), paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics",
                questionNumber = i + 1, questionText = text, questionType = "MCQ", archetype = "Conceptual MCQ",
                difficulty = "Moderate", chapterName = "General", topicId = "t$i", isVerified = true,
                sourceReference = "PAST-Q${i + 1}",
            )
        }
        val query = "Calculate stopping potential when monochromatic radiation of photon energy 7 eV strikes a metal plate of work function 3 eV."
        val hit = LocalSemanticClassifier.findNearDuplicate(query, corpus, threshold = 0.72)
        assertTrue("MinHash/LSH DuplicateIndex must find duplicate past index 400!", hit != null && hit.question.questionNumber == 481)
    }

    @Test
    fun starterSyllabiCoverBipcCecAndEapcetTopicsDecomposed() {
        val bipc = JeeSyllabusCatalog.starterTopicsForStream("CUSTOM_BIPC", JeeSyllabusCatalog.StreamGroups.BIPC, "Official")
        val cec = JeeSyllabusCatalog.starterTopicsForStream("CUSTOM_CEC", JeeSyllabusCatalog.StreamGroups.CEC, "Official")
        assertTrue("BiPC starter syllabus must include Botany & Zoology", bipc.any { it.subject == "Botany" } && bipc.any { it.subject == "Zoology" })
        assertTrue("CEC starter syllabus must include Commerce, Economics, Civics", cec.any { it.subject == "Commerce" } && cec.any { it.subject == "Economics" } && cec.any { it.subject == "Civics" })

        val eapcet = JeeSyllabusCatalog.allTopics().filter { it.examType == ExamTypes.AP_EAPCET }
        assertTrue("EAPCET combined topics must be decomposed (e.g. parentTopicCode populated)", eapcet.any { it.parentTopicCode.isNotBlank() && it.officialChapterRef.isNotBlank() })
    }

    @Test
    fun paperGeneratorMultiCorrectNeverEmitsSingleAnswerAAndSpreadsTopics() {
        val advSyllabus = JeeSyllabusCatalog.advancedTopics().filter { it.subject == "Physics" }.take(6)
        val paperEntity = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_ADVANCED, year = 2024, session = "Paper 1", shift = "Paper 1",
            paperCode = "ADV-1", filename = "adv.pdf", fileHash = "hadv",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val (preds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_ADVANCED,
            targetYear = 2026,
            syllabus = advSyllabus,
            papers = listOf(paperEntity),
            questions = emptyList(),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
        )
        val (_, genQs) = PaperGenerator.generatePaper(
            examType = ExamTypes.JEE_ADVANCED,
            targetYear = 2026,
            targetSession = "Paper 1 & 2",
            subjectScope = "Physics",
            difficultyPreference = "Balanced",
            questionCount = 6,
            syllabusVersion = "2026",
            topicPredictions = preds,
            historicalQuestions = emptyList(),
            seed = 42L,
        )
        val multiPrompts = genQs.filter { it.questionType.contains("Multi-Correct", ignoreCase = true) }
        assertTrue("JEE Advanced paper must emit honest multi-correct revision prompts", multiPrompts.isNotEmpty())
        assertTrue("Multi-correct prompts must NOT emit single-answer 'A'", multiPrompts.all { it.correctAnswer.isBlank() && it.optionsJson.isBlank() })
        assertEquals("With 6 distinct topics and 6 requested Qs, none should repeat", 6, genQs.map { it.topicId }.distinct().size)
    }

    @Test
    fun classifierMarksScoreUncalibratedAndBacktestExcludesLowFoldConformal() {
        val syllabus = JeeSyllabusCatalog.mainTopics()
        val match = LocalSemanticClassifier.classify(
            "Find the equivalent capacitance of two 4 uF capacitors connected in series across a 20 V supply.",
            syllabus,
            listOf("Physics", "Chemistry", "Mathematics"),
        )
        assertFalse("Match scores must never claim calibration", match.scoreIsCalibrated)
        assertTrue(match.subjectRestricted)

        val p1 = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2023, session = "Session 1", shift = "Shift 1",
            paperCode = "BT-1", filename = "bt1.pdf", fileHash = "hbt1",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val p2 = UploadedPaperEntity(
            id = 2L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "BT-2", filename = "bt2.pdf", fileHash = "hbt2",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
        )
        val bt = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = syllabus.take(6),
            papers = listOf(p1, p2),
            questions = emptyList(),
        )
        assertEquals("Conformal residualQ90 must be null with < 2 inner validation years", null, bt.ensembleResidualQ90)
        assertTrue(bt.empiricalCoverage90 < 0.0)
    }

    @Test
    fun expectedQuestionCountGreaterThanTotalBlocksAbsenceEvidenceEvenWithCoveredSubject() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2023 }
        val incompletePaper = UploadedPaperEntity(
            id = 10L, examType = ExamTypes.JEE_MAIN, year = 2025, session = "Session 1", shift = "Shift 1",
            paperCode = "EXP-INC", filename = "inc.pdf", fileHash = "hexpinc",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 4, processedPages = 4, expectedQuestionCount = 90, totalQuestions = 50,
            coveredSubjectsCsv = "Physics", partialCoverageConfirmed = true,
        )
        assertFalse(
            "expectedQuestionCount > totalQuestions must block negative/absence evidence",
            PredictionEngine.isPaperEligibleForAbsence(incompletePaper, topic),
        )
        assertFalse(
            "expectedQuestionCount > totalQuestions must block chapter negative/absence evidence",
            PredictionEngine.isPaperEligibleForChapterAbsence(incompletePaper, "Physics", listOf(topic)),
        )
    }

    @Test
    fun forwardChainingLogisticReturnsUntrainedWithFewerThanThreeTransitionYears() {
        val topics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2022 }.take(10)
        // Only 3 distinct years (2022, 2023, 2024) yields only 2 transition years (2023, 2024) -> < 3!
        val papers = listOf(2022, 2023, 2024).flatMapIndexed { yi, yr ->
            (1..2).map { s ->
                UploadedPaperEntity(
                    id = (yi * 10 + s).toLong(), examType = ExamTypes.JEE_MAIN, year = yr, session = "Session 1", shift = "Shift $s",
                    paperCode = "FC-$yr-$s", filename = "fc_${yr}_$s.pdf", fileHash = "hfc_${yr}_$s",
                    sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
                    pageCount = 2, processedPages = 2, expectedQuestionCount = 10, totalQuestions = 10,
                )
            }
        }
        val questions = papers.flatMap { p ->
            topics.take(5).mapIndexed { idx, t ->
                QuestionEntity(
                    paperId = p.id, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = idx + 1,
                    questionText = "Verified question for ${t.topicName} in ${p.paperCode}.", questionType = "MCQ",
                    archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = t.chapterName,
                    topicId = t.id, isVerified = true,
                )
            }
        }
        val model = PredictionEngine.trainLogisticRegression(topics, papers, questions)
        assertFalse(
            "Expanding-window forward-chaining logistic calibration requires >= 3 transition years",
            model.isTrained,
        )
    }

    @Test
    fun subjectMeansPriorExcludesDiscontinuedTopicsAndTargetSessionFallbackIsExplicit() {
        val activeTopic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2022 && it.discontinuedYear == null }
        val discTopic = activeTopic.copy(
            id = "disc_phys_100",
            topicName = "Discontinued Legacy Topic",
            syllabusStatus = SyllabusStatuses.DISCONTINUED,
            discontinuedYear = 2024,
        )
        val papers = listOf(2022, 2023).mapIndexed { idx, yr ->
            UploadedPaperEntity(
                id = (idx + 1).toLong(), examType = ExamTypes.JEE_MAIN, year = yr, session = "Session 1", shift = "Shift 1",
                paperCode = "S1-$yr", filename = "s1_$yr.pdf", fileHash = "hs1_$yr",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
                pageCount = 2, processedPages = 2, expectedQuestionCount = 1, totalQuestions = 1,
            )
        }
        val discQs = papers.map { p ->
            QuestionEntity(
                paperId = p.id, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
                questionText = "Legacy discontinued topic question.", questionType = "MCQ",
                archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = discTopic.chapterName,
                topicId = discTopic.id, isVerified = true,
            )
        }
        val (predsNoSessionMatch, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = listOf(activeTopic, discTopic),
            papers = papers,
            questions = discQs,
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
            targetSession = "Session 2",
        )
        val activePred = predsNoSessionMatch.first { it.topicId == activeTopic.id }
        assertFalse("Discontinued-only topic with 100% history must not inflate active topic prior", activePred.appearanceProbability > 0.50)
        assertFalse("Insufficient Session 2 history must explicitly fall back", activePred.sessionModelUsed)
        assertTrue("Fallback note should explain session fallback", activePred.forecastScopeNote.contains("fallback", ignoreCase = true) || activePred.forecastScopeNote.contains("overall", ignoreCase = true))

        // Add sufficient Session 1 history (3 papers across 2 years)
        val extraPaper = UploadedPaperEntity(
            id = 3L, examType = ExamTypes.JEE_MAIN, year = 2023, session = "Session 1", shift = "Shift 2",
            paperCode = "S1-2023-2", filename = "s1_2023_2.pdf", fileHash = "hs1_2023_2",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 2, processedPages = 2, expectedQuestionCount = 1, totalQuestions = 1,
        )
        val extraQ = QuestionEntity(
            paperId = 3L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Active topic appeared in Session 1 shift 2.", questionType = "MCQ",
            archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = activeTopic.chapterName,
            topicId = activeTopic.id, isVerified = true,
        )
        val (predsWithSession, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = listOf(activeTopic),
            papers = papers + extraPaper,
            questions = listOf(extraQ),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
            targetSession = "Session 1",
        )
        val s1Pred = predsWithSession.single()
        assertTrue("3 Session 1 papers across 2 years should activate session-aware forecast", s1Pred.sessionModelUsed)
        assertTrue("Session-level probability should be populated", s1Pred.sessionCoverageAvailable && s1Pred.sessionAppearanceProbability in 0.0..1.0)
    }

    @Test
    fun estimateObservedYearCoverageUsesCompleteYearsSeenOnly() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2022 }
        val partial2023 = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2023, session = "Session 1", shift = "Shift 1",
            paperCode = "P-23", filename = "p23.pdf", fileHash = "hp23",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 6, processedPages = 3, missingPagesCsv = "4,5,6", partialCoverageConfirmed = true, totalQuestions = 1,
        )
        val completePapers = listOf(2024, 2025).flatMapIndexed { yi, yr ->
            (1..2).map { s ->
                UploadedPaperEntity(
                    id = (10 + yi * 10 + s).toLong(), examType = ExamTypes.JEE_MAIN, year = yr, session = "Session 1", shift = "Shift $s",
                    paperCode = "C-$yr-$s", filename = "c_${yr}_$s.pdf", fileHash = "hc_${yr}_$s",
                    sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
                    pageCount = 4, processedPages = 4, expectedQuestionCount = 10, totalQuestions = 10,
                )
            }
        }
        val partialHitQ = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Partial paper positive hit only.", questionType = "MCQ",
            archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = topic.chapterName,
            topicId = topic.id, isVerified = true,
        )
        val feat = PredictionEngine.computeTopicFeatures(listOf(topic), listOf(partial2023) + completePapers, listOf(partialHitQ)).single()
        assertEquals("Partial-only hit must not inflate completeYearsSeen", 0, feat.completeYearsSeen)
        val (yrAvail, yrProb) = PredictionEngine.estimateObservedYearCoverage(feat)
        assertTrue("2 complete years should make year coverage available", yrAvail)
        assertEquals("Observed year coverage numerator must use completeYearsSeen (0/2 with Jeffreys prior 0.5/3.0)", 0.5 / 3.0, yrProb, 1e-6)
    }

    @Test
    fun backtestRetainsNearDuplicatesAndExcludesExactCopiesWithYearBlockChecks() {
        val topics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2021 }.take(4)
        val papers = listOf(2021, 2022, 2023, 2024).mapIndexed { idx, yr ->
            UploadedPaperEntity(
                id = (idx + 1).toLong(), examType = ExamTypes.JEE_MAIN, year = yr, session = "Session 1", shift = "Shift 1",
                paperCode = "ND-$yr", filename = "nd_$yr.pdf", fileHash = "hnd_$yr",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
                pageCount = 2, processedPages = 2, expectedQuestionCount = 2, totalQuestions = 2,
            )
        }
        val baseStem = "A uniform solid cylinder of mass 4 kg and radius 20 cm rolls without slipping down a rough inclined plane of angle 30 degrees from height 5 m."
        val nearStem = "A uniform solid cylinder of mass 6 kg and radius 25 cm rolls without slipping down a rough inclined plane of angle 30 degrees from height 8 m."
        val questions = listOf(
            // 2021 base
            QuestionEntity(paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1, questionText = baseStem, questionType = "MCQ", archetype = "Numerical", difficulty = "Moderate", chapterName = topics[0].chapterName, topicId = topics[0].id, isVerified = true),
            // 2022 exact copy
            QuestionEntity(paperId = 2L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1, questionText = baseStem, questionType = "MCQ", archetype = "Numerical", difficulty = "Moderate", chapterName = topics[0].chapterName, topicId = topics[0].id, isVerified = true),
            // 2023 near duplicate (changed numbers — legitimate recurring archetype!)
            QuestionEntity(paperId = 3L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1, questionText = nearStem, questionType = "MCQ", archetype = "Numerical", difficulty = "Moderate", chapterName = topics[1].chapterName, topicId = topics[1].id, isVerified = true),
            // 2024 near duplicate
            QuestionEntity(paperId = 4L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1, questionText = nearStem.replace("8 m", "9 m"), questionType = "MCQ", archetype = "Numerical", difficulty = "Moderate", chapterName = topics[1].chapterName, topicId = topics[1].id, isVerified = true),
        )
        val bt = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, topics, papers, questions)
        assertTrue("Identical question across distinct official papers (different checksum & year) must be retained as genuine exact repeat", bt.genuineExactRepeatCount >= 1)
        assertTrue("Near-duplicate recurrence must be counted & retained", bt.nearDuplicateRecurrenceCount >= 1)
        assertEquals("4 distinct years yield only 3 inner val years (< 9) -> finite-sample residualQ90 must be null", null, bt.ensembleResidualQ90)
        assertTrue("Note should explain >=9 requirement", bt.residualCalibrationNote.contains("9"))

        val bt3Years = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, topics, papers.take(3), questions.filter { it.paperId <= 3L })
        assertEquals("3 distinct years yield only 2 inner val years -> residualQ90 must be null", null, bt3Years.ensembleResidualQ90)

        val (bootLo, bootHi) = BacktestEngine.clusterYearBootstrapCi95(listOf(0.80, 0.90, 0.95, 0.85))
        assertTrue("Year-block bootstrap CI must be ordered in [0, 1]", bootLo in 0.0..bootHi && bootHi <= 1.0)
    }

    @Test
    fun blindClassifierEvalAndLongTextLshRecallAndBlueprintValidation() {
        val syllabus = JeeSyllabusCatalog.mainTopics()
        val capTopic = syllabus.first { it.subject == "Physics" && it.chapterName.contains("Electrostatics", ignoreCase = true) }
        val q = QuestionEntity(
            id = 1L, paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics",
            questionNumber = 1,
            questionText = "Calculate the equivalent capacitance and electrostatic energy stored when two identical 6 uF capacitors are connected in series across a 20 V battery.",
            questionType = "MCQ", archetype = "Formula-Based", difficulty = "Moderate",
            chapterName = capTopic.chapterName, topicId = capTopic.id, isVerified = true,
        )
        val eval = LocalSemanticClassifier.evaluateClassificationAccuracy(listOf(q), syllabus, listOf("Physics", "Chemistry", "Mathematics"))
        assertEquals(1, eval.totalEvaluated)
        assertTrue("Blind eval should populate valid bounds", eval.blindAbstentionRate in 0.0..1.0 && eval.blindSubjectAccuracy in 0.0..1.0)

        // Long (>450 char) questions differing near the end
        val prefix = "Consider a detailed multi-stage experimental setup studying thermodynamics and kinematics inside an isolated cylindrical chamber maintained at constant ambient pressure with calibrated sensors recording temperature, volume, pressure, and displacement at regular intervals over the entire operational cycle. ".repeat(2)
        val longA = prefix + "Finally determine the net entropy change during the isothermal expansion stage from volume 2 L to 8 L."
        val longB = prefix + "Finally determine the net entropy change during the isothermal expansion stage from volume 2 L to 8 L using R = 8.314."
        val recallReport = LocalSemanticClassifier.measureLshRecall(
            listOf(
                q.copy(id = 10L, questionText = longA),
                q.copy(id = 11L, questionText = longB),
            ),
            threshold = 0.72,
        )
        assertTrue("Long-text LSH recall must retrieve matching pair", recallReport.exhaustivePairs >= 1 && recallReport.recall == 1.0)

        // Blueprint validation
        val shortGen = listOf(
            com.example.data.db.GeneratedQuestionEntity(
                paperId = 0L, questionNumber = 1, subject = "Physics", chapterName = "Electrostatics",
                topicId = capTopic.id, topicName = capTopic.topicName, questionType = "MCQ",
                archetype = "Formula-Based", difficulty = "Moderate", marks = 4, negativeMarks = 1,
                questionText = "Sample?", optionsJson = "", correctAnswer = "A", solution = "",
                supportingProbability = 0.5, confidenceLabel = "Medium", historicalEvidence = "",
                sourcePaperRefs = "",
                originLabel = "Template",
            )
        )
        val bv = PaperGenerator.validateBlueprintTotals(ExamTypes.JEE_MAIN, shortGen)
        assertFalse("1-question JEE Main practice paper should not match full 75Q/300M blueprint", bv.isValid)
        assertEquals(75, bv.expectedQuestions)
        assertEquals(1, bv.actualQuestions)
        assertEquals(4, bv.totalMarks)
    }

    @Test
    fun v8_chronologicalCutoffBlocksTargetYearAndTargetOrLaterSession() {
        fun makePaper(id: Long, year: Int, session: String) = UploadedPaperEntity(
            id = id, examType = ExamTypes.JEE_MAIN, year = year, session = session, shift = "Shift 1",
            paperCode = "CC-$year-$session", filename = "cc_$id.pdf", fileHash = "hcc_$id",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026",
            verificationStatus = VerificationStatuses.VERIFIED, pageCount = 2, processedPages = 2,
            expectedQuestionCount = 1, totalQuestions = 1,
        )
        val p2025 = makePaper(1L, 2025, "Session 2")
        val p2026S1 = makePaper(2L, 2026, "Session 1")
        val p2026S2 = makePaper(3L, 2026, "Session 2")
        val p2026Unknown = makePaper(4L, 2026, "Unknown")
        val p2027S1 = makePaper(5L, 2027, "Session 1")

        // Target 2026 Session 1: only 2025 allowed
        assertTrue(PredictionEngine.isPaperStrictlyBeforeTarget(p2025, 2026, "Session 1"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2026S1, 2026, "Session 1"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2026S2, 2026, "Session 1"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2026Unknown, 2026, "Session 1"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2027S1, 2026, "Session 1"))

        // Target 2026 Session 2: 2025 AND earlier completed 2026 Session 1 allowed; Session 2 / Unknown / 2027 blocked
        assertTrue(PredictionEngine.isPaperStrictlyBeforeTarget(p2025, 2026, "Session 2"))
        assertTrue(PredictionEngine.isPaperStrictlyBeforeTarget(p2026S1, 2026, "Session 2"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2026S2, 2026, "Session 2"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2026Unknown, 2026, "Session 2"))
        assertFalse(PredictionEngine.isPaperStrictlyBeforeTarget(p2027S1, 2026, "Session 2"))

        // Verify generatePredictions itself filters out leaked target-year paper
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2022 }
        val qLeak = QuestionEntity(
            paperId = p2026S1.id, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Leaked 2026 Session 1 question.", questionType = "MCQ",
            archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = topic.chapterName,
            topicId = topic.id, isVerified = true,
        )
        val (preds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN, targetYear = 2026, syllabus = listOf(topic),
            papers = listOf(p2025, p2026S1, p2027S1), questions = listOf(qLeak),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA, targetSession = "Session 1",
        )
        assertEquals("Leaked 2026 S1 question must not enter 2026 S1 forecast", 0, preds.single().sampleOccurrences)
    }

    @Test
    fun v8_finiteSampleConformalQ90EnforcesMinimumNineBlocks() {
        for (n in listOf(2, 3, 5, 8)) {
            val residuals = (1..n).map { it * 0.1 }
            val (q90, note) = BacktestEngine.computeFiniteConformalQ90(residuals)
            assertEquals("n=$n must return null (never clamp index)", null, q90)
            assertTrue("Note for n=$n must mention n=$n", note.contains("n=$n"))
        }
        // n = 9: ceil(10 * 0.90) = 9 -> sorted[8] (max)
        val r9 = listOf(0.9, 0.1, 0.5, 0.3, 0.7, 0.2, 0.6, 0.4, 0.8)
        val (q9, note9) = BacktestEngine.computeFiniteConformalQ90(r9)
        assertEquals(0.9, q9 ?: -1.0, 1e-9)
        assertTrue(note9.contains("k=9"))

        // n = 10: ceil(11 * 0.90) = ceil(9.9) = 10 -> sorted[9] (max)
        val r10 = (1..10).map { it * 0.05 }.shuffled(java.util.Random(7L))
        val (q10, note10) = BacktestEngine.computeFiniteConformalQ90(r10)
        assertEquals(0.50, q10 ?: -1.0, 1e-9)
        assertTrue(note10.contains("k=10"))
    }

    @Test
    fun v8_partialCoverageRequiresBothSectionsAndFullQuestionRanges() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2023 }
        val noSections = UploadedPaperEntity(
            id = 20L, examType = ExamTypes.JEE_MAIN, year = 2025, session = "Session 1", shift = "Shift 1",
            paperCode = "SEC-MISS", filename = "sm.pdf", fileHash = "hsm",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 4, processedPages = 4, expectedQuestionCount = 25, totalQuestions = 25,
            subjectScope = "Physics", coveredSubjectsCsv = "Physics", coveredSectionsCsv = "",
            coveredQuestionRangesCsv = "1-25", partialCoverageConfirmed = true,
        )
        assertFalse("Missing coveredSectionsCsv must block subject-level absence", PredictionEngine.isPaperEligibleForAbsence(noSections, topic))
        assertFalse("Missing coveredSectionsCsv must block chapter-level absence", PredictionEngine.isPaperEligibleForChapterAbsence(noSections, "Physics", listOf(topic)))

        val shortRange = noSections.copy(coveredSectionsCsv = "Sec A,Sec B", coveredQuestionRangesCsv = "1-15")
        assertFalse("Partial question range 1-15 on 25Q paper must block absence", PredictionEngine.isPaperEligibleForAbsence(shortRange, topic))
        assertFalse("Partial question range 1-15 on 25Q paper must block chapter absence", PredictionEngine.isPaperEligibleForChapterAbsence(shortRange, "Physics", listOf(topic)))

        val fullConfirmed = noSections.copy(coveredSectionsCsv = "Sec A,Sec B", coveredQuestionRangesCsv = "1-25")
        assertTrue("Full section + 1-25 range confirmation must allow absence", PredictionEngine.isPaperEligibleForAbsence(fullConfirmed, topic))
        assertTrue("Full section + 1-25 range confirmation must allow chapter absence", PredictionEngine.isPaperEligibleForChapterAbsence(fullConfirmed, "Physics", listOf(topic)))

        // Confirmed topic ID overrides missing sections for that specific topic only
        val topicConfirmed = noSections.copy(confirmedTopicIdsCsv = topic.id)
        assertTrue("Explicitly confirmedTopicIdsCsv allows absence for that topic", PredictionEngine.isPaperEligibleForAbsence(topicConfirmed, topic))
    }

    @Test
    fun v8_unknownSubjectScopeNeverDefaultsToAllAndBlocksAbsence() {
        val meta = DocumentParser.detectMetadataOnly("general_notes.pdf", "Question 1: Solve for x if 2x + 3 = 7.", ExamTypes.JEE_MAIN)
        assertEquals("Ambiguous document text must return Unknown subject scope", "Unknown", meta.subjectScope)

        val unknownPaper = UploadedPaperEntity(
            id = 30L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "UNK-1", filename = "unk.pdf", fileHash = "hunk",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 2, processedPages = 2, expectedQuestionCount = 10, totalQuestions = 10,
            subjectScope = "Unknown",
        )
        assertEquals(PredictionEngine.SubjectScopeState.UNKNOWN, PredictionEngine.classifySubjectScope(unknownPaper))
        assertFalse("UNKNOWN subject scope must never cover Physics", PredictionEngine.paperCoversSubject(unknownPaper, "Physics"))
        assertTrue("UNKNOWN subject scope must mark paper structurally incomplete", PredictionEngine.isPaperStructurallyIncomplete(unknownPaper))
    }

    @Test
    fun v8_unblendedForecastScopesKeepOverallProbabilityIndependentOfSession() {
        val topic = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2022 }
        // 3 Session 1 papers (topic appears in ALL 3) + 3 Session 2 papers (topic appears in NONE)
        val papers = listOf(2023, 2024, 2025).flatMapIndexed { yi, yr ->
            listOf("Session 1", "Session 2").mapIndexed { si, sess ->
                UploadedPaperEntity(
                    id = (yi * 10 + si + 1).toLong(), examType = ExamTypes.JEE_MAIN, year = yr, session = sess, shift = "Shift 1",
                    paperCode = "SEP-$yr-$sess", filename = "sep_${yr}_$si.pdf", fileHash = "hsep_${yr}_$si",
                    sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
                    pageCount = 2, processedPages = 2, expectedQuestionCount = 1, totalQuestions = 1,
                )
            }
        }
        val questions = papers.filter { it.session == "Session 1" }.map { p ->
            QuestionEntity(
                paperId = p.id, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
                questionText = "Session 1 hit in ${p.paperCode}.", questionType = "MCQ",
                archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = topic.chapterName,
                topicId = topic.id, isVerified = true,
            )
        }
        val (predsS1, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN, targetYear = 2026, syllabus = listOf(topic),
            papers = papers, questions = questions,
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA, targetSession = "Session 1",
        )
        val (predsS2, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN, targetYear = 2026, syllabus = listOf(topic),
            papers = papers, questions = questions,
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA, targetSession = "Session 2",
        )
        val p1 = predsS1.single()
        val p2 = predsS2.single()
        assertEquals("Overall appearanceProbability must NOT be blended with targetSession", p1.appearanceProbability, p2.appearanceProbability, 1e-9)
        assertTrue("Session 1 conditional probability should exceed Session 2", p1.sessionAppearanceProbability > p2.sessionAppearanceProbability)
    }

    @Test
    fun v8_renamedFromIdLineageMapsForwardWithoutBackwardFutureLeakage() {
        val base = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2021 }
        val oldTopic = base.copy(id = "old_lin_1", topicName = "Old Name", effectiveFromYear = 2020, discontinuedYear = 2023, syllabusStatus = SyllabusStatuses.DISCONTINUED)
        val renamedTopic = base.copy(id = "new_lin_1", topicName = "New Name", effectiveFromYear = 2024, discontinuedYear = null, renamedFromId = "old_lin_1", syllabusStatus = SyllabusStatuses.RENAMED)
        val syllabus = listOf(oldTopic, renamedTopic)
        val byId = syllabus.associateBy { it.id }
        val forward = mapOf("old_lin_1" to renamedTopic)

        // When paperYear = 2022 (< effectiveFromYear 2024), must NOT project backward into future renamed topic
        assertEquals("old_lin_1", PredictionEngine.resolveLineageTopicId("old_lin_1", byId, forward, paperYear = 2022))
        // When paperYear = 2024 or null (target-year consolidation), resolves forward to new_lin_1
        assertEquals("new_lin_1", PredictionEngine.resolveLineageTopicId("old_lin_1", byId, forward, paperYear = 2024))
        assertEquals("new_lin_1", PredictionEngine.resolveLineageTopicId("old_lin_1", byId, forward, paperYear = null))

        // Verify cycle safety
        val cycA = base.copy(id = "cyc_a", renamedFromId = "cyc_b", effectiveFromYear = 2020)
        val cycB = base.copy(id = "cyc_b", renamedFromId = "cyc_a", effectiveFromYear = 2020)
        val cycMap = mapOf("cyc_b" to cycA, "cyc_a" to cycB)
        assertEquals("cyc_b", PredictionEngine.resolveLineageTopicId("cyc_a", mapOf("cyc_a" to cycA, "cyc_b" to cycB), cycMap, paperYear = 2025))
    }

    @Test
    fun v8_chapterPredictionsUseFractionalMultiLabelAndExcludeDiscontinued() {
        val physics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2022 }
        val tCh1 = physics.first()
        val tCh2 = physics.first { it.chapterName != tCh1.chapterName }
        val discTopic = tCh1.copy(id = "disc_ch_x", chapterName = "Retired Chapter", effectiveFromYear = 2020, discontinuedYear = 2023, syllabusStatus = SyllabusStatuses.DISCONTINUED)
        val paper = UploadedPaperEntity(
            id = 50L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "CH-1", filename = "ch1.pdf", fileHash = "hch1",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 2, processedPages = 2, expectedQuestionCount = 2, totalQuestions = 2,
        )
        val crossQ = QuestionEntity(
            paperId = 50L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
            questionText = "Cross-chapter multi-concept problem.", questionType = "MCQ",
            archetype = "Multi-Concept", difficulty = "Hard", chapterName = tCh1.chapterName,
            topicId = tCh1.id, secondaryTopicId = tCh2.id, isVerified = true,
        )
        val retiredQ = QuestionEntity(
            paperId = 50L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 2,
            questionText = "Discontinued topic in 2024 paper.", questionType = "MCQ",
            archetype = "Conceptual MCQ", difficulty = "Easy", chapterName = discTopic.chapterName,
            topicId = discTopic.id, isVerified = true,
        )
        val (_, chapters, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN, targetYear = 2026, syllabus = listOf(tCh1, tCh2, discTopic),
            papers = listOf(paper), questions = listOf(crossQ, retiredQ),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA, targetSession = "Session 1",
        )
        val ch1 = chapters.first { it.chapterName == tCh1.chapterName }
        val ch2 = chapters.first { it.chapterName == tCh2.chapterName }
        assertEquals("Both chapters must receive multi-label presence for cross-chapter question", 1, ch1.totalOccurrences)
        assertEquals("Both chapters must receive multi-label presence for cross-chapter question", 1, ch2.totalOccurrences)
        assertEquals("Cross-chapter question should split 0.5/0.5 expected count symmetrically", ch1.expectedQuestionsPerPaper, ch2.expectedQuestionsPerPaper, 1e-6)
        assertEquals("Cross-chapter fractional direct rate should be reflected in expectedQuestionsPerPaper", 0.5, ch1.expectedQuestionsPerPaper, 0.25)
        val retiredCh = chapters.firstOrNull { it.chapterName == "Retired Chapter" }
        assertTrue(
            "Discontinued chapter must have zero occurrences and zero probability",
            retiredCh == null || (retiredCh.totalOccurrences == 0 && retiredCh.appearanceProbability == 0.0 && retiredCh.syllabusStatus == SyllabusStatuses.DISCONTINUED),
        )
    }

    @Test
    fun v8_unseenShiftHoldsOutAllRecordsSharingFinalShiftAndBlueprintChecksMarks() {
        val topics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2023 }.take(4)
        val pPrior = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2023, session = "Session 1", shift = "Shift 1",
            paperCode = "SH-P23", filename = "shp23.pdf", fileHash = "hshp23",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026", verificationStatus = VerificationStatuses.VERIFIED,
            pageCount = 2, processedPages = 2, expectedQuestionCount = 1, totalQuestions = 1,
        )
        val pTrain = pPrior.copy(id = 2L, year = 2024, shift = "Shift 1", paperCode = "SH-T1", filename = "sht1.pdf", fileHash = "hsht1")
        // Two separate records sharing the SAME final shift (2024, Session 1, Shift 2)
        val pHoldA = pTrain.copy(id = 3L, shift = "Shift 2", paperCode = "SH-H2A", filename = "shh2a.pdf", fileHash = "hshh2a")
        val pHoldB = pTrain.copy(id = 4L, shift = "Shift 2", paperCode = "SH-H2B", filename = "shh2b.pdf", fileHash = "hshh2b")
        val allShiftPapers = listOf(pPrior, pTrain, pHoldA, pHoldB)
        val qs = allShiftPapers.map { p ->
            QuestionEntity(
                paperId = p.id, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1,
                questionText = "Shift question ${p.paperCode}.", questionType = "MCQ",
                archetype = "Conceptual MCQ", difficulty = "Moderate", chapterName = topics[0].chapterName,
                topicId = topics[0].id, isVerified = true,
            )
        }
        val bt = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, topics, allShiftPapers, qs, evaluationMode = "UNSEEN_SHIFT")
        assertEquals("UNSEEN_SHIFT", bt.evaluationMode)
        assertEquals("Both paper records in the final shift must be held out together", 2, bt.testPaperCount)
        assertEquals("Single-year held-out dataset must report unavailable clustering CI", BacktestEngine.CI_NOT_APPLICABLE, bt.coverageWilsonLow, 1e-9)
        assertTrue(bt.coverageCiMethod.contains("single year", ignoreCase = true) || bt.coverageCiMethod.contains("unavailable", ignoreCase = true) || bt.coverageCiMethod.contains("insufficient", ignoreCase = true))
        assertEquals("MACRO_YEAR", bt.metricAggregationMode)
        assertTrue(bt.macroBrierScore >= 0.0 && bt.microBrierScore >= 0.0)

        // Blueprint validation for JEE Advanced (54Q / 180M) & CBSE 12 (33Q / 70M)
        val advBp = PaperGenerator.blueprintFor(ExamTypes.JEE_ADVANCED)
        assertEquals(54, advBp?.totalQuestions)
        assertEquals(180, advBp?.totalMarks)
        val cbseBp = PaperGenerator.blueprintFor(ExamTypes.CBSE_12)
        assertEquals(33, cbseBp?.totalQuestions)
        assertEquals(70, cbseBp?.totalMarks)
        val driftedAdv = (1..54).map { idx ->
            com.example.data.db.GeneratedQuestionEntity(
                paperId = 0L, questionNumber = idx, subject = "Physics", chapterName = "Mechanics",
                topicId = topics[0].id, topicName = topics[0].topicName, questionType = "MCQ",
                archetype = "Conceptual", difficulty = "Hard", marks = 3, negativeMarks = 1,
                questionText = "Q$idx", optionsJson = "", correctAnswer = "A", solution = "",
                supportingProbability = 0.5, confidenceLabel = "Medium", historicalEvidence = "",
                sourcePaperRefs = "", originLabel = "Template",
            )
        }
        val advVal = PaperGenerator.validateBlueprintTotals(ExamTypes.JEE_ADVANCED, driftedAdv)
        assertFalse("54 Physics-only Qs totaling 162M must fail JEE Advanced 54Q/180M & subject-count check", advVal.isValid)
        assertTrue(advVal.subjectMismatches.isNotEmpty())
        assertTrue(advVal.note.contains("subject drift", ignoreCase = true))
    }

    @Test
    fun v9_unresolvedQuestionsBlockNegativeEvidenceAndIncompleteTestPapersExcluded() {
        val topics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2022 }.take(3)
        val p2023 = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2023, session = "Session 1", shift = "Shift 1",
            paperCode = "U-23", filename = "u23.pdf", fileHash = "hu23",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026",
            verificationStatus = VerificationStatuses.VERIFIED, pageCount = 2, processedPages = 2,
            expectedQuestionCount = 2, totalQuestions = 2,
        )
        val p2024Unresolved = p2023.copy(id = 2L, year = 2024, paperCode = "U-24", filename = "u24.pdf", fileHash = "hu24")
        val q23a = QuestionEntity(paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1, questionText = "Verified Q1 2023", questionType = "MCQ", archetype = "Conceptual", difficulty = "Moderate", chapterName = topics[0].chapterName, topicId = topics[0].id, isVerified = true)
        val q23b = q23a.copy(questionNumber = 2, questionText = "Verified Q2 2023", topicId = topics[1].id, chapterName = topics[1].chapterName)
        // 2024 paper has 1 verified Q and 1 unverified Q (must NOT establish absence of topics[2]!)
        val q24Verified = q23a.copy(paperId = 2L, questionNumber = 1, questionText = "Verified Q1 2024")
        val q24Unverified = q23b.copy(paperId = 2L, questionNumber = 2, questionText = "Unverified Q2 2024", isVerified = false)
        val q24Unreadable = q23b.copy(paperId = 2L, questionNumber = 2, questionText = "Garbled", isUnreadable = true, isVerified = false)

        assertTrue(PredictionEngine.hasUnresolvedQuestions(listOf(q24Verified, q24Unverified)))
        assertTrue(PredictionEngine.hasUnresolvedQuestions(listOf(q24Verified, q24Unreadable)))
        assertFalse(PredictionEngine.isPaperCompleteWithQuestions(p2024Unresolved, listOf(q24Verified, q24Unverified)))
        assertFalse(PredictionEngine.isPaperEligibleForAbsence(p2024Unresolved, topics[2], listOf(q24Verified, q24Unverified)))
        assertFalse(PredictionEngine.isPaperEligibleForChapterAbsence(p2024Unresolved, "Physics", listOf(topics[2]), listOf(q24Verified, q24Unverified)))

        // Backtest MUST exclude incomplete/unresolved held-out paper completely from standard metrics
        val p2025Complete = p2023.copy(id = 3L, year = 2025, paperCode = "U-25", filename = "u25.pdf", fileHash = "hu25")
        val q25a = q23a.copy(paperId = 3L, questionNumber = 1, questionText = "Verified Q1 2025")
        val q25b = q23b.copy(paperId = 3L, questionNumber = 2, questionText = "Verified Q2 2025")
        val bt = BacktestEngine.runBacktest(
            ExamTypes.JEE_MAIN, topics,
            listOf(p2023, p2024Unresolved, p2025Complete),
            listOf(q23a, q23b, q24Verified, q24Unverified, q25a, q25b),
        )
        assertEquals("Unresolved 2024 held-out paper must be excluded entirely from standard test metrics", 1, bt.excludedIncompleteTestPapers)
        assertEquals("Verified hit from excluded partial test paper tracked separately", 1, bt.partialTestPositiveOnlyCount)
        assertEquals("Only complete 2025 held-out paper should contribute to standard testPaperCount", 1, bt.testPaperCount)
    }

    @Test
    fun v9_correlatedBetaBinomialAndExactShiftRegistryAndYearSpecificBlueprints() {
        // 1) Correlated at-least-once probability vs independence
        val p = 0.30
        val n = 10
        val indep = PredictionEngine.estimateCorrelatedAtLeastOnce(p, n, rho = 0.0, nEff = 4.0)
        val corr = PredictionEngine.estimateCorrelatedAtLeastOnce(p, n, rho = 0.50, nEff = 4.0)
        val expectedIndep = 1.0 - Math.pow(1.0 - p, n.toDouble())
        assertEquals(expectedIndep, indep.first, 1e-6)
        assertTrue("Positive within-session correlation must reduce P(>=1) below independence", corr.first < indep.first)
        assertTrue("Correlated 90% bounds must bracket point estimate", corr.second in 0.0..corr.first && corr.third in corr.first..1.0)

        // 2) Exact expected session/shift verification (20 distinct shifts in Session 1 only must FAIL!)
        val s1Only20 = (1..20).map { sh ->
            UploadedPaperEntity(
                id = sh.toLong(), examType = ExamTypes.JEE_MAIN, year = 2025,
                session = "Session 1", shift = "Shift $sh", paperCode = "S1-$sh",
                filename = "s1_$sh.pdf", fileHash = "hs1_$sh",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026",
                verificationStatus = VerificationStatuses.VERIFIED, pageCount = 2, processedPages = 2,
                expectedQuestionCount = 75, totalQuestions = 75, subjectScope = "All",
            )
        }
        val badCheck = PaperGenerator.verifyCompleteYearStructure(ExamTypes.JEE_MAIN, 2025, s1Only20)
        assertFalse("20 Session-1 shifts without Session 2 must NOT pass exact year structure check", badCheck.isComplete)
        assertTrue(badCheck.missingSessions.contains("Session 2"))

        val exact2025 = listOf("Session 1", "Session 2").flatMapIndexed { si, sess ->
            (1..10).map { sh ->
                UploadedPaperEntity(
                    id = (si * 10 + sh).toLong(), examType = ExamTypes.JEE_MAIN, year = 2025,
                    session = sess, shift = "Shift $sh", paperCode = "$sess-$sh",
                    filename = "${si}_$sh.pdf", fileHash = "h_${si}_$sh",
                    sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026",
                    verificationStatus = VerificationStatuses.VERIFIED, pageCount = 2, processedPages = 2,
                    expectedQuestionCount = 75, totalQuestions = 75, subjectScope = "All",
                )
            }
        }
        assertTrue(PaperGenerator.verifyCompleteYearStructure(ExamTypes.JEE_MAIN, 2025, exact2025).isComplete)

        // 3) Year/subject-specific ExamBlueprint registry
        assertEquals(90, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2023)?.totalQuestions)
        assertEquals(4, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2021)?.expectedSessionsPerYear)
        assertEquals(75, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2025)?.totalQuestions)
        assertEquals(75, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2026)?.totalQuestions)
        assertEquals(75, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2027)?.totalQuestions)
        assertEquals(300, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2027)?.totalMarks)
        assertEquals(null, PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = 2028))
        assertEquals(null, PaperGenerator.blueprintFor(ExamTypes.JEE_ADVANCED, year = 2026))
        assertEquals(24, PaperGenerator.blueprintFor(ExamTypes.AP_INTER_2, year = 2025, subject = Subjects.MATHEMATICS)?.totalQuestions)
        assertEquals(75, PaperGenerator.blueprintFor(ExamTypes.AP_INTER_2, year = 2025, subject = Subjects.MATHEMATICS)?.totalMarks)
        assertEquals(33, PaperGenerator.blueprintFor(ExamTypes.CBSE_12, year = 2025, subject = Subjects.PHYSICS)?.totalQuestions)
        assertEquals(70, PaperGenerator.blueprintFor(ExamTypes.CBSE_12, year = 2025, subject = Subjects.PHYSICS)?.totalMarks)
    }

    @Test
    fun v9_forecastYearLineageAndCompleteOnlyConfidenceAndAutoHistoryWindowAndProvenance() {
        // 1) Forecast-year-aware lineage: 2022 Topic A -> renamed 2024 Topic B
        val base = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.effectiveFromYear <= 2021 }
        val topicA = base.copy(id = "lin_a", topicName = "Topic A", effectiveFromYear = 2020, discontinuedYear = 2024, syllabusStatus = SyllabusStatuses.DISCONTINUED)
        val topicB = base.copy(id = "lin_b", topicName = "Topic B", effectiveFromYear = 2024, discontinuedYear = null, renamedFromId = "lin_a", syllabusStatus = SyllabusStatuses.RENAMED)
        val byId = mapOf(topicA.id to topicA, topicB.id to topicB)
        val fwd = mapOf(topicA.id to topicB)
        assertEquals("2026 forecast MUST map 2022 Topic A forward into 2024 Topic B", "lin_b", PredictionEngine.resolveLineageTopicId("lin_a", byId, fwd, paperYear = 2022, forecastTargetYear = 2026))
        assertEquals("2023 backtest must NOT leak 2024 rename backward", "lin_a", PredictionEngine.resolveLineageTopicId("lin_a", byId, fwd, paperYear = 2022, forecastTargetYear = 2023))

        // 2) Partial-only hits MUST NOT inflate completeOccurrences or confidence label
        val pComplete24 = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "C-24", filename = "c24.pdf", fileHash = "hc24",
            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = "2026",
            verificationStatus = VerificationStatuses.VERIFIED, pageCount = 2, processedPages = 2,
            expectedQuestionCount = 1, totalQuestions = 1,
        )
        val pComplete25 = pComplete24.copy(id = 2L, year = 2025, paperCode = "C-25", filename = "c25.pdf", fileHash = "hc25")
        val pPartial22 = pComplete24.copy(id = 3L, year = 2022, paperCode = "P-22", filename = "p22.pdf", fileHash = "hp22", partialCoverageConfirmed = true)
        val pPartial23 = pComplete24.copy(id = 4L, year = 2023, paperCode = "P-23", filename = "p23.pdf", fileHash = "hp23", partialCoverageConfirmed = true)
        val qC24 = QuestionEntity(paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = "Physics", questionNumber = 1, questionText = "Q24", questionType = "MCQ", archetype = "Conceptual", difficulty = "Moderate", chapterName = topicB.chapterName, topicId = topicB.id, isVerified = true)
        val qP22 = qC24.copy(paperId = 3L, questionText = "Q22", topicId = topicA.id)
        val qP23 = qC24.copy(paperId = 4L, questionText = "Q23", topicId = topicA.id)
        val (preds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN, targetYear = 2026, syllabus = listOf(topicA, topicB),
            papers = listOf(pComplete24, pComplete25, pPartial22, pPartial23),
            questions = listOf(qC24, qP22, qP23),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA, targetSession = "Session 1",
        )
        val bPred = preds.first { it.topicId == "lin_b" }
        assertEquals("Only 1 complete occurrence in complete papers (2 partial hits excluded from completeOccurrences)", 1, bPred.completeOccurrences)
        assertEquals("2 partial positive hits tracked separately", 2, bPred.partialPositivePapers)
        assertEquals("1 complete occurrence must stay Insufficient Data despite 2 extra partial hits", "Insufficient Data", bPred.confidenceLabel)
        assertTrue("Rho probability grid must be populated", bPred.rhoSensitivitySummary.contains("rho=0.00->") && bPred.rhoSensitivitySummary.contains("rho=0.75->"))

        // 3) Target-aware effectiveToYear
        val autoPrefs = com.example.data.prefs.UserPrefsState(targetYear = 2027, toYearFilter = 2025, toYearFilterExplicit = false)
        assertEquals(2027, autoPrefs.effectiveToYear)
        val explicitPrefs = autoPrefs.copy(toYearFilterExplicit = true)
        assertEquals(2025, explicitPrefs.effectiveToYear)

        // 4) Unclipped raw model probability (0.0 allowed for Recent-Year baseline when 0/2; BASELINE_FREQ keeps Laplace smoothing)
        val featZero = PredictionEngine.computeTopicFeatures(listOf(topicB), listOf(pComplete24, pComplete25), emptyList()).single()
        val rawRecent = PredictionEngine.predictProbabilityOrNull(ModelNames.BASELINE_RECENT, featZero, subjectMeanRate = 0.0)
        assertEquals("Raw 0.0 probability must NOT be artificially clipped up to 0.02", 0.0, rawRecent ?: -1.0, 1e-9)
        val rawFreq = PredictionEngine.predictProbabilityOrNull(ModelNames.BASELINE_FREQ, featZero, subjectMeanRate = 0.0)
        assertEquals("BASELINE_FREQ must return exact Laplace-smoothed rate", 0.5 / 3.0, rawFreq ?: -1.0, 1e-9)

        // 5) Provenance-aware copied source exclusion vs distinct-exam repeat retention
        val sameStem = "A particle moves along a straight line with constant acceleration 4 m/s^2 from rest for 6 seconds; calculate the distance travelled."
        val pTrain23 = pComplete24.copy(id = 10L, year = 2023, paperCode = "TR-23", fileHash = "hash_same")
        val pCopy24 = pComplete24.copy(id = 11L, year = 2024, paperCode = "CP-24", fileHash = "hash_same")
        val qTrain = qC24.copy(paperId = 10L, questionText = sameStem)
        val qCopy = qC24.copy(paperId = 11L, questionText = sameStem)
        val btCopy = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, listOf(topicB), listOf(pTrain23, pCopy24, pComplete25), listOf(qTrain, qCopy))
        assertEquals("Same fileHash identical question must be excluded as copied source", 1, btCopy.exactDuplicateRecurrenceCount)
        assertEquals(0, btCopy.genuineExactRepeatCount)

        // 6) Empirical rho returns null honestly on tiny dataset
        val (rhoSmall, rhoNote) = PredictionEngine.estimateWithinYearCorrelation(listOf(pComplete24, pComplete25), listOf(qC24), listOf(topicB))
        assertEquals(null, rhoSmall)
        assertTrue(rhoNote.contains("Insufficient", ignoreCase = true))
    }

    @Test
    fun v10_questionTextNormalizerAndDiagramDetectionAndParseConfidence() {
        val raw = """A particle moves with l0 m/s and 2O V battery, H2SO4 + NaOH -> Na2SO4 + H2O, angle \alpha = 30 deg, 1 / 2 x^2 + 1O^-3, as shown in figure below."""
        val norm = com.example.ml.QuestionTextNormalizer.normalizeMathAndChemistry(raw)
        assertTrue("Expected arrow normalization: $norm", norm.contains("→"))
        assertTrue("Expected Greek alpha normalization: $norm", norm.contains("α"))
        assertTrue("Expected 2O V -> 20 V: $norm", norm.contains("20 V"))
        assertTrue("Expected l0 m/s -> 10 m/s: $norm", norm.contains("10 m/s"))
        assertTrue("Expected H2SO4 subscripts: $norm", norm.contains("H₂SO₄"))
        assertTrue("Expected Na2SO4 subscripts: $norm", norm.contains("Na₂SO₄"))
        assertTrue("Expected H2O subscripts (never H20): $norm", norm.contains("H₂O"))
        assertTrue("Expected fraction cleanup 1/2: $norm", norm.contains("1/2"))
        assertTrue("Expected superscript x²: $norm", norm.contains("x²"))
        assertTrue("Expected 1O^-3 -> 10⁻³: $norm", norm.contains("10⁻³"))
        assertTrue("Expected diagram detection for 'shown in figure'", com.example.ml.QuestionTextNormalizer.detectDiagramDependency(norm))
        assertTrue("Expected diagram detection for 'compound X'", com.example.ml.QuestionTextNormalizer.detectDiagramDependency("Identify compound X in the sequence"))
        assertTrue("Expected diagram detection for 'circuit below'", com.example.ml.QuestionTextNormalizer.detectDiagramDependency("Find equivalent resistance of the circuit below"))
        assertTrue("Expected diagram detection for 'given graph'", com.example.ml.QuestionTextNormalizer.detectDiagramDependency("From the given graph, determine velocity"))

        val qReport = com.example.ml.QuestionTextNormalizer.assessExtractionQuality(
            rawText = "Find voltage ?? shown in figure",
            questionType = "MCQ",
            optionsCount = 2,
            correctAnswer = "maybe A",
            mappingAbstained = true,
            baseExtractionConf = 0.85,
        )
        assertTrue(qReport.hasDiagramRef)
        assertTrue(qReport.hasBrokenMath)
        assertTrue(qReport.hasMissingOptions)
        assertTrue(qReport.hasAmbiguousAnswer)
        assertTrue("Expected heavily penalized parse confidence (< 0.45), got ${qReport.qualityScore}", qReport.qualityScore < 0.45)
        assertTrue(qReport.flags.size >= 4)

        val flaggedQ = QuestionEntity(
            paperId = 1L,
            examType = ExamTypes.JEE_MAIN,
            subject = "Physics",
            questionNumber = 7,
            questionText = "Find resistance of circuit below ??",
            questionType = "MCQ",
            archetype = "Calculation",
            difficulty = "Moderate",
            chapterName = "Current Electricity",
            topicId = "",
            optionsJson = """["A) 1 Ω","B) 2 Ω"]""",
            correctAnswer = "A",
            isVerified = true,
            hasDiagramRef = false,
            extractionConfidence = 0.65,
        )
        assertTrue(com.example.ml.QuestionTextNormalizer.isQuestionFlagged(flaggedQ))
        val qFlags = com.example.ml.QuestionTextNormalizer.flagsForQuestion(flaggedQ)
        assertTrue(qFlags.any { it.contains("diagram", ignoreCase = true) })
        assertTrue(qFlags.any { it.contains("Missing options", ignoreCase = true) })
        assertTrue(qFlags.any { it.contains("Low parse conf", ignoreCase = true) })
    }

    @Test
    fun v10_csvJsonMarkdownDiagramBugfixAndMarkdownBankImport() = kotlinx.coroutines.runBlocking {
        val syllabus = JeeSyllabusCatalog.mainTopics()
        val csv = """
            questionNumber,subject,questionText,options,correctAnswer
            1,Physics,"Find current in the circuit below shown in figure","A) 1A|B) 2A|C) 3A|D) 4A",B
        """.trimIndent()
        val csvRes = com.example.ml.DocumentParser.parseDocument(
            filename = "JM_2025_S1.csv",
            bytes = csv.toByteArray(),
            mimeType = "text/csv",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(1, csvRes.drafts.size)
        assertTrue("CSV parser must NOT hardcode hasDiagramRef = false", csvRes.drafts.first().hasDiagramRef)

        val json = """[{"questionNumber":1,"subject":"Chemistry","questionText":"Identify compound X formed in H2SO4 -> SO2 + H2O","options":["A) SO2","B) H2O","C) O2","D) H2S"],"correctAnswer":"A"}]"""
        val jsonRes = com.example.ml.DocumentParser.parseDocument(
            filename = "JM_2025_S2.json",
            bytes = json.toByteArray(),
            mimeType = "application/json",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(1, jsonRes.drafts.size)
        assertTrue("JSON parser must NOT hardcode hasDiagramRef = false", jsonRes.drafts.first().hasDiagramRef)
        assertTrue("JSON parser must normalize reaction arrows", jsonRes.drafts.first().questionText.contains("→"))

        val md = """
            # JEE Main 2025 Session 1
            Q1. A 2 kg block slides with kinetic friction mu = 0.5 along a horizontal table with l0 m/s. Find stopping distance.
            A) 10 m
            B) 20 m
            C) 5 m
            D) 15 m
            Ans: A

            Q2. Evaluate \int of x^2 dx from 0 to 3.
            Ans: 9
        """.trimIndent()
        val mdRes = com.example.ml.DocumentParser.parseDocument(
            filename = "JM_2025_Notes.md",
            bytes = md.toByteArray(),
            mimeType = "text/markdown",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals("Markdown bank should parse 2 questions", 2, mdRes.drafts.size)
        assertEquals("A", mdRes.drafts[0].correctAnswer)
        assertEquals("9", mdRes.drafts[1].correctAnswer)
        assertTrue(mdRes.drafts[1].questionText.contains("∫"))
        assertTrue(mdRes.drafts[1].questionText.contains("x²"))
    }

    @Test
    fun v10_distributionMetricsAndBacktestNewFieldsAndDriftSanity() {
        val uniform = mapOf("A" to 0.5, "B" to 0.5)
        assertEquals(1.0, com.example.ml.DistributionMetrics.jensenShannonSimilarity(uniform, uniform), 1e-6)
        assertEquals(1.0, com.example.ml.DistributionMetrics.cosineSimilarity(uniform, uniform), 1e-6)
        val disjointA = mapOf("A" to 1.0, "B" to 0.0)
        val disjointB = mapOf("A" to 0.0, "B" to 1.0)
        assertEquals(0.0, com.example.ml.DistributionMetrics.jensenShannonSimilarity(disjointA, disjointB), 1e-6)
        assertEquals(0.0, com.example.ml.DistributionMetrics.cosineSimilarity(disjointA, disjointB), 1e-6)

        val lift = com.example.ml.DistributionMetrics.baselineLiftPercent(baselineBrier = 0.30, modelBrier = 0.25)
        assertTrue("Expected positive lift when Brier drops 0.30 -> 0.25, got $lift", lift > 15.0)
        assertEquals("Low", com.example.ml.DistributionMetrics.computeConfidenceTier(completePapers = 2, distinctShifts = 1, independentYears = 1))
        assertEquals("Medium", com.example.ml.DistributionMetrics.computeConfidenceTier(completePapers = 12, distinctShifts = 3, independentYears = 2))
        assertEquals("High", com.example.ml.DistributionMetrics.computeConfidenceTier(completePapers = 35, distinctShifts = 8, independentYears = 4))

        // Multi-year drift scenario: Topic 0 stops appearing in 2023-2025, Topic 1 dominates 2023-2025
        val baseTopics = JeeSyllabusCatalog.mainTopics().filter { it.subject == "Physics" && it.effectiveFromYear <= 2020 }.take(6)
        val papers = mutableListOf<UploadedPaperEntity>()
        val questions = mutableListOf<QuestionEntity>()
        var pid = 1L
        for (yr in 2020..2025) {
            val p = UploadedPaperEntity(
                id = pid++, examType = ExamTypes.JEE_MAIN, year = yr, session = "Session 1", shift = "Shift 1",
                paperCode = "DR-$yr", filename = "dr_$yr.pdf", fileHash = "hdr_$yr",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                verificationStatus = VerificationStatuses.VERIFIED, pageCount = 2, processedPages = 2,
                expectedQuestionCount = 2, totalQuestions = 2,
            )
            papers.add(p)
            val activeTopic = if (yr <= 2022) baseTopics[0] else baseTopics[1]
            val secondTopic = baseTopics[2]
            questions.add(
                QuestionEntity(
                    paperId = p.id, examType = ExamTypes.JEE_MAIN, subject = "Physics",
                    questionNumber = 1, questionText = "Q1 $yr ${activeTopic.topicName}", questionType = "MCQ",
                    archetype = "Conceptual", difficulty = "Moderate",
                    chapterName = activeTopic.chapterName, topicId = activeTopic.id, isVerified = true,
                )
            )
            questions.add(
                QuestionEntity(
                    paperId = p.id, examType = ExamTypes.JEE_MAIN, subject = "Physics",
                    questionNumber = 2, questionText = "Q2 $yr ${secondTopic.topicName}", questionType = "MCQ",
                    archetype = "Calculation", difficulty = "Moderate",
                    chapterName = secondTopic.chapterName, topicId = secondTopic.id, isVerified = true,
                )
            )
        }
        val bt = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, baseTopics, papers, questions)
        assertTrue("Backtest must populate JS similarity in [0,1] (or CI_NOT_APPLICABLE)", bt.jsSimilarity == BacktestEngine.CI_NOT_APPLICABLE || bt.jsSimilarity in 0.0..1.0)
        assertTrue("Backtest must populate Cosine similarity in [0,1] (or CI_NOT_APPLICABLE)", bt.cosineSimilarity == BacktestEngine.CI_NOT_APPLICABLE || bt.cosineSimilarity in 0.0..1.0)
        assertTrue("Backtest must populate Top-15 recall in [0,1] (or CI_NOT_APPLICABLE)", bt.top15Recall == BacktestEngine.CI_NOT_APPLICABLE || bt.top15Recall in 0.0..1.0)
        assertTrue("Backtest must output valid confidence tier", bt.confidenceTier in setOf("Low", "Medium", "High"))
        assertTrue("Backtest must only evaluate held-out years strictly after first training year", bt.heldOutYears.all { it > 2020 })
        assertTrue("All yearly evaluated metrics must correspond to held-out years only", bt.metrics.filter { it.heldOutYear > 0 }.all { it.heldOutYear in bt.heldOutYears })
    }

    @Test
    fun v10_ntaPriorCatalogColdStartAndStrictLatestSyllabusToggle() {
        val priors = com.example.data.seed.JeeReferenceSeeder.getJeeMainBlueprintPriors()
        assertTrue("NtaPriorCatalog must cover all 3 JEE Main subjects", priors.map { it.subject }.toSet() == setOf("Physics", "Chemistry", "Mathematics"))
        assertEquals(75, com.example.data.seed.NtaPriorCatalog.jeeMain2025BlueprintSplits().sumOf { it.totalQuestions })

        val activePhysics = JeeSyllabusCatalog.mainTopics().first { it.subject == "Physics" && it.syllabusStatus == SyllabusStatuses.ACTIVE }
        val discPhysics = JeeSyllabusCatalog.mainTopics().first { it.syllabusStatus == SyllabusStatuses.DISCONTINUED }
        val mixedSyllabus = listOf(activePhysics, discPhysics)

        // Zero uploaded papers + useNtaPriors = true => honestly labeled NTA Prior Only
        val (priorPreds, priorChapters, priorBreakdowns) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = mixedSyllabus,
            papers = emptyList(),
            questions = emptyList(),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
            targetSession = "Session 1",
            strictLatestSyllabus = true,
            useNtaPriors = true,
        )
        assertEquals(2, priorPreds.size)
        val activePred = priorPreds.first { it.topicId == activePhysics.id }
        val discPred = priorPreds.first { it.topicId == discPhysics.id }
        assertEquals("Discontinued", discPred.confidenceLabel)
        assertEquals(0.0, discPred.appearanceProbability, 1e-9)
        assertEquals("NTA Prior Only", activePred.confidenceLabel)
        assertTrue("Cold-start chapter breakdown must be populated", priorChapters.isNotEmpty())
        assertTrue(
            "Cold-start prior explanation should disclose NTA prior-only basis",
            activePred.evidenceStrength.isNotBlank() &&
                com.example.ml.WeightageForecaster.buildColdStartPriorSummary(ExamTypes.JEE_MAIN, listOf(activePhysics)).isNotEmpty(),
        )
        assertTrue(priorBreakdowns.isNotEmpty())

        // strictLatestSyllabus = false keeps discontinued topic eligible (not forced to Discontinued)
        val (allPreds, _, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = mixedSyllabus,
            papers = emptyList(),
            questions = emptyList(),
            modelWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = ModelNames.BAYESIAN_BETA,
            targetSession = "Session 1",
            strictLatestSyllabus = false,
            useNtaPriors = false,
        )
        assertEquals(2, allPreds.size)
        assertTrue(allPreds.first { it.topicId == discPhysics.id }.confidenceLabel != "Discontinued")
    }

    @Test
    fun v10_localLlmManagerGracefulFallbackWithoutModelOrBelow6GbRam() {
        assertFalse(
            "Must disable LLM when no model file is imported",
            com.example.ml.LocalLlmManager.canEnableLocalLlm(totalRamMb = 8192L, freeStorageMb = 4096L, hasModelFile = false, runtimePresent = true),
        )
        assertFalse(
            "Must disable LLM on devices below 6 GB RAM",
            com.example.ml.LocalLlmManager.canEnableLocalLlm(totalRamMb = 4096L, freeStorageMb = 4096L, hasModelFile = true, runtimePresent = true),
        )
        assertFalse(
            "Must disable LLM when native runtime is absent",
            com.example.ml.LocalLlmManager.canEnableLocalLlm(totalRamMb = 8192L, freeStorageMb = 4096L, hasModelFile = true, runtimePresent = false),
        )
        assertTrue(
            "Should enable LLM only with model + runtime + >=6GB RAM + free storage",
            com.example.ml.LocalLlmManager.canEnableLocalLlm(totalRamMb = 8192L, freeStorageMb = 4096L, hasModelFile = true, runtimePresent = true),
        )
    }
}


