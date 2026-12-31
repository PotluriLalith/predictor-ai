package com.example.ml

import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.MockAttemptAnswerEntity
import com.example.data.db.MockAttemptEntity
import com.example.data.db.Subjects
import com.example.data.db.TopicPredictionEntity
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Standard 5-state NTA CBT question palette status.
 */
enum class CbtQuestionStatus(val label: String) {
    NOT_VISITED("Not Visited"),
    NOT_ANSWERED("Not Answered"),
    ANSWERED("Answered"),
    MARKED_FOR_REVIEW("Marked for Review"),
    ANSWERED_AND_MARKED("Answered & Marked"),
}

data class SubjectMockStat(
    val subject: String,
    val totalQuestions: Int,
    val correctCount: Int,
    val incorrectCount: Int,
    val unattemptedCount: Int,
    val score: Int,
    val maxScore: Int,
    val accuracyPct: Double,
    val timeSpentSec: Int,
)

data class WeakChapterInsight(
    val chapterName: String,
    val subject: String,
    val totalAttemptedOrSeen: Int,
    val correctCount: Int,
    val incorrectCount: Int,
    val unattemptedCount: Int,
    val negativeMarksLost: Int,
    val accuracyPct: Double,
    val predictedProbability: Double,
    val priorityScore: Double,
    val reason: String,
)

data class ScoredMockAttempt(
    val attempt: MockAttemptEntity,
    val answers: List<MockAttemptAnswerEntity>,
    val subjectStats: List<SubjectMockStat>,
    val weakChapters: List<WeakChapterInsight>,
)

/**
 * Pure deterministic NTA CBT scoring and weak-chapter diagnostic engine.
 *
 * Strictly enforces official JEE Main 2025–2027 rules:
 * - Section A (MCQ): +4 correct, -1 incorrect, 0 unattempted.
 * - Section B (Mandatory Numerical): +4 correct (within ±0.01 tolerance), -1 incorrect, 0 unattempted.
 * - Other exams preserve each question's configured `marks` and `negativeMarks`.
 */
object MockExamEngine {

    const val DEFAULT_NUMERICAL_TOLERANCE = 0.01

    /**
     * Returns official CBT timer duration in seconds:
     * - 75 questions -> 180 minutes (10,800 s)
     * - 25 questions -> 60 minutes (3,600 s)
     * - Otherwise scaled proportionally (144 s per question, min 300 s)
     */
    fun durationSecondsForPaper(questionCount: Int): Int = when (questionCount) {
        75 -> 180 * 60
        25 -> 60 * 60
        else -> (questionCount.coerceAtLeast(1) * 144).coerceAtLeast(300)
    }

    fun isNumericalQuestion(q: GeneratedQuestionEntity): Boolean =
        q.questionType.contains("Numerical", ignoreCase = true)

    fun isMcqQuestion(q: GeneratedQuestionEntity): Boolean =
        q.questionType.equals("MCQ", ignoreCase = true) ||
            q.questionType.contains("Single", ignoreCase = true) ||
            q.questionType.contains("Multiple", ignoreCase = true)

    /**
     * Compares a student's numerical response to the key within ±[tolerance].
     */
    fun isNumericalCorrect(
        response: String,
        correct: String,
        tolerance: Double = DEFAULT_NUMERICAL_TOLERANCE,
    ): Boolean {
        val respClean = response.trim().replace(",", "")
        val keyClean = correct.trim().replace(",", "")
        if (respClean.isEmpty() || keyClean.isEmpty()) return false
        val respVal = respClean.toDoubleOrNull() ?: return false
        val keyVal = keyClean.toDoubleOrNull() ?: return false
        if (!respVal.isFinite() || !keyVal.isFinite()) return false
        return abs(respVal - keyVal) <= tolerance + 1e-9
    }

    /**
     * Evaluates a single question's marks according to the exam's official marking scheme.
     * For JEE Main 2025–2027, both MCQs and mandatory Numericals strictly award +4 / -1 / 0.
     */
    fun evaluateQuestion(
        examType: String,
        q: GeneratedQuestionEntity,
        rawResponse: String,
    ): Triple<Boolean, Boolean, Int> { // (isAttempted, isCorrect, marksAwarded)
        val trimmed = rawResponse.trim()
        if (trimmed.isEmpty()) return Triple(false, false, 0)

        val isJeeMain = examType == ExamTypes.JEE_MAIN
        val posMarks = if (isJeeMain) 4 else q.marks.coerceAtLeast(1)
        val negMarks = if (isJeeMain) 1 else q.negativeMarks.coerceAtLeast(0)

        val isCorrect = when {
            isNumericalQuestion(q) -> isNumericalCorrect(trimmed, q.correctAnswer)
            q.questionType.contains("Multiple", ignoreCase = true) -> {
                val respSet = trimmed.uppercase().split(",", ";", " ").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                val keySet = q.correctAnswer.uppercase().split(",", ";", " ").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                respSet.isNotEmpty() && respSet == keySet
            }
            isMcqQuestion(q) -> {
                val respKey = trimmed.uppercase().take(1)
                val expectedKey = q.correctAnswer.trim().uppercase().take(1)
                respKey.isNotEmpty() && respKey == expectedKey
            }
            else -> {
                // Revision prompts / subjective prompts cannot be auto-graded negatively
                return Triple(true, false, 0)
            }
        }
        val awarded = if (isCorrect) posMarks else -negMarks
        return Triple(true, isCorrect, awarded)
    }

