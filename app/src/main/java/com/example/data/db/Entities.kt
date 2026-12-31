package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object ExamTypes {
    const val JEE_MAIN = "JEE_MAIN"
    const val JEE_ADVANCED = "JEE_ADVANCED"
    const val AP_EAPCET = "AP_EAPCET"
    const val TG_EAPCET = "TG_EAPCET"
    const val AP_INTER_1 = "AP_INTER_1"
    const val AP_INTER_2 = "AP_INTER_2"
    const val TG_INTER_1 = "TG_INTER_1"
    const val TG_INTER_2 = "TG_INTER_2"
    const val CBSE_10 = "CBSE_10"
    const val CBSE_12 = "CBSE_12"
    const val CBSE = "CBSE_12" // backward alias

    val BUILT_IN_IDS = listOf(
        JEE_MAIN,
        JEE_ADVANCED,
        AP_EAPCET,
        TG_EAPCET,
        AP_INTER_1,
        AP_INTER_2,
        TG_INTER_1,
        TG_INTER_2,
        CBSE_10,
        CBSE_12,
    )

    fun displayName(type: String): String = when (type) {
        JEE_MAIN -> "JEE Main"
        JEE_ADVANCED -> "JEE Advanced"
        AP_EAPCET -> "AP EAPCET"
        TG_EAPCET -> "TG EAPCET"
        AP_INTER_1 -> "AP Inter 1st Year"
        AP_INTER_2 -> "AP Inter 2nd Year"
        TG_INTER_1 -> "TG Inter 1st Year"
        TG_INTER_2 -> "TG Inter 2nd Year"
        CBSE_10 -> "CBSE Class 10"
        CBSE_12, "CBSE" -> "CBSE Class 12"
        else -> type.replace('_', ' ')
    }

    fun shortName(type: String): String = when (type) {
        JEE_MAIN -> "JEE Main"
        JEE_ADVANCED -> "JEE Adv"
        AP_EAPCET -> "AP EAPCET"
        TG_EAPCET -> "TG EAPCET"
        AP_INTER_1 -> "AP Inter 1"
        AP_INTER_2 -> "AP Inter 2"
        TG_INTER_1 -> "TG Inter 1"
        TG_INTER_2 -> "TG Inter 2"
        CBSE_10 -> "CBSE 10"
        CBSE_12, "CBSE" -> "CBSE 12"
        else -> type.replace('_', ' ').take(12)
    }

    fun defaultBoard(type: String): String = when (type) {
        JEE_MAIN -> "NTA (National)"
        JEE_ADVANCED -> "IIT (National)"
        AP_EAPCET -> "APSCHE"
        TG_EAPCET -> "TGCHE"
        AP_INTER_1, AP_INTER_2 -> "BIEAP"
        TG_INTER_1, TG_INTER_2 -> "TGBIE"
        CBSE_10, CBSE_12, "CBSE" -> "CBSE (National)"
        else -> "Custom"
    }

    fun isBoardSubjective(type: String): Boolean = when (type) {
        AP_INTER_1, AP_INTER_2, TG_INTER_1, TG_INTER_2, CBSE_10, CBSE_12, "CBSE" -> true
        else -> false
    }
}

object Subjects {
    const val PHYSICS = "Physics"
    const val CHEMISTRY = "Chemistry"
    const val MATHEMATICS = "Mathematics"
    val ALL = listOf(PHYSICS, CHEMISTRY, MATHEMATICS)
}

object SourceTypes {
    const val USER_OFFICIAL_UPLOAD = "USER_OFFICIAL_UPLOAD"
    const val POST_EXAM_EVAL = "POST_EXAM_EVAL"
    const val CURATED_REFERENCE = "CURATED_REFERENCE"
}

object SyllabusStatuses {
    const val ACTIVE = "ACTIVE"
    const val REDUCED = "REDUCED"
    const val ADDED = "ADDED"
    const val RENAMED = "RENAMED"
    const val DISCONTINUED = "DISCONTINUED"
}

