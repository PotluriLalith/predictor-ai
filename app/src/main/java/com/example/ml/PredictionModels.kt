package com.example.ml

import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.TopicPredictionEntity

object ModelNames {
    const val BASELINE_SUBJECT_PRIOR = "Subject-Mean Prior"
    const val BASELINE_RANDOM = BASELINE_SUBJECT_PRIOR // compatibility alias
    const val BASELINE_FREQ = "Historical Frequency"
    const val BASELINE_RECENT = "Recent-Year Frequency"
    const val RECENCY_DECAY = "Recency-Weighted Decay"
    const val BAYESIAN_BETA = "Bayesian Beta-Binomial"
    const val LOGISTIC_ML = "Logistic Regression (L2)"
    const val ENSEMBLE_HYBRID = "Validated Hybrid Ensemble"
    const val NESTED_SELECTED_PIPELINE = "Nested Selected Pipeline"

    val TOGGLEABLE_MODELS = listOf(
        RECENCY_DECAY,
        BAYESIAN_BETA,
        LOGISTIC_ML,
    )
}

data class TopicFeatures(
    val topicId: String,
    val subject: String,
    val chapterName: String,
    val topicName: String,
    val historicalRate: Double,
    val recentYearRate: Double,
    val recencyWeightedRate: Double,
    val trendSlope: Double,
    val appearedLastYear: Double,
    val gapYearsNormalized: Double,
    val shiftConsistency: Double,
    val avgQuestionsWhenPresent: Double,
    val allocatedQuestionCount: Double = 0.0,
    val multiConceptShare: Double,
    val samplePapers: Int,
    val effectiveSampleSize: Double = 0.0,
    val totalOccurrences: Int,
    val papersWithTopic: Int,
    val lastSeenYear: Int,
    val latestAvailableYear: Int,
    val distinctYearsSeen: Int,
    val totalYearsAvailable: Int,
    val intraYearRho: Double = 0.0,
    val yearWeightedRate: Double = historicalRate,
    val paperPooledRate: Double = historicalRate,
    val positiveOnlyPapers: Int = 0,
    val absenceEligiblePapers: Int = samplePapers,
    val completeYearsSeen: Int = distinctYearsSeen,
    val completeOccurrences: Int = totalOccurrences,
    val rhoSensitivityNote: String = "",
    val dominantArchetype: String,
    val dominantDifficulty: String,
)

data class CalibrationBin(
    val rangeLabel: String,
    val meanPredicted: Double,
    val observedFrequency: Double,
    val count: Int,
)

data class CoOccurrencePair(
    val subject: String,
    val topicA: String,
    val topicB: String,
    val coPaperCount: Int,
    val totalPapers: Int,
    val lift: Double,
    val pmi: Double,
)

data class PatternChangeAlert(
    val category: String,
    val subject: String,
    val title: String,
    val detail: String,
    val deltaLabel: String,
    val isSignificant: Boolean,
)

data class DistributionBreakdown(
    val subject: String,
    val easyShare: Double,
    val moderateShare: Double,
    val difficultShare: Double,
    val numericalShare: Double,
    val mcqShare: Double,
    val multiCorrectShare: Double,
    val archetypeCounts: Map<String, Int>,
)

data class FullPredictionBundle(
    val runId: Long,
    val selectedModel: String,
    val ensembleBeatBaseline: Boolean,
    val modelWeights: Map<String, Double>,
    val topicPredictions: List<TopicPredictionEntity>,
    val chapterPredictions: List<ChapterPredictionEntity>,
    val coOccurrences: List<CoOccurrencePair>,
    val patternChanges: List<PatternChangeAlert>,
    val distributions: Map<String, DistributionBreakdown>,
)

data class ModelAggregateMetric(
    val modelName: String,
    val precision: Double,
    val recall: Double,
    val f1Score: Double,
    val macroF1: Double,
    val top5Recall: Double,
    val top5Precision: Double = 0.0,
    val top10Recall: Double,
    val top10Precision: Double = 0.0,
    val top15Recall: Double = 0.0,
    val chapterRecall: Double,
    val brierScore: Double,
    val logLoss: Double,
    val ece: Double,
    val countMae: Double,
    val chapterL1Error: Double,
    val jsSimilarity: Double = 0.0,
    val cosineSimilarity: Double = 0.0,
    val ci90Coverage: Double,
    val sampleSize: Int,
    val isBaseline: Boolean,
)

data class YearlyModelPoint(
    val year: Int,
    val modelName: String,
    val f1Score: Double,
    val brierScore: Double,
    val top10Recall: Double,
)

data class SyllabusVersionSummary(
    val examType: String,
    val totalTopics: Int,
    val activeCount: Int,
    val reducedCount: Int,
    val addedCount: Int,
    val renamedCount: Int,
    val discontinuedCount: Int,
)

data class YearTrendPoint(
    val year: Int,
    val questionCount: Int,
    val easyPct: Double,
    val moderatePct: Double,
    val difficultPct: Double,
    val numericalPct: Double,
)

data class AssistantMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val citations: List<String> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
)

data class ExtractedQuestionDraft(
    val questionNumber: Int,
    val subject: String,
    val chapterName: String,
    val topicId: String,
    val topicName: String,
    val secondaryTopicId: String? = null,
    val isMultiConcept: Boolean = false,
    val questionText: String,
    val questionType: String,
    val archetype: String,
    val options: List<String>,
    val correctAnswer: String,
    val difficulty: String,
    val marks: Int,
    val extractionConfidence: Double,
    val mappingConfidence: Double,
    val pageNumber: Int,
    val hasDiagramRef: Boolean,
    val isDuplicateSuspect: Boolean,
    val duplicateNote: String = "",
    val parseFlags: List<String> = emptyList(),
    val diagramThumbnailPath: String = "",
)

data class PreDetectedMetadata(
    val examType: String,
    val isExamUncertain: Boolean,
    val board: String,
    val year: Int?,
    val isYearUncertain: Boolean,
    val session: String?,
    val shift: String?,
    val paperNumber: String,
    val paperSet: String,
    val streamGroup: String,
    val subjectScope: String,
)

data class ParseDocumentResult(
    val filename: String,
    val sha256Hash: String,
    val fileSizeBytes: Long = 0L,
    val isFileDuplicate: Boolean,
    val duplicateOfPaperLabel: String = "",
    val detectedYear: Int?,
    val detectedSession: String?,
    val detectedShift: String?,
    val detectedExamType: String?,
    val isExamUncertain: Boolean = false,
    val isYearUncertain: Boolean = false,
    val usedOcr: Boolean = false,
    val ocrConfidence: Double? = null,
    val detectedPaperNumber: String = "Paper 1",
    val detectedSet: String = "Set A",
    val detectedStreamGroup: String = "MPC",
    val pageCount: Int,
    val processedPages: Int = pageCount,
    val missingQuestionCount: Int = 0,
    val duplicateQuestionCount: Int = 0,
    val truncatedQuestionCount: Int = 0,
    val ocrMathWarningCount: Int = 0,
    val extractionNote: String,
    val failed: Boolean = false,
    val drafts: List<ExtractedQuestionDraft>,
)

data class BulkProcessingReport(
    val totalUploaded: Int,
    val successfullyProcessed: Int,
    val needsVerification: Int,
    val failed: Int,
    val totalExtractedQuestions: Int,
    val missingQuestions: Int,
    val duplicatePapers: Int,
    val duplicateQuestions: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val details: List<String> = emptyList(),
)