    /**
     * Updates a question's NTA palette status when a user saves/clears/marks a response.
     */
    fun nextPaletteStatus(
        hasResponse: Boolean,
        markForReview: Boolean,
        visited: Boolean = true,
    ): CbtQuestionStatus = when {
        !visited -> CbtQuestionStatus.NOT_VISITED
        hasResponse && markForReview -> CbtQuestionStatus.ANSWERED_AND_MARKED
        markForReview -> CbtQuestionStatus.MARKED_FOR_REVIEW
        hasResponse -> CbtQuestionStatus.ANSWERED
        else -> CbtQuestionStatus.NOT_ANSWERED
    }

    /**
     * Scores a complete CBT mock attempt and produces persisted entities plus subject stats and weak chapters.
     */
    fun scoreAttempt(
        paper: GeneratedPaperEntity,
        questions: List<GeneratedQuestionEntity>,
        responses: Map<Int, String>,
        timeSpentByIndex: Map<Int, Int>,
        statusByIndex: Map<Int, CbtQuestionStatus>,
        startedAt: Long,
        completedAt: Long,
        autoSubmitted: Boolean = false,
        chapterPredictions: List<ChapterPredictionEntity> = emptyList(),
        topicPredictions: List<TopicPredictionEntity> = emptyList(),
    ): ScoredMockAttempt {
        val sortedQuestions = questions.sortedBy { it.questionNumber }
        val answerEntities = mutableListOf<MockAttemptAnswerEntity>()
        val isJeeMain = paper.examType == ExamTypes.JEE_MAIN

        var totalScore = 0
        var maxScore = 0
        var physicsScore = 0
        var chemistryScore = 0
        var mathsScore = 0
        var totalCorrect = 0
        var totalIncorrect = 0
        var totalUnattempted = 0
        var totalTimeSec = 0

        sortedQuestions.forEachIndexed { idx, q ->
            val rawResp = responses[idx].orEmpty().trim()
            val timeSec = (timeSpentByIndex[idx] ?: 0).coerceAtLeast(0)
            val status = statusByIndex[idx] ?: if (rawResp.isNotEmpty()) {
                CbtQuestionStatus.ANSWERED
            } else {
                CbtQuestionStatus.NOT_VISITED
            }
            val posMarks = if (isJeeMain) 4 else q.marks.coerceAtLeast(1)
            val (attempted, correct, awarded) = evaluateQuestion(paper.examType, q, rawResp)

            val autoGradable = isMcqQuestion(q) || isNumericalQuestion(q)
            if (autoGradable) {
                maxScore += posMarks
                totalScore += awarded
                when {
                    !attempted -> totalUnattempted++
                    correct -> totalCorrect++
                    else -> totalIncorrect++
                }
                when {
                    q.subject.equals(Subjects.PHYSICS, ignoreCase = true) -> physicsScore += awarded
                    q.subject.equals(Subjects.CHEMISTRY, ignoreCase = true) -> chemistryScore += awarded
                    q.subject.equals(Subjects.MATHEMATICS, ignoreCase = true) -> mathsScore += awarded
                }
            } else {
                totalUnattempted++
            }
            totalTimeSec += timeSec

            answerEntities.add(
                MockAttemptAnswerEntity(
                    attemptId = 0L,
                    questionNumber = q.questionNumber,
                    subject = q.subject,
                    chapterName = q.chapterName,
                    topicId = q.topicId,
                    topicName = q.topicName,
                    questionType = q.questionType,
                    questionText = q.questionText,
                    optionsJson = q.optionsJson,
                    selectedResponse = rawResp,
                    correctAnswer = q.correctAnswer,
                    solution = q.solution,
                    isAttempted = attempted,
                    isCorrect = correct,
                    marksAwarded = awarded,
                    maxMarks = if (autoGradable) posMarks else 0,
                    timeSpentSec = timeSec,
                    paletteStatus = status.name,
                    isAiVariation = q.isAiVariation,
                    sourcePaperRefs = q.sourcePaperRefs,
                ),
            )
        }

        val elapsedSec = ((completedAt - startedAt) / 1000L).toInt().coerceAtLeast(totalTimeSec).coerceAtLeast(1)
        val attemptedCount = totalCorrect + totalIncorrect
        val accuracyPct = if (attemptedCount > 0) (totalCorrect * 100.0) / attemptedCount else 0.0
        val title = "${ExamTypes.displayName(paper.examType)} ${paper.targetYear} (${paper.questionCount}Q • ${paper.subjectScope})"

        val attempt = MockAttemptEntity(
            paperId = paper.id,
            paperTitle = title,
            examType = paper.examType,
            startedAt = startedAt,
            completedAt = completedAt,
            durationSec = elapsedSec,
            totalScore = totalScore,
            maxScore = maxScore,
            physicsScore = physicsScore,
            chemistryScore = chemistryScore,
            mathsScore = mathsScore,
            correctCount = totalCorrect,
            incorrectCount = totalIncorrect,
            unattemptedCount = totalUnattempted,
            accuracyPct = accuracyPct,
            blueprintMode = paper.blueprintLabel,
            autoSubmitted = autoSubmitted,
        )

        val subjectStats = computeSubjectStats(answerEntities)
        val weakChapters = rankWeakChapters(answerEntities, chapterPredictions, topicPredictions)
        return ScoredMockAttempt(attempt, answerEntities, subjectStats, weakChapters)
    }

