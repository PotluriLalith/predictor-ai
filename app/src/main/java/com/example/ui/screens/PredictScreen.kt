package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.TrendingDown
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.DatasetScopes
import com.example.data.db.ExamTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.TopicPredictionEntity
import com.example.ui.MainUiState
import com.example.ui.components.ConfidenceBadge
import com.example.ui.components.DifficultyStackedBar
import com.example.ui.components.ExamCategorySelector
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard
import com.example.ui.components.ProbabilityBarWithCi
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.theme.LocalJeeColors
import com.example.ui.theme.colorForSubject
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
fun PredictScreen(
    state: MainUiState,
    onSelectExam: (String) -> Unit,
    onSelectSubject: (String) -> Unit,
    onSelectTargetYear: (Int) -> Unit,
    onSelectDatasetScope: (String) -> Unit,
    onUpdateYearRange: (fromYear: Int, toYear: Int) -> Unit,
    onPredictNow: () -> Unit,
    onOpenLibrary: () -> Unit,
    onExportReportPdf: () -> Unit,
    onOpenAccuracy: () -> Unit,
    eligiblePaperCount: Int,
    eligibleQuestionCount: Int,
    modifier: Modifier = Modifier,
) {
    val snap = state.currentSnapshot
    val ext = LocalJeeColors.current
    var expandedTopicId by remember { mutableStateOf<String?>(null) }
    var showDiscontinued by remember { mutableStateOf(false) }
    var fromYearText by remember(state.prefs.fromYearFilter) { mutableStateOf(state.prefs.fromYearFilter.toString()) }
    var toYearText by remember(state.prefs.toYearFilter) { mutableStateOf(state.prefs.toYearFilter.toString()) }

    val activeSubjects = remember(state.activeCategory, snap.syllabus) {
        state.activeCategory?.subjectList()
            ?: snap.syllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
    }
    val subjectFilter = state.selectedSubject
    val activeTopics = remember(snap.topicPredictions, subjectFilter) {
        snap.topicPredictions
            .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
            .filter { subjectFilter == "All" || it.subject == subjectFilter }
    }
    val discontinuedTopics = remember(snap.topicPredictions, subjectFilter) {
        snap.topicPredictions
            .filter { it.syllabusStatus == SyllabusStatuses.DISCONTINUED }
            .filter { subjectFilter == "All" || it.subject == subjectFilter }
    }
    val chapters = remember(snap.chapterPredictions, subjectFilter) {
        snap.chapterPredictions
            .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
            .filter { subjectFilter == "All" || it.subject == subjectFilter }
            .take(12)
    }

    val distinctYears = remember(snap.papers) { snap.papers.map { it.year }.distinct().sorted() }
    val distinctShifts = remember(snap.papers) {
        snap.papers.map { "${it.year}-${it.session}-${it.shift}" }.distinct().size
    }
    val excludedFlaggedCount = remember(snap.questions) {
        snap.questions.count { it.isUnreadable || it.isDuplicate }
    }

    val defaultDistSubject = activeSubjects.firstOrNull() ?: Subjects.PHYSICS
    val activeDistribution = if (subjectFilter != "All") {
        snap.distributions[subjectFilter]
    } else {
        snap.distributions[defaultDistSubject] ?: snap.distributions.values.firstOrNull()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${ExamTypes.shortName(snap.examType)} Predictions",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = "Syllabus: ${snap.latestRun?.syllabusVersion ?: "Active"} • ${snap.latestRun?.yearRangeLabel ?: "—"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onExportReportPdf,
                    modifier = Modifier.height(48.dp).testTag("export_report_pdf_button"),
                ) {
                    Icon(Icons.Outlined.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("PDF")
                }
            }
        }

        item {
            ExamCategorySelector(
                categories = state.examCategories,
                activeExamType = state.activeExamType,
                onSelect = onSelectExam,
            )
        }

        // Dataset Selection & Predict Control Panel
        item {
            JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Dataset for Prediction", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            text = "$eligiblePaperCount papers • $eligibleQuestionCount Qs",
                            color = if (eligiblePaperCount > 0) ext.confHigh else ext.confMedium,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.prefs.datasetScope != DatasetScopes.SELECTED_PAPERS,
                            onClick = { onSelectDatasetScope(DatasetScopes.VERIFIED_UPLOADED_ONLY) },
                            label = { Text("A: All Verified Uploads", maxLines = 1) },
                            modifier = Modifier.testTag("scope_verified_uploads"),
                        )
                        FilterChip(
                            selected = state.prefs.datasetScope == DatasetScopes.SELECTED_PAPERS,
                            onClick = { onSelectDatasetScope(DatasetScopes.SELECTED_PAPERS) },
                            label = { Text("B: Selected Verified Only", maxLines = 1) },
                            modifier = Modifier.testTag("scope_selected_papers"),
                        )
                    }
                    Text(
                        text = "Completeness: ${distinctYears.size} year(s) (${if (distinctYears.isEmpty()) "none" else "${distinctYears.first()}–${distinctYears.last()}"}) • $distinctShifts shift(s) • $excludedFlaggedCount flagged duplicate/unreadable Q(s) excluded",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = fromYearText,
                            onValueChange = { fromYearText = it.filter(Char::isDigit).take(4) },
                            label = { Text("From Yr") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f),
                        )
                        OutlinedTextField(
                            value = toYearText,
                            onValueChange = { toYearText = it.filter(Char::isDigit).take(4) },
                            label = { Text("To Yr") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f),
                        )
                        OutlinedButton(
                            onClick = {
                                val f = fromYearText.toIntOrNull() ?: state.prefs.fromYearFilter
                                val t = toYearText.toIntOrNull() ?: state.prefs.toYearFilter
                                onUpdateYearRange(f, t)
                            },
                            modifier = Modifier.weight(0.8f).height(48.dp),
                        ) {
                            Text("Apply")
                        }
                    }
                    Button(
                        onClick = onPredictNow,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("predict_next_paper_button"),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("PREDICT NEXT QUESTION PAPER", maxLines = 1)
                    }
                }
            }
        }

        // Empty verified dataset notice
        if (eligiblePaperCount == 0) {
            item {
                JeeCard(containerColor = ext.warningContainer.copy(alpha = 0.4f)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No verified papers in this dataset scope", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Synthetic or generated papers are strictly excluded from predictions and accuracy scores. Upload authentic previous-year papers in My Question Paper Library and verify them to unlock evidence-based forecasts.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = onOpenLibrary,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("predict_open_library_button"),
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open My Question Paper Library", maxLines = 1)
                        }
                    }
                }
            }
        }

        // Target Year & Subject Filter Chips
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                (listOf("All") + activeSubjects).forEach { subj ->
                    FilterChip(
                        selected = subjectFilter == subj,
                        onClick = { onSelectSubject(subj) },
                        label = { Text(subj, maxLines = 1) },
                        modifier = Modifier.testTag("predict_filter_${subj.lowercase().replace(' ', '_')}"),
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Target:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(2025, 2026, 2027).forEach { y ->
                    FilterChip(
                        selected = state.prefs.targetYear == y,
                        onClick = { onSelectTargetYear(y) },
                        label = { Text(y.toString()) },
                    )
                }
            }
        }

        // Active Model & Staleness Banner
        item {
            snap.latestRun?.let { run ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (run.isStale) {
                        JeeCard(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Predictions are stale — dataset changed",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                    Text(
                                        "Recompute to reflect updated papers, syllabus, or verification status.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = onPredictNow,
                                    modifier = Modifier.height(48.dp).testTag("recompute_stale_button"),
                                ) {
                                    Text("Recompute")
                                }
                            }
                        }
                    }
                    JeeCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Selected Model: ${run.selectedModel}", style = MaterialTheme.typography.titleSmall)
                                Text(run.summaryNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val partialTag = if (run.partialPapersExcludedFromAbsence > 0) {
                                    " • ${run.partialPapersExcludedFromAbsence} partial (pos-only)"
                                } else ""
                                Text(
                                    "Papers: ${run.paperCountUsed} across ${run.independentYearsUsed} yr(s)$partialTag • ${run.calibrationVersion} • Hash ${run.datasetHash.take(8).ifBlank { "legacy" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = onOpenAccuracy) {
                                Icon(Icons.Outlined.ExpandMore, contentDescription = "Open accuracy details")
                            }
                        }
                    }
                }
            }
        }

        // Difficulty & Format Distribution Card
        if (activeDistribution != null) {
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Expected Difficulty & Format (${if (subjectFilter == "All") "$defaultDistSubject sample" else subjectFilter})",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        DifficultyStackedBar(
                            easyShare = activeDistribution.easyShare,
                            moderateShare = activeDistribution.moderateShare,
                            difficultShare = activeDistribution.difficultShare,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill(
                                text = "Numerical ${(activeDistribution.numericalShare * 100).roundToInt()}%",
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (activeDistribution.multiCorrectShare > 0.01) {
                                StatusPill(
                                    text = "Multi-Correct ${(activeDistribution.multiCorrectShare * 100).roundToInt()}%",
                                    color = ext.mathematics,
                                )
                            } else {
                                StatusPill(
                                    text = "MCQ ${(activeDistribution.mcqShare * 100).roundToInt()}%",
                                    color = ext.confHigh,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Chapter Weightage Table
        item {
            JeeCard {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Chapter-Wise Expected Distribution", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Expected questions per paper with empirical appearance rate",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        Text("Chapter", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.5f))
                        Text("Qs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.55f))
                        Text("Marks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.6f))
                        Text("Prob", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.5f))
                        Text("Conf", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.85f))
                    }
                    HorizontalDivider(color = ext.borderSubtle)
                    chapters.forEach { ch ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1.5f)) {
                                Text(ch.chapterName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${ch.subject.take(4)} • ${ch.totalOccurrences} hist • ${ch.trendLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(ch.expectedRangeLabel, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.55f))
                            Text(ch.expectedMarksRange.ifBlank { "—" }, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(0.6f))
                            Text("${(ch.appearanceProbability * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(0.5f))
                            Box(modifier = Modifier.weight(0.85f)) {
                                ConfidenceBadge(ch.confidenceLabel)
                            }
                        }
                        HorizontalDivider(color = ext.borderSubtle.copy(alpha = 0.6f))
                    }
                }
            }
        }

        // Pattern Change Alerts
        if (snap.patternChanges.isNotEmpty()) {
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Pattern-Change Detection", style = MaterialTheme.typography.titleMedium)
                        snap.patternChanges.take(4).forEach { alert ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = if (alert.isSignificant) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Text("${alert.subject} • ${alert.title}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        StatusPill(alert.deltaLabel, MaterialTheme.colorScheme.tertiary)
                                    }
                                    Text(alert.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Ranked Topic Predictions
        item {
            Column {
                Text("Ranked Topic Predictions (${activeTopics.size})", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Bar = per-paper probability • Bracket = 90% credible interval. Tap any topic for full evidence.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(activeTopics, key = { it.topicId }) { tp ->
            TopicPredictionCard(
                pred = tp,
                expanded = expandedTopicId == tp.topicId,
                onToggle = {
                    expandedTopicId = if (expandedTopicId == tp.topicId) null else tp.topicId
                },
            )
        }

        // Co-occurrence Pairs
        if (snap.coOccurrences.isNotEmpty()) {
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Statistically Meaningful Topic Co-Occurrences", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Topics appearing together across papers/shifts more often than chance (Lift > 1.15).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        snap.coOccurrences.take(6).forEach { pair ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${pair.topicA} + ${pair.topicB}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        Text("${pair.subject} • ${pair.coPaperCount}/${pair.totalPapers} papers", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    StatusPill("Lift ${"%.2f".format(pair.lift)}×", ext.colorForSubject(pair.subject))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Discontinued Syllabus Section
        if (discontinuedTopics.isNotEmpty()) {
            item {
                JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showDiscontinued = !showDiscontinued },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Excluded Discontinued Topics (${discontinuedTopics.size})", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Removed from official ${state.prefs.targetYear} syllabus so old stats don't mislead.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(if (showDiscontinued) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = "Toggle discontinued topics")
                        }
                        AnimatedVisibility(visible = showDiscontinued) {
                            Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                discontinuedTopics.forEach { d ->
                                    Text(
                                        "• ${d.chapterName}: ${d.topicName} (${d.subject}) — ${d.explanation}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            HonestyBanner(
                text = "Reminder: Lower-ranked active syllabus topics can still be tested. Never skip a chapter solely based on probability estimates.",
                isWarning = true,
            )
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun TopicPredictionCard(
    pred: TopicPredictionEntity,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val ext = LocalJeeColors.current
    val subjColor = ext.colorForSubject(pred.subject)
    JeeCard(modifier = Modifier.clickable(onClick = onToggle)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SubjectBadge(pred.subject)
                        ConfidenceBadge(pred.confidenceLabel)
                        if (pred.trendLabel == "Rising") {
                            Icon(Icons.Outlined.TrendingUp, contentDescription = "Rising", tint = ext.confVeryHigh, modifier = Modifier.size(16.dp))
                        } else if (pred.trendLabel == "Declining") {
                            Icon(Icons.Outlined.TrendingDown, contentDescription = "Declining", tint = ext.confLow, modifier = Modifier.size(16.dp))
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(pred.topicName, style = MaterialTheme.typography.titleMedium)
                    Text("${pred.chapterName} • ${pred.dominantArchetype}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "${(pred.appearanceProbability * 100).roundToInt()}%",
                        style = MaterialTheme.typography.headlineSmall,
                        color = subjColor,
                    )
                    Text(
                        "Exp ${pred.expectedRangeLabel} Qs",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ProbabilityBarWithCi(
                probability = pred.appearanceProbability,
                lowerCi = pred.lowerCi,
                upperCi = pred.upperCi,
                color = subjColor,
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${pred.ciMethodLabel}: ${(pred.lowerCi * 100).roundToInt()}%–${(pred.upperCi * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (pred.yearCoverageAvailable && pred.yearCoverageProbability >= 0.0) {
                        "Obs. yr est: ${(pred.yearCoverageProbability * 100).roundToInt()}%"
                    } else {
                        "Yr est: Need ≥2 yrs"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    HorizontalDivider(color = ext.borderSubtle)
                    Text("Evidence & Rationale", style = MaterialTheme.typography.titleSmall)
                    Text(pred.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Evidence: ${pred.evidenceStrength} • Expected Marks: ${"%.1f".format(pred.expectedMarks)} • Difficulty: ${pred.dominantDifficulty}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        buildString {
                            append("Overall paper: ${(pred.appearanceProbability * 100).roundToInt()}%")
                            if (pred.sessionCoverageAvailable && pred.sessionAppearanceProbability >= 0.0) {
                                append(" • Session paper: ${(pred.sessionAppearanceProbability * 100).roundToInt()}%")
                            } else {
                                append(" • Session paper: Unavailable")
                            }
                            if (pred.sessionAtLeastOnceAvailable && pred.sessionAtLeastOnceProbability >= 0.0) {
                                append(" • Full session ≥1× (corr.): ${(pred.sessionAtLeastOnceProbability * 100).roundToInt()}%")
                                if (pred.sessionAtLeastOnceLow >= 0.0 && pred.sessionAtLeastOnceHigh >= 0.0) {
                                    append(" [${(pred.sessionAtLeastOnceLow * 100).roundToInt()}–${(pred.sessionAtLeastOnceHigh * 100).roundToInt()}%]")
                                }
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (pred.rhoSensitivitySummary.isNotBlank()) {
                        Text(
                            pred.rhoSensitivitySummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        pred.yearCoverageScopeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (pred.forecastScopeNote.isNotBlank()) {
                        Text(
                            pred.forecastScopeNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    if (pred.appearedYearsCsv.isNotBlank()) {
                        Text(
                            "Appeared Years: ${pred.appearedYearsCsv}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (pred.paperRefsCsv.isNotBlank()) {
                        Text(
                            "Paper References: ${pred.paperRefsCsv}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val breakdownPairs = remember(pred.modelBreakdownJson) {
                        try {
                            val obj = JSONObject(pred.modelBreakdownJson)
                            obj.keys().asSequence().map { k -> k to obj.optDouble(k) }.toList()
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    if (breakdownPairs.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text("Model Probabilities (Per-Paper):", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        breakdownPairs.forEach { (model, prob) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(model, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${(prob * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
