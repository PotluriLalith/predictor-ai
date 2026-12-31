package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.JeeDatabase
import com.example.data.db.MockAttemptAnswerEntity
import com.example.data.db.MockAttemptEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.seed.JeeReferenceSeeder
import com.example.ml.BacktestEngine
import com.example.ml.DocumentParser
import com.example.data.seed.JeeSyllabusCatalog
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryAuditAndMigrationTest {

    private lateinit var db: JeeDatabase

    @Before
    fun setup() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, JeeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun freshInstallSeedsCategoriesAndSyllabiWithZeroSyntheticPapers() = runBlocking {
        val dao = db.jeeDao()
        JeeReferenceSeeder.seedIfEmpty(dao)

        val categories = dao.getExamCategories()
        assertEquals(10, categories.size)
        assertTrue(dao.getAllPapers().isEmpty())
        assertTrue(dao.getAllQuestions().isEmpty())
        assertTrue(dao.getSyllabus(ExamTypes.JEE_MAIN).isNotEmpty())
        assertTrue(dao.getSyllabus(ExamTypes.CBSE_10).isNotEmpty())
    }

    @Test
    fun purgeLegacySyntheticRecordsRemovesCuratedReferenceOnly() = runBlocking {
        val dao = db.jeeDao()
        JeeReferenceSeeder.seedIfEmpty(dao)

        val syntheticId = dao.insertPaper(
            UploadedPaperEntity(
                examType = ExamTypes.JEE_MAIN,
                year = 2023,
                session = "Session 1",
                shift = "Shift 1",
                paperCode = "LEGACY-SYNTH",
                filename = "legacy.pdf",
                fileHash = "legacy_hash",
                sourceType = SourceTypes.CURATED_REFERENCE,
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                verificationStatus = VerificationStatuses.VERIFIED,
            )
        )
        dao.insertQuestion(
            QuestionEntity(
                paperId = syntheticId,
                examType = ExamTypes.JEE_MAIN,
                subject = "Physics",
                questionNumber = 1,
                questionText = "Synthetic legacy question",
                questionType = "MCQ",
                archetype = "Conceptual MCQ",
                difficulty = "Moderate",
                chapterName = "Electrostatics",
                topicId = "jm_p_es1",
            )
        )

        val userPaperId = dao.insertPaper(
            UploadedPaperEntity(
                examType = ExamTypes.JEE_MAIN,
                year = 2025,
                session = "Session 1",
                shift = "Shift 1",
                paperCode = "USER-2025",
                filename = "user_paper.pdf",
                fileHash = "user_hash",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                verificationStatus = VerificationStatuses.VERIFIED,
            )
        )
        dao.insertQuestion(
            QuestionEntity(
                paperId = userPaperId,
                examType = ExamTypes.JEE_MAIN,
                subject = "Physics",
                questionNumber = 1,
                questionText = "Authentic user-uploaded question",
                questionType = "MCQ",
                archetype = "Conceptual MCQ",
                difficulty = "Moderate",
                chapterName = "Electrostatics",
                topicId = "jm_p_es1",
            )
        )

        JeeReferenceSeeder.seedIfEmpty(dao)
        val remainingPapers = dao.getAllPapers()
        assertEquals(1, remainingPapers.size)
        assertEquals("USER-2025", remainingPapers.first().paperCode)
        assertEquals(1, dao.getAllQuestions().size)
    }

    @Test
    fun backtestAbstainsHonestyWhenInsufficientHistoricalYearsExist() {
        val bt = BacktestEngine.runBacktest(
            examType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics().take(6),
            papers = emptyList(),
            questions = emptyList(),
            evaluationMode = "LEAVE_ONE_YEAR_OUT",
        )
        assertTrue(bt.aggregateByModel.isEmpty())
        assertTrue(bt.metrics.isEmpty())
        assertTrue(bt.limitationsNote.isNotBlank())
    }

    @Test
    fun pdfParserHandlesInvalidPdfGracefullyWithoutCrashing() {
        val garbage = "not a real pdf binary".toByteArray(Charsets.UTF_8)
        val parsed = DocumentParser.parseDocument(
            filename = "corrupt_scan.pdf",
            bytes = garbage,
            mimeType = "application/pdf",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics(),
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertTrue(parsed.drafts.isEmpty())
        assertTrue(parsed.extractionNote.isNotBlank())
    }

    @Test
    fun unverifiedQuestionsAreExcludedFromFeaturesAndPredictions() {
        val syllabus = JeeSyllabusCatalog.mainTopics().take(4)
        val paper = UploadedPaperEntity(
            id = 1L, examType = ExamTypes.JEE_MAIN, year = 2024, session = "Session 1", shift = "Shift 1",
            paperCode = "JM-24", filename = "jm24.pdf", fileHash = "h1", sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026, verificationStatus = VerificationStatuses.VERIFIED,
        )
        val unverifiedQ = QuestionEntity(
            paperId = 1L, examType = ExamTypes.JEE_MAIN, subject = syllabus[0].subject, questionNumber = 1,
            questionText = "Unverified capacitor question", questionType = "MCQ", archetype = "Conceptual MCQ",
            difficulty = "Moderate", chapterName = syllabus[0].chapterName, topicId = syllabus[0].id, isVerified = false,
        )
        val verifiedQ = unverifiedQ.copy(questionNumber = 2, topicId = syllabus[1].id, isVerified = true)

        val features = com.example.ml.PredictionEngine.computeTopicFeatures(syllabus, listOf(paper), listOf(unverifiedQ, verifiedQ))
        assertEquals(0, features.first { it.topicId == syllabus[0].id }.totalOccurrences)
        assertEquals(1, features.first { it.topicId == syllabus[1].id }.totalOccurrences)
    }

    @Test
    fun exactBetaPosteriorCi90IsBoundedAsymmetricAndNarrowsWithData() {
        val (lowSmall, highSmall) = com.example.ml.PredictionEngine.computeBetaPosteriorCi90(alpha = 2.0, beta = 6.0)
        val (lowLarge, highLarge) = com.example.ml.PredictionEngine.computeBetaPosteriorCi90(alpha = 20.0, beta = 60.0)
        assertTrue(lowSmall in 0.0..highSmall && highSmall <= 1.0)
        assertTrue(lowLarge in 0.0..highLarge && highLarge <= 1.0)
        assertTrue("Expected CI to narrow with larger sample", (highLarge - lowLarge) < (highSmall - lowSmall))
        val meanSmall = 2.0 / 8.0
        assertTrue("Expected right-skewed Beta CI at p=0.25", (highSmall - meanSmall) > (meanSmall - lowSmall))
    }

    @Test
    fun nestedBacktestEnsembleWeightsIgnoreHeldOutTestFold() {
        val syllabus = JeeSyllabusCatalog.mainTopics().take(6)
        val (papers, questions) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.JEE_MAIN,
            years = listOf(2021, 2022, 2023, 2024),
            syllabus = syllabus,
        )
        val testYear2024Ids = papers.filter { it.year == 2024 }.map { it.id }.toSet()
        val trainOnlyPapers = papers.filter { it.year < 2024 }
        val trainOnlyQs = questions.filter { it.paperId !in testYear2024Ids }
        val activeSubjects = syllabus.map { it.subject }.distinct()
        val mlModels = listOf(
            com.example.ml.ModelNames.RECENCY_DECAY,
            com.example.ml.ModelNames.BAYESIAN_BETA,
            com.example.ml.ModelNames.LOGISTIC_ML,
        )

        val wClean = BacktestEngine.learnInnerFoldWeights(syllabus, trainOnlyPapers, trainOnlyQs, activeSubjects, mlModels)
        val perturbedQs = questions.map { q ->
            if (q.paperId in testYear2024Ids) q.copy(topicId = syllabus.last().id) else q
        }
        val wWithPerturbed2024 = BacktestEngine.learnInnerFoldWeights(
            syllabus = syllabus,
            trainPapers = papers.filter { it.year < 2024 },
            trainQuestions = perturbedQs.filter { it.paperId !in testYear2024Ids },
            activeSubjects = activeSubjects,
            enabledMlModels = mlModels,
        )
        assertEquals(wClean, wWithPerturbed2024)
    }

    @Test
    fun paperGeneratorEmitsNoFakeStatementAnswersAndUsesHonestLabels() {
        val syllabus = JeeSyllabusCatalog.mainTopics().filter { !it.chapterName.lowercase().contains("electro") }.take(6)
        val (papers, questions) = SyntheticTestFixtures.buildSyntheticPapersAndQuestions(
            examType = ExamTypes.JEE_MAIN,
            years = listOf(2023, 2024),
            syllabus = syllabus,
        )
        val (preds, _, _) = com.example.ml.PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            syllabus = syllabus,
            papers = papers,
            questions = questions,
            modelWeights = mapOf(com.example.ml.ModelNames.BAYESIAN_BETA to 1.0),
            selectedModel = com.example.ml.ModelNames.BAYESIAN_BETA,
        )
        val (paper, genQs) = com.example.ml.PaperGenerator.generatePaper(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2026,
            targetSession = "Session 1",
            subjectScope = "All",
            difficultyPreference = "Balanced",
            questionCount = 6,
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
            topicPredictions = preds,
            historicalQuestions = questions,
            seed = 42L,
        )
        assertTrue(!paper.disclaimer.contains("AI-GENERATED", ignoreCase = true))
        genQs.forEach { q ->
            assertTrue(!q.originLabel.contains("AI-Generated", ignoreCase = true))
            assertTrue(!q.questionText.contains("Only Statement I is true"))
            if (q.questionType.startsWith("Revision Prompt")) {
                assertEquals("", q.correctAnswer)
            }
        }
    }

    @Test
    fun documentParserParsesJsonOptionsAnswerKeysAndCountsUnsupportedZipEntries() = runBlocking {
        val json = """[{"questionNumber":1,"questionText":"Find capacitance of two 4uF capacitors in series","options":["A) 2 uF","B) 4 uF","C) 8 uF","D) 1 uF"],"correctAnswer":"A"}]"""
        val res = DocumentParser.parseDocument(
            filename = "JM_2025.json",
            bytes = json.toByteArray(),
            mimeType = "application/json",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = JeeSyllabusCatalog.mainTopics(),
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(1, res.drafts.size)
        assertEquals(4, res.drafts.first().options.size)

        val keyMapTxt = DocumentParser.parseAnswerKeyMap("Q1: B\n2. (C)\n3, 42")
        assertEquals("B", keyMapTxt[1])
        assertEquals("C", keyMapTxt[2])
        assertEquals("42", keyMapTxt[3])

        val keyMapJson = DocumentParser.parseAnswerKeyMap("""{"1":"A","Q4":"12.5"}""")
        assertEquals("A", keyMapJson[1])
        assertEquals("12.5", keyMapJson[4])

        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("valid.txt"))
            zos.write("Q1. Force equals mass times acceleration.".toByteArray())
            zos.closeEntry()
            repeat(5) { idx ->
                zos.putNextEntry(java.util.zip.ZipEntry("junk_$idx.bin"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
            }
        }
        val received = mutableListOf<String>()
        val zipReport = DocumentParser.processZipStream(java.io.ByteArrayInputStream(baos.toByteArray())) { entry ->
            received.add(entry.filename)
        }
        assertEquals(listOf("valid.txt"), received)
        assertEquals(1, zipReport.processedCount)
        assertEquals(5, zipReport.skippedUnsupported)
    }

    @Test
    fun customSyllabusTopicCanBeInsertedAndDeleted() = runBlocking {
        val dao = db.jeeDao()
        JeeReferenceSeeder.seedIfEmpty(dao)
        dao.insertSyllabusTopic(
            com.example.data.db.SyllabusTopicEntity(
                id = "CUST_TEST_1",
                examType = ExamTypes.JEE_MAIN,
                subject = "Physics",
                unitName = "Custom Unit",
                chapterName = "Custom Chapter",
                topicName = "Custom Topic",
                subtopicName = "Custom Subtopic",
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                syllabusStatus = com.example.data.db.SyllabusStatuses.ACTIVE,
                effectiveFromYear = 2024,
                keywordsCsv = "custom,test",
            )
        )
        assertTrue(dao.getSyllabus(ExamTypes.JEE_MAIN).any { it.id == "CUST_TEST_1" })
        dao.deleteSyllabusTopic("CUST_TEST_1")
        assertTrue(dao.getSyllabus(ExamTypes.JEE_MAIN).none { it.id == "CUST_TEST_1" })
    }

    @Test
    fun zipBombProtectionAbortsOnOversizedUnsupportedAndSupportedEntriesWithoutUnboundedDrain() = runBlocking {
        // (a) Large highly-compressible UNSUPPORTED entry (.bin) exceeding a 32 KB global limit
        val unsupportedBombBaos = java.io.ByteArrayOutputStream()
        val bigZeros = ByteArray(256 * 1024) // 256 KB zeros compresses to < 1 KB
        java.util.zip.ZipOutputStream(unsupportedBombBaos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("small_ok.txt"))
            zos.write("Q1. Valid short question.".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("bomb_payload.bin"))
            zos.write(bigZeros)
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("never_reached.txt"))
            zos.write("Q2. Should not be processed after abort.".toByteArray())
            zos.closeEntry()
        }
        val processedA = mutableListOf<String>()
        val reportA = DocumentParser.processZipStream(
            inputStream = java.io.ByteArrayInputStream(unsupportedBombBaos.toByteArray()),
            maxTotalDecompressedBytes = 32L * 1024L,
            maxEntryBytes = 64 * 1024,
        ) { entry -> processedA.add(entry.filename) }
        assertTrue("Expected unsupported bomb entry to abort archive", reportA.abortedByLimit)
        assertTrue("Must NOT process entries after abort", !processedA.contains("never_reached.txt"))
        assertTrue("Hit limit note should explain abort", !reportA.hitLimitNote.isNullOrBlank())

        // (b) Large highly-compressible OVERSIZED SUPPORTED entry (.txt) exceeding maxEntryBytes & global budget
        val supportedBombBaos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(supportedBombBaos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("huge_paper.txt"))
            zos.write(ByteArray(256 * 1024) { 'A'.code.toByte() })
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("after_bomb.txt"))
            zos.write("Q1. Unreachable".toByteArray())
            zos.closeEntry()
        }
        val processedB = mutableListOf<String>()
        val reportB = DocumentParser.processZipStream(
            inputStream = java.io.ByteArrayInputStream(supportedBombBaos.toByteArray()),
            maxTotalDecompressedBytes = 32L * 1024L,
            maxEntryBytes = 16 * 1024,
        ) { entry -> processedB.add(entry.filename) }
        assertTrue("Expected oversized supported bomb entry to abort archive", reportB.abortedByLimit)
        assertTrue("Oversized supported entry must not be emitted", processedB.isEmpty())
    }

    @Test
    fun backupV2RoundTripPreservesOriginalBytesCustomSyllabusAllFlagsAndPreventsDuplicates() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val testFilesDir = java.io.File(ctx.cacheDir, "bk_files_${System.nanoTime()}").apply { mkdirs() }
        val testCacheDir = java.io.File(ctx.cacheDir, "bk_cache_${System.nanoTime()}").apply { mkdirs() }
        try {
            val dao = db.jeeDao()
            JeeReferenceSeeder.seedIfEmpty(dao)

            val customTopic = com.example.data.db.SyllabusTopicEntity(
                id = "CUST_BK_1",
                examType = ExamTypes.JEE_MAIN,
                subject = "Physics",
                unitName = "Custom Unit",
                chapterName = "Custom Chapter",
                topicName = "Custom Backup Topic",
                subtopicName = "Sub",
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                syllabusStatus = com.example.data.db.SyllabusStatuses.ADDED,
                effectiveFromYear = 2025,
                keywordsCsv = "backup,roundtrip",
            )
            dao.insertSyllabusTopic(customTopic)

            val origBytes = "%PDF-1.4 authentic sample bytes 123456".toByteArray(Charsets.UTF_8)
            val hash = DocumentParser.sha256(origBytes)
            val origFile = java.io.File(testFilesDir, "paper_library/JEE_MAIN/${hash.take(12)}_sample.pdf").apply {
                parentFile?.mkdirs()
                writeBytes(origBytes)
            }
            val paperId = dao.insertPaper(
                UploadedPaperEntity(
                    examType = ExamTypes.JEE_MAIN,
                    board = "NTA",
                    year = 2025,
                    academicYear = "2024-25",
                    session = "Session 2",
                    shift = "Shift 1",
                    paperCode = "JM-25-S2",
                    filename = "sample.pdf",
                    localFilePath = origFile.absolutePath,
                    fileSizeBytes = origBytes.size.toLong(),
                    fileHash = hash,
                    sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                    syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                    verificationStatus = VerificationStatuses.VERIFIED,
                    pageCount = 4,
                    totalQuestions = 1,
                    duplicateQuestionCount = 1,
                    processedPages = 3,
                    expectedQuestionCount = 25,
                    truncatedQuestionCount = 2,
                    partialCoverageConfirmed = true,
                    completenessNote = "User confirmed partial scan.",
                    missingPagesCsv = "4",
                    coveredSubjectsCsv = "Physics",
                    unknownQuestionRangesCsv = "51-75",
                    confirmedTopicIdsCsv = "jm_p_es1",
                    coverageConfirmedBy = "Auditor",
                    coverageConfirmedScopeNote = "Physics section checked",
                    coverageConfirmedAt = 1735600000000L,
                    selectedForPrediction = true,
                    notes = "Verified authentic paper",
                )
            )
            dao.insertQuestion(
                QuestionEntity(
                    paperId = paperId,
                    examType = ExamTypes.JEE_MAIN,
                    subject = "Physics",
                    questionNumber = 7,
                    questionText = "Find electric flux through cube.",
                    questionType = "MCQ",
                    archetype = "Multi-concept",
                    optionsJson = """["A) 0","B) q/e0","C) q/2e0","D) 2q/e0"]""",
                    correctAnswer = "B",
                    solution = "Gauss law.",
                    difficulty = "Tough",
                    marks = 4,
                    chapterName = "Electrostatics",
                    topicId = "jm_p_es1",
                    secondaryTopicId = "CUST_BK_1",
                    isMultiConcept = true,
                    extractionConfidence = 0.87,
                    mappingConfidence = 0.91,
                    pageNumber = 3,
                    isVerified = true,
                    isUnreadable = false,
                    isDuplicate = true,
                    hasDiagramRef = true,
                    sourceReference = "JM-25-S2 Q7",
                )
            )

            // Export ZIP v2
            val zipBaos = java.io.ByteArrayOutputStream()
            val exportRes = com.example.data.backup.LibraryBackupManager.exportBackupZip(db, zipBaos).getOrThrow()
            assertEquals(1, exportRes.papersCount)
            assertEquals(1, exportRes.questionsCount)
            assertEquals(1, exportRes.filesCount)
            val zipBytes = zipBaos.toByteArray()

            // Wipe DB & original files
            dao.clearAllPapers()
            dao.deleteSyllabusTopic("CUST_BK_1")
            testFilesDir.deleteRecursively()
            testFilesDir.mkdirs()

            // Restore #1
            val restore1 = com.example.data.backup.LibraryBackupManager.restoreBackup(
                db = db,
                filesDir = testFilesDir,
                cacheDir = testCacheDir,
                inputStream = java.io.ByteArrayInputStream(zipBytes),
            ).getOrThrow()
            assertEquals(1, restore1.papersCount)
            assertEquals(1, restore1.questionsCount)
            assertEquals(1, restore1.filesCount)
            assertEquals(0, restore1.failClosedCount)

            assertTrue(dao.getSyllabus(ExamTypes.JEE_MAIN).any { it.id == "CUST_BK_1" })
            val restoredPaper = dao.getAllPapers().single()
            assertEquals("JM-25-S2", restoredPaper.paperCode)
            assertEquals(4, restoredPaper.pageCount)
            assertEquals(3, restoredPaper.processedPages)
            assertEquals(25, restoredPaper.expectedQuestionCount)
            assertEquals(2, restoredPaper.truncatedQuestionCount)
            assertTrue(restoredPaper.partialCoverageConfirmed)
            assertEquals("User confirmed partial scan.", restoredPaper.completenessNote)
            assertEquals("4", restoredPaper.missingPagesCsv)
            assertEquals("Physics", restoredPaper.coveredSubjectsCsv)
            assertEquals("51-75", restoredPaper.unknownQuestionRangesCsv)
            assertEquals("jm_p_es1", restoredPaper.confirmedTopicIdsCsv)
            assertEquals("Auditor", restoredPaper.coverageConfirmedBy)
            assertEquals("Physics section checked", restoredPaper.coverageConfirmedScopeNote)
            assertEquals(1735600000000L, restoredPaper.coverageConfirmedAt)
            assertTrue(java.io.File(restoredPaper.localFilePath).exists())
            assertTrue(origBytes.contentEquals(java.io.File(restoredPaper.localFilePath).readBytes()))

            val restoredQ = dao.getAllQuestions().single()
            assertEquals("CUST_BK_1", restoredQ.secondaryTopicId)
            assertTrue(restoredQ.isMultiConcept)
            assertTrue(restoredQ.isDuplicate)
            assertTrue(restoredQ.hasDiagramRef)
            assertEquals(3, restoredQ.pageNumber)
            assertEquals(0.87, restoredQ.extractionConfidence, 1e-6)
            assertEquals(0.91, restoredQ.mappingConfidence, 1e-6)

            // Restore #2 (idempotency check: ZERO duplicate questions!)
            val restore2 = com.example.data.backup.LibraryBackupManager.restoreBackup(
                db = db,
                filesDir = testFilesDir,
                cacheDir = testCacheDir,
                inputStream = java.io.ByteArrayInputStream(zipBytes),
            ).getOrThrow()
            assertEquals(0, restore2.papersCount)
            assertEquals(1, restore2.skippedExistingPapers)
            assertEquals(0, restore2.questionsCount)
            assertEquals(1, dao.getAllPapers().size)
            assertEquals(1, dao.getAllQuestions().size)
        } finally {
            testFilesDir.deleteRecursively()
            testCacheDir.deleteRecursively()
        }
    }

    @Test
    fun legacyBackupMissingSafetyFlagsFailsClosedAndTransactionalRollbackPreservesExistingDb() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val testFilesDir = java.io.File(ctx.cacheDir, "fc_files_${System.nanoTime()}").apply { mkdirs() }
        val testCacheDir = java.io.File(ctx.cacheDir, "fc_cache_${System.nanoTime()}").apply { mkdirs() }
        try {
            val dao = db.jeeDao()
            // Legacy JSON omitting verificationStatus, selectedForPrediction, isVerified, isUnreadable, isDuplicate
            val legacyJson = """
                {
                  "version": 1,
                  "papers": [
                    { "oldId": 10, "examType": "JEE_MAIN", "year": 2024, "fileHash": "legacy_h1" }
                  ],
                  "questions": [
                    { "oldPaperId": 10, "examType": "JEE_MAIN", "subject": "Physics", "questionText": "Legacy question lacking flags." }
                  ]
                }
            """.trimIndent()
            val res = com.example.data.backup.LibraryBackupManager.restoreBackup(
                db = db,
                filesDir = testFilesDir,
                cacheDir = testCacheDir,
                inputStream = java.io.ByteArrayInputStream(legacyJson.toByteArray()),
            ).getOrThrow()
            assertTrue(res.usedLegacyJson)
            assertTrue(res.failClosedCount >= 2)
            val p = dao.getAllPapers().single()
            val q = dao.getAllQuestions().single()
            assertEquals(VerificationStatuses.NEEDS_VERIFICATION, p.verificationStatus)
            assertTrue(!p.selectedForPrediction)
            assertTrue(!q.isVerified)

            // Transactional rollback: throw inside transaction after inserting a second paper; DB must stay at 1 paper!
            val secondJson = """
                {
                  "version": 2,
                  "papers": [
                    { "oldId": 20, "examType": "JEE_MAIN", "year": 2025, "fileHash": "rollback_h2", "verificationStatus": "VERIFIED", "selectedForPrediction": true }
                  ],
                  "questions": [
                    { "oldPaperId": 20, "examType": "JEE_MAIN", "subject": "Chemistry", "questionText": "Should roll back.", "isVerified": true, "isUnreadable": false, "isDuplicate": false }
                  ]
                }
            """.trimIndent()
            val parsed = com.example.data.backup.LibraryBackupManager.parseAndValidateBackupJson(secondJson)
            val threw = runCatching {
                com.example.data.backup.LibraryBackupManager.applyBackupTransactionally(
                    db = db,
                    filesDir = testFilesDir,
                    stagedFiles = emptyMap(),
                    parsed = parsed,
                    usedLegacyJson = false,
                    onBeforeCommitForTest = { throw IllegalStateException("Simulated mid-restore failure") },
                )
            }.isFailure
            assertTrue("Expected injected failure to throw", threw)
            assertEquals("Transaction must roll back inserted paper", 1, dao.getAllPapers().size)
            assertEquals("Transaction must roll back inserted question", 1, dao.getAllQuestions().size)
        } finally {
            testFilesDir.deleteRecursively()
            testCacheDir.deleteRecursively()
        }
    }

    @Test
    fun migration9To10AddsBacktestSimilarityAndConfidenceColumnsWithoutDataLoss() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "mig9_10_test_${System.nanoTime()}.db"
        val dbFile = ctx.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqliteDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqliteDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS backtest_runs (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                examType TEXT NOT NULL,
                runTimestamp INTEGER NOT NULL,
                datasetHash TEXT NOT NULL,
                modelVersion TEXT NOT NULL,
                trainYearsLabel TEXT NOT NULL,
                heldOutYearsLabel TEXT NOT NULL,
                selectedModel TEXT NOT NULL,
                ensembleWeightsJson TEXT NOT NULL,
                top5Recall REAL NOT NULL,
                top10Recall REAL NOT NULL,
                top5Precision REAL NOT NULL,
                top10Precision REAL NOT NULL,
                brierScore REAL NOT NULL,
                logLoss REAL NOT NULL,
                ece REAL NOT NULL,
                chapterMae REAL NOT NULL,
                baselineBrier REAL NOT NULL,
                beatsBaseline INTEGER NOT NULL,
                exactDuplicateCount INTEGER NOT NULL,
                nearDuplicateCount INTEGER NOT NULL,
                summaryNote TEXT NOT NULL,
                foldsJson TEXT NOT NULL,
                modelMetricsJson TEXT NOT NULL
            )
            """.trimIndent()
        )
        sqliteDb.execSQL(
            """
            INSERT INTO backtest_runs (
                examType, runTimestamp, datasetHash, modelVersion, trainYearsLabel, heldOutYearsLabel,
                selectedModel, ensembleWeightsJson, top5Recall, top10Recall, top5Precision, top10Precision,
                brierScore, logLoss, ece, chapterMae, baselineBrier, beatsBaseline, exactDuplicateCount,
                nearDuplicateCount, summaryNote, foldsJson, modelMetricsJson
            ) VALUES (
                'JEE_MAIN', 1700000000000, 'hash_v9', 'v7.0', '2020-2023', '2024',
                'Bayesian Beta', '{}', 0.35, 0.55, 0.60, 0.50,
                0.19, 0.55, 0.08, 0.42, 0.22, 1, 0,
                0, 'Legacy v9 run', '[]', '[]'
            )
            """.trimIndent()
        )
        sqliteDb.close()

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        ).writableDatabase

        try {
            JeeDatabase.MIGRATION_9_10.migrate(supportDb)
            supportDb.query(
                "SELECT datasetHash, jsSimilarity, cosineSimilarity, top15Recall, baselineLiftPct, confidenceTier FROM backtest_runs"
            ).use { cursor ->
                assertTrue("Existing v9 row must survive migration", cursor.moveToFirst())
                assertEquals("hash_v9", cursor.getString(0))
                assertEquals(-1.0, cursor.getDouble(1), 1e-9)
                assertEquals(-1.0, cursor.getDouble(2), 1e-9)
                assertEquals(-1.0, cursor.getDouble(3), 1e-9)
                assertEquals(0.0, cursor.getDouble(4), 1e-9)
                assertEquals("Low", cursor.getString(5))
            }
        } finally {
            supportDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun migration10To11_addsGemmaColumnsAndMockTablesWithoutDataLoss() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "mig10_11_test_${System.nanoTime()}.db"
        val dbFile = ctx.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqliteDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqliteDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS generated_questions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                paperId INTEGER NOT NULL,
                questionNumber INTEGER NOT NULL,
                subject TEXT NOT NULL,
                chapterName TEXT NOT NULL,
                topicId TEXT NOT NULL,
                topicName TEXT NOT NULL,
                questionType TEXT NOT NULL,
                archetype TEXT NOT NULL,
                difficulty TEXT NOT NULL,
                marks INTEGER NOT NULL,
                negativeMarks INTEGER NOT NULL,
                questionText TEXT NOT NULL,
                optionsJson TEXT NOT NULL,
                correctAnswer TEXT NOT NULL,
                solution TEXT NOT NULL,
                supportingProbability REAL NOT NULL,
                confidenceLabel TEXT NOT NULL,
                historicalEvidence TEXT NOT NULL,
                sourcePaperRefs TEXT NOT NULL,
                originLabel TEXT NOT NULL
            )
            """.trimIndent()
        )
        sqliteDb.execSQL(
            """
            INSERT INTO generated_questions (
                paperId, questionNumber, subject, chapterName, topicId, topicName,
                questionType, archetype, difficulty, marks, negativeMarks, questionText,
                optionsJson, correctAnswer, solution, supportingProbability, confidenceLabel,
                historicalEvidence, sourcePaperRefs, originLabel
            ) VALUES (
                1, 1, 'Physics', 'Electrostatics', 'jm_p_es1', 'Gauss Law',
                'MCQ', 'Numerical', 'Moderate', 4, 1, 'Find electric flux.',
                '["A) 1","B) 2","C) 3","D) 4"]', 'B', 'Apply Gauss law.', 0.82, 'High',
                'Seen 5 times', 'JM-25', 'Grounded Blueprint'
            )
            """.trimIndent()
        )
        sqliteDb.close()

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(10) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        ).writableDatabase

        try {
            JeeDatabase.MIGRATION_10_11.migrate(supportDb)
            supportDb.query(
                "SELECT questionText, isAiVariation, originalSlotJson FROM generated_questions"
            ).use { cursor ->
                assertTrue("Existing v10 generated question must survive migration", cursor.moveToFirst())
                assertEquals("Find electric flux.", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                assertEquals("", cursor.getString(2))
            }
            supportDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('mock_attempts','mock_attempt_answers')")
                .use { cursor ->
                    val tables = mutableSetOf<String>()
                    while (cursor.moveToNext()) tables.add(cursor.getString(0))
                    assertTrue("mock_attempts table must exist", "mock_attempts" in tables)
                    assertTrue("mock_attempt_answers table must exist", "mock_attempt_answers" in tables)
                }
        } finally {
            supportDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun backupV3RoundTripPreservesMockAttemptsAndAiProvenance() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val testFilesDir = java.io.File(ctx.cacheDir, "bkv3_files_${System.nanoTime()}").apply { mkdirs() }
        val testCacheDir = java.io.File(ctx.cacheDir, "bkv3_cache_${System.nanoTime()}").apply { mkdirs() }
        try {
            val dao = db.jeeDao()
            val paperId = dao.insertGeneratedPaper(
                GeneratedPaperEntity(
                    examType = ExamTypes.JEE_MAIN,
                    targetYear = 2026,
                    targetSession = "Session 1",
                    subjectScope = "All",
                    difficultyPreference = "Balanced",
                    questionCount = 2,
                    blueprintLabel = "JEE Main 2026 Blueprint",
                    syllabusVersion = "NTA 2026",
                    disclaimer = "Practice only",
                )
            )
            dao.insertGeneratedQuestions(
                listOf(
                    GeneratedQuestionEntity(
                        paperId = paperId,
                        questionNumber = 1,
                        subject = "Physics",
                        chapterName = "Electrostatics",
                        topicId = "jm_p_es1",
                        topicName = "Gauss Law",
                        questionType = "MCQ",
                        archetype = "Conceptual MCQ",
                        difficulty = "Moderate",
                        marks = 4,
                        negativeMarks = 1,
                        questionText = "AI rewritten flux question.",
                        optionsJson = """["A) 1","B) 2","C) 3","D) 4"]""",
                        correctAnswer = "B",
                        solution = "Flux = q/e0 = 2.",
                        supportingProbability = 0.8,
                        confidenceLabel = "High",
                        historicalEvidence = "4 papers",
                        sourcePaperRefs = "JM-24",
                        originLabel = "Local Gemma Variation · Verify Math",
                        isAiVariation = true,
                        originalSlotJson = """{"questionText":"Original PYQ","correctAnswer":"A"}""",
                    )
                )
            )
            val attemptId = dao.insertMockAttempt(
                MockAttemptEntity(
                    paperId = paperId,
                    paperTitle = "JEE Main 2026 (2Q)",
                    examType = ExamTypes.JEE_MAIN,
                    startedAt = 1735600000000L,
                    completedAt = 1735600600000L,
                    durationSec = 600,
                    totalScore = 3,
                    maxScore = 8,
                    physicsScore = 4,
                    chemistryScore = -1,
                    mathsScore = 0,
                    correctCount = 1,
                    incorrectCount = 1,
                    unattemptedCount = 0,
                    accuracyPct = 50.0,
                    blueprintMode = "JEE Main",
                    autoSubmitted = true,
                )
            )
            dao.insertMockAttemptAnswers(
                listOf(
                    MockAttemptAnswerEntity(
                        attemptId = attemptId,
                        questionNumber = 1,
                        subject = "Physics",
                        chapterName = "Electrostatics",
                        topicId = "jm_p_es1",
                        topicName = "Gauss Law",
                        questionType = "MCQ",
                        questionText = "AI rewritten flux question.",
                        optionsJson = """["A) 1","B) 2","C) 3","D) 4"]""",
                        selectedResponse = "B",
                        correctAnswer = "B",
                        solution = "Flux = q/e0 = 2.",
                        isAttempted = true,
                        isCorrect = true,
                        marksAwarded = 4,
                        maxMarks = 4,
                        timeSpentSec = 42,
                        paletteStatus = "ANSWERED",
                        isAiVariation = true,
                        sourcePaperRefs = "JM-24",
                    )
                )
            )

            val baos = java.io.ByteArrayOutputStream()
            val exp = com.example.data.backup.LibraryBackupManager.exportBackupZip(db, baos).getOrThrow()
            assertEquals(3, exp.version)
            val zipBytes = baos.toByteArray()

            dao.clearAllMockAttempts()
            dao.clearAllGeneratedPapers()
            assertTrue(dao.getAllMockAttempts().isEmpty())
            assertTrue(dao.getAllGeneratedPapers().isEmpty())

            com.example.data.backup.LibraryBackupManager.restoreBackup(
                db = db,
                filesDir = testFilesDir,
                cacheDir = testCacheDir,
                inputStream = java.io.ByteArrayInputStream(zipBytes),
            ).getOrThrow()

            val restoredQ = dao.getAllGeneratedQuestions().single()
            assertTrue(restoredQ.isAiVariation)
            assertEquals("""{"questionText":"Original PYQ","correctAnswer":"A"}""", restoredQ.originalSlotJson)

            val restoredAttempt = dao.getAllMockAttempts().single()
            assertEquals("JEE Main 2026 (2Q)", restoredAttempt.paperTitle)
            assertEquals(3, restoredAttempt.totalScore)
            assertEquals(true, restoredAttempt.autoSubmitted)

            val restoredAnswer = dao.getAnswersForAttempt(restoredAttempt.attemptId).single()
            assertEquals("B", restoredAnswer.selectedResponse)
            assertEquals(4, restoredAnswer.marksAwarded)
            assertTrue(restoredAnswer.isAiVariation)
        } finally {
            testFilesDir.deleteRecursively()
            testCacheDir.deleteRecursively()
        }
    }
}