object VerificationStatuses {
    const val UPLOADED = "UPLOADED"
    const val PROCESSING = "PROCESSING"
    const val PROCESSED = "PROCESSED"
    const val NEEDS_VERIFICATION = "NEEDS_VERIFICATION"
    const val VERIFIED = "VERIFIED"
    const val FAILED = "FAILED"
    // Backward compatibility aliases
    const val NEEDS_REVIEW = NEEDS_VERIFICATION
    const val FLAGGED = FAILED

    fun displayLabel(status: String): String = when (status) {
        UPLOADED -> "Uploaded"
        PROCESSING -> "Processing"
        PROCESSED -> "Processed"
        NEEDS_VERIFICATION -> "Needs verification"
        VERIFIED -> "Verified"
        FAILED -> "Failed"
        else -> status
    }
}

object DatasetScopes {
    const val VERIFIED_UPLOADED_ONLY = "VERIFIED_UPLOADED_ONLY"
    const val SELECTED_PAPERS = "SELECTED_PAPERS"
    const val EXAM_WITH_REFERENCE = "EXAM_WITH_REFERENCE"
}

@Entity(tableName = "exam_categories")
data class ExamCategoryEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val board: String,
    val isCustom: Boolean = false,
    val defaultMarksPerQuestion: Int = 4,
    val negativeMarksPerWrong: Int = 1,
    val subjectsCsv: String = "Physics,Chemistry,Mathematics",
    val syllabusVersion: String = "Current Official",
    val streamGroup: String = "MPC",
    val paperPatternLabel: String = "Objective MCQ + Numerical",
    val sectionStructure: String = "Sec A: MCQ, Sec B: Numerical",
    val questionFormatsCsv: String = "MCQ,Numerical",
    val defaultQuestionCount: Int = 75,
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun subjectList(): List<String> =
        subjectsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { Subjects.ALL }
}

@Entity(
    tableName = "syllabus_topics",
    indices = [
        Index(value = ["examType", "subject"]),
        Index(value = ["examType", "chapterName"]),
    ],
)
data class SyllabusTopicEntity(
    @PrimaryKey val id: String,
    val examType: String,
    val subject: String,
    val unitName: String,
    val chapterName: String,
    val topicName: String,
    val subtopicName: String,
    val syllabusVersion: String,
    val syllabusStatus: String,
    val effectiveFromYear: Int,
    val discontinuedYear: Int? = null,
    val mappingNote: String = "",
    val keywordsCsv: String = "",
    val officialChapterRef: String = "",
    val conceptTagsCsv: String = "",
    val renamedFromId: String = "",
    val parentTopicCode: String = "",
)

