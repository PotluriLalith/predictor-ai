package com.example

import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.TopicPredictionEntity
import com.example.ml.CbtQuestionStatus
import com.example.ml.LocalStudyAssistant
import com.example.ml.MockExamEngine
import com.example.ml.PaperGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests (Robolectric SDK 36 for org.json fidelity) for:
 * - NTA CBT strict JEE Main 2025–2027 +4/-1 scoring (MCQ & mandatory Numerical, ±0.01 tolerance)
 * - Timer duration mapping & 5-state palette transitions
 * - Auto-submission flag & weak-chapter feedback into LocalStudyAssistant RAG
 * - Strengthened Gemma JSON math-safety guardrails & one-tap revert to grounded PYQ
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MockExamAndGuardrailsTest {

    private fun samplePaper(count: Int = 3) = GeneratedPaperEntity(
        id = 10L,
        examType = ExamTypes.JEE_MAIN,
        targetYear = 2026,
        targetSession = "Session 1",
        subjectScope = "All",
        difficultyPreference = "Balanced",
        questionCount = count,
        blueprintLabel = "JEE Main 2026 Blueprint",
        syllabusVersion = "NTA 2026",
        disclaimer = "Practice only",
    )

    private fun sampleQuestions(): List<GeneratedQuestionEntity> = listOf(
        GeneratedQuestionEntity(
            id = 1L,
            paperId = 10L,
            questionNumber = 1,
            subject = Subjects.PHYSICS,
            chapterName = "Electrostatics",
            topicId = "jm_p_es1",
            topicName = "Gauss Law",
            questionType = "MCQ",
            archetype = "Conceptual MCQ",
            difficulty = "Moderate",
            marks = 4,
            negativeMarks = 1,
            questionText = "Find the electric flux through a closed cube enclosing charge q.",
            optionsJson = """["A) 0","B) q/e0","C) q/2e0","D) 2q/e0"]""",
            correctAnswer = "B",
            solution = "By Gauss law, flux = q/e0.",
            supportingProbability = 0.85,
            confidenceLabel = "High",
            historicalEvidence = "Appeared frequently",
            sourcePaperRefs = "JM-24",
            originLabel = "Grounded Blueprint Template",
        ),
        GeneratedQuestionEntity(
            id = 2L,
            paperId = 10L,
            questionNumber = 2,
            subject = Subjects.CHEMISTRY,
            chapterName = "Thermodynamics",
            topicId = "jm_c_th1",
            topicName = "Enthalpy",
            questionType = "Numerical",
            archetype = "Numerical",
            difficulty = "Moderate",
            marks = 4,
            negativeMarks = 1,
            questionText = "Calculate delta H in kJ when 2 mol gas expands reversibly to give 12.50 kJ.",
            optionsJson = "",
            correctAnswer = "12.50",
            solution = "Delta H = 12.50 kJ.",
            supportingProbability = 0.78,
            confidenceLabel = "High",
            historicalEvidence = "Appeared frequently",
            sourcePaperRefs = "JM-25",
            originLabel = "Grounded Blueprint Template",
        ),
        GeneratedQuestionEntity(
            id = 3L,
            paperId = 10L,
            questionNumber = 3,
            subject = Subjects.MATHEMATICS,
            chapterName = "Definite Integration",
            topicId = "jm_m_di1",
            topicName = "King Property",
            questionType = "Numerical",
            archetype = "Numerical",
            difficulty = "Difficult",
            marks = 4,
            negativeMarks = 1,
            questionText = "Evaluate the definite integral from 0 to pi/2 of sin^2(x).",
            optionsJson = "",
            correctAnswer = "0.785",
            solution = "Value is pi/4 = 0.785.",
            supportingProbability = 0.82,
            confidenceLabel = "High",
            historicalEvidence = "Appeared frequently",
            sourcePaperRefs = "JM-25",
            originLabel = "Grounded Blueprint Template",
        ),
    )

    @Test
    fun durationSecondsMatchesOfficialNtaRules() {
        assertEquals(180 * 60, MockExamEngine.durationSecondsForPaper(75))
        assertEquals(60 * 60, MockExamEngine.durationSecondsForPaper(25))
        assertTrue(MockExamEngine.durationSecondsForPaper(1) >= 300)
    }

    @Test
    fun numericalToleranceHandlesDecimalPrecisionAndRejectsOutsideTolerance() {
        assertTrue(MockExamEngine.isNumericalCorrect("12.50", "12.50"))
        assertTrue(MockExamEngine.isNumericalCorrect("12.509", "12.50"))
        assertTrue(MockExamEngine.isNumericalCorrect("12.491", "12.50"))
        assertFalse(MockExamEngine.isNumericalCorrect("12.52", "12.50"))
        assertFalse(MockExamEngine.isNumericalCorrect("abc", "12.50"))
        assertFalse(MockExamEngine.isNumericalCorrect("", "12.50"))
    }

    @Test
    fun paletteStatusTransitionsFollowFiveStateNtaModel() {
        assertEquals(CbtQuestionStatus.NOT_VISITED, MockExamEngine.nextPaletteStatus(false, false, visited = false))
        assertEquals(CbtQuestionStatus.NOT_ANSWERED, MockExamEngine.nextPaletteStatus(false, false, visited = true))
        assertEquals(CbtQuestionStatus.ANSWERED, MockExamEngine.nextPaletteStatus(true, false, visited = true))
        assertEquals(CbtQuestionStatus.MARKED_FOR_REVIEW, MockExamEngine.nextPaletteStatus(false, true, visited = true))
        assertEquals(CbtQuestionStatus.ANSWERED_AND_MARKED, MockExamEngine.nextPaletteStatus(true, true, visited = true))
    }

    @Test
    fun scoreAttemptEnforcesStrictPlus4Minus1ForBothMcqAndNumericalAndFeedsAssistant() {
        val paper = samplePaper(3)
        val qs = sampleQuestions()
        // Q1 MCQ correct (+4), Q2 Numerical wrong (-1), Q3 Numerical unattempted (0)
        val scored = MockExamEngine.scoreAttempt(
            paper = paper,
            questions = qs,
            responses = mapOf(0 to "B", 1 to "14.00"),
            timeSpentByIndex = mapOf(0 to 45, 1 to 90, 2 to 15),
            statusByIndex = mapOf(
                0 to CbtQuestionStatus.ANSWERED,
                1 to CbtQuestionStatus.ANSWERED_AND_MARKED,
                2 to CbtQuestionStatus.NOT_ANSWERED,
            ),
            startedAt = 1_000L,
            completedAt = 151_000L,
            autoSubmitted = true,
            chapterPredictions = listOf(
                ChapterPredictionEntity(
                    predictionRunId = 1L, subject = Subjects.CHEMISTRY, chapterName = "Thermodynamics",
                    syllabusStatus = "ACTIVE", appearanceProbability = 0.85, expectedQuestionsPerPaper = 2.0,
                    expectedRangeLabel = "2", expectedMarks = 8.0, expectedMarksRange = "8",
                    historicalRate = 0.8, recentRate = 0.85, trendLabel = "Rising", confidenceLabel = "High",
                    samplePapers = 10, independentYearsCount = 4, totalOccurrences = 12,
                )
            ),
            topicPredictions = listOf(
                TopicPredictionEntity(
                    predictionRunId = 1L, subject = Subjects.CHEMISTRY, chapterName = "Thermodynamics",
                    topicId = "jm_c_th1", topicName = "Enthalpy", subtopicName = "Standard Enthalpy",
                    syllabusStatus = "ACTIVE", appearanceProbability = 0.88, yearCoverageProbability = 0.85,
                    lowerCi = 0.7, upperCi = 0.95, expectedQuestionsPerPaper = 1.0,
                    expectedRangeLabel = "1", historicalRate = 0.8, recentRate = 0.85, trendSlope = 0.05,
                    trendLabel = "Rising", recurrenceGapYears = 0, dominantDifficulty = "Moderate",
                    dominantArchetype = "Numerical", samplePapers = 10, sampleOccurrences = 10,
                    confidenceLabel = "High", evidenceStrength = "Strong", explanation = "High yield",
                    isAbstained = false, paperRefsCsv = "JM-25",
                )
            ),
        )

        assertEquals(3, scored.attempt.totalScore) // +4 - 1 + 0
        assertEquals(12, scored.attempt.maxScore)
        assertEquals(4, scored.attempt.physicsScore)
        assertEquals(-1, scored.attempt.chemistryScore)
        assertEquals(0, scored.attempt.mathsScore)
        assertEquals(1, scored.attempt.correctCount)
        assertEquals(1, scored.attempt.incorrectCount)
        assertEquals(1, scored.attempt.unattemptedCount)
        assertEquals(50.0, scored.attempt.accuracyPct, 1e-6)
        assertTrue(scored.attempt.autoSubmitted)

        // Numerical within ±0.01 must score +4
        val tolAttempt = MockExamEngine.scoreAttempt(
            paper = paper,
            questions = qs,
            responses = mapOf(2 to "0.79"),
            timeSpentByIndex = mapOf(2 to 30),
            statusByIndex = mapOf(2 to CbtQuestionStatus.ANSWERED),
            startedAt = 1_000L,
            completedAt = 31_000L,
        )
        assertEquals(4, tolAttempt.attempt.mathsScore)

        // Weak-chapter feedback loop into LocalStudyAssistant
        assertTrue(scored.weakChapters.isNotEmpty())
        assertEquals("Thermodynamics", scored.weakChapters.first().chapterName)

        val assistantReply = LocalStudyAssistant.answer(
            query = "Analyze my weakest chapters from mock tests",
            activeExamType = ExamTypes.JEE_MAIN,
            predictionRun = null,
            topicPredictions = emptyList(),
            chapterPredictions = emptyList(),
            syllabus = emptyList(),
            papers = emptyList(),
            questions = emptyList(),
            backtestMetrics = emptyList(),
            otherExamTopicPredictions = emptyList(),
            mockAttempts = listOf(scored.attempt),
            mockAnswers = scored.answers,
        )
        assertTrue("Assistant reply should mention weakest chapter Thermodynamics", assistantReply.text.contains("Thermodynamics"))
        assertTrue("Assistant reply should cite negative marks", assistantReply.text.contains("-1"))
    }

    @Test
    fun gemmaGuardrailsRejectTruncatedIdenticalOptionsAndNumericalMismatchAndSupportRevert() {
        val mcqBase = sampleQuestions()[0]
        val numBase = sampleQuestions()[1]

        // 1. Valid MCQ passes, sets isAiVariation=true & saves originalSlotJson
        val validMcqJson = """{"stem":"A spherical shell of radius R carries charge 2q. What is the total outward electric flux through a concentric sphere of radius 3R?","options":["A) 0","B) 2q/e0","C) q/e0","D) 4q/e0"],"answer":"B","solution":"By Gauss law the enclosed charge is 2q, so flux is 2q/e0."}"""
        val varied = PaperGenerator.parseAndValidateGemmaSlotJson(validMcqJson, mcqBase)
        assertNotNull(varied)
        assertTrue(varied!!.isAiVariation)
        assertTrue(varied.originalSlotJson.isNotBlank())
        assertTrue(varied.originLabel.contains("Local Gemma Variation"))

        // One-tap revert restores exact grounded slot
        val reverted = PaperGenerator.revertGemmaVariation(varied)
        assertFalse(reverted.isAiVariation)
        assertEquals("", reverted.originalSlotJson)
        assertEquals(mcqBase.questionText, reverted.questionText)
        assertEquals(mcqBase.correctAnswer, reverted.correctAnswer)
        assertEquals(mcqBase.optionsJson, reverted.optionsJson)

        // 2. Reject truncated stem ending with dangling word/operator
        val truncatedJson = """{"stem":"A particle of mass 2 kg moves under a force F = 4x +","options":["A) 1","B) 2","C) 3","D) 4"],"answer":"A","solution":"Integrate force."}"""
        assertNull(PaperGenerator.parseAndValidateGemmaSlotJson(truncatedJson, mcqBase))

        // 3. Reject identical normalized MCQ options (even with different letter prefixes)
        val duplicateOptsJson = """{"stem":"What is the electrostatic potential energy of two unit charges separated by distance 1 m in vacuum?","options":["A) 9e9 J","B) 9e9 J","C) 4e9 J","D) 1e9 J"],"answer":"A","solution":"U = k q1 q2 / r."}"""
        assertNull(PaperGenerator.parseAndValidateGemmaSlotJson(duplicateOptsJson, mcqBase))

        // 4. Reject numerical where solution does NOT contain stated final answer
        val mismatchNumJson = """{"stem":"A heater of resistance 10 ohm draws 3 A for 10 seconds. Calculate total heat dissipated in joules.","options":[],"answer":"999","solution":"Using H = I^2 R t = 9 * 10 * 10 = 900 J."}"""
        assertNull(PaperGenerator.parseAndValidateGemmaSlotJson(mismatchNumJson, numBase))

        // 5. Accept numerical where solution matches stated answer
        val validNumJson = """{"stem":"A heater of resistance 10 ohm draws 3 A for 10 seconds. Calculate total heat dissipated in joules.","options":[],"answer":"900","solution":"Using H = I^2 R t = 9 * 10 * 10 = 900 J."}"""
        val variedNum = PaperGenerator.parseAndValidateGemmaSlotJson(validNumJson, numBase)
        assertNotNull(variedNum)
        assertTrue(variedNum!!.isAiVariation)
    }
}
