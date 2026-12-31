package com.example.ml

import com.example.data.db.QuestionEntity
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.seed.NtaPriorCatalog
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Modular, stateless statistical utilities extracted from [PredictionEngine] to keep
 * forecasting logic testable and maintainable.
 *
 * Houses:
 * - Bayesian/Dirichlet smoothing blended with weak NTA blueprint priors ([NtaPriorCatalog])
 * - Gap / recurrence overdue signal
 * - Weightage drift calculation (recent vs older year rates)
 * - Subject-level JEE Main blueprint format split projection (20 MCQ + 5 Numerical per subject)
 */
object WeightageForecaster {

    /**
     * Computes a cold-start-safe Bayesian/Dirichlet smoothed probability blending user-uploaded
     * verified history with a weak NTA chapter-weightage prior.
     *
     * When the user uploads 0–5 papers, the NTA prior prevents overfitting to tiny samples.
     * As `effectiveSampleSize` grows (10+ complete papers across multiple years), user data
     * dominates smoothly because the prior pseudo-count stays small (2.0–2.5).
     */
    fun computeBayesianWithNtaPrior(
        examType: String,
        f: TopicFeatures,
        subjectMeanRate: Double,
        useNtaPriors: Boolean = true,
    ): Double {
        val (priorRate, priorStrength) = NtaPriorCatalog.topicPriorRate(
            examType = examType,
            subject = f.subject,
            chapterName = f.chapterName,
            fallbackSubjectMean = subjectMeanRate,
            useNtaPriors = useNtaPriors,
        )
        // Only apply nonzero prior to non-discontinued active topics
        val nEff = if (f.absenceEligiblePapers <= 0) 0.0 else f.effectiveSampleSize.coerceAtLeast(0.5)
        val effHits = (f.yearWeightedRate * nEff).coerceIn(0.0, nEff)
        val alpha = priorRate * priorStrength + effHits
        val beta = (1.0 - priorRate) * priorStrength + (nEff - effHits)
        return (alpha / (alpha + beta)).coerceIn(0.0, 1.0)
    }

