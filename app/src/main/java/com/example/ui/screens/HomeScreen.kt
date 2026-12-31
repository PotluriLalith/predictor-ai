package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.HistoryEdu
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.db.DatasetScopes
import com.example.data.db.ExamTypes
import com.example.data.db.SourceTypes
import com.example.data.db.SyllabusStatuses
import com.example.data.db.VerificationStatuses
import com.example.ui.AppTab
import com.example.ui.MainUiState
import com.example.ui.SubScreen
import com.example.ui.components.ConfidenceBadge
import com.example.ui.components.ExamCategorySelector
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.theme.LocalJeeColors
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    state: MainUiState,
    onSelectExam: (String) -> Unit,
    onCreateCustomExam: (name: String, board: String, marksPerQ: Int, negativeMarks: Int, streamGroup: String, subjectsCsv: String) -> Unit,
    onRunAnalysis: () -> Unit,
    onNavigateTab: (AppTab) -> Unit,
    onOpenSubScreen: (SubScreen) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snap = state.currentSnapshot
    val ext = LocalJeeColors.current
    val bestAgg = snap.modelAggregates.firstOrNull { it.modelName == snap.latestRun?.selectedModel }
        ?: snap.modelAggregates.firstOrNull()
    val officialUploadedCount = snap.papers.count { it.sourceType != SourceTypes.CURATED_REFERENCE }
    val verifiedUploadCount = snap.papers.count {
        it.sourceType != SourceTypes.CURATED_REFERENCE && it.verificationStatus == VerificationStatuses.VERIFIED
    }
    val needsVerifyCount = snap.papers.count {
        it.verificationStatus == VerificationStatuses.NEEDS_VERIFICATION ||
            it.verificationStatus == VerificationStatuses.PROCESSED
    }
    val examTitle = state.activeCategory?.displayName ?: ExamTypes.displayName(snap.examType)
    val topTopics = snap.topicPredictions
        .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
        .take(3)

    val previewPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_dashboard_hero) else null

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 8.8f)
                    .clip(MaterialTheme.shapes.large)
            ) {
                AsyncImage(
                    model = R.drawable.img_dashboard_hero,
                    contentDescription = "Academic research workspace illustration",
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xE80D1F4D),
                                    Color(0xCC12285F),
                                    Color(0x4512285F),
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.16f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = Color(0xFFCCF2EC),
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.local_only_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                        }
                    }

                    Column {
                        Text(
                            text = "JEE Predictor AI",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Upload papers. Verify locally. Predict with measurable historical evidence.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 2,
                        )
                    }
                }
            }
        }

        // Independent Multi-Exam Library Switcher
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Isolated Exam Library (Never Mixes Datasets)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ExamCategorySelector(
                    categories = state.examCategories,
                    activeExamType = state.activeExamType,
                    onSelect = onSelectExam,
                    onCreateCustom = onCreateCustomExam,
                )
            }
        }

        // Guided Workflow Card
        item {
            JeeCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Guided Workflow", style = MaterialTheme.typography.titleSmall)
                    val steps = listOf(
                        "1. Exam" to examTitle,
                        "2. Upload" to "$officialUploadedCount added",
                        "3. Verify" to if (needsVerifyCount > 0) "$needsVerifyCount pending" else "$verifiedUploadCount trusted",
                        "4. Predict" to "${snap.latestRun?.paperCountUsed ?: 0} used",
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        steps.forEach { (title, sub) ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f),
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
                                    Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                                    Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Honest Data Status Notice
        item {
            val scopeLabel = when (state.prefs.datasetScope) {
                DatasetScopes.SELECTED_PAPERS -> "Selected verified papers"
                else -> "Verified uploaded papers only"
            }
            HonestyBanner(
                isWarning = verifiedUploadCount == 0,
                text = buildString {
                    append("$examTitle • Scope: $scopeLabel. ")
                    append("Library: $verifiedUploadCount verified / $officialUploadedCount uploaded. ")
                    if (officialUploadedCount == 0) {
                        append("Fresh install starts empty — zero synthetic papers are seeded. Upload authentic PDFs, scans (offline OCR), DOCX, TXT, CSV, JSON, or ZIP files to begin.")
                    } else if (verifiedUploadCount == 0) {
                        append("Review and verify your uploaded papers in My Question Paper Library before generating predictions.")
                    } else {
                        append("All OCR, classification, and probabilities run 100% locally with zero INTERNET permission.")
                    }
                }
            )
        }

        // Quick Metrics Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "Verified",
                    value = verifiedUploadCount.toString(),
                    subtitle = "$officialUploadedCount uploaded",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Brier Score",
                    value = bestAgg?.let { "%.3f".format(it.brierScore) } ?: "—",
                    subtitle = "Lower = better",
                    accent = ext.confHigh,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Top-10 Recall",
                    value = bestAgg?.let { "${(it.top10Recall * 100).roundToInt()}%" } ?: "—",
                    subtitle = "Unseen years",
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Primary Actions
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { onNavigateTab(AppTab.PAPERS) },
                    modifier = Modifier
                        .weight(1.15f)
                        .height(48.dp)
                        .testTag("home_upload_papers_button"),
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("My Paper Library", maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onRunAnalysis,
                    modifier = Modifier
                        .weight(0.85f)
                        .height(48.dp)
                        .testTag("home_run_analysis_button"),
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Analyze", maxLines = 1)
                }
            }
        }

        // Latest Forecast Snapshot (or honest empty-library onboarding)
        item {
            if (officialUploadedCount == 0 || (topTopics.isEmpty() && verifiedUploadCount == 0)) {
                JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = if (officialUploadedCount == 0) "Start Your Authentic Paper Library" else "Verify Papers to Unlock Forecasts",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = if (officialUploadedCount == 0) {
                                "No synthetic historical questions are bundled in this app. Upload authentic previous-year $examTitle question papers (digital or scanned PDFs, JPG/PNG scans with offline OCR, DOCX, TXT, CSV, JSON, or ZIP archives). Each file is auto-routed to its real exam library so datasets never mix."
                            } else {
                                "You have $officialUploadedCount uploaded paper(s) awaiting review. Open My Question Paper Library, verify extracted questions and metadata, and then run predictions."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { onNavigateTab(AppTab.PAPERS) },
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("empty_onboarding_upload_button"),
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (officialUploadedCount == 0) "Upload Previous Papers" else "Review & Verify Papers")
                        }
                    }
                }
            } else {
                JeeCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Latest ${ExamTypes.shortName(snap.examType)} Forecast",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Text(
                                    text = "Target ${state.prefs.targetYear} • ${snap.latestRun?.selectedModel ?: "Local Engine"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                text = when {
                                    snap.latestRun?.isStale == true -> "Stale — Recompute"
                                    snap.latestRun?.ensembleBeatBaseline == true -> "Beat Baseline"
                                    else -> "Simpler Best"
                                },
                                color = when {
                                    snap.latestRun?.isStale == true -> ext.confLow
                                    snap.latestRun?.ensembleBeatBaseline == true -> ext.confVeryHigh
                                    else -> ext.confMedium
                                },
                            )
                        }

                        topTopics.forEach { tp ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onNavigateTab(AppTab.PREDICT) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            SubjectBadge(tp.subject)
                                            ConfidenceBadge(tp.confidenceLabel)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = tp.topicName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${tp.chapterName} • Exp ${tp.expectedRangeLabel} Qs • ${tp.trendLabel}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "${(tp.appearanceProbability * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }

                        FilledTonalButton(
                            onClick = { onNavigateTab(AppTab.PREDICT) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Text("Open Full Predictions Report")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Analytical Modules Grid
        item {
            Text(
                text = "Validation & Research Tools",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolNavCard(
                    icon = Icons.Outlined.Verified,
                    title = "Accuracy & Chronological Backtesting",
                    subtitle = "Leave-one-year-out metrics, calibration curve & baseline comparison",
                    accent = ext.confHigh,
                    testTag = "nav_accuracy_card",
                    onClick = { onOpenSubScreen(SubScreen.ACCURACY) },
                )
                ToolNavCard(
                    icon = Icons.Outlined.HistoryEdu,
                    title = "Historical Trends & Syllabus Diff",
                    subtitle = "Added, reduced & discontinued topics across 2019–2026 + recurrence",
                    accent = MaterialTheme.colorScheme.primary,
                    testTag = "nav_history_card",
                    onClick = { onOpenSubScreen(SubScreen.HISTORY) },
                )
                ToolNavCard(
                    icon = Icons.Outlined.Description,
                    title = "Expected Practice Paper Generator",
                    subtitle = "Evidence-linked practice paper & verified PDF export with answer key",
                    accent = MaterialTheme.colorScheme.tertiary,
                    testTag = "nav_generator_card",
                    onClick = { onNavigateTab(AppTab.GENERATOR) },
                )
                ToolNavCard(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "Local Study Assistant (Zero API Keys)",
                    subtitle = "Ask questions backed by SQLite citations & 7-day revision planner",
                    accent = ext.mathematics,
                    testTag = "nav_assistant_card",
                    onClick = { onNavigateTab(AppTab.ASSISTANT) },
                )
                ToolNavCard(
                    icon = Icons.Outlined.Settings,
                    title = "Settings, Models & Local Backup",
                    subtitle = "Target year, official-only filter, ML toggles & JSON export",
                    accent = MaterialTheme.colorScheme.onSurfaceVariant,
                    testTag = "nav_settings_card",
                    onClick = { onOpenSubScreen(SubScreen.SETTINGS) },
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    subtitle: String,
    accent: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
) {
    JeeCard(modifier = modifier) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                color = accent,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun ToolNavCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    JeeCard(
        modifier = Modifier
            .testTag(testTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = accent.copy(alpha = 0.12f),
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "Open",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
