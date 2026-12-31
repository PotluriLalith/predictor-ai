package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.db.ExamTypes
import com.example.data.db.Subjects
import com.example.ui.MainUiState
import com.example.ui.components.CalibrationCurveChart
import com.example.ui.components.ExamCategorySelector
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard
import com.example.ui.components.ModelBrierComparisonChart
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalJeeColors
import kotlin.math.roundToInt

@Composable
fun AccuracyScreen(
    state: MainUiState,
    onSelectExam: (String) -> Unit,
    onRunBacktest: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val snap = state.currentSnapshot
    val ext = LocalJeeColors.current
    val btRun = snap.latestBacktestRun
    val selectedModel = btRun?.selectedModel ?: snap.latestRun?.selectedModel.orEmpty()
    val selectedAgg = snap.modelAggregates.firstOrNull { it.modelName == selectedModel }

    val examSubjects = (snap.syllabus.map { it.subject } + snap.backtestMetrics.map { it.subject })
        .filter { it != "All" && it.isNotBlank() }
        .distinct()
        .ifEmpty { Subjects.ALL }
    val subjectMetrics = snap.backtestMetrics.filter {
        it.modelName == selectedModel && it.heldOutYear == -1 && it.subject in examSubjects
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("accuracy_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Accuracy & Backtesting", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Nested zero-leakage evaluation (${ExamTypes.shortName(snap.examType)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ExamCategorySelector(
                    categories = state.examCategories,
                    activeExamType = state.activeExamType,
                    onSelect = onSelectExam,
                )
            }

            // Evaluation Mode Selector
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Validation Protocol", style = MaterialTheme.typography.titleSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = state.lastBacktestMode == "LEAVE_ONE_YEAR_OUT",
                                onClick = { onRunBacktest("LEAVE_ONE_YEAR_OUT") },
                                label = { Text("Leave-One-Year-Out", maxLines = 1) },
                                modifier = Modifier.testTag("bt_mode_loyo"),
                            )
                            FilterChip(
                                selected = state.lastBacktestMode == "UNSEEN_SESSION",
                                onClick = { onRunBacktest("UNSEEN_SESSION") },
                                label = { Text("Unseen-Session", maxLines = 1) },
                                modifier = Modifier.testTag("bt_mode_session"),
                            )
                            FilterChip(
                                selected = state.lastBacktestMode == "UNSEEN_SHIFT",
                                onClick = { onRunBacktest("UNSEEN_SHIFT") },
                                label = { Text("Unseen-Shift", maxLines = 1) },
                                modifier = Modifier.testTag("bt_mode_shift"),
                            )
                        }
                        btRun?.let {
                            Text(
                                "Mode: ${it.evaluationMode.replace('_', ' ')} • Held-out years: ${it.heldOutYearsCsv.ifBlank { "—" }} • ${it.testPaperCount} test papers (${it.testShiftCount} shifts)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(it.baselineComparisonNote, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            onClick = { onRunBacktest(state.lastBacktestMode) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Re-Run Chronological Backtest")
                        }
                    }
                }
            }

            // Empty / Abstain state when insufficient authentic papers exist
            if (snap.modelAggregates.isEmpty()) {
                item {
                    JeeCard(containerColor = ext.warningContainer.copy(alpha = 0.45f)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Insufficient Authentic Data to Measure Accuracy", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = btRun?.limitationsNote?.ifBlank { null }
                                    ?: "No accuracy percentage is fabricated. Upload and verify at least 3 authentic papers across 2+ distinct years (with zero synthetic papers) to run chronological leave-one-year-out backtesting.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            // Selected Model KPI Grid
            selectedAgg?.let { agg ->
                item {
                    JeeCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Winner: ${agg.modelName}", style = MaterialTheme.typography.titleMedium)
                                StatusPill(
                                    if (agg.isBaseline) "Baseline Won" else "ML/Bayes Won",
                                    if (agg.isBaseline) ext.confMedium else ext.confVeryHigh,
                                )
                            }
                            MetricPairRow("Precision", "${(agg.precision * 100).roundToInt()}%", "Recall", "${(agg.recall * 100).roundToInt()}%")
                            MetricPairRow("F1 Score", "%.3f".format(agg.f1Score), "Macro F1", "%.3f".format(agg.macroF1))
                            MetricPairRow("Top-5 Recall", "${(agg.top5Recall * 100).roundToInt()}%", "Top-5 Precision", "${(agg.top5Precision * 100).roundToInt()}%")
                            MetricPairRow("Top-10 Recall", "${(agg.top10Recall * 100).roundToInt()}%", "Top-10 Precision", "${(agg.top10Precision * 100).roundToInt()}%")
                            MetricPairRow("Top-15 Recall", "${(agg.top15Recall * 100).roundToInt()}%", "Chapter Recall", "${(agg.chapterRecall * 100).roundToInt()}%")
                            MetricPairRow("JS Similarity", "%.3f".format(agg.jsSimilarity), "Cosine Sim.", "%.3f".format(agg.cosineSimilarity))
                            MetricPairRow("Brier Score", "%.4f".format(agg.brierScore), "Log Loss", "%.3f".format(agg.logLoss))
                            MetricPairRow("Calib. Error (ECE)", "%.3f".format(agg.ece), "Count MAE", "%.2f Qs".format(agg.countMae))
                            MetricPairRow("Chapter L1 Error", "%.3f".format(agg.chapterL1Error), "Data Confidence", btRun?.confidenceTier ?: "Low")
                            btRun?.let { bt ->
                                val liftSign = if (bt.baselineLiftPct >= 0.0) "+" else ""
                                MetricPairRow(
                                    "Baseline Lift",
                                    "$liftSign${"%.1f".format(bt.baselineLiftPct)}%",
                                    "Macro / Micro Brier",
                                    if (bt.macroBrierScore >= 0.0 && bt.microBrierScore >= 0.0) {
                                        "${"%.4f".format(bt.macroBrierScore)} / ${"%.4f".format(bt.microBrierScore)}"
                                    } else "—",
                                )
                            }
                            val ciLabel = if (agg.ci90Coverage >= 0.0) {
                                "${(agg.ci90Coverage * 100).roundToInt()}%"
                            } else "N/A (Point-Only)"
                            MetricPairRow("Ind.-Paper 90% Cov.", ciLabel, "Evaluated Rows", agg.sampleSize.toString())
                        }
                    }
                }
            }

            // Conformal Coverage & Partial-Paper Exclusion Diagnostics
            btRun?.let { bt ->
                item {
                    JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Uncertainty Interval Audit (Expanding-Window 90%)", style = MaterialTheme.typography.titleSmall)
                            if (bt.empiricalCoverage90 >= 0.0 && bt.coverageSampleCount > 0) {
                                val ciPart = if (bt.coverageWilsonLow >= 0.0 && bt.coverageWilsonHigh >= 0.0) {
                                    "${bt.coverageCiMethod}: ${(bt.coverageWilsonLow * 100).roundToInt()}%–${(bt.coverageWilsonHigh * 100).roundToInt()}%"
                                } else {
                                    bt.coverageCiMethod
                                }
                                Text(
                                    "Empirical outer coverage (${bt.outerCoverageTarget}): ${(bt.empiricalCoverage90 * 100).roundToInt()}% ($ciPart, n=${bt.coverageSampleCount})",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            } else {
                                Text(
                                    "Empirical outer coverage: Unavailable (need ≥9 independent calibration year blocks for finite-sample 90% conformal PI).",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (bt.exactDuplicateRecurrenceCount > 0 || bt.genuineExactRepeatCount > 0 || bt.nearDuplicateRecurrenceCount > 0) {
                                Text(
                                    "Provenance audit: ${bt.exactDuplicateRecurrenceCount} copied-source duplicate(s) excluded • ${bt.genuineExactRepeatCount} genuine exact repeat(s) retained • ${bt.nearDuplicateRecurrenceCount} near-duplicate(s) retained.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (bt.empiricalRhoEstimate >= 0.0) {
                                Text(
                                    "Empirical within-year correlation (ANOVA ICC): rho ≈ ${"%.2f".format(bt.empiricalRhoEstimate)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (bt.excludedIncompleteTestPapers > 0) {
                                Text(
                                    "Test purity: ${bt.excludedIncompleteTestPapers} incomplete/unresolved held-out paper(s) excluded from standard metrics (${bt.partialTestPositiveOnlyCount} positive-only Qs tracked separately).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                            Text(
                                bt.residualCalibrationNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val partialExcl = snap.latestRun?.partialPapersExcludedFromAbsence ?: 0
                            if (partialExcl > 0) {
                                Text(
                                    "Partial-coverage protection: $partialExcl partial/unresolved paper(s) excluded from negative/absence evidence (positive hits retained).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    }
                }
            }

            // Selective Classification Audit (measured on user-verified library questions)
            snap.classificationEval?.let { eval ->
                if (eval.totalEvaluated > 0) {
                    item {
                        JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Question Classifier Self-Audit", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Known-Subject Topic Evaluation",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                MetricPairRow(
                                    "Topic Precision (Predicted)",
                                    "${(eval.selectivePrecision * 100).roundToInt()}%",
                                    "Chapter Precision",
                                    "${(eval.chapterPrecision * 100).roundToInt()}%",
                                )
                                MetricPairRow(
                                    "Abstention Rate",
                                    "${(eval.abstentionRate * 100).roundToInt()}%",
                                    "Verified Qs Checked",
                                    "${eval.predictedCount}/${eval.totalEvaluated}",
                                )
                                HorizontalDivider(color = ext.borderSubtle.copy(alpha = 0.6f))
                                Text(
                                    "Blind End-to-End Evaluation (No Subject Hint)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                MetricPairRow(
                                    "Blind Subject Acc.",
                                    if (eval.blindPredictedCount > 0) "${(eval.blindSubjectAccuracy * 100).roundToInt()}%" else "—",
                                    "Blind Topic Precision",
                                    if (eval.blindPredictedCount > 0) "${(eval.blindTopicPrecision * 100).roundToInt()}%" else "—",
                                )
                                MetricPairRow(
                                    "Blind Abstention Rate",
                                    "${(eval.blindAbstentionRate * 100).roundToInt()}%",
                                    "Blind Predicted",
                                    "${eval.blindPredictedCount}/${eval.totalEvaluated}",
                                )
                                Text(
                                    "Measured on self-verified library questions (not an external blind benchmark). Match scores remain uncalibrated heuristic values.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Baseline vs ML Comparison Chart
            if (snap.modelAggregates.isNotEmpty()) {
                item {
                    JeeCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Baselines vs Statistical & ML Models", style = MaterialTheme.typography.titleMedium)
                            ModelBrierComparisonChart(
                                metrics = snap.modelAggregates,
                                selectedModel = selectedModel,
                            )
                        }
                    }
                }
            }

            // Calibration Curve
            if (snap.calibrationBins.isNotEmpty()) {
                item {
                    JeeCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Probability Calibration Reliability Curve", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Out-of-fold predicted probabilities vs actual appearance frequencies across unseen papers.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            CalibrationCurveChart(bins = snap.calibrationBins)
                        }
                    }
                }
            }

            // Performance By Subject
            if (subjectMetrics.isNotEmpty()) {
                item {
                    JeeCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Performance by Subject ($selectedModel)", style = MaterialTheme.typography.titleMedium)
                            subjectMetrics.forEach { sm ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(sm.subject, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Brier ${"%.3f".format(sm.brierScore)}  •  R@10 ${(sm.top10Recall * 100).roundToInt()}%  •  P@10 ${(sm.top10Precision * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                HorizontalDivider(color = ext.borderSubtle.copy(alpha = 0.6f))
                            }
                        }
                    }
                }
            }

            // Honest Limitations
            btRun?.let {
                item {
                    HonestyBanner(
                        text = "Dataset Limitations: ${it.limitationsNote}",
                        isWarning = true,
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun MetricPairRow(l1: String, v1: String, l2: String, v2: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(l1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(v1, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(l2, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(v2, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}
