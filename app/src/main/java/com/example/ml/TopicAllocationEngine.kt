package com.example.ml

import com.example.data.db.QuestionEntity
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Pure statistical allocation and uncertainty module for effective sample size,
 * empirical ANOVA intra-year correlation (ICC), correlated Beta-Binomial probabilities,
 * exact Beta posterior credible intervals, and observed year coverage.
 */
object TopicAllocationEngine {

    val RHO_SENSITIVITY_GRID = listOf(0.0, 0.25, 0.50, 0.75)
    internal const val CONSERVATIVE_CI_RHO = 0.50
    const val NOT_AVAILABLE = -1.0

    fun computeEffectiveSampleSize(
        papers: List<UploadedPaperEntity>,
        rho: Double = CONSERVATIVE_CI_RHO,
    ): Double {
        if (papers.isEmpty()) return 0.0
        val clampedRho = rho.coerceIn(0.0, 0.99)
        val byYear = papers.groupingBy { it.year }.eachCount()
        return byYear.values.sumOf { m ->
            m.toDouble() / (1.0 + (m - 1).coerceAtLeast(0) * clampedRho)
        }
    }

    fun computeRhoSensitivitySummary(papers: List<UploadedPaperEntity>): String {
        if (papers.isEmpty()) return "n_eff = 0"
        val vals = RHO_SENSITIVITY_GRID.map { rho ->
            rho to computeEffectiveSampleSize(papers, rho)
        }
        val lo = vals.minOf { it.second }
        val hi = vals.maxOf { it.second }
        return "n_eff ${"%.1f".format(lo)}–${"%.1f".format(hi)} (rho 0.75..0.00)"
    }

    fun estimateWithinYearCorrelation(
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        syllabus: List<SyllabusTopicEntity>,
        targetYear: Int? = null,
    ): Pair<Double?, String> {
        val qsByPaper = questions.groupBy { it.paperId }
        val completePapers = papers.filter {
            SyllabusLineageResolver.isPaperCompleteWithQuestions(it, qsByPaper[it.id].orEmpty())
        }
        val multiShiftYears = completePapers.groupBy { it.year }.filterValues { it.size >= 2 }
        if (multiShiftYears.size < 2) {
            return null to "Insufficient multi-shift years (need ≥2 years with ≥2 complete papers each); showing rho grid 0.0–0.75."
        }
        val syllabusById = syllabus.associateBy { it.id }
        val renameForward = SyllabusLineageResolver.buildRenameForwardMap(syllabus)
        val presentByPaper = mutableMapOf<Long, MutableSet<String>>()
        for (q in questions) {
            if (!q.isVerified || q.isUnreadable || q.isDuplicate) continue
            val p = completePapers.firstOrNull { it.id == q.paperId } ?: continue
            val pri = SyllabusLineageResolver.resolveLineageTopicId(q.topicId, syllabusById, renameForward, p.year, targetYear)
            if (pri.isNotEmpty()) presentByPaper.getOrPut(q.paperId) { mutableSetOf() }.add(pri)
            q.secondaryTopicId?.let { SyllabusLineageResolver.resolveLineageTopicId(it, syllabusById, renameForward, p.year, targetYear) }
                ?.takeIf { it.isNotEmpty() }
                ?.let { presentByPaper.getOrPut(q.paperId) { mutableSetOf() }.add(it) }
        }
        var blockCount = 0
        var sumRho = 0.0
        for (topic in syllabus) {
            val yearGroups = multiShiftYears.values.map { yp ->
                yp.filter { SyllabusLineageResolver.isPaperEligibleForAbsence(it, topic, qsByPaper[it.id].orEmpty()) }
            }.filter { it.size >= 2 }
            if (yearGroups.size < 2) continue
            val allVals = yearGroups.flatMap { g -> g.map { if (topic.id in presentByPaper[it.id].orEmpty()) 1.0 else 0.0 } }
            val grandMean = allVals.average()
            val totalVar = allVals.sumOf { (it - grandMean) * (it - grandMean) }
            if (totalVar < 1e-6) continue
            val nTotal = allVals.size.toDouble()
            val k = yearGroups.size.toDouble()
            val ssBetween = yearGroups.sumOf { g ->
                val gMean = g.map { if (topic.id in presentByPaper[it.id].orEmpty()) 1.0 else 0.0 }.average()
                g.size * (gMean - grandMean) * (gMean - grandMean)
            }
            val ssWithin = (totalVar - ssBetween).coerceAtLeast(0.0)
            val msBetween = ssBetween / (k - 1.0).coerceAtLeast(1.0)
            val msWithin = ssWithin / (nTotal - k).coerceAtLeast(1.0)
            val n0 = (nTotal - yearGroups.sumOf { it.size * it.size } / nTotal) / (k - 1.0).coerceAtLeast(1.0)
            val denom = msBetween + (n0 - 1.0) * msWithin
            if (denom > 1e-9) {
                val icc = ((msBetween - msWithin) / denom).coerceIn(0.0, 0.95)
                sumRho += icc
                blockCount++
            }
        }
        if (blockCount < 10) {
            return null to "Only $blockCount informative topic-year block(s) (need ≥10); showing rho grid 0.0–0.75."
        }
        val est = (sumRho / blockCount).coerceIn(0.0, 0.90)
        return est to "Empirical ANOVA ICC rho≈${"%.2f".format(est)} across $blockCount topic blocks (${multiShiftYears.size} multi-shift yrs)."
    }

