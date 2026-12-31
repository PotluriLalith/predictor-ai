package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.ExamTypes
import com.example.data.db.JeeDatabase
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.seed.JeeReferenceSeeder
import com.example.data.seed.JeeSyllabusCatalog
import com.example.ml.BacktestEngine
import com.example.ml.DocumentParser
import com.example.ml.ModelNames
import com.example.ml.PaperGenerator
import com.example.ml.PdfExporter
import com.example.ml.PredictionEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Headless end-to-end Robolectric smoke tests verifying core user journeys without a device:
 * 1. Markdown + CSV import -> normalization -> verification -> Room persistence.
 * 2. Prediction + chronological backtest -> non-empty blueprint & valid metrics.
 * 3. Generating a 75-question Grounded Blueprint paper (300 marks, +4/-1) -> PDF export (`%PDF-`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFlowSmokeTest {

    private lateinit var context: Context
    private lateinit var db: JeeDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, JeeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun endToEndSmoke_importVerifyPredictBacktestGenerate75QAndExportPdf(): Unit = runBlocking {
        val dao = db.jeeDao()
        JeeReferenceSeeder.seedIfEmpty(dao)
        val syllabus = dao.getSyllabus(ExamTypes.JEE_MAIN)
        assertTrue("Syllabus must be seeded", syllabus.isNotEmpty())

        // 1) Import sample Markdown + CSV past papers -> normalization -> verification -> Room persistence
        val mdSample = """
            # JEE Main 2023 Session 1
            Q1. A particle moves with l0 m/s in a uniform magnetic field. Find kinetic energy of 2 kg mass.
            A) 50 J
            B) 100 J
            C) 25 J
            D) 75 J
            Ans: B

            Q2. H2SO4 + NaOH -> Na2SO4 + H2O. Determine normality when 2O mL neutralizes 0.1 M base.
            Ans: 0.1
        """.trimIndent()
        val mdRes = DocumentParser.parseDocument(
            filename = "JM_2023_S1.md",
            bytes = mdSample.toByteArray(),
            mimeType = "text/markdown",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(2, mdRes.drafts.size)
        assertTrue(mdRes.drafts[1].questionText.contains("H₂SO₄"))
        assertTrue(mdRes.drafts[1].questionText.contains("H₂O"))

        val csvSample = """
            questionNumber,subject,questionText,options,correctAnswer
            1,Physics,"Find equivalent resistance of the circuit below shown in figure with 2O V battery","A) 2 Ω|B) 4 Ω|C) 6 Ω|D) 8 Ω",A
            2,Mathematics,"Evaluate \int of x^2 dx from 0 to 3","A) 3|B) 6|C) 9|D) 12",C
        """.trimIndent()
        val csvRes = DocumentParser.parseDocument(
            filename = "JM_2024_S1.csv",
            bytes = csvSample.toByteArray(),
            mimeType = "text/csv",
            defaultExamType = ExamTypes.JEE_MAIN,
            syllabus = syllabus,
            existingPapers = emptyList(),
            existingQuestions = emptyList(),
        )
        assertEquals(2, csvRes.drafts.size)
        assertTrue(csvRes.drafts[0].hasDiagramRef)

        val p2023Id = dao.insertPaper(
            UploadedPaperEntity(
                examType = ExamTypes.JEE_MAIN,
                year = 2023,
                session = "Session 1",
                shift = "Shift 1",
                paperCode = "JM-23-S1",
                filename = "JM_2023_S1.md",
                fileHash = "smoke_h23",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                verificationStatus = VerificationStatuses.VERIFIED,
                pageCount = 1,
                processedPages = 1,
                expectedQuestionCount = mdRes.drafts.size,
                totalQuestions = mdRes.drafts.size,
                subjectScope = "All",
                coveredSubjectsCsv = "Physics,Chemistry,Mathematics",
                coveredSectionsCsv = "Sec A,Sec B",
                coveredQuestionRangesCsv = "1-2",
            )
        )
        val p2024Id = dao.insertPaper(
            UploadedPaperEntity(
                examType = ExamTypes.JEE_MAIN,
                year = 2024,
                session = "Session 1",
                shift = "Shift 1",
                paperCode = "JM-24-S1",
                filename = "JM_2024_S1.csv",
                fileHash = "smoke_h24",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                verificationStatus = VerificationStatuses.VERIFIED,
                pageCount = 1,
                processedPages = 1,
                expectedQuestionCount = csvRes.drafts.size,
                totalQuestions = csvRes.drafts.size,
                subjectScope = "All",
                coveredSubjectsCsv = "Physics,Chemistry,Mathematics",
                coveredSectionsCsv = "Sec A,Sec B",
                coveredQuestionRangesCsv = "1-2",
            )
        )
        val p2025Id = dao.insertPaper(
            UploadedPaperEntity(
                examType = ExamTypes.JEE_MAIN,
                year = 2025,
                session = "Session 1",
                shift = "Shift 1",
                paperCode = "JM-25-S1",
                filename = "JM_2025_S1.csv",
                fileHash = "smoke_h25",
                sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                verificationStatus = VerificationStatuses.VERIFIED,
                pageCount = 1,
                processedPages = 1,
                expectedQuestionCount = 1,
                totalQuestions = 1,
                subjectScope = "All",
                coveredSubjectsCsv = "Physics,Chemistry,Mathematics",
                coveredSectionsCsv = "Sec A,Sec B",
                coveredQuestionRangesCsv = "1-1",
            )
        )

        val persistedQs = mutableListOf<QuestionEntity>()
        mdRes.drafts.forEach { d ->
            persistedQs.add(
                QuestionEntity(
                    paperId = p2023Id, examType = ExamTypes.JEE_MAIN, subject = d.subject,
                    questionNumber = d.questionNumber, questionText = d.questionText,
                    questionType = d.questionType, archetype = d.archetype, difficulty = d.difficulty,
                    chapterName = d.chapterName, topicId = d.topicId.ifBlank { syllabus.first().id },
                    correctAnswer = d.correctAnswer, isVerified = true, marks = 4,
                )
            )
        }
        csvRes.drafts.forEach { d ->
            persistedQs.add(
                QuestionEntity(
                    paperId = p2024Id, examType = ExamTypes.JEE_MAIN, subject = d.subject,
                    questionNumber = d.questionNumber, questionText = d.questionText,
                    questionType = d.questionType, archetype = d.archetype, difficulty = d.difficulty,
                    chapterName = d.chapterName, topicId = d.topicId.ifBlank { syllabus.first().id },
                    correctAnswer = d.correctAnswer, isVerified = true, marks = 4,
                )
            )
        }
        persistedQs.add(
            QuestionEntity(
                paperId = p2025Id, examType = ExamTypes.JEE_MAIN, subject = Subjects.PHYSICS,
                questionNumber = 1, questionText = "Smoke 2025 question on electrostatics field",
                questionType = "MCQ", archetype = "Calculation", difficulty = "Moderate",
                chapterName = syllabus.first().chapterName, topicId = syllabus.first().id,
                correctAnswer = "A", isVerified = true, marks = 4,
            )
        )
        dao.insertQuestions(persistedQs)

        val storedPapers = dao.getPapers(ExamTypes.JEE_MAIN)
        val storedQs = dao.getQuestionsForExam(ExamTypes.JEE_MAIN)
        assertEquals(3, storedPapers.size)
        assertEquals(5, storedQs.size)

        // 2) Run backtest + prediction -> verify non-empty blueprint & valid metrics
        val bt = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, syllabus, storedPapers, storedQs)
        assertTrue("Expected non-empty held-out years", bt.heldOutYears.isNotEmpty())
        assertTrue("Expected valid confidence tier", bt.confidenceTier in setOf("Low", "Medium", "High"))

        val (topicPreds, chapterPreds, _) = PredictionEngine.generatePredictions(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2027,
            syllabus = syllabus,
            papers = storedPapers,
            questions = storedQs,
            modelWeights = bt.learnedWeights.ifEmpty { mapOf(ModelNames.BAYESIAN_BETA to 1.0) },
            selectedModel = bt.selectedModel,
            targetSession = "Session 1",
            strictLatestSyllabus = true,
            useNtaPriors = true,
        )
        assertTrue(topicPreds.isNotEmpty())
        assertTrue(chapterPreds.isNotEmpty())

        // 3) Generate 75-question Grounded Blueprint paper (300M, +4/-1) -> export PDF -> verify %PDF- header
        val (genPaper, genQuestions, appliedGemma) = PaperGenerator.generatePaperWithLocalGemma(
            context = context,
            useGemmaMode = false,
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2027,
            targetSession = "Session 1",
            subjectScope = "All",
            difficultyPreference = "Balanced",
            questionCount = 75,
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
            topicPredictions = topicPreds,
            historicalQuestions = storedQs,
        )
        assertEquals(0, appliedGemma)
        assertEquals(75, genQuestions.size)
        assertEquals(300, genQuestions.sumOf { it.marks })
        assertTrue("All JEE Main 2027 mandatory slots must carry -1 negative marking", genQuestions.all { it.negativeMarks == 1 })
        assertEquals(25, genQuestions.count { it.subject == Subjects.PHYSICS })
        assertEquals(25, genQuestions.count { it.subject == Subjects.CHEMISTRY })
        assertEquals(25, genQuestions.count { it.subject == Subjects.MATHEMATICS })

        val outPdf = File(context.cacheDir, "smoke_75q_test.pdf").apply { delete() }
        val exportResult = PdfExporter.exportPracticePaper(context, Uri.fromFile(outPdf), genPaper, genQuestions)
        assertTrue("PDF export must succeed: ${exportResult.exceptionOrNull()?.stackTraceToString()}", exportResult.isSuccess)
        assertTrue("Exported PDF must exist and be non-empty", outPdf.exists() && outPdf.length() > 100L)
        val header = outPdf.inputStream().use { ins ->
            ByteArray(5).also { ins.read(it) }.toString(Charsets.US_ASCII)
        }
        assertEquals("%PDF-", header)
        outPdf.delete()
    }

    @Test
    fun exportPracticePaperViaPdfBox_unicodeChemistryAndMath_producesValidPdf() {
        val paper = com.example.data.db.GeneratedPaperEntity(
            examType = ExamTypes.JEE_MAIN,
            targetYear = 2027,
            targetSession = "Session 1",
            subjectScope = "All",
            difficultyPreference = "Balanced",
            questionCount = 2,
            blueprintLabel = "JEE Main Unicode Stress Blueprint (+4/−1)",
            syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
            disclaimer = PaperGenerator.disclaimerFor(ExamTypes.JEE_MAIN),
        )
        val qs = listOf(
            com.example.data.db.GeneratedQuestionEntity(
                paperId = 1L,
                questionNumber = 1,
                subject = Subjects.CHEMISTRY,
                chapterName = "Chemical Equilibrium",
                topicId = "c_eq",
                topicName = "Acid-Base Titration",
                questionType = "MCQ",
                archetype = "Calculation",
                difficulty = "Moderate",
                marks = 4,
                negativeMarks = 1,
                questionText = "Find molarity of H₂SO₄ when 10⁻³ mol reacts via H₂SO₄ + 2NaOH → Na₂SO₄ + 2H₂O with error ≤ ±0.5%.",
                optionsJson = org.json.JSONArray(listOf("A) 10⁻³ M", "B) 2×10⁻³ M", "C) α ± β", "D) ∫f(x)dx")).toString(),
                correctAnswer = "A",
                solution = "Use N₁V₁ = N₂V₂; α + β ≤ 1 and uncertainty is ±0.5% → 10⁻³ M.",
                supportingProbability = 0.72,
                confidenceLabel = "Medium",
                historicalEvidence = "H₂SO₄ titration verified",
                sourcePaperRefs = "JM-2025-S1",
                originLabel = "Grounded Blueprint",
            ),
            com.example.data.db.GeneratedQuestionEntity(
                paperId = 1L,
                questionNumber = 2,
                subject = Subjects.MATHEMATICS,
                chapterName = "Definite Integrals",
                topicId = "m_int",
                topicName = "Properties of Definite Integrals",
                questionType = "Numerical",
                archetype = "Calculation",
                difficulty = "Difficult",
                marks = 4,
                negativeMarks = 1,
                questionText = "Evaluate ∫(αx² + βx) dx for α = 3, β = 2 where x ≤ 1 and tolerance ±10⁻³.",
                optionsJson = "",
                correctAnswer = "2",
                solution = "∫₀¹(3x² + 2x)dx = [x³ + x²]₀¹ = 2 (±0).",
                supportingProbability = 0.81,
                confidenceLabel = "High",
                historicalEvidence = "Verified integral pattern",
                sourcePaperRefs = "JM-2024-S2",
                originLabel = "Grounded Blueprint",
            ),
        )
        val outPdf = File(context.cacheDir, "unicode_pdfbox_test.pdf").apply { delete() }
        val msg = PdfExporter.exportPracticePaperViaPdfBox(context, Uri.fromFile(outPdf), paper, qs)
        assertTrue("Expected exported confirmation message, got: $msg", msg.contains("Exported 2-question PDF"))
        assertTrue("PDF must exist and be non-empty", outPdf.exists() && outPdf.length() > 500L)
        val bytes = outPdf.readBytes()
        val header = bytes.copyOfRange(0, 5).toString(Charsets.US_ASCII)
        val tail = bytes.copyOfRange((bytes.size - 32).coerceAtLeast(0), bytes.size).toString(Charsets.US_ASCII)
        assertEquals("%PDF-", header)
        assertTrue("PDF must terminate with %%EOF marker", tail.contains("%%EOF"))
        outPdf.delete()
    }

    @Test
    fun gemmaSlotJsonValidator_handlesValidMalformedPartialAndTypeMismatch() {
        val baseMcq = com.example.data.db.GeneratedQuestionEntity(
            paperId = 1L,
            questionNumber = 1,
            subject = Subjects.PHYSICS,
            chapterName = "Kinematics",
            topicId = "p_kin",
            topicName = "Projectile Motion",
            questionType = "MCQ",
            archetype = "Calculation",
            difficulty = "Moderate",
            marks = 4,
            negativeMarks = 1,
            questionText = "Original blueprint question on projectile motion range with initial speed 20 m/s.",
            optionsJson = org.json.JSONArray(listOf("A) 10 m", "B) 20 m", "C) 40 m", "D) 80 m")).toString(),
            correctAnswer = "C",
            solution = "R = u^2 sin(2theta)/g = 40 m.",
            supportingProbability = 0.70,
            confidenceLabel = "Medium",
            historicalEvidence = "hist",
            sourcePaperRefs = "JM-24",
            originLabel = "Grounded Blueprint",
        )

        // 1) Valid fenced JSON updates stem, options, answer, and solution together atomically
        val validJson = """
            ```json
            {
              "stem": "A particle is projected at 45 degrees with initial speed 30 m/s (take g = 10 m/s^2). Find its horizontal range.",
              "options": ["A) 45 m", "B) 60 m", "C) 90 m", "D) 120 m"],
              "answer": "C",
              "solution": "R = 30^2 * sin(90) / 10 = 90 m."
            }
            ```
        """.trimIndent()
        val applied = PaperGenerator.parseAndValidateGemmaSlotJson(validJson, baseMcq)
        assertTrue("Valid Gemma JSON must be accepted", applied != null)
        assertEquals("C", applied!!.correctAnswer)
        assertTrue(applied.questionText.contains("30 m/s"))
        assertTrue(applied.solution.contains("90 m"))
        assertTrue(applied.originLabel.contains("Gemma Variation"))

        // 2) Malformed / raw text / partial JSON / missing options / invalid answer must return null
        assertEquals(null, PaperGenerator.parseAndValidateGemmaSlotJson("Here is a fresh question without JSON!", baseMcq))
        assertEquals(null, PaperGenerator.parseAndValidateGemmaSlotJson("""{"stem":"Too short"}""", baseMcq))
        assertEquals(
            null,
            PaperGenerator.parseAndValidateGemmaSlotJson(
                """{"stem":"A particle is projected at 45 deg with speed 30 m/s find range in meters.","options":["A) 10","B) 20"],"answer":"A","solution":"Bad option count."}""",
                baseMcq,
            )
        )
        assertEquals(
            null,
            PaperGenerator.parseAndValidateGemmaSlotJson(
                """{"stem":"A particle is projected at 45 deg with speed 30 m/s find range in meters.","options":["A) 10","B) 20","C) 30","D) 40"],"answer":"E","solution":"Out of range key."}""",
                baseMcq,
            )
        )

        // 3) Numerical slot rejects non-numeric answer and accepts valid finite numeric answer
        val baseNum = baseMcq.copy(questionType = "Numerical", optionsJson = "", correctAnswer = "40")
        assertEquals(
            null,
            PaperGenerator.parseAndValidateGemmaSlotJson(
                """{"stem":"A particle is projected at 45 deg with speed 30 m/s find range in meters.","options":[],"answer":"forty","solution":"Not a number."}""",
                baseNum,
            )
        )
        val appliedNum = PaperGenerator.parseAndValidateGemmaSlotJson(
            """{"stem":"A particle is projected at 45 deg with speed 30 m/s find range in meters.","options":[],"answer":"90","solution":"R = 900/10 = 90."}""",
            baseNum,
        )
        assertTrue("Valid numerical Gemma JSON must be accepted", appliedNum != null)
        assertEquals("90", appliedNum!!.correctAnswer)
        assertEquals("", appliedNum.optionsJson)
    }
}