    fun computeSubjectStats(answers: List<MockAttemptAnswerEntity>): List<SubjectMockStat> {
        val order = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS)
        return answers.groupBy { it.subject }
            .entries
            .sortedBy { (subj, _) -> order.indexOfFirst { it.equals(subj, ignoreCase = true) }.let { if (it < 0) 99 else it } }
            .map { (subj, rows) ->
                val correct = rows.count { it.isAttempted && it.isCorrect }
                val incorrect = rows.count { it.isAttempted && !it.isCorrect && it.maxMarks > 0 }
                val unattempted = rows.count { !it.isAttempted }
                val attempted = correct + incorrect
                val score = rows.sumOf { it.marksAwarded }
                val maxScore = rows.sumOf { it.maxMarks }
                val acc = if (attempted > 0) (correct * 100.0) / attempted else 0.0
                val timeSec = rows.sumOf { it.timeSpentSec }
                SubjectMockStat(
                    subject = subj,
                    totalQuestions = rows.size,
                    correctCount = correct,
                    incorrectCount = incorrect,
                    unattemptedCount = unattempted,
                    score = score,
                    maxScore = maxScore,
                    accuracyPct = acc,
                    timeSpentSec = timeSec,
                )
            }
    }

    /**
     * Ranks weakest chapters across one or more mock attempts by combining negative marks lost,
     * unattempted misses, and predicted examination appearance probability (high-yield × low accuracy).
     */
    fun rankWeakChapters(
        answers: List<MockAttemptAnswerEntity>,
        chapterPredictions: List<ChapterPredictionEntity> = emptyList(),
        topicPredictions: List<TopicPredictionEntity> = emptyList(),
    ): List<WeakChapterInsight> {
        val chapPredMap = chapterPredictions.associateBy { "${it.subject.lowercase()}|${it.chapterName.lowercase()}" }
        val topicProbByChapter = topicPredictions.groupBy { "${it.subject.lowercase()}|${it.chapterName.lowercase()}" }
            .mapValues { (_, list) -> list.maxOfOrNull { it.appearanceProbability } ?: 0.0 }

        return answers.filter { it.maxMarks > 0 }
            .groupBy { it.subject to it.chapterName }
            .mapNotNull { (key, rows) ->
                val (subj, chap) = key
                val correct = rows.count { it.isAttempted && it.isCorrect }
                val incorrect = rows.count { it.isAttempted && !it.isCorrect }
                val unattempted = rows.count { !it.isAttempted }
                val negLost = rows.filter { it.marksAwarded < 0 }.sumOf { -it.marksAwarded }
                val attempted = correct + incorrect
                val accPct = if (attempted > 0) (correct * 100.0) / attempted else 0.0
                val misses = incorrect + unattempted
                if (misses == 0 && negLost == 0) return@mapNotNull null

                val mapKey = "${subj.lowercase()}|${chap.lowercase()}"
                val chapProb = chapPredMap[mapKey]?.let { cp ->
                    topicProbByChapter[mapKey]?.takeIf { it > 0.0 } ?: (cp.expectedQuestionsPerPaper / 3.0).coerceIn(0.1, 0.95)
                } ?: topicProbByChapter[mapKey] ?: 0.35

                val accuracyGap = (1.0 - (accPct / 100.0)).coerceIn(0.0, 1.0)
                val baseDamage = negLost * 2.5 + incorrect * 2.0 + unattempted * 0.9
                val priority = baseDamage * (0.5 + chapProb) + (chapProb * accuracyGap * 3.0)

                val reason = buildString {
                    if (negLost > 0) append("-$negLost neg marks ($incorrect wrong)")
                    else if (incorrect > 0) append("$incorrect wrong")
                    if (unattempted > 0) {
                        if (isNotEmpty()) append(" • ")
                        append("$unattempted skipped")
                    }
                    if (chapProb > 0.0) {
                        if (isNotEmpty()) append(" • ")
                        append("${(chapProb * 100).roundToInt()}% predicted")
                    }
                }
                WeakChapterInsight(
                    chapterName = chap,
                    subject = subj,
                    totalAttemptedOrSeen = rows.size,
                    correctCount = correct,
                    incorrectCount = incorrect,
                    unattemptedCount = unattempted,
                    negativeMarksLost = negLost,
                    accuracyPct = accPct,
                    predictedProbability = chapProb,
                    priorityScore = priority,
                    reason = reason,
                )
            }
            .sortedByDescending { it.priorityScore }
    }
}