    fun estimateCorrelatedAtLeastOnce(
        p: Double,
        nShifts: Int,
        rho: Double,
        nEff: Double = 3.0,
    ): Triple<Double, Double, Double> {
        val pc = p.coerceIn(0.0, 1.0)
        if (nShifts <= 0) return Triple(0.0, 0.0, 0.0)
        if (pc <= 0.0) return Triple(0.0, 0.0, 0.0)
        if (pc >= 1.0) return Triple(1.0, 1.0, 1.0)
        val r = rho.coerceIn(0.0, 0.95)
        fun atLeastOnceFor(prob: Double): Double {
            val pr = prob.coerceIn(0.0, 1.0)
            if (pr <= 0.0) return 0.0
            if (pr >= 1.0) return 1.0
            if (r < 1e-4) return (1.0 - Math.pow(1.0 - pr, nShifts.toDouble())).coerceIn(0.0, 1.0)
            val kappa = ((1.0 - r) / r).coerceAtLeast(0.05)
            val alpha = pr * kappa
            val beta = (1.0 - pr) * kappa
            var zeroProb = 1.0
            for (j in 0 until nShifts) {
                zeroProb *= (beta + j) / (alpha + beta + j)
            }
            return (1.0 - zeroProb).coerceIn(0.0, 1.0)
        }
        val point = atLeastOnceFor(pc)
        val effN = nEff.coerceAtLeast(1.0)
        val postAlpha = (pc * effN + 0.5).coerceAtLeast(0.05)
        val postBeta = ((1.0 - pc) * effN + 0.5).coerceAtLeast(0.05)
        val (pLo, pHi) = computeBetaPosteriorCi90(postAlpha, postBeta)
        return Triple(point, atLeastOnceFor(pLo), atLeastOnceFor(pHi))
    }

    fun computeRhoSensitivityProbabilities(
        papers: List<UploadedPaperEntity>,
        yearWeightedRate: Double,
        subjectMeanRate: Double,
        priorStrength: Double = 3.0,
    ): String {
        if (papers.isEmpty()) return "n=0"
        return RHO_SENSITIVITY_GRID.joinToString(" | ") { r ->
            val nEff = computeEffectiveSampleSize(papers, r).coerceAtLeast(0.0)
            val effHits = (yearWeightedRate * nEff).coerceIn(0.0, nEff)
            val p = (subjectMeanRate * priorStrength + effHits) / (priorStrength + nEff)
            "rho=${"%.2f".format(r)}->${(p * 100).roundToInt()}%"
        }
    }

    fun computeCredibleInterval90(
        f: TopicFeatures,
        subjectMeanRate: Double,
    ): Pair<Double, Double> {
        val priorStrength = 3.0
        val nEff = f.effectiveSampleSize.coerceAtLeast(0.5)
        val effHits = (f.yearWeightedRate * nEff).coerceIn(0.0, nEff)
        val alpha = (subjectMeanRate * priorStrength + effHits).coerceAtLeast(0.05)
        val beta = ((1.0 - subjectMeanRate) * priorStrength + (nEff - effHits)).coerceAtLeast(0.05)
        return computeBetaPosteriorCi90(alpha, beta)
    }

