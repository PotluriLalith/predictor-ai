package com.example.ml

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pure, deterministic distribution-comparison and confidence-tier utilities shared by
 * [PredictionEngine] and [BacktestEngine].
 */
object DistributionMetrics {

    /**
     * Computes Jensen-Shannon **similarity** = `1 - JS_divergence(P || Q)` in `[0.0, 1.0]`,
     * normalized using base-2 logarithm so `JS_divergence in [0, 1]`.
     * Returns `1.0` for identical distributions (or two empty distributions) and `0.0` for disjoint support.
     */
    fun jensenShannonSimilarity(predicted: Map<String, Double>, actual: Map<String, Double>): Double {
        val keys = (predicted.keys + actual.keys).distinct()
        if (keys.isEmpty()) return 1.0
        val pSum = keys.sumOf { (predicted[it] ?: 0.0).coerceAtLeast(0.0) }
        val qSum = keys.sumOf { (actual[it] ?: 0.0).coerceAtLeast(0.0) }
        if (pSum <= 1e-12 && qSum <= 1e-12) return 1.0
        if (pSum <= 1e-12 || qSum <= 1e-12) return 0.0

        val ln2 = ln(2.0)
        var klPM = 0.0
        var klQM = 0.0
        for (k in keys) {
            val p = (predicted[k] ?: 0.0).coerceAtLeast(0.0) / pSum
            val q = (actual[k] ?: 0.0).coerceAtLeast(0.0) / qSum
            val m = 0.5 * (p + q)
            if (p > 1e-12 && m > 1e-12) klPM += p * (ln(p / m) / ln2)
            if (q > 1e-12 && m > 1e-12) klQM += q * (ln(q / m) / ln2)
        }
        val jsDiv = (0.5 * (klPM + klQM)).coerceIn(0.0, 1.0)
        return (1.0 - jsDiv).coerceIn(0.0, 1.0)
    }

    /**
     * Computes Cosine similarity between two non-negative weightage vectors in `[0.0, 1.0]`.
     */
    fun cosineSimilarity(predicted: Map<String, Double>, actual: Map<String, Double>): Double {
        val keys = (predicted.keys + actual.keys).distinct()
        if (keys.isEmpty()) return 1.0
        var dot = 0.0
        var normP = 0.0
        var normQ = 0.0
        for (k in keys) {
            val p = (predicted[k] ?: 0.0).coerceAtLeast(0.0)
            val q = (actual[k] ?: 0.0).coerceAtLeast(0.0)
            dot += p * q
            normP += p * p
            normQ += q * q
        }
        val denom = sqrt(normP) * sqrt(normQ)
        if (denom <= 1e-12) return 0.0
        return (dot / denom).coerceIn(0.0, 1.0)
    }

    /**
     * Computes percentage Brier-score lift relative to the best naive baseline.
     * Positive = model improved (lower Brier) over baseline; negative = baseline outperformed model.
     */
    fun baselineLiftPercent(baselineBrier: Double, modelBrier: Double): Double {
        if (baselineBrier <= 1e-9 || baselineBrier.isNaN() || modelBrier.isNaN()) return 0.0
        return ((baselineBrier - modelBrier) / baselineBrier) * 100.0
    }

    /**
     * Transparent Low / Medium / High confidence tier grounded strictly in how many
     * complete verified papers, shifts, and independent exam years the user has imported.
     */
    fun computeConfidenceTier(
        completePapers: Int,
        distinctShifts: Int,
        independentYears: Int,
    ): String = when {
        independentYears >= 4 && completePapers >= 16 && distinctShifts >= 4 -> "High"
        independentYears >= 2 && completePapers >= 6 -> "Medium"
        else -> "Low"
    }
}