@Entity(
    tableName = "uploaded_papers",
    indices = [
        Index(value = ["examType", "year"]),
        Index(value = ["fileHash"]),
    ],
)
data class UploadedPaperEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val examType: String,
    val board: String = "",
    val year: Int,
    val academicYear: String = "",
    val session: String,
    val shift: String,
    val paperNumber: String = "Paper 1",
    val paperCode: String,
    val paperSet: String = "Set A",
    val groupName: String = "MPC",
    val subjectScope: String = "All",
    val language: String = "English",
    val filename: String,
    val localFilePath: String = "",
    val fileSizeBytes: Long = 0L,
    val fileHash: String,
    val sourceType: String,
    val syllabusVersion: String,
    val verificationStatus: String,
    val pageCount: Int = 1,
    val processedPages: Int = 1,
    val expectedQuestionCount: Int = 0,
    val totalQuestions: Int = 0,
    val missingQuestionCount: Int = 0,
    val duplicateQuestionCount: Int = 0,
    val truncatedQuestionCount: Int = 0,
    val partialCoverageConfirmed: Boolean = false,
    val completenessNote: String = "",
    val missingPagesCsv: String = "",
    val coveredSubjectsCsv: String = "",
    val coveredSectionsCsv: String = "",
    val coveredQuestionRangesCsv: String = "",
    val unknownQuestionRangesCsv: String = "",
    val confirmedTopicIdsCsv: String = "",
    val coverageConfirmedBy: String = "",
    val coverageConfirmedScopeNote: String = "",
    val coverageConfirmedAt: Long = 0L,
    val selectedForPrediction: Boolean = true,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "questions",
    foreignKeys = [
        ForeignKey(
            entity = UploadedPaperEntity::class,
            parentColumns = ["id"],
            childColumns = ["paperId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["paperId"]),
        Index(value = ["examType", "subject", "topicId"]),
        Index(value = ["chapterName"]),
    ],
)
data class QuestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val paperId: Long,
    val examType: String,
    val subject: String,
    val questionNumber: Int,
    val questionText: String,
    val questionType: String,
    val archetype: String,
    val optionsJson: String = "",
    val correctAnswer: String = "",
    val solution: String = "",
    val difficulty: String,
    val conceptualDifficulty: String = "Moderate",
    val calculationDifficulty: String = "Moderate",
    val reasoningSteps: Int = 2,
    val marks: Int = 4,
    val chapterName: String,
    val topicId: String,
    val secondaryTopicId: String? = null,
    val isMultiConcept: Boolean = false,
    val extractionConfidence: Double = 1.0,
    val mappingConfidence: Double = 1.0,
    val pageNumber: Int = 1,
    val isVerified: Boolean = true,
    val isUnreadable: Boolean = false,
    val isDuplicate: Boolean = false,
    val hasDiagramRef: Boolean = false,
    val sourceReference: String = "",
)