    fun computeBetaPosteriorCi90(alpha: Double, beta: Double): Pair<Double, Double> {
        val a = alpha.coerceAtLeast(1e-3)
        val b = beta.coerceAtLeast(1e-3)
        val lo = betaQuantile(0.05, a, b).coerceIn(0.0, 1.0)
        val hi = betaQuantile(0.95, a, b).coerceIn(lo, 1.0)
        return lo to hi
    }

    fun betaQuantile(p: Double, alpha: Double, beta: Double): Double {
        if (p <= 0.0) return 0.0
        if (p >= 1.0) return 1.0
        var lo = 0.0
        var hi = 1.0
        repeat(64) {
            val mid = 0.5 * (lo + hi)
            val cdf = regularizedIncompleteBeta(mid, alpha, beta)
            if (cdf < p) lo = mid else hi = mid
            if (hi - lo < 1e-6) return 0.5 * (lo + hi)
        }
        return 0.5 * (lo + hi)
    }

    private fun regularizedIncompleteBeta(x: Double, a: Double, b: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        val logBt = logGamma(a + b) - logGamma(a) - logGamma(b) + a * ln(x) + b * ln(1.0 - x)
        val bt = exp(logBt.coerceIn(-700.0, 700.0))
        return if (x < (a + 1.0) / (a + b + 2.0)) {
            (bt * betaContinuedFraction(x, a, b) / a).coerceIn(0.0, 1.0)
        } else {
            (1.0 - bt * betaContinuedFraction(1.0 - x, b, a) / b).coerceIn(0.0, 1.0)
        }
    }

    private fun betaContinuedFraction(x: Double, a: Double, b: Double): Double {
        val fpMin = 1e-30
        val eps = 1e-10
        val qab = a + b
        val qap = a + 1.0
        val qam = a - 1.0
        var c = 1.0
        var d = 1.0 - qab * x / qap
        if (abs(d) < fpMin) d = fpMin
        d = 1.0 / d
        var h = d
        for (m in 1..150) {
            val m2 = 2 * m
            var aa = m * (b - m) * x / ((qam + m2) * (a + m2))
            d = 1.0 + aa * d
            if (abs(d) < fpMin) d = fpMin
            c = 1.0 + aa / c
            if (abs(c) < fpMin) c = fpMin
            d = 1.0 / d
            h *= d * c
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2))
            d = 1.0 + aa * d
            if (abs(d) < fpMin) d = fpMin
            c = 1.0 + aa / c
            if (abs(c) < fpMin) c = fpMin
            d = 1.0 / d
            val del = d * c
            h *= del
            if (abs(del - 1.0) < eps) break
        }
        return h
    }

    private fun logGamma(z: Double): Double {
        val coeffs = doubleArrayOf(
            676.5203681218851, -1259.1392167224028, 771.32342877765313,
            -176.61502916214059, 12.507343278686905, -0.13857109526572012,
            9.9843695780195716e-6, 1.5056327351493116e-7,
        )
        return if (z < 0.5) {
            ln(Math.PI) - ln(kotlin.math.sin(Math.PI * z)) - logGamma(1.0 - z)
        } else {
            val x0 = z - 1.0
            var acc = 0.99999999999980993
            for (i in coeffs.indices) acc += coeffs[i] / (x0 + i + 1.0)
            val t = x0 + coeffs.size - 0.5
            0.5 * ln(2.0 * Math.PI) + (x0 + 0.5) * ln(t) - t + ln(acc)
        }
    }

    fun estimateObservedYearCoverage(f: TopicFeatures): Pair<Boolean, Double> {
        if (f.totalYearsAvailable < 2) return false to NOT_AVAILABLE
        val num = f.completeYearsSeen.coerceIn(0, f.totalYearsAvailable)
        val prob = ((num + 0.5) / (f.totalYearsAvailable + 1.0)).coerceIn(0.03, 0.97)
        return true to prob
    }
}
