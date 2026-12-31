package com.example.ml

import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.TopicPredictionEntity
import com.example.data.db.UploadedPaperEntity
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object PredictionEngine {

    const val MODEL_VERSION = "v8.0-nta-prior-js-v10"
    const val CALIBRATION_VERSION = "v5-expanding-conformal-n9"

    /** Sentinel indicating a probability or year coverage value cannot be estimated honestly. */
    const val NOT_AVAILABLE = -1.0

    // Strict support thresholds for L2 Logistic Regression (prevents tiny/correlated overfit models)
    private const val MIN_LOGISTIC_SAMPLES = 40
    private const val MIN_LOGISTIC_TRANSITION_YEARS = 3
    private const val MIN_LOGISTIC_CLASS_COUNT = 8
    private const val MIN_LOGISTIC_CLASS_YEARS = 2

    // Sensitivity analysis grid for within-year shift correlation (no single magic rho claimed calibrated)
    val RHO_SENSITIVITY_GRID = listOf(0.0, 0.25, 0.50, 0.75)
    private const val CONSERVATIVE_CI_RHO = 0.50

    data class LogisticModelWeights(
        val bias: Double,
        val weights: DoubleArray,
        val means: DoubleArray,
        val stds: DoubleArray,
        val fisherInvDiag: DoubleArray,
        val trainedSamples: Int,
        val isTrained: Boolean,
        val converged: Boolean = false,
        val priorCorrectionApplied: Double = 0.0,
        val plattA: Double = 1.0,
        val plattB: Double = 0.0,
        val plattCalibrated: Boolean = false,
        val statusReason: String = "Untrained",
    )

    data class ModelInterval(
        val lower: Double,
        val upper: Double,
        val methodLabel: String,
    )

    fun sigmoid(x: Double): Double {
        val clamped = x.coerceIn(-25.0, 25.0)
        return 1.0 / (1.0 + exp(-clamped))
    }

    private fun logit(p: Double): Double {
        val c = p.coerceIn(1e-5, 1.0 - 1e-5)
        return ln(c / (1.0 - c))
    }

    /**
     * Strict temporal syllabus eligibility check delegated to [SyllabusLineageResolver].
     */
    fun isTopicActiveForYear(topic: SyllabusTopicEntity, targetYear: Int): Boolean =
        SyllabusLineageResolver.isTopicActiveForYear(topic, targetYear)

    enum class SubjectScopeState { CONFIRMED_SINGLE, CONFIRMED_ALL, UNKNOWN }

    fun classifySubjectScope(paper: UploadedPaperEntity): SubjectScopeState =
        when (SyllabusLineageResolver.classifySubjectScope(paper)) {
            SyllabusLineageResolver.SubjectScopeState.UNKNOWN -> SubjectScopeState.UNKNOWN
            SyllabusLineageResolver.SubjectScopeState.CONFIRMED_ALL -> SubjectScopeState.CONFIRMED_ALL
            SyllabusLineageResolver.SubjectScopeState.CONFIRMED_SINGLE -> SubjectScopeState.CONFIRMED_SINGLE
        }

    fun paperCoversSubject(paper: UploadedPaperEntity, subject: String): Boolean =
        SyllabusLineageResolver.paperCoversSubject(paper, subject)

    fun isPaperStrictlyBeforeTarget(
        paper: UploadedPaperEntity,
        targetYear: Int,
        targetSession: String = "",
    ): Boolean = SyllabusLineageResolver.isPaperStrictlyBeforeTarget(paper, targetYear, targetSession)

    internal fun parseQuestionRanges(csv: String): List<IntRange> =
        SyllabusLineageResolver.parseQuestionRanges(csv)

    internal fun coveredRangesValidForPaper(paper: UploadedPaperEntity): Boolean =
        SyllabusLineageResolver.coveredRangesValidForPaper(paper)

    fun resolveLineageTopicId(
        rawTopicId: String,
        syllabusById: Map<String, SyllabusTopicEntity>,
        renamedToByOldId: Map<String, SyllabusTopicEntity>,
        paperYear: Int? = null,
        forecastTargetYear: Int? = null,
    ): String = SyllabusLineageResolver.resolveLineageTopicId(
        rawTopicId, syllabusById, renamedToByOldId, paperYear, forecastTargetYear,
    )

    private fun buildRenameForwardMap(syllabus: List<SyllabusTopicEntity>): Map<String, SyllabusTopicEntity> =
        SyllabusLineageResolver.buildRenameForwardMap(syllabus)

    fun isPaperStructurallyIncomplete(paper: UploadedPaperEntity): Boolean =
        SyllabusLineageResolver.isPaperStructurallyIncomplete(paper)

    fun isPaperEligibleForTopic(paper: UploadedPaperEntity, topic: SyllabusTopicEntity): Boolean =
        SyllabusLineageResolver.isPaperEligibleForTopic(paper, topic)

    fun hasUnresolvedQuestions(paperQuestions: List<QuestionEntity>): Boolean =
        SyllabusLineageResolver.hasUnresolvedQuestions(paperQuestions)

    fun isPaperCompleteWithQuestions(
        paper: UploadedPaperEntity,
        paperQuestions: List<QuestionEntity>,
    ): Boolean = SyllabusLineageResolver.isPaperCompleteWithQuestions(paper, paperQuestions)

    fun isPaperEligibleForAbsence(
        paper: UploadedPaperEntity,
        topic: SyllabusTopicEntity,
        paperQuestions: List<QuestionEntity>? = null,
    ): Boolean = SyllabusLineageResolver.isPaperEligibleForAbsence(paper, topic, paperQuestions)

    fun isPaperEligibleForChapter(
        paper: UploadedPaperEntity,
        subject: String,
        chapterTopics: List<SyllabusTopicEntity>,
    ): Boolean = SyllabusLineageResolver.isPaperEligibleForChapter(paper, subject, chapterTopics)

    fun isPaperEligibleForChapterAbsence(
        paper: UploadedPaperEntity,
        subject: String,
        chapterTopics: List<SyllabusTopicEntity>,
        paperQuestions: List<QuestionEntity>? = null,
    ): Boolean = SyllabusLineageResolver.isPaperEligibleForChapterAbsence(paper, subject, chapterTopics, paperQuestions)

    fun computeEffectiveSampleSize(
        papers: List<UploadedPaperEntity>,
        rho: Double = CONSERVATIVE_CI_RHO,
    ): Double = TopicAllocationEngine.computeEffectiveSampleSize(papers, rho)

    fun computeRhoSensitivitySummary(papers: List<UploadedPaperEntity>): String =
        TopicAllocationEngine.computeRhoSensitivitySummary(papers)

    fun estimateWithinYearCorrelation(
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        syllabus: List<SyllabusTopicEntity>,
        targetYear: Int? = null,
    ): Pair<Double?, String> = TopicAllocationEngine.estimateWithinYearCorrelation(papers, questions, syllabus, targetYear)

    fun estimateCorrelatedAtLeastOnce(
        p: Double,
        nShifts: Int,
        rho: Double,
        nEff: Double = 3.0,
    ): Triple<Double, Double, Double> = TopicAllocationEngine.estimateCorrelatedAtLeastOnce(p, nShifts, rho, nEff)

    fun computeRhoSensitivityProbabilities(
        papers: List<UploadedPaperEntity>,
        yearWeightedRate: Double,
        subjectMeanRate: Double,
        priorStrength: Double = 3.0,
    ): String = TopicAllocationEngine.computeRhoSensitivityProbabilities(papers, yearWeightedRate, subjectMeanRate, priorStrength)

    fun computeTopicFeatures(
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        recencyLambda: Double = 0.28,
        forecastTargetYear: Int? = null,
        assumedRho: Double = CONSERVATIVE_CI_RHO,
    ): List<TopicFeatures> {
        val validPaperIds = papers.map { it.id }.toSet()
        val paperById = papers.associateBy { it.id }
        val allQuestionsByPaper = questions.filter { it.paperId in validPaperIds }.groupBy { it.paperId }
        val usableQuestions = questions.filter {
            it.paperId in validPaperIds && it.isVerified && !it.isUnreadable && !it.isDuplicate
        }

        val syllabusById = syllabus.associateBy { it.id }
        val renameForward = buildRenameForwardMap(syllabus)
        val byTopicPresence = mutableMapOf<String, MutableList<QuestionEntity>>()
        val allocatedWeightByTopicAndPaper = mutableMapOf<Pair<String, Long>, Double>()

        for (q in usableQuestions) {
            val paperYear = paperById[q.paperId]?.year
            val pri = resolveLineageTopicId(q.topicId, syllabusById, renameForward, paperYear, forecastTargetYear)
            val sec = q.secondaryTopicId
                ?.let { resolveLineageTopicId(it, syllabusById, renameForward, paperYear, forecastTargetYear) }
                ?.takeIf { it.isNotEmpty() && it != pri }
            val hasPrimary = pri.isNotEmpty()

            if (hasPrimary && sec != null) {
                byTopicPresence.getOrPut(pri) { mutableListOf() }.add(q)
                byTopicPresence.getOrPut(sec) { mutableListOf() }.add(q)
                allocatedWeightByTopicAndPaper[pri to q.paperId] = (allocatedWeightByTopicAndPaper[pri to q.paperId] ?: 0.0) + 0.5
                allocatedWeightByTopicAndPaper[sec to q.paperId] = (allocatedWeightByTopicAndPaper[sec to q.paperId] ?: 0.0) + 0.5
            } else if (hasPrimary) {
                byTopicPresence.getOrPut(pri) { mutableListOf() }.add(q)
                allocatedWeightByTopicAndPaper[pri to q.paperId] = (allocatedWeightByTopicAndPaper[pri to q.paperId] ?: 0.0) + 1.0
            } else if (sec != null) {
                byTopicPresence.getOrPut(sec) { mutableListOf() }.add(q)
                allocatedWeightByTopicAndPaper[sec to q.paperId] = (allocatedWeightByTopicAndPaper[sec to q.paperId] ?: 0.0) + 1.0
            }
        }

        return syllabus.map { topic ->
            // STRICT ABSENCE ELIGIBILITY: requires structural completeness AND zero unresolved questions!
            val absenceEligiblePapers = papers.filter {
                isPaperEligibleForAbsence(it, topic, allQuestionsByPaper[it.id].orEmpty())
            }
            val absenceEligibleIds = absenceEligiblePapers.map { it.id }.toSet()
            val absenceEligibleCount = absenceEligiblePapers.size

            // Positive evidence from verified questions (separating complete vs partial-only papers).
            // If a question resolved forward via forecast-year-aware lineage from a renamed predecessor
            // active in p.year, keep it as valid evidence instead of dropping it via topic.effectiveFromYear.
            val allTopicQs = byTopicPresence[topic.id].orEmpty().filter { q ->
                val p = paperById[q.paperId] ?: return@filter false
                if (!paperCoversSubject(p, topic.subject)) return@filter false
                if (isTopicActiveForYear(topic, p.year)) return@filter true
                val origPrimary = syllabusById[q.topicId.trim()]
                val origSecondary = q.secondaryTopicId?.trim()?.let { syllabusById[it] }
                val primaryMatches = origPrimary != null &&
                    isTopicActiveForYear(origPrimary, p.year) &&
                    resolveLineageTopicId(origPrimary.id, syllabusById, renameForward, p.year, forecastTargetYear) == topic.id
                val secondaryMatches = origSecondary != null &&
                    isTopicActiveForYear(origSecondary, p.year) &&
                    resolveLineageTopicId(origSecondary.id, syllabusById, renameForward, p.year, forecastTargetYear) == topic.id
                primaryMatches || secondaryMatches
            }
            val completeTopicQs = allTopicQs.filter { it.paperId in absenceEligibleIds }
            val papersWithTopicCompleteIds = completeTopicQs.map { it.paperId }.toSet()
            val allHitPaperIds = allTopicQs.map { it.paperId }.toSet()
            val positiveOnlyPapersCount = (allHitPaperIds - absenceEligibleIds).size

            val eligibleYears = absenceEligiblePapers.map { it.year }.distinct().sorted()
            val latestEligibleYear = eligibleYears.maxOrNull() ?: papers.maxOfOrNull { it.year } ?: 2025
            val totalEligibleYears = eligibleYears.size

            val nEff = computeEffectiveSampleSize(absenceEligiblePapers, assumedRho)
            val sensitivityNote = computeRhoSensitivitySummary(absenceEligiblePapers)

            // Pooled paper rate (diagnostic only — shift-imbalance prone)
            val paperPooledRate = if (absenceEligibleCount > 0) {
                papersWithTopicCompleteIds.size.toDouble() / absenceEligibleCount.toDouble()
            } else 0.0

            // YEAR-AWARE equal-weight rate: every eligible year contributes equally regardless of shift count!
            val yearlyRates: List<Pair<Int, Double>> = eligibleYears.map { y ->
                val yPapers = absenceEligiblePapers.filter { it.year == y }
                val yHits = yPapers.count { it.id in papersWithTopicCompleteIds }
                y to (yHits.toDouble() / yPapers.size.toDouble())
            }
            val yearWeightedRate = if (yearlyRates.isNotEmpty()) {
                yearlyRates.map { it.second }.average().coerceIn(0.0, 1.0)
            } else 0.0

            // Latest eligible year rate
            val recentYearRate = yearlyRates.lastOrNull()?.second ?: yearWeightedRate

            // Recency-weighted YEAR-LEVEL rate: exp(-lambda * age_years) applied to each year's rate r_y
            val recencyWeightedRate = if (yearlyRates.isNotEmpty()) {
                var num = 0.0
                var den = 0.0
                for ((y, ry) in yearlyRates) {
                    val w = exp(-recencyLambda * (latestEligibleYear - y).toDouble())
                    num += w * ry
                    den += w
                }
                (num / den.coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
            } else 0.0

            val trendSlope = computeOlsSlope(yearlyRates.map { it.first.toDouble() to it.second })

            val yearsSeen = allHitPaperIds.mapNotNull { paperById[it]?.year }.distinct().sorted()
            val lastSeenYear = yearsSeen.maxOrNull() ?: 0
            val appearedLastYear = if (absenceEligibleCount > 0 && lastSeenYear == latestEligibleYear) 1.0 else 0.0
            val gapYears = if (lastSeenYear > 0) (latestEligibleYear - lastSeenYear).coerceAtLeast(0) else max(1, totalEligibleYears)
            val gapNormalized = (gapYears.toDouble() / max(1, totalEligibleYears).toDouble()).coerceIn(0.0, 1.0)
            val completeYearsSeenCount = papersWithTopicCompleteIds.mapNotNull { paperById[it]?.year }.distinct().size
            val shiftConsistency = if (eligibleYears.isNotEmpty()) {
                completeYearsSeenCount.toDouble() / eligibleYears.size.toDouble()
            } else 0.0

            val allocatedTotal = papersWithTopicCompleteIds.sumOf { pid ->
                allocatedWeightByTopicAndPaper[topic.id to pid] ?: 0.0
            }
            val avgAllocatedWhenPresent = if (papersWithTopicCompleteIds.isNotEmpty()) {
                allocatedTotal / papersWithTopicCompleteIds.size.toDouble()
            } else 0.0

            val multiConceptShare = if (allTopicQs.isNotEmpty()) {
                allTopicQs.count { it.isMultiConcept }.toDouble() / allTopicQs.size.toDouble()
            } else 0.0

            val dominantArchetype = allTopicQs.groupingBy { it.archetype }.eachCount()
                .maxByOrNull { it.value }?.key ?: "Conceptual MCQ"
            val dominantDifficulty = allTopicQs.groupingBy { it.difficulty }.eachCount()
                .maxByOrNull { it.value }?.key ?: "Moderate"

            TopicFeatures(
                topicId = topic.id,
                subject = topic.subject,
                chapterName = topic.chapterName,
                topicName = topic.topicName,
                historicalRate = yearWeightedRate,
                recentYearRate = recentYearRate,
                recencyWeightedRate = recencyWeightedRate,
                trendSlope = trendSlope,
                appearedLastYear = appearedLastYear,
                gapYearsNormalized = gapNormalized,
                shiftConsistency = shiftConsistency,
                avgQuestionsWhenPresent = avgAllocatedWhenPresent,
                allocatedQuestionCount = allocatedTotal,
                multiConceptShare = multiConceptShare,
                samplePapers = absenceEligibleCount,
                effectiveSampleSize = nEff,
                totalOccurrences = allTopicQs.size,
                papersWithTopic = papersWithTopicCompleteIds.size,
                lastSeenYear = lastSeenYear,
                latestAvailableYear = latestEligibleYear,
                distinctYearsSeen = yearsSeen.size,
                totalYearsAvailable = totalEligibleYears,
                intraYearRho = assumedRho,
                yearWeightedRate = yearWeightedRate,
                paperPooledRate = paperPooledRate,
                positiveOnlyPapers = positiveOnlyPapersCount,
                absenceEligiblePapers = absenceEligibleCount,
                completeYearsSeen = completeYearsSeenCount,
                completeOccurrences = completeTopicQs.size,
                rhoSensitivityNote = sensitivityNote,
                dominantArchetype = dominantArchetype,
                dominantDifficulty = dominantDifficulty,
            )
        }
    }

    private fun computeOlsSlope(points: List<Pair<Double, Double>>): Double {
        if (points.size < 2) return 0.0
        val meanX = points.map { it.first }.average()
        val meanY = points.map { it.second }.average()
        var num = 0.0
        var den = 0.0
        for ((x, y) in points) {
            val dx = x - meanX
            num += dx * (y - meanY)
            den += dx * dx
        }
        return if (den > 1e-9) (num / den).coerceIn(-0.5, 0.5) else 0.0
    }

    private fun rawFeatureVector(f: TopicFeatures): DoubleArray = doubleArrayOf(
        f.yearWeightedRate,
        f.recentYearRate,
        f.recencyWeightedRate,
        f.trendSlope,
        f.appearedLastYear,
        f.shiftConsistency,
        (f.avgQuestionsWhenPresent / 3.0).coerceIn(0.0, 1.0),
    )

    private fun standardize(x: DoubleArray, means: DoubleArray, stds: DoubleArray): DoubleArray {
        return DoubleArray(x.size) { j ->
            val s = stds[j].coerceAtLeast(1e-4)
            ((x[j] - means[j]) / s).coerceIn(-5.0, 5.0)
        }
    }

    /**
     * Trains a standardized, prior-corrected, L2-regularized Logistic Regression model using
     * strictly chronological expanding-window transitions:
     * - Enforces sufficient independent transition years (>=3), samples (>=40), and class balance
     *   (>=8 pos and >=8 neg across >=2 years each).
     * - Excludes incomplete papers from negative labels (`isPaperEligibleForAbsence`).
     * - REJECTS non-converged models (`isTrained = false`).
     * - Applies exact prior-odds offset correction when class weights are used.
     * - Fits training-period out-of-fold Platt scaling when OOF support permits.
     */
    fun trainLogisticRegression(
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        l2Lambda: Double = 0.20,
    ): LogisticModelWeights {
        val dim = 7
        fun untrained(reason: String, samples: Int = 0, converged: Boolean = false) = LogisticModelWeights(
            bias = 0.0,
            weights = DoubleArray(dim),
            means = DoubleArray(dim),
            stds = DoubleArray(dim) { 1.0 },
            fisherInvDiag = DoubleArray(dim) { 1.0 },
            trainedSamples = samples,
            isTrained = false,
            converged = converged,
            statusReason = reason,
        )

        val years = papers.map { it.year }.distinct().sorted()
        if (years.size < MIN_LOGISTIC_TRANSITION_YEARS + 1) {
            return untrained("Need ≥${MIN_LOGISTIC_TRANSITION_YEARS + 1} distinct exam years (have ${years.size}); using Bayesian Beta fallback.")
        }

        val xRawSamples = mutableListOf<DoubleArray>()
        val yLabels = mutableListOf<Double>()
        val sampleYears = mutableListOf<Int>()

        val usableQsByPaper = questions
            .filter { it.isVerified && !it.isUnreadable && !it.isDuplicate }
            .groupBy { it.paperId }

        for (i in 1 until years.size) {
            val testYear = years[i]
            val trainPapers = papers.filter { it.year < testYear }
            val testPapers = papers.filter { it.year == testYear }
            if (trainPapers.isEmpty() || testPapers.isEmpty()) continue

            val activeSyllabus = syllabus.filter { topic ->
                isTopicActiveForYear(topic, testYear) && trainPapers.any { isPaperEligibleForAbsence(it, topic) }
            }
            if (activeSyllabus.isEmpty()) continue

            val features = computeTopicFeatures(activeSyllabus, trainPapers, questions)
            val topicById = activeSyllabus.associateBy { it.id }

            for (tp in testPapers) {
                val presentTopicIds = mutableSetOf<String>()
                for (q in usableQsByPaper[tp.id].orEmpty()) {
                    if (q.topicId.isNotBlank()) presentTopicIds.add(q.topicId)
                    q.secondaryTopicId?.takeIf { it.isNotBlank() }?.let { presentTopicIds.add(it) }
                }
                for (f in features) {
                    val topic = topicById[f.topicId] ?: continue
                    if (f.absenceEligiblePapers == 0) continue
                    val isPresent = f.topicId in presentTopicIds
                    // Never inject a partial paper as a negative (y=0) training label!
                    if (!isPresent && !isPaperEligibleForAbsence(tp, topic)) continue
                    if (!isPaperEligibleForTopic(tp, topic)) continue

                    xRawSamples.add(rawFeatureVector(f))
                    yLabels.add(if (isPresent) 1.0 else 0.0)
                    sampleYears.add(testYear)
                }
            }
        }

        val distinctTransitionYears = sampleYears.distinct().size
        val posCount = yLabels.count { it >= 0.5 }
        val negCount = yLabels.size - posCount
        val posYears = sampleYears.indices.filter { yLabels[it] >= 0.5 }.map { sampleYears[it] }.distinct().size
        val negYears = sampleYears.indices.filter { yLabels[it] < 0.5 }.map { sampleYears[it] }.distinct().size

        if (xRawSamples.size < MIN_LOGISTIC_SAMPLES) {
            return untrained("Insufficient samples (${xRawSamples.size}/$MIN_LOGISTIC_SAMPLES).", xRawSamples.size)
        }
        if (distinctTransitionYears < MIN_LOGISTIC_TRANSITION_YEARS) {
            return untrained("Insufficient transition years ($distinctTransitionYears/$MIN_LOGISTIC_TRANSITION_YEARS).", xRawSamples.size)
        }
        if (posCount < MIN_LOGISTIC_CLASS_COUNT || negCount < MIN_LOGISTIC_CLASS_COUNT ||
            posYears < MIN_LOGISTIC_CLASS_YEARS || negYears < MIN_LOGISTIC_CLASS_YEARS
        ) {
            return untrained("Insufficient class support (+$posCount/${posYears}y, -$negCount/${negYears}y).", xRawSamples.size)
        }

        // STRICT EXPANDING-WINDOW FORWARD-CHAINING OUT-OF-FOLD CALIBRATION:
        // Zero preprocessing leakage & zero future-year leakage!
        // For each held-out transition year `holdY`:
        //   1. Train ONLY on strictly earlier transition years (< holdY).
        //   2. Compute standardization means/stds strictly on those earlier years.
        //   3. Fit logistic solver + prior correction strictly on those earlier years.
        //   4. Predict forward onto `holdY` to produce genuinely out-of-fold logits.
        val oofLogits = mutableListOf<Double>()
        val oofLabels = mutableListOf<Double>()
        val oofYearsUsed = mutableSetOf<Int>()
        val uniqueYears = sampleYears.distinct().sorted()
        if (uniqueYears.size < 3) {
            return untrained(
                "Need ≥3 transition years (≥4 exam years) for forward-chaining OOF calibration; using Bayesian Beta fallback.",
                xRawSamples.size,
            )
        }
        for (yIdx in 1 until uniqueYears.size) {
            val holdY = uniqueYears[yIdx]
            val trIdx = sampleYears.indices.filter { sampleYears[it] < holdY }
            val vaIdx = sampleYears.indices.filter { sampleYears[it] == holdY }
            if (trIdx.size < 16 || vaIdx.isEmpty()) continue
            val subRawX = trIdx.map { xRawSamples[it] }
            val subY = trIdx.map { yLabels[it] }
            val subPos = subY.count { it >= 0.5 }
            val subNeg = subY.size - subPos
            if (subPos < 3 || subNeg < 3) continue

            // Fold-specific preprocessing fitted ONLY on strictly earlier transition years
            val subN = subRawX.size.toDouble()
            val subMeans = DoubleArray(dim) { j -> subRawX.sumOf { it[j] } / subN }
            val subStds = DoubleArray(dim) { j ->
                val v = subRawX.sumOf { (it[j] - subMeans[j]) * (it[j] - subMeans[j]) } / subN
                sqrt(v).coerceAtLeast(1e-3)
            }
            val subXStd = subRawX.map { standardize(it, subMeans, subStds) }
            val subWPos = sqrt(subN / (2.0 * subPos)).coerceIn(0.65, 2.0)
            val subWNeg = sqrt(subN / (2.0 * subNeg)).coerceIn(0.65, 2.0)
            val subFit = fitLogisticSolver(subXStd, subY, subWPos, subWNeg, l2Lambda)
            if (!subFit.converged) continue
            val subBias = subFit.bias - ln(subWPos / subWNeg)

            var addedForYear = false
            for (vi in vaIdx) {
                val xValStd = standardize(xRawSamples[vi], subMeans, subStds)
                var z = subBias
                for (j in 0 until dim) z += subFit.weights[j] * xValStd[j]
                oofLogits.add(z)
                oofLabels.add(yLabels[vi])
                addedForYear = true
            }
            if (addedForYear) oofYearsUsed.add(holdY)
        }

        if (oofLogits.size < 12 || oofYearsUsed.isEmpty()) {
            return untrained(
                "Insufficient forward-chaining OOF calibration support (${oofLogits.size} rows, ${oofYearsUsed.size} yr); using Bayesian Beta fallback.",
                xRawSamples.size,
            )
        }

        val (plattA, plattB, plattOk) = fitPlattScaling(oofLogits, oofLabels)

        // Fit final production coefficients strictly AFTER forward-chaining OOF calibration
        val n = xRawSamples.size.toDouble()
        val means = DoubleArray(dim) { j -> xRawSamples.sumOf { it[j] } / n }
        val stds = DoubleArray(dim) { j ->
            val variance = xRawSamples.sumOf { (it[j] - means[j]) * (it[j] - means[j]) } / n
            sqrt(variance).coerceAtLeast(1e-3)
        }
        val xStd = xRawSamples.map { standardize(it, means, stds) }

        val wPos = sqrt(n / (2.0 * posCount)).coerceIn(0.65, 2.0)
        val wNeg = sqrt(n / (2.0 * negCount)).coerceIn(0.65, 2.0)
        val priorCorrection = ln(wPos / wNeg)

        val fit = fitLogisticSolver(xStd, yLabels, wPos, wNeg, l2Lambda)
        if (!fit.converged) {
            return untrained("Optimizer did not converge; rejected for safety (Bayesian Beta fallback).", xRawSamples.size, converged = false)
        }
        val correctedBias = fit.bias - priorCorrection

        val fisherDiag = DoubleArray(dim) { l2Lambda }
        for (sIdx in xStd.indices) {
            val x = xStd[sIdx]
            var z = correctedBias
            for (j in 0 until dim) z += fit.weights[j] * x[j]
            val p = sigmoid(if (plattOk) plattA * z + plattB else z)
            val info = p * (1.0 - p)
            for (j in 0 until dim) fisherDiag[j] += info * x[j] * x[j]
        }
        val fisherInvDiag = DoubleArray(dim) { j -> (1.0 / fisherDiag[j].coerceAtLeast(1e-3)).coerceAtMost(2.0) }

        return LogisticModelWeights(
            bias = correctedBias,
            weights = fit.weights,
            means = means,
            stds = stds,
            fisherInvDiag = fisherInvDiag,
            trainedSamples = xRawSamples.size,
            isTrained = true,
            converged = true,
            priorCorrectionApplied = priorCorrection,
            plattA = plattA,
            plattB = plattB,
            plattCalibrated = plattOk,
            statusReason = if (plattOk) {
                "Converged + prior-corrected + expanding-window OOF Platt (${oofYearsUsed.size} forward yr)"
            } else {
                "Converged + prior-corrected (forward OOF Platt skipped; n=${oofLogits.size})"
            },
        )
    }

    private data class SolverResult(val bias: Double, val weights: DoubleArray, val converged: Boolean)

    private fun fitLogisticSolver(
        xStd: List<DoubleArray>,
        yLabels: List<Double>,
        wPos: Double,
        wNeg: Double,
        l2Lambda: Double,
    ): SolverResult {
        val dim = xStd.first().size
        val posCount = yLabels.count { it >= 0.5 }
        val negCount = yLabels.size - posCount
        val weightSum = posCount * wPos + negCount * wNeg
        val baseRate = (posCount * wPos / weightSum.coerceAtLeast(1e-9)).coerceIn(0.03, 0.97)
        var bias = logit(baseRate)
        val weights = DoubleArray(dim)
        var lr = 0.25
        var converged = false

        for (epoch in 0 until 260) {
            var gradBias = 0.0
            val gradW = DoubleArray(dim)
            for (sIdx in xStd.indices) {
                val x = xStd[sIdx]
                val y = yLabels[sIdx]
                val sw = if (y >= 0.5) wPos else wNeg
                var z = bias
                for (j in 0 until dim) z += weights[j] * x[j]
                val err = (sigmoid(z) - y) * sw
                gradBias += err
                for (j in 0 until dim) gradW[j] += err * x[j]
            }
            val bStep = lr * (gradBias / weightSum)
            var maxDelta = abs(bStep)
            bias -= bStep
            for (j in 0 until dim) {
                val wStep = lr * ((gradW[j] / weightSum) + l2Lambda * weights[j])
                weights[j] -= wStep
                if (abs(wStep) > maxDelta) maxDelta = abs(wStep)
            }
            if (!bias.isFinite() || weights.any { !it.isFinite() }) {
                return SolverResult(0.0, DoubleArray(dim), converged = false)
            }
            if (maxDelta < 1e-4) {
                converged = true
                break
            }
            if (epoch % 65 == 64) lr *= 0.7
        }
        return SolverResult(bias, weights, converged)
    }

    private fun fitPlattScaling(logits: List<Double>, labels: List<Double>): Triple<Double, Double, Boolean> {
        if (logits.size < 25) return Triple(1.0, 0.0, false)
        val pos = labels.count { it >= 0.5 }
        val neg = labels.size - pos
        if (pos < 4 || neg < 4) return Triple(1.0, 0.0, false)
        var a = 1.0
        var b = 0.0
        var lr = 0.12
        val n = logits.size.toDouble()
        for (epoch in 0 until 120) {
            var gA = 0.0
            var gB = 0.0
            for (i in logits.indices) {
                val p = sigmoid(a * logits[i] + b)
                val err = p - labels[i]
                gA += err * logits[i]
                gB += err
            }
            // Regularize slope gently toward 1.0 to avoid overfitting tiny OOF sets
            val dA = lr * (gA / n + 0.05 * (a - 1.0))
            val dB = lr * (gB / n + 0.02 * b)
            a -= dA
            b -= dB
            if (abs(dA) < 1e-4 && abs(dB) < 1e-4) break
            if (epoch % 40 == 39) lr *= 0.7
        }
        val valid = a.isFinite() && b.isFinite() && a in 0.2..2.5 && b in -2.5..2.5
        return if (valid) Triple(a, b, true) else Triple(1.0, 0.0, false)
    }

    fun predictProbabilityOrNull(
        modelName: String,
        f: TopicFeatures,
        subjectMeanRate: Double,
        logisticModel: LogisticModelWeights? = null,
    ): Double? {
        if (f.absenceEligiblePapers <= 0) return null
        val raw = when (modelName) {
            ModelNames.BASELINE_SUBJECT_PRIOR -> subjectMeanRate.coerceIn(0.05, 0.95)
            ModelNames.BASELINE_FREQ -> {
                // Smoothed year-weighted empirical probability (independent of shift count!)
                val yCount = max(1, f.totalYearsAvailable).toDouble()
                (f.yearWeightedRate * yCount + 0.5) / (yCount + 1.0)
            }
            ModelNames.BASELINE_RECENT -> {
                if (f.totalYearsAvailable <= 1) {
                    f.recentYearRate * 0.6 + subjectMeanRate * 0.4
                } else {
                    f.recentYearRate * 0.75 + f.yearWeightedRate * 0.25
                }
            }
            ModelNames.RECENCY_DECAY -> {
                val priorStrength = 1.2
                val nEffYears = f.totalYearsAvailable.toDouble().coerceAtLeast(1.0)
                val trendAdj = (f.trendSlope * 0.22).coerceIn(-0.08, 0.10)
                ((f.recencyWeightedRate * nEffYears + subjectMeanRate * priorStrength) / (nEffYears + priorStrength)) + trendAdj
            }
            ModelNames.BAYESIAN_BETA -> {
                // Hierarchical year-aware Beta-Binomial posterior using year-level effective sample size
                val priorStrength = 3.0
                val nEff = f.effectiveSampleSize.coerceAtLeast(0.5)
                val effHits = (f.yearWeightedRate * nEff).coerceIn(0.0, nEff)
                val alpha = subjectMeanRate * priorStrength + effHits
                val beta = (1.0 - subjectMeanRate) * priorStrength + (nEff - effHits)
                alpha / (alpha + beta)
            }
            ModelNames.LOGISTIC_ML -> {
                if (logisticModel == null || !logisticModel.isTrained || !logisticModel.converged) return null
                val x = standardize(rawFeatureVector(f), logisticModel.means, logisticModel.stds)
                var z = logisticModel.bias
                for (j in x.indices) z += logisticModel.weights[j] * x[j]
                sigmoid(if (logisticModel.plattCalibrated) logisticModel.plattA * z + logisticModel.plattB else z)
            }
            else -> f.yearWeightedRate
        }
        // Keep unclipped statistical output in [0.0, 1.0]; numerical epsilon belongs ONLY inside log loss.
        return raw.coerceIn(0.0, 1.0)
    }

    fun predictProbabilityForModel(
        modelName: String,
        f: TopicFeatures,
        subjectMeanRate: Double,
        logisticModel: LogisticModelWeights? = null,
    ): Double {
        return predictProbabilityOrNull(modelName, f, subjectMeanRate, logisticModel)
            ?: predictProbabilityOrNull(ModelNames.BAYESIAN_BETA, f, subjectMeanRate, null)
            ?: subjectMeanRate.coerceIn(0.0, 1.0)
    }

    fun computeModelInterval90(
        modelName: String,
        f: TopicFeatures,
        subjectMeanRate: Double,
        pointProb: Double,
        logisticModel: LogisticModelWeights? = null,
        ensembleResidualQ90: Double? = null,
    ): ModelInterval {
        if (f.absenceEligiblePapers <= 0) return ModelInterval(0.0, 0.0, "No coverage-verified papers")
        return when (modelName) {
            ModelNames.BAYESIAN_BETA -> {
                val (lo, hi) = computeCredibleInterval90(f, subjectMeanRate)
                ModelInterval(lo, hi, "Beta 90% CI (conservative rho=0.50; uncalibrated)")
            }
            ModelNames.LOGISTIC_ML -> {
                if (logisticModel == null || !logisticModel.isTrained || !logisticModel.converged) {
                    ModelInterval(0.0, 0.0, "Logistic untrained/non-converged")
                } else {
                    val x = standardize(rawFeatureVector(f), logisticModel.means, logisticModel.stds)
                    var z = logisticModel.bias
                    var varZ = 0.0
                    for (j in x.indices) {
                        z += logisticModel.weights[j] * x[j]
                        varZ += x[j] * x[j] * logisticModel.fisherInvDiag[j]
                    }
                    val zAdj = if (logisticModel.plattCalibrated) logisticModel.plattA * z + logisticModel.plattB else z
                    val slopeScale = if (logisticModel.plattCalibrated) abs(logisticModel.plattA) else 1.0
                    val clusterInflation = sqrt((f.absenceEligiblePapers.toDouble() / f.effectiveSampleSize.coerceAtLeast(1.0)).coerceAtLeast(1.0))
                    val se = (sqrt(varZ.coerceAtLeast(0.02)) * slopeScale * clusterInflation).coerceIn(0.10, 1.8)
                    val lo = sigmoid(zAdj - 1.645 * se).coerceIn(0.0, 1.0)
                    val hi = sigmoid(zAdj + 1.645 * se).coerceIn(lo, 1.0)
                    val calTag = if (logisticModel.plattCalibrated) "Platt+Wald" else "Wald"
                    ModelInterval(lo, hi, "Logistic $calTag 90% PI")
                }
            }
            ModelNames.ENSEMBLE_HYBRID -> {
                if (ensembleResidualQ90 != null && ensembleResidualQ90 > 0.0) {
                    val lo = (pointProb - ensembleResidualQ90).coerceIn(0.0, 1.0)
                    val hi = (pointProb + ensembleResidualQ90).coerceIn(lo, 1.0)
                    ModelInterval(lo, hi, "Cross-fitted split-conformal 90% PI")
                } else {
                    val (bLo, bHi) = computeCredibleInterval90(f, subjectMeanRate)
                    val half = 0.5 * (bHi - bLo)
                    ModelInterval(
                        (pointProb - half).coerceIn(0.0, 1.0),
                        (pointProb + half).coerceIn(pointProb.coerceIn(0.0, 1.0), 1.0),
                        "Fallback uncalibrated spread (insufficient calibration folds)",
                    )
                }
            }
            else -> ModelInterval(pointProb, pointProb, "Point estimate (no CI)")
        }
    }

    fun computeCredibleInterval90(
        f: TopicFeatures,
        subjectMeanRate: Double,
    ): Pair<Double, Double> = TopicAllocationEngine.computeCredibleInterval90(f, subjectMeanRate)

    fun computeBetaPosteriorCi90(alpha: Double, beta: Double): Pair<Double, Double> =
        TopicAllocationEngine.computeBetaPosteriorCi90(alpha, beta)

    fun betaQuantile(p: Double, alpha: Double, beta: Double): Double =
        TopicAllocationEngine.betaQuantile(p, alpha, beta)

    const val YEAR_COVERAGE_UNAVAILABLE_LABEL =
        "Appearance across uploaded historical papers — complete examination-year coverage unavailable"

    fun estimateObservedYearCoverage(f: TopicFeatures): Pair<Boolean, Double> =
        TopicAllocationEngine.estimateObservedYearCoverage(f)

    private fun normalizeSessionToken(raw: String): String {
        val l = raw.lowercase().trim()
        return when {
            l.contains("session 1") || l.contains("jan") || l.contains("phase 1") -> "session_1"
            l.contains("session 2") || l.contains("apr") || l.contains("phase 2") -> "session_2"
            l.contains("paper 1") && !l.contains("2") -> "paper_1"
            l.contains("paper 2") && !l.contains("1") -> "paper_2"
            else -> l.replace(Regex("[^a-z0-9]+"), "_").trim('_')
        }
    }

    fun generatePredictions(
        examType: String,
        targetYear: Int,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        modelWeights: Map<String, Double>,
        selectedModel: String,
        predictionRunId: Long = 0L,
        disabledModels: Set<String> = emptySet(),
        ensembleResidualQ90: Double? = null,
        targetSession: String = "",
        strictLatestSyllabus: Boolean = true,
        useNtaPriors: Boolean = false,
    ): Triple<List<TopicPredictionEntity>, List<ChapterPredictionEntity>, Map<String, DistributionBreakdown>> {
        // HARD chronological cutoff guard: NEVER allow target-year/target-session/future papers
        // to leak into production forecasts even if caller forgets to pre-filter!
        val safePapers = papers.filter { isPaperStrictlyBeforeTarget(it, targetYear, targetSession) }
        val qsByPaper = questions.groupBy { it.paperId }
        val topicById = syllabus.associateBy { it.id }
        val renameForward = buildRenameForwardMap(syllabus)
        val (empiricalRho, rhoStatusNote) = estimateWithinYearCorrelation(safePapers, questions, syllabus, targetYear)
        val effectiveRho = empiricalRho ?: CONSERVATIVE_CI_RHO
        val features = computeTopicFeatures(
            syllabus = syllabus,
            papers = safePapers,
            questions = questions,
            forecastTargetYear = targetYear,
            assumedRho = effectiveRho,
        )
        val activeSubjects = (syllabus.map { it.subject } + questions.map { it.subject })
            .distinct().ifEmpty { Subjects.ALL }

        // P0 fix: restrict subject priors strictly to topics ACTIVE in targetYear!
        val subjectMeans = activeSubjects.associateWith { subj ->
            val subFeatures = features.filter { f ->
                val topic = topicById[f.topicId]
                f.subject == subj && f.absenceEligiblePapers > 0 &&
                    topic != null && isTopicActiveForYear(topic, targetYear)
            }
            if (subFeatures.isNotEmpty()) {
                subFeatures.map { it.yearWeightedRate }.average().coerceIn(0.0, 1.0)
            } else {
                0.25
            }
        }
        val logisticModel = trainLogisticRegression(syllabus, safePapers, questions)

        val targetBp = PaperGenerator.blueprintFor(examType, year = targetYear, session = targetSession)
        val expectedShiftsPerSession = targetBp?.expectedShiftsPerSession ?: 0

        // P1 fix: separate session-specific paper probability (do NOT blend into overall appearanceProbability!)
        val normTargetSession = normalizeSessionToken(targetSession)
        val sessionPapers = if (normTargetSession.isNotBlank() &&
            !targetSession.equals("All", true) &&
            !targetSession.contains("&")
        ) {
            safePapers.filter { normalizeSessionToken(it.session) == normTargetSession }
        } else emptyList()
        val sessionYearsCount = sessionPapers.map { it.year }.distinct().size
        val hasEnoughSessionData = sessionPapers.size >= 3 && sessionYearsCount >= 2
        val sessionFeaturesById = if (hasEnoughSessionData) {
            computeTopicFeatures(
                syllabus = syllabus,
                papers = sessionPapers,
                questions = questions,
                forecastTargetYear = targetYear,
                assumedRho = effectiveRho,
            ).associateBy { it.topicId }
        } else emptyMap()
        val sessionFallbackReason = when {
            normTargetSession.isBlank() || targetSession.equals("All", true) || targetSession.contains("&") ->
                "Overall paper-level model (all sessions); no single target session specified."
            hasEnoughSessionData ->
                "Separate conditional session estimate available using $sessionYearsCount yr(s) / ${sessionPapers.size} paper(s) for '$targetSession' (paper-level probability remains unmodified)."
            else ->
                "Insufficient history for '$targetSession' (${sessionPapers.size} paper(s) / $sessionYearsCount yr); conditional session probability unavailable (fell back to overall paper-level model)."
        }

        val activeWeights = modelWeights
            .filterKeys { it !in disabledModels }
            .filterKeys { k -> k != ModelNames.LOGISTIC_ML || logisticModel.isTrained }
            .filterValues { it > 0.0 }
            .ifEmpty { mapOf(ModelNames.BAYESIAN_BETA to 1.0) }
        val weightSum = activeWeights.values.sum().coerceAtLeast(1e-9)
        val normalizedWeights = activeWeights.mapValues { it.value / weightSum }

        val effectiveSelectedModel = if (selectedModel == ModelNames.LOGISTIC_ML && !logisticModel.isTrained) {
            ModelNames.BAYESIAN_BETA
        } else {
            selectedModel
        }
        val paperById = safePapers.associateBy { it.id }
        val usableQ = questions.filter { paperById.containsKey(it.paperId) && it.isVerified && !it.isUnreadable && !it.isDuplicate }
        val qByTopicId = mutableMapOf<String, MutableList<QuestionEntity>>()
        usableQ.forEach { q ->
            val py = paperById[q.paperId]?.year
            val pri = resolveLineageTopicId(q.topicId, topicById, renameForward, py, targetYear)
            if (pri.isNotBlank()) qByTopicId.getOrPut(pri) { mutableListOf() }.add(q)
            q.secondaryTopicId
                ?.let { resolveLineageTopicId(it, topicById, renameForward, py, targetYear) }
                ?.takeIf { it.isNotBlank() && it != pri }
                ?.let { sec -> qByTopicId.getOrPut(sec) { mutableListOf() }.add(q) }
        }
        val defaultMarks = usableQ.map { it.marks }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 4.0

        val topicPredictions = features.map { f ->
            val topic = topicById[f.topicId]!!
            val activeForYear = if (strictLatestSyllabus) {
                isTopicActiveForYear(topic, targetYear)
            } else {
                true
            }
            val subjMean = subjectMeans[f.subject] ?: 0.25
            val topicQs = qByTopicId[f.topicId].orEmpty().filter { q ->
                val p = paperById[q.paperId] ?: return@filter false
                if (!paperCoversSubject(p, topic.subject)) return@filter false
                isTopicActiveForYear(topic, p.year) ||
                    WeightageForecaster.questionMatchesLineage(q, p, topic.id, topicById, renameForward, targetYear)
            }
            val avgMarks = topicQs.map { it.marks }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: defaultMarks
            val appearedYearsCsv = topicQs.mapNotNull { paperById[it.paperId]?.year }.distinct().sorted().joinToString(", ")
            val paperRefsCsv = topicQs.mapNotNull { q ->
                val p = paperById[q.paperId]
                p?.let { "${it.paperCode} Q${q.questionNumber}" }
            }.distinct().take(6).joinToString(" • ")

            val breakdown = mutableMapOf<String, Double>()
            listOf(
                ModelNames.BASELINE_SUBJECT_PRIOR,
                ModelNames.BASELINE_FREQ,
                ModelNames.BASELINE_RECENT,
                ModelNames.RECENCY_DECAY,
                ModelNames.BAYESIAN_BETA,
                ModelNames.LOGISTIC_ML,
            ).forEach { m ->
                predictProbabilityOrNull(m, f, subjMean, logisticModel)?.let { p ->
                    breakdown[m] = p
                }
            }
            // Optional cold-start NTA blueprint prior smoothing (explicitly gated by useNtaPriors)
            val ntaPriorObj = if (useNtaPriors && activeForYear) {
                com.example.data.seed.NtaPriorCatalog.priorFor(examType, f.subject, f.chapterName)
            } else null
            if (useNtaPriors && ntaPriorObj != null && f.absenceEligiblePapers > 0) {
                breakdown[ModelNames.BAYESIAN_BETA] = WeightageForecaster.computeBayesianWithNtaPrior(
                    examType = examType,
                    f = f,
                    subjectMeanRate = subjMean,
                    useNtaPriors = true,
                )
            }

            val rawSelected = if (effectiveSelectedModel == ModelNames.ENSEMBLE_HYBRID) {
                normalizedWeights.entries.sumOf { (name, w) ->
                    (breakdown[name] ?: subjMean) * w
                }
            } else {
                breakdown[effectiveSelectedModel] ?: breakdown[ModelNames.BAYESIAN_BETA] ?: subjMean
            }

            // Issue 9: Keep raw statistical probability unclipped (no artificial 2% floor / 96% cap).
            val usingColdStartPriorOnly = activeForYear && f.absenceEligiblePapers == 0 && ntaPriorObj != null
            val overallProb = when {
                !activeForYear -> 0.0
                f.absenceEligiblePapers > 0 -> rawSelected.coerceIn(0.0, 1.0)
                usingColdStartPriorOnly -> ntaPriorObj!!.priorAppearanceRate.coerceIn(0.0, 1.0)
                else -> 0.0
            }

            // 1) Overall INDIVIDUAL-PAPER appearance probability (NEVER blended with sessionProb!)
            val appearanceProb = overallProb

            // 2) Conditional INDIVIDUAL-PAPER probability for targetSession (independent!)
            val sf = sessionFeaturesById[f.topicId]
            val sessionCovAvail = activeForYear && sf != null && sf.absenceEligiblePapers >= 2 && sf.totalYearsAvailable >= 2
            val sessionProb = if (sessionCovAvail) {
                val sBayes = predictProbabilityOrNull(ModelNames.BAYESIAN_BETA, sf, subjMean, null) ?: sf.yearWeightedRate
                sBayes.coerceIn(0.0, 1.0)
            } else {
                NOT_AVAILABLE
            }
            val sessionModelApplied = hasEnoughSessionData && sessionCovAvail && sessionProb >= 0.0

            // 3a) Correlated hierarchical Beta-Binomial P(>=1 across fully verified session structure)
            val completeSessionPapersByYear = sessionPapers
                .filter { isPaperEligibleForAbsence(it, topic, qsByPaper[it.id].orEmpty()) }
                .groupBy { it.year }
            val verifiedSessionYears = completeSessionPapersByYear.entries.filter { (yr, list) ->
                PaperGenerator.verifyCompleteYearStructure(
                    examType = examType,
                    year = yr,
                    completePapers = list,
                    requiredSubjectsOverride = listOf(topic.subject),
                    sessionOnly = targetSession,
                ).isComplete
            }
            val sessionFullCoverage = sessionModelApplied &&
                expectedShiftsPerSession > 0 &&
                verifiedSessionYears.size >= 2
            val (sessionAtLeastOnceProb, sessionAtLeastOnceLo, sessionAtLeastOnceHi) = if (sessionFullCoverage && sessionProb >= 0.0) {
                estimateCorrelatedAtLeastOnce(
                    p = sessionProb,
                    nShifts = expectedShiftsPerSession,
                    rho = effectiveRho,
                    nEff = sf.effectiveSampleSize,
                )
            } else {
                Triple(NOT_AVAILABLE, NOT_AVAILABLE, NOT_AVAILABLE)
            }

            // 3b) Complete examination-year coverage verified against EXACT expected session & shift IDs!
            val completePapersByYear = safePapers
                .filter { isPaperEligibleForAbsence(it, topic, qsByPaper[it.id].orEmpty()) }
                .groupBy { it.year }
            val verifiedFullYears = completePapersByYear.entries.filter { (yr, list) ->
                PaperGenerator.verifyCompleteYearStructure(
                    examType = examType,
                    year = yr,
                    completePapers = list,
                    requiredSubjectsOverride = listOf(topic.subject),
                ).isComplete
            }
            val fullYearCoverageEstablished = activeForYear &&
                targetBp != null &&
                f.totalYearsAvailable >= 2 &&
                verifiedFullYears.size >= 2 &&
                verifiedFullYears.size == completePapersByYear.size
            val (yearCovAvail, yearCoverage) = if (fullYearCoverageEstablished) {
                estimateObservedYearCoverage(f)
            } else {
                false to NOT_AVAILABLE
            }
            val yearScopeLabel = when {
                targetBp == null -> "Official $examType $targetYear blueprint unverified — complete-year forecast unavailable"
                yearCovAvail -> "Verified exact exam-year structure (${f.completeYearsSeen}/${f.totalYearsAvailable} complete yrs)"
                else -> "Across uploaded papers only — exact expected sessions/shifts incomplete for full-year forecast"
            }

            val interval = if (activeForYear && f.absenceEligiblePapers > 0) {
                computeModelInterval90(
                    modelName = effectiveSelectedModel,
                    f = f,
                    subjectMeanRate = subjMean,
                    pointProb = appearanceProb,
                    logisticModel = logisticModel,
                    ensembleResidualQ90 = ensembleResidualQ90,
                )
            } else {
                ModelInterval(
                    0.0,
                    0.0,
                    if (!activeForYear) "Excluded from syllabus" else "No coverage-verified papers",
                )
            }

            val expectedPerPaper = when {
                activeForYear && f.absenceEligiblePapers > 0 -> {
                    val conditionalAlloc = if (f.avgQuestionsWhenPresent > 0.0) f.avgQuestionsWhenPresent else 1.0
                    (appearanceProb * conditionalAlloc).coerceIn(0.0, 4.0)
                }
                usingColdStartPriorOnly && ntaPriorObj != null -> ntaPriorObj.expectedQuestionsPerPaper.coerceIn(0.0, 4.0)
                else -> 0.0
            }

            val rangeLabel = when {
                !activeForYear -> "0 (Out)"
                usingColdStartPriorOnly -> if (expectedPerPaper < 1.2) "~1 (prior)" else "~${expectedPerPaper.roundToInt()} (prior)"
                f.absenceEligiblePapers == 0 -> if (f.positiveOnlyPapers > 0) "Seen (partial)" else "—"
                expectedPerPaper < 0.72 -> "0–1"
                expectedPerPaper < 1.25 -> "1"
                expectedPerPaper < 1.85 -> "1–2"
                expectedPerPaper < 2.6 -> "2–3"
                else -> "${expectedPerPaper.roundToInt()}–${(expectedPerPaper + 0.8).roundToInt()}"
            }

            val gapYears = if (f.lastSeenYear > 0) (f.latestAvailableYear - f.lastSeenYear).coerceAtLeast(0) else -1
            val trendLabel = when {
                !activeForYear -> "Discontinued"
                f.totalYearsAvailable < 2 || f.absenceEligiblePapers < 2 -> "Limited data"
                gapYears >= 2 && f.papersWithTopic >= 1 -> "Absent (${gapYears}y)"
                f.trendSlope > 0.045 -> "Rising"
                f.trendSlope < -0.045 -> "Declining"
                else -> "Stable"
            }

            // Issue 7: Confidence labels MUST rely STRICTLY on complete-paper evidence
            // (`completeYearsSeen`, `completeOccurrences`), never partial positive-only papers!
            val ciWidth = (interval.upper - interval.lower).coerceAtLeast(0.0)
            val partialTag = if (f.positiveOnlyPapers > 0) " (+${f.positiveOnlyPapers} partial)" else ""
            val (confidenceLabel, evidenceStrength, abstained) = when {
                !activeForYear -> Triple("Discontinued", "Outside $targetYear syllabus", true)
                usingColdStartPriorOnly -> Triple(
                    "NTA Prior Only",
                    "Cold-start blueprint prior (0 complete uploaded papers)",
                    true,
                )
                f.absenceEligiblePapers == 0 -> Triple(
                    "No Eligible Papers",
                    if (f.positiveOnlyPapers > 0) "${f.positiveOnlyPapers} partial positive hit(s) only" else "0 complete eligible papers",
                    true,
                )
                f.totalYearsAvailable < 2 || f.completeOccurrences < 2 -> Triple(
                    "Insufficient Data",
                    "${f.completeYearsSeen}/${f.totalYearsAvailable} complete yr (${f.completeOccurrences} Q)$partialTag",
                    true,
                )
                f.completeYearsSeen >= 4 && ciWidth <= 0.30 && f.completeOccurrences >= 6 -> Triple(
                    "Very High",
                    "${f.completeYearsSeen}/${f.totalYearsAvailable} yrs • ${f.papersWithTopic}/${f.absenceEligiblePapers} complete$partialTag",
                    false,
                )
                f.completeYearsSeen >= 3 && ciWidth <= 0.38 && f.completeOccurrences >= 4 -> Triple(
                    "High",
                    "${f.completeYearsSeen}/${f.totalYearsAvailable} yrs • ${f.papersWithTopic}/${f.absenceEligiblePapers} complete$partialTag",
                    false,
                )
                f.completeYearsSeen >= 2 && ciWidth <= 0.50 -> Triple(
                    "Medium",
                    "${f.completeYearsSeen}/${f.totalYearsAvailable} yrs • ${f.papersWithTopic}/${f.absenceEligiblePapers} complete$partialTag",
                    false,
                )
                else -> Triple(
                    "Low",
                    "${f.completeYearsSeen}/${f.totalYearsAvailable} yrs • ${f.papersWithTopic}/${f.absenceEligiblePapers} complete$partialTag",
                    true,
                )
            }

            val completePapersForTopic = safePapers.filter { isPaperEligibleForAbsence(it, topic, qsByPaper[it.id].orEmpty()) }
            val rhoProbGrid = computeRhoSensitivityProbabilities(completePapersForTopic, f.yearWeightedRate, subjMean)
            val rhoTag = if (empiricalRho != null) {
                "Empirical ICC rho≈${"%.2f".format(empiricalRho)}"
            } else {
                "Assumed rho=0.50 (unvalidated)"
            }
            val rhoSummary = "$rhoTag | Central prob grid: $rhoProbGrid"

            val explanation = buildString {
                if (!activeForYear) {
                    append(
                        if (targetYear < topic.effectiveFromYear) {
                            "Not yet in syllabus in $targetYear (effective from ${topic.effectiveFromYear}). "
                        } else {
                            "Excluded from $targetYear active syllabus predictions. "
                        }
                    )
                    if (topic.mappingNote.isNotBlank()) append(topic.mappingNote)
                } else if (usingColdStartPriorOnly && ntaPriorObj != null) {
                    append("Cold-start NTA blueprint prior (${(ntaPriorObj.priorAppearanceRate * 100).toInt()}%, ~${ntaPriorObj.expectedQuestionsPerPaper} Q/paper typical). ${ntaPriorObj.note}. Upload verified past papers to replace this prior with measured statistics.")
                } else if (f.absenceEligiblePapers == 0) {
                    if (f.positiveOnlyPapers > 0) {
                        append("Observed in ${f.positiveOnlyPapers} partial paper(s), but 0 coverage-verified complete papers exist to estimate absence probability without false-negative bias.")
                    } else {
                        append("No coverage-verified eligible papers cover ${f.subject} for this topic.")
                    }
                } else {
                    append("Appeared in ${f.papersWithTopic}/${f.absenceEligiblePapers} complete paper(s) (${f.completeOccurrences} Q) across ${f.completeYearsSeen}/${f.totalYearsAvailable} independent complete year(s). ")
                    append("Year-weighted rate ${(f.yearWeightedRate * 100).roundToInt()}% (pooled shift rate ${(f.paperPooledRate * 100).roundToInt()}%), recent ${(f.recentYearRate * 100).roundToInt()}%. ")
                    if (f.positiveOnlyPapers > 0) {
                        append("(+${f.positiveOnlyPapers} partial-paper hit(s) kept separate from absence & confidence thresholds.) ")
                    }
                    append("Dependence: $rhoSummary. ")
                    if (empiricalRho == null) append("($rhoStatusNote) ")
                    if (!logisticModel.isTrained && selectedModel == ModelNames.LOGISTIC_ML) {
                        append("Logistic fallback used: ${logisticModel.statusReason} ")
                    }
                    when {
                        trendLabel == "Rising" -> append("Multi-year trend increasing (slope +${"%.2f".format(f.trendSlope)}/yr).")
                        trendLabel == "Declining" -> append("Multi-year trend declining (slope ${"%.2f".format(f.trendSlope)}/yr).")
                        trendLabel.startsWith("Absent") -> append("Not observed in the last $gapYears year(s); absence does not imply higher return chance.")
                        else -> append("Presence relatively steady across observed years.")
                    }
                }
            }

            val breakdownJson = JSONObject().apply {
                breakdown.forEach { (k, v) -> put(k, "%.4f".format(v).toDouble()) }
                if (!logisticModel.isTrained) {
                    put("${ModelNames.LOGISTIC_ML}_status", logisticModel.statusReason)
                }
                put("rho_mode", if (empiricalRho != null) "empirical_icc" else "assumed_0.50")
                put("rho_used", "%.3f".format(effectiveRho).toDouble())
            }.toString()

            TopicPredictionEntity(
                predictionRunId = predictionRunId,
                topicId = f.topicId,
                subject = f.subject,
                chapterName = f.chapterName,
                topicName = f.topicName,
                subtopicName = topic.subtopicName,
                syllabusStatus = if (activeForYear) topic.syllabusStatus else SyllabusStatuses.DISCONTINUED,
                appearanceProbability = appearanceProb,
                yearCoverageProbability = if (yearCovAvail) yearCoverage else NOT_AVAILABLE,
                yearCoverageAvailable = yearCovAvail,
                expectedQuestionsPerPaper = expectedPerPaper,
                allocatedQuestionCount = f.allocatedQuestionCount,
                expectedRangeLabel = rangeLabel,
                expectedMarks = expectedPerPaper * avgMarks,
                lowerCi = interval.lower,
                upperCi = interval.upper,
                ciMethodLabel = interval.methodLabel,
                historicalRate = f.yearWeightedRate,
                recentRate = f.recentYearRate,
                trendSlope = f.trendSlope,
                trendLabel = trendLabel,
                recurrenceGapYears = gapYears,
                dominantArchetype = f.dominantArchetype,
                dominantDifficulty = f.dominantDifficulty,
                confidenceLabel = confidenceLabel,
                evidenceStrength = evidenceStrength,
                samplePapers = f.absenceEligiblePapers,
                independentYearsCount = f.totalYearsAvailable,
                sampleOccurrences = f.totalOccurrences,
                appearedYearsCsv = appearedYearsCsv,
                paperRefsCsv = paperRefsCsv,
                explanation = explanation,
                isAbstained = abstained,
                modelBreakdownJson = breakdownJson,
                sessionAppearanceProbability = sessionProb,
                sessionCoverageAvailable = sessionCovAvail,
                yearCoverageScopeLabel = yearScopeLabel,
                sessionModelUsed = sessionModelApplied,
                forecastScopeNote = sessionFallbackReason,
                sessionAtLeastOnceProbability = sessionAtLeastOnceProb,
                sessionAtLeastOnceAvailable = sessionFullCoverage,
                sessionAtLeastOnceLow = sessionAtLeastOnceLo,
                sessionAtLeastOnceHigh = sessionAtLeastOnceHi,
                completeOccurrences = f.completeOccurrences,
                partialPositivePapers = f.positiveOnlyPapers,
                rhoSensitivitySummary = rhoSummary,
            )
        }.sortedWith(
            compareByDescending<TopicPredictionEntity> { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
                .thenByDescending { it.appearanceProbability }
        )

        val chapterPredictions = computeChapterPredictions(
            predictionRunId = predictionRunId,
            targetYear = targetYear,
            syllabus = syllabus,
            papers = safePapers,
            questions = questions,
            topicPredictions = topicPredictions,
            assumedRho = effectiveRho,
        )

        val distributions = computeDistributions(safePapers, questions)
        return Triple(topicPredictions, chapterPredictions, distributions)
    }

    private fun computeChapterPredictions(
        predictionRunId: Long,
        targetYear: Int,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        topicPredictions: List<TopicPredictionEntity>,
        assumedRho: Double = CONSERVATIVE_CI_RHO,
    ): List<ChapterPredictionEntity> = ChapterScoringModel.computeChapterPredictions(
        predictionRunId = predictionRunId,
        targetYear = targetYear,
        syllabus = syllabus,
        papers = papers,
        questions = questions,
        topicPredictions = topicPredictions,
        assumedRho = assumedRho,
        olsSlopeFn = ::computeOlsSlope,
    )

    fun computeCoOccurrences(
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        minSupportPapers: Int = 3,
    ): List<CoOccurrencePair> {
        val completePapers = papers.filter { !isPaperStructurallyIncomplete(it) }
        val validPaperIds = completePapers.map { it.id }.toSet()
        val totalPapers = completePapers.size
        if (totalPapers < 3) return emptyList()

        val topicMap = syllabus.associateBy { it.id }
        val paperTopics = questions
            .filter { it.paperId in validPaperIds && it.isVerified && !it.isUnreadable && !it.isDuplicate }
            .groupBy { it.paperId }
            .mapValues { (_, qs) ->
                qs.flatMap { listOfNotNull(it.topicId.takeIf(String::isNotBlank), it.secondaryTopicId?.takeIf(String::isNotBlank)) }.toSet()
            }

        val topicCount = mutableMapOf<String, Int>()
        val pairCount = mutableMapOf<Pair<String, String>, Int>()

        for ((_, tSet) in paperTopics) {
            val sorted = tSet.sorted()
            for (t in sorted) topicCount[t] = (topicCount[t] ?: 0) + 1
            for (i in sorted.indices) {
                val tA = topicMap[sorted[i]] ?: continue
                for (j in i + 1 until sorted.size) {
                    val tB = topicMap[sorted[j]] ?: continue
                    if (tA.subject != tB.subject) continue
                    val key = sorted[i] to sorted[j]
                    pairCount[key] = (pairCount[key] ?: 0) + 1
                }
            }
        }

        val results = mutableListOf<CoOccurrencePair>()
        for ((pair, count) in pairCount) {
            if (count < minSupportPapers) continue
            val cA = topicCount[pair.first] ?: continue
            val cB = topicCount[pair.second] ?: continue
            val pA = cA.toDouble() / totalPapers
            val pB = cB.toDouble() / totalPapers
            val pAB = count.toDouble() / totalPapers
            val lift = if (pA * pB > 1e-9) pAB / (pA * pB) else 0.0
            if (lift < 1.15) continue
            val pmi = ln(lift.coerceAtLeast(1e-6))
            val tA = topicMap[pair.first]!!
            val tB = topicMap[pair.second]!!
            results.add(
                CoOccurrencePair(
                    subject = tA.subject,
                    topicA = tA.topicName,
                    topicB = tB.topicName,
                    coPaperCount = count,
                    totalPapers = totalPapers,
                    lift = lift,
                    pmi = pmi,
                )
            )
        }
        return results.sortedByDescending { it.lift }.take(12)
    }

    fun detectPatternChanges(
        examType: String,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
    ): List<PatternChangeAlert> {
        val completePapers = papers.filter { !isPaperStructurallyIncomplete(it) }
        val years = completePapers.map { it.year }.distinct().sorted()
        if (years.size < 3) return emptyList()

        val splitIdx = (years.size / 2).coerceAtLeast(1)
        val earlierYears = years.take(splitIdx).toSet()
        val recentYears = years.drop(splitIdx).toSet()
        val paperYear = completePapers.associate { it.id to it.year }

        val usableQ = questions.filter { it.isVerified && !it.isUnreadable && !it.isDuplicate && paperYear.containsKey(it.paperId) }
        val alerts = mutableListOf<PatternChangeAlert>()
        val activeSubjects = usableQ.map { it.subject }.distinct().ifEmpty { Subjects.ALL }

        for (subj in activeSubjects) {
            val earlyQ = usableQ.filter { it.subject == subj && paperYear[it.paperId] in earlierYears }
            val recentQ = usableQ.filter { it.subject == subj && paperYear[it.paperId] in recentYears }
            if (earlyQ.size < 6 || recentQ.size < 6) continue

            val earlyDiffPct = earlyQ.count { it.difficulty == "Difficult" }.toDouble() / earlyQ.size
            val recentDiffPct = recentQ.count { it.difficulty == "Difficult" }.toDouble() / recentQ.size
            val diffDelta = recentDiffPct - earlyDiffPct
            if (abs(diffDelta) >= 0.08) {
                val direction = if (diffDelta > 0) "increased" else "decreased"
                alerts.add(
                    PatternChangeAlert(
                        category = "Difficulty",
                        subject = subj,
                        title = "Hard question share $direction",
                        detail = "Comparing ${earlierYears.min()}–${earlierYears.max()} vs ${recentYears.min()}–${recentYears.max()} in $subj.",
                        deltaLabel = "${if (diffDelta > 0) "+" else ""}${(diffDelta * 100).roundToInt()}%",
                        isSignificant = abs(diffDelta) >= 0.14,
                    )
                )
            }

            val earlyNumPct = earlyQ.count { it.questionType.contains("Numerical", true) }.toDouble() / earlyQ.size
            val recentNumPct = recentQ.count { it.questionType.contains("Numerical", true) }.toDouble() / recentQ.size
            val numDelta = recentNumPct - earlyNumPct
            if (abs(numDelta) >= 0.08) {
                alerts.add(
                    PatternChangeAlert(
                        category = "Format",
                        subject = subj,
                        title = if (numDelta > 0) "Shift toward Numerical problems" else "Shift toward MCQ problems",
                        detail = "Numerical question share moved from ${(earlyNumPct * 100).roundToInt()}% to ${(recentNumPct * 100).roundToInt()}%.",
                        deltaLabel = "${if (numDelta > 0) "+" else ""}${(numDelta * 100).roundToInt()}%",
                        isSignificant = abs(numDelta) >= 0.12,
                    )
                )
            }
        }

        if (examType == ExamTypes.JEE_MAIN) {
            alerts.add(
                PatternChangeAlert(
                    category = "Syllabus",
                    subject = "All",
                    title = "Rationalized NTA Syllabus Active (2024+)",
                    detail = "Discontinued chapters (e.g., Communication Systems, Polymers, Mathematical Reasoning) are excluded from current predictions.",
                    deltaLabel = "Filtered",
                    isSignificant = true,
                )
            )
        }
        return alerts.sortedByDescending { it.isSignificant }
    }

    fun computeDistributions(
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        subjects: List<String>? = null,
    ): Map<String, DistributionBreakdown> =
        ChapterScoringModel.computeDistributions(papers, questions, subjects)
}