@Entity(
    tableName = "prediction_runs",
    indices = [Index(value = ["examType", "createdAt"])],
)
data class PredictionRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val examType: String,
    val targetYear: Int,
    val targetSession: String,
    val syllabusVersion: String,
    val modelVersion: String,
    val selectedModel: String,
    val ensembleBeatBaseline: Boolean,
    val datasetVersion: String,
    val datasetHash: String = "",
    val datasetScope: String = DatasetScopes.VERIFIED_UPLOADED_ONLY,
    val includeReferenceData: Boolean,
    val paperCountUsed: Int,
    val shiftCountUsed: Int,
    val independentYearsUsed: Int = 0,
    val questionCountUsed: Int = 0,
    val yearRangeLabel: String,
    val summaryNote: String,
    val isStale: Boolean = false,
    val calibrationVersion: String = "v2-oof-conformal",
    val modelWeightsJson: String = "{}",
    val trainingPaperIdsCsv: String = "",
    val featureConfigJson: String = "{}",
    val partialPapersExcludedFromAbsence: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "topic_predictions",
    foreignKeys = [
        ForeignKey(
            entity = PredictionRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["predictionRunId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["predictionRunId", "subject"])],
)
data class TopicPredictionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val predictionRunId: Long,
    val topicId: String,
    val subject: String,
    val chapterName: String,
    val topicName: String,
    val subtopicName: String,
    val syllabusStatus: String,
    val appearanceProbability: Double,
    val yearCoverageProbability: Double,
    val yearCoverageAvailable: Boolean = false,
    val expectedQuestionsPerPaper: Double,
    val allocatedQuestionCount: Double = 0.0,
    val expectedRangeLabel: String,
    val expectedMarks: Double = 0.0,
    val lowerCi: Double,
    val upperCi: Double,
    val ciMethodLabel: String = "",
    val historicalRate: Double,
    val recentRate: Double,
    val trendSlope: Double,
    val trendLabel: String,
    val recurrenceGapYears: Int,
    val dominantArchetype: String,
    val dominantDifficulty: String,
    val confidenceLabel: String,
    val evidenceStrength: String,
    val samplePapers: Int,
    val independentYearsCount: Int = 0,
    val sampleOccurrences: Int,
    val appearedYearsCsv: String = "",
    val paperRefsCsv: String = "",
    val explanation: String,
    val isAbstained: Boolean,
    val modelBreakdownJson: String = "",
    val sessionAppearanceProbability: Double = -1.0,
    val sessionCoverageAvailable: Boolean = false,
    val yearCoverageScopeLabel: String = "Appearance across uploaded historical papers — complete examination-year coverage unavailable",
    val sessionModelUsed: Boolean = false,
    val forecastScopeNote: String = "",
    val sessionAtLeastOnceProbability: Double = -1.0,
    val sessionAtLeastOnceAvailable: Boolean = false,
    val sessionAtLeastOnceLow: Double = -1.0,
    val sessionAtLeastOnceHigh: Double = -1.0,
    val completeOccurrences: Int = 0,
    val partialPositivePapers: Int = 0,
    val rhoSensitivitySummary: String = "",
)

@Entity(
    tableName = "chapter_predictions",
    foreignKeys = [
        ForeignKey(
            entity = PredictionRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["predictionRunId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["predictionRunId", "subject"])],
)
data class ChapterPredictionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val predictionRunId: Long,
    val subject: String,
    val chapterName: String,
    val syllabusStatus: String,
    val appearanceProbability: Double,
    val expectedQuestionsPerPaper: Double,
    val expectedRangeLabel: String,
    val expectedMarks: Double = 0.0,
    val expectedMarksRange: String = "0",
    val historicalRate: Double,
    val recentRate: Double,
    val trendLabel: String,
    val confidenceLabel: String,
    val samplePapers: Int,
    val independentYearsCount: Int = 0,
    val totalOccurrences: Int,
    val directChapterProb: Double = 0.0,
    val forecastSource: String = "Direct Chapter Model",
    val appearedYearsCsv: String = "",
    val paperRefsCsv: String = "",
)

@Entity(
    tableName = "backtest_runs",
    indices = [Index(value = ["examType", "createdAt"])],
)
data class BacktestRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val examType: String,
    val modelVersion: String,
    val evaluationMode: String,
    val heldOutYearsCsv: String,
    val testPaperCount: Int,
    val testShiftCount: Int,
    val selectedModel: String,
    val baselineComparisonNote: String,
    val calibrationBinsJson: String,
    val limitationsNote: String,
    val datasetVersion: String,
    val empiricalCoverage90: Double = -1.0,
    val coverageWilsonLow: Double = -1.0,
    val coverageWilsonHigh: Double = -1.0,
    val coverageSampleCount: Int = 0,
    val residualCalibrationNote: String = "",
    val coverageCiMethod: String = "Year-block bootstrap (95%)",
    val exactDuplicateRecurrenceCount: Int = 0,
    val nearDuplicateRecurrenceCount: Int = 0,
    val metricAggregationMode: String = "MACRO_YEAR",
    val microBrierScore: Double = -1.0,
    val macroBrierScore: Double = -1.0,
    val outerCoverageTarget: String = "Individual-paper binary outcome",
    val excludedIncompleteTestPapers: Int = 0,
    val partialTestPositiveOnlyCount: Int = 0,
    val genuineExactRepeatCount: Int = 0,
    val empiricalRhoEstimate: Double = -1.0,
    val jsSimilarity: Double = -1.0,
    val cosineSimilarity: Double = -1.0,
    val top15Recall: Double = -1.0,
    val baselineLiftPct: Double = 0.0,
    val confidenceTier: String = "Low",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "backtest_metrics",
    foreignKeys = [
        ForeignKey(
            entity = BacktestRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["backtestRunId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["backtestRunId"])],
)
data class BacktestMetricEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val backtestRunId: Long,
    val modelName: String,
    val heldOutYear: Int,
    val subject: String,
    val precision: Double,
    val recall: Double,
    val f1Score: Double,
    val macroF1: Double,
    val top5Recall: Double = 0.0,
    val top5Precision: Double = 0.0,
    val top10Recall: Double,
    val top10Precision: Double = 0.0,
    val chapterRecall: Double,
    val brierScore: Double,
    val logLoss: Double,
    val ece: Double,
    val countMae: Double,
    val chapterL1Error: Double,
    val ci90Coverage: Double,
    val sampleSize: Int,
    val macroBrierScore: Double = -1.0,
    val microBrierScore: Double = -1.0,
    val macroRecall10: Double = -1.0,
    val microRecall10: Double = -1.0,
)

@Entity(
    tableName = "generated_papers",
    indices = [Index(value = ["examType", "createdAt"])],
)
data class GeneratedPaperEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val examType: String,
    val targetYear: Int,
    val targetSession: String,
    val subjectScope: String,
    val difficultyPreference: String,
    val questionCount: Int,
    val blueprintLabel: String,
    val syllabusVersion: String,
    val disclaimer: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "generated_questions",
    foreignKeys = [
        ForeignKey(
            entity = GeneratedPaperEntity::class,
            parentColumns = ["id"],
            childColumns = ["paperId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["paperId"])],
)
data class GeneratedQuestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val paperId: Long,
    val questionNumber: Int,
    val subject: String,
    val chapterName: String,
    val topicId: String,
    val topicName: String,
    val questionType: String,
    val archetype: String,
    val difficulty: String,
    val marks: Int,
    val negativeMarks: Int,
    val questionText: String,
    val optionsJson: String,
    val correctAnswer: String,
    val solution: String,
    val supportingProbability: Double,
    val confidenceLabel: String,
    val historicalEvidence: String,
    val sourcePaperRefs: String,
    val originLabel: String,
    val isAiVariation: Boolean = false,
    val originalSlotJson: String = "",
)

@Entity(
    tableName = "mock_attempts",
    indices = [
        Index(value = ["examType", "completedAt"]),
        Index(value = ["paperId"]),
    ],
)
data class MockAttemptEntity(
    @PrimaryKey(autoGenerate = true) val attemptId: Long = 0L,
    val paperId: Long = 0L,
    val paperTitle: String,
    val examType: String,
    val startedAt: Long,
    val completedAt: Long,
    val durationSec: Int,
    val totalScore: Int,
    val maxScore: Int,
    val physicsScore: Int,
    val chemistryScore: Int,
    val mathsScore: Int,
    val correctCount: Int = 0,
    val incorrectCount: Int = 0,
    val unattemptedCount: Int = 0,
    val accuracyPct: Double,
    val blueprintMode: String,
    val autoSubmitted: Boolean = false,
)

@Entity(
    tableName = "mock_attempt_answers",
    foreignKeys = [
        ForeignKey(
            entity = MockAttemptEntity::class,
            parentColumns = ["attemptId"],
            childColumns = ["attemptId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["attemptId"]),
        Index(value = ["subject", "chapterName"]),
    ],
)
data class MockAttemptAnswerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val attemptId: Long,
    val questionNumber: Int,
    val subject: String,
    val chapterName: String,
    val topicId: String,
    val topicName: String = "",
    val questionType: String,
    val questionText: String = "",
    val optionsJson: String = "",
    val selectedResponse: String = "",
    val correctAnswer: String,
    val solution: String = "",
    val isAttempted: Boolean = false,
    val isCorrect: Boolean = false,
    val marksAwarded: Int = 0,
    val maxMarks: Int = 4,
    val timeSpentSec: Int = 0,
    val paletteStatus: String = "NOT_VISITED",
    val isAiVariation: Boolean = false,
    val sourcePaperRefs: String = "",
)

@Entity(
    tableName = "post_exam_evaluations",
    indices = [Index(value = ["examType", "createdAt"])],
)
data class PostExamEvaluationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val paperId: Long,
    val predictionRunId: Long,
    val examType: String,
    val year: Int,
    val session: String,
    val shift: String,
    val totalActualQuestions: Int,
    val matchedTopicHits: Int,
    val missedTopicCount: Int,
    val topicRecall: Double,
    val chapterWeightageMae: Double,
    val difficultyMatchRate: Double,
    val archetypeMatchRate: Double,
    val missedTopicsCsv: String,
    val hitTopicsCsv: String,
    val summaryText: String,
    val promotedToTraining: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)
