package com.example.ml

import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.TopicPredictionEntity
import com.example.data.db.UploadedPaperEntity
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure chapter-level forecasting and subject distribution breakdown engine.
 *
 * Uses fractional 0.5/0.5 multi-concept allocation, forecast-year-aware lineage mapping,
 * recency-decayed Beta blending, guarded cyclic-gap adjustment, and topic-ensemble counts.
 */
object ChapterScoringModel {

    fun computeChapterPredictions(
        predictionRunId: Long,
        targetYear: Int,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        topicPredictions: List<TopicPredictionEntity>,
        assumedRho: Double = TopicAllocationEngine.CONSERVATIVE_CI_RHO,
        olsSlopeFn: (List<Pair<Double, Double>>) -> Double,
    ): List<ChapterPredictionEntity> {
        val validPaperIds = papers.map { it.id }.toSet()
        val paperById = papers.associateBy { it.id }
        val qsByPaper = questions.filter { it.paperId in validPaperIds }.groupBy { it.paperId }
        val usableQ = questions.filter { it.paperId in validPaperIds && it.isVerified && !it.isUnreadable && !it.isDuplicate }
        val defaultMarks = usableQ.map { it.marks }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: 4.0

        val topicById = syllabus.associateBy { it.id }
        val renameForward = SyllabusLineageResolver.buildRenameForwardMap(syllabus)

        val chapters = syllabus.groupBy { it.subject to it.chapterName }
        val topicPredByChapter = topicPredictions.groupBy { it.subject to it.chapterName }

        val chapterPresenceByKey = mutableMapOf<Pair<String, String>, MutableSet<Long>>()
        val chapterAllocByKeyAndPaper = mutableMapOf<Pair<Pair<String, String>, Long>, Double>()
        val chapterQsByKey = mutableMapOf<Pair<String, String>, MutableList<QuestionEntity>>()

        for (q in usableQ) {
            val paper = paperById[q.paperId] ?: continue
            val priId = SyllabusLineageResolver.resolveLineageTopicId(q.topicId, topicById, renameForward, paper.year, targetYear)
            val secId = q.secondaryTopicId
                ?.let { SyllabusLineageResolver.resolveLineageTopicId(it, topicById, renameForward, paper.year, targetYear) }
                ?.takeIf { it.isNotEmpty() && it != priId }

            val priTopic = topicById[priId]?.takeIf {
                SyllabusLineageResolver.isTopicActiveForYear(it, paper.year) ||
                    (priId != q.topicId.trim() && SyllabusLineageResolver.isTopicActiveForYear(it, targetYear))
            }
            val secTopic = secId?.let { topicById[it] }?.takeIf {
                SyllabusLineageResolver.isTopicActiveForYear(it, paper.year) ||
                    (secId != q.secondaryTopicId?.trim() && SyllabusLineageResolver.isTopicActiveForYear(it, targetYear))
            }
            if (priTopic == null && secTopic == null) continue

            val priKey = priTopic?.let { it.subject to it.chapterName }
            val secKey = secTopic?.let { it.subject to it.chapterName }

            if (priKey != null && secKey != null && priKey != secKey) {
                chapterPresenceByKey.getOrPut(priKey) { mutableSetOf() }.add(q.paperId)
                chapterPresenceByKey.getOrPut(secKey) { mutableSetOf() }.add(q.paperId)
                chapterQsByKey.getOrPut(priKey) { mutableListOf() }.add(q)
                chapterQsByKey.getOrPut(secKey) { mutableListOf() }.add(q)
                chapterAllocByKeyAndPaper[priKey to q.paperId] = (chapterAllocByKeyAndPaper[priKey to q.paperId] ?: 0.0) + 0.5
                chapterAllocByKeyAndPaper[secKey to q.paperId] = (chapterAllocByKeyAndPaper[secKey to q.paperId] ?: 0.0) + 0.5
            } else {
                val singleKey = priKey ?: secKey!!
                chapterPresenceByKey.getOrPut(singleKey) { mutableSetOf() }.add(q.paperId)
                chapterQsByKey.getOrPut(singleKey) { mutableListOf() }.add(q)
                chapterAllocByKeyAndPaper[singleKey to q.paperId] = (chapterAllocByKeyAndPaper[singleKey to q.paperId] ?: 0.0) + 1.0
            }
        }

        val subjectAvgQuestions = syllabus.map { it.subject }.distinct().associateWith { subj ->
            val subjPapers = papers.filter {
                SyllabusLineageResolver.paperCoversSubject(it, subj) &&
                    SyllabusLineageResolver.isPaperCompleteWithQuestions(it, qsByPaper[it.id].orEmpty())
            }
            if (subjPapers.isEmpty()) 0.0 else {
                subjPapers.map { p -> usableQ.count { it.paperId == p.id && it.subject == subj } }.average()
            }
        }

        val rawChapters = chapters.map { (key, topics) ->
            val (subject, chapterName) = key
            val activeTopics = topics.filter { SyllabusLineageResolver.isTopicActiveForYear(it, targetYear) }
            val isDiscontinued = activeTopics.isEmpty()
            val status = if (isDiscontinued) SyllabusStatuses.DISCONTINUED else activeTopics.first().syllabusStatus

            val eligiblePapers = papers.filter {
                SyllabusLineageResolver.isPaperEligibleForChapterAbsence(it, subject, topics, qsByPaper[it.id].orEmpty())
            }
            val eligibleIds = eligiblePapers.map { it.id }.toSet()
            val eligibleCount = eligiblePapers.size
            val eligibleYears = eligiblePapers.map { it.year }.distinct().sorted()
            val nEff = TopicAllocationEngine.computeEffectiveSampleSize(eligiblePapers, assumedRho)

            val chapterQ = chapterQsByKey[key].orEmpty().filter { it.paperId in eligibleIds }
            val papersWithChapter = chapterPresenceByKey[key].orEmpty().intersect(eligibleIds)

            val yearlyRatesWithYear = eligibleYears.map { y ->
                val yp = eligiblePapers.filter { it.year == y }
                val yh = yp.count { it.id in papersWithChapter }
                y to (yh.toDouble() / yp.size.toDouble())
            }
            val latestEligibleYear = eligibleYears.maxOrNull() ?: (targetYear - 1)
            val yearWeightedRate = if (yearlyRatesWithYear.isNotEmpty()) yearlyRatesWithYear.map { it.second }.average() else 0.0
            val recentRate = yearlyRatesWithYear.lastOrNull()?.second ?: yearWeightedRate
            val recencyRate = WeightageForecaster.computeRecencyWeightedRate(
                yearlyRates = yearlyRatesWithYear,
                latestYear = latestEligibleYear,
                lambda = 0.35,
            )
            val chapterTrendSlope = olsSlopeFn(yearlyRatesWithYear.map { it.first.toDouble() to it.second })

            val avgMarks = chapterQ.map { it.marks }.filter { it > 0 }.average().takeIf { !it.isNaN() } ?: defaultMarks
            val appearedYears = papersWithChapter.mapNotNull { paperById[it]?.year }.distinct().sorted()
            val appearedYearsCsv = appearedYears.joinToString(", ")
            val paperRefsCsv = papersWithChapter.mapNotNull { paperById[it]?.paperCode }.distinct().take(6).joinToString(" • ")

            val priorMean = 0.35
            val priorStrength = 2.0
            val effHits = (yearWeightedRate * nEff).coerceIn(0.0, nEff)
            val directChapterProb = if (isDiscontinued || eligibleCount == 0) {
                0.0
            } else {
                val baseBayes = (priorMean * priorStrength + effHits) / (priorStrength + nEff)
                val blended = if (eligibleYears.size >= 2) {
                    0.55 * baseBayes + 0.45 * recencyRate
                } else {
                    baseBayes
                }
                blended.coerceIn(0.02, 0.98)
            }

            val tPreds = topicPredByChapter[key].orEmpty().filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
            val allocatedTopicCountSum = if (isDiscontinued) 0.0 else tPreds.sumOf { it.expectedQuestionsPerPaper }
            val yearlyCountsWithYear = eligibleYears.map { y ->
                val ypIds = eligiblePapers.filter { it.year == y }.map { it.id }.toSet()
                val allocSum = ypIds.sumOf { pid -> chapterAllocByKeyAndPaper[key to pid] ?: 0.0 }
                y to (allocSum / ypIds.size.toDouble())
            }
            val directAvgCountPerYear = if (yearlyCountsWithYear.isNotEmpty()) {
                yearlyCountsWithYear.map { it.second }.average()
            } else 0.0
            val recencyWeightedCountPerYear = if (yearlyCountsWithYear.isNotEmpty()) {
                var num = 0.0
                var den = 0.0
                for ((y, cnt) in yearlyCountsWithYear) {
                    val w = exp(-0.35 * (latestEligibleYear - y).coerceAtLeast(0).toDouble())
                    num += w * cnt
                    den += w
                }
                num / den.coerceAtLeast(1e-9)
            } else 0.0
            val directCountEstimate = if (eligibleYears.size >= 2) {
                0.25 * directAvgCountPerYear + 0.75 * recencyWeightedCountPerYear
            } else {
                directAvgCountPerYear
            }

            val appearedPriorYears = appearedYears.count { it < latestEligibleYear }
            val cyclicGapAdjust = if (
                !isDiscontinued &&
                eligibleYears.size >= 3 &&
                appearedPriorYears >= 2 &&
                yearWeightedRate >= 0.35 &&
                recentRate < yearWeightedRate * 0.55 &&
                chapterTrendSlope > -0.06
            ) {
                0.20 * (yearWeightedRate - recentRate).coerceIn(0.0, 0.40) * directAvgCountPerYear.coerceAtLeast(0.5)
            } else 0.0

            val expectedCount = if (isDiscontinued || eligibleCount == 0) {
                0.0
            } else {
                val baseCount = if (tPreds.isNotEmpty()) {
                    0.35 * directCountEstimate + 0.65 * allocatedTopicCountSum
                } else {
                    directCountEstimate
                }
                (baseCount + cyclicGapAdjust).coerceAtLeast(0.0)
            }

            Triple(
                ChapterPredictionEntity(
                    predictionRunId = predictionRunId,
                    subject = subject,
                    chapterName = chapterName,
                    syllabusStatus = status,
                    appearanceProbability = directChapterProb,
                    expectedQuestionsPerPaper = expectedCount,
                    expectedRangeLabel = "",
                    expectedMarks = expectedCount * avgMarks,
                    expectedMarksRange = "",
                    historicalRate = yearWeightedRate,
                    recentRate = recentRate,
                    trendLabel = when {
                        isDiscontinued -> "Discontinued"
                        eligibleYears.size < 2 || eligibleCount < 2 -> "Limited"
                        chapterTrendSlope >= 0.05 || (recencyRate - yearWeightedRate > 0.08) -> "Rising"
                        chapterTrendSlope <= -0.05 || (recencyRate - yearWeightedRate < -0.08) -> "Declining"
                        else -> "Stable"
                    },
                    confidenceLabel = when {
                        isDiscontinued -> "Discontinued"
                        eligibleYears.size < 2 || chapterQ.size < 2 -> "Insufficient Data"
                        appearedYears.size >= 4 && chapterQ.size >= 8 -> "High"
                        appearedYears.size >= 2 && chapterQ.size >= 4 -> "Medium"
                        else -> "Low"
                    },
                    samplePapers = eligibleCount,
                    independentYearsCount = eligibleYears.size,
                    totalOccurrences = chapterQ.size,
                    directChapterProb = directChapterProb,
                    forecastSource = "Recency-Weighted Beta + Topic Ensemble",
                    appearedYearsCsv = appearedYearsCsv,
                    paperRefsCsv = paperRefsCsv,
                ),
                avgMarks,
                eligibleCount,
            )
        }

        val result = mutableListOf<ChapterPredictionEntity>()
        val bySubject = rawChapters.groupBy { it.first.subject }
        for ((subj, items) in bySubject) {
            val observedCap = subjectAvgQuestions[subj] ?: 0.0
            val rawSum = items.sumOf { it.first.expectedQuestionsPerPaper }
            val scale = if (observedCap > 0.5 && rawSum > observedCap * 1.05) observedCap / rawSum else 1.0

            for ((entity, avgMarks, eligibleCount) in items) {
                val adjCount = entity.expectedQuestionsPerPaper * scale
                val adjMarks = adjCount * avgMarks
                val marksLow = max(0, (adjMarks - avgMarks * 0.5).roundToInt())
                val marksHigh = max(marksLow, (adjMarks + avgMarks * 0.5).roundToInt())
                val marksRange = if (entity.syllabusStatus == SyllabusStatuses.DISCONTINUED || eligibleCount == 0) {
                    "0"
                } else if (marksLow == marksHigh) "$marksLow" else "$marksLow–$marksHigh"

                val rangeLabel = when {
                    entity.syllabusStatus == SyllabusStatuses.DISCONTINUED -> "0 (Out)"
                    eligibleCount == 0 -> "—"
                    adjCount < 0.55 -> "0–1"
                    adjCount < 1.25 -> "1"
                    adjCount < 2.1 -> "1–2"
                    adjCount < 2.9 -> "2–3"
                    else -> "${max(1, (adjCount - 0.5).roundToInt())}–${(adjCount + 0.6).roundToInt()}"
                }

                result.add(
                    entity.copy(
                        expectedQuestionsPerPaper = adjCount,
                        expectedRangeLabel = rangeLabel,
                        expectedMarks = adjMarks,
                        expectedMarksRange = marksRange,
                    )
                )
            }
        }

        return result.sortedWith(
            compareByDescending<ChapterPredictionEntity> { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
                .thenByDescending { it.expectedQuestionsPerPaper }
                .thenByDescending { it.appearanceProbability }
        )
    }

    fun computeDistributions(
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        subjects: List<String>? = null,
    ): Map<String, DistributionBreakdown> {
        val validPaperIds = papers.map { it.id }.toSet()
        val usableQ = questions.filter { it.paperId in validPaperIds && it.isVerified && !it.isUnreadable && !it.isDuplicate }
        val targetSubjects = subjects?.filter { it.isNotBlank() }?.ifEmpty { null }
            ?: usableQ.map { it.subject }.distinct().ifEmpty { Subjects.ALL }

        return targetSubjects.associateWith { subj ->
            val sq = usableQ.filter { it.subject == subj }
            val n = max(1, sq.size).toDouble()
            DistributionBreakdown(
                subject = subj,
                easyShare = sq.count { it.difficulty == "Easy" } / n,
                moderateShare = sq.count { it.difficulty == "Moderate" } / n,
                difficultShare = sq.count { it.difficulty == "Difficult" } / n,
                numericalShare = sq.count { it.questionType.contains("Numerical", true) } / n,
                mcqShare = sq.count { it.questionType.equals("MCQ", true) || it.questionType.contains("Single", true) } / n,
                multiCorrectShare = sq.count { it.questionType.contains("Multiple", true) } / n,
                archetypeCounts = sq.groupingBy { it.archetype }.eachCount()
                    .entries.sortedByDescending { it.value }
                    .associate { it.key to it.value },
            )
        }
    }
}