    /**
     * Exponential recency decay rate across independent years, parameterized by [lambda].
     * Higher lambda weights the most recent exam year more heavily.
     */
    fun computeRecencyWeightedRate(
        yearlyRates: List<Pair<Int, Double>>,
        latestYear: Int,
        lambda: Double = 0.38,
    ): Double {
        if (yearlyRates.isEmpty()) return 0.0
        var num = 0.0
        var den = 0.0
        for ((year, rate) in yearlyRates) {
            val age = (latestYear - year).coerceAtLeast(0).toDouble()
            val w = exp(-lambda * age)
            num += w * rate
            den += w
        }
        return (num / den.coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
    }

    /**
     * Quantifies a cyclic "overdue for reappearance" signal in `[0, 1]`.
     * High when a historically recurring topic (`yearWeightedRate >= 0.40`) has been absent
     * for 1–2 years relative to its average gap.
     */
    fun computeRecurrenceGapSignal(f: TopicFeatures): Double {
        if (f.totalYearsAvailable < 2 || f.yearWeightedRate < 0.35 || f.lastSeenYear <= 0) return 0.0
        val gap = (f.latestAvailableYear - f.lastSeenYear).coerceAtLeast(0)
        return when {
            gap == 0 -> 0.0 // Appeared last year
            gap == 1 && f.completeYearsSeen >= 2 -> 0.65 * f.yearWeightedRate
            gap >= 2 && f.completeYearsSeen >= 2 -> (0.85 * f.yearWeightedRate).coerceIn(0.0, 1.0)
            else -> 0.0
        }
    }

    /**
     * Summarizes year-over-year weightage drift for display ("Rising", "Stable", "Declining", "Gap return").
     */
    fun classifyTrend(f: TopicFeatures): String {
        val gapYears = if (f.lastSeenYear > 0) (f.latestAvailableYear - f.lastSeenYear).coerceAtLeast(0) else 0
        return when {
            f.totalYearsAvailable < 2 -> "Limited history"
            gapYears >= 2 && f.completeYearsSeen >= 2 -> "Gap return"
            f.trendSlope >= 0.08 -> "Rising"
            f.trendSlope <= -0.08 -> "Declining"
            else -> "Stable"
        }
    }

    /**
     * Builds the cold-start topic priority ranking purely from [NtaPriorCatalog] blueprint metadata
     * when the user has 0 verified papers uploaded (strictly labeled as prior metadata, NEVER
     * claiming historical backtest accuracy).
     */
    fun buildColdStartPriorSummary(
        examType: String,
        syllabus: List<SyllabusTopicEntity>,
    ): List<Pair<SyllabusTopicEntity, NtaPriorCatalog.ChapterPrior>> =
        syllabus.mapNotNull { t ->
            val prior = NtaPriorCatalog.priorFor(examType, t.subject, t.chapterName)
            prior?.let { t to it }
        }.sortedByDescending { it.second.priorAppearanceRate }

    /**
     * Computes subject-level format & difficulty distribution blueprint combining user uploads
     * with the official JEE Main 2025/2026 structure (25P + 25C + 25M: 20 MCQ + 5 Numerical each).
     */
    fun predictSubjectFormatCounts(
        examType: String,
        subject: String,
        verifiedQuestions: List<QuestionEntity>,
        targetQuestionsForSubject: Int,
    ): Pair<Int, Int> {
        val subjQs = verifiedQuestions.filter {
            it.subject.equals(subject, ignoreCase = true) && it.isVerified && !it.isUnreadable && !it.isDuplicate
        }
        val officialSplit = NtaPriorCatalog.jeeMain2025BlueprintSplits()
            .firstOrNull { it.subject.equals(subject, ignoreCase = true) }

        val numShare = when {
            examType == com.example.data.db.ExamTypes.JEE_MAIN && officialSplit != null && subjQs.size < 20 -> {
                officialSplit.numericalCount.toDouble() / officialSplit.totalQuestions.toDouble()
            }
            subjQs.size >= 10 -> {
                subjQs.count { it.questionType.contains("Numerical", ignoreCase = true) }.toDouble() / subjQs.size.toDouble()
            }
            officialSplit != null -> officialSplit.numericalCount.toDouble() / officialSplit.totalQuestions.toDouble()
            else -> 0.0
        }
        val numCount = (targetQuestionsForSubject * numShare).roundToIntClamped(0, targetQuestionsForSubject)
        return (targetQuestionsForSubject - numCount) to numCount
    }

    private fun Double.roundToIntClamped(minVal: Int, maxVal: Int): Int =
        kotlin.math.round(this).toInt().coerceIn(minVal, maxVal)

    /**
     * Computes standard deviation of a numeric sample safely (returns 0.0 for n < 2).
     */
    fun sampleStdDev(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val sumSq = values.sumOf { (it - mean) * (it - mean) }
        return sqrt(sumSq / max(1, values.size - 1))
    }

    /**
     * Checks if a topic's original question mapped via lineage forward to [targetTopicId] was
     * active in [paperYear]. Prevents renamed topics from losing predecessor historical evidence.
     */
    fun questionMatchesLineage(
        q: QuestionEntity,
        paper: UploadedPaperEntity,
        targetTopicId: String,
        syllabusById: Map<String, SyllabusTopicEntity>,
        renameForward: Map<String, SyllabusTopicEntity>,
        forecastTargetYear: Int?,
    ): Boolean {
        val pri = syllabusById[q.topicId.trim()]
        val sec = q.secondaryTopicId?.trim()?.let { syllabusById[it] }
        val priOk = pri != null &&
            PredictionEngine.isTopicActiveForYear(pri, paper.year) &&
            PredictionEngine.resolveLineageTopicId(pri.id, syllabusById, renameForward, paper.year, forecastTargetYear) == targetTopicId
        val secOk = sec != null &&
            PredictionEngine.isTopicActiveForYear(sec, paper.year) &&
            PredictionEngine.resolveLineageTopicId(sec.id, syllabusById, renameForward, paper.year, forecastTargetYear) == targetTopicId
        return priOk || secOk
    }
}
