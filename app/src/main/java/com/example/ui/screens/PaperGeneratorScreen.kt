package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.Subjects
import com.example.ml.PaperGenerator
import com.example.ui.MainUiState
import com.example.ui.components.ConfidenceBadge
import com.example.ui.components.ExamCategorySelector
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.theme.LocalJeeColors
import org.json.JSONArray
import kotlin.math.roundToInt

@Composable
fun PaperGeneratorScreen(
    state: MainUiState,
    onSelectExam: (String) -> Unit,
    onGenerate: (subjectScope: String, difficulty: String, count: Int) -> Unit,
    onOpenSavedPaper: (Long) -> Unit,
    onDeleteSavedPaper: (Long) -> Unit,
    onExportPdf: () -> Unit,
    modifier: Modifier = Modifier,
    onGenerateWithMode: ((subjectScope: String, difficulty: String, count: Int, useGemmaMode: Boolean) -> Unit)? = null,
    onCancelGeneration: () -> Unit = {},
    onStartMockTest: (Long) -> Unit = {},
    onOpenMockResult: (Long) -> Unit = {},
    onDeleteMockAttempt: (Long) -> Unit = {},
    onRevertQuestion: (GeneratedQuestionEntity) -> Unit = {},
) {
    val snap = state.currentSnapshot
    val activeSubjects = remember(state.activeCategory, snap.syllabus) {
        state.activeCategory?.subjectList()
            ?: snap.syllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
    }
    var subjectScope by remember(state.activeExamType) { mutableStateOf("All") }
    var difficulty by remember { mutableStateOf("Balanced") }
    var questionCount by remember { mutableIntStateOf(12) }
    var useGemmaMode by remember { mutableStateOf(false) }
    var expandedQId by remember { mutableStateOf<Long?>(null) }

    val activePaper = snap.generatedPapers.firstOrNull { it.id == state.activeGeneratedPaperId }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text("Expected Practice Paper", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Exam-specific blueprint variants anchored to predicted topics & verified syllabus.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            HonestyBanner(
                text = PaperGenerator.disclaimerFor(state.activeExamType),
                isWarning = true,
            )
        }

        item {
            ExamCategorySelector(
                categories = state.examCategories,
                activeExamType = state.activeExamType,
                onSelect = onSelectExam,
            )
        }

        // Blueprint Builder Card
        item {
            JeeCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Configure Paper Blueprint", style = MaterialTheme.typography.titleMedium)
                    state.activeCategory?.paperPatternLabel?.takeIf { it.isNotBlank() }?.let { pattern ->
                        StatusPill(pattern, MaterialTheme.colorScheme.primary)
                    }

                    Text("Subject Scope", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf("All") + activeSubjects).forEach { s ->
                            FilterChip(
                                selected = subjectScope == s,
                                onClick = { subjectScope = s },
                                label = { Text(s, maxLines = 1) },
                            )
                        }
                    }

                    Text("Difficulty Preference", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Balanced", "Moderate", "Challenging").forEach { d ->
                            FilterChip(
                                selected = difficulty == d,
                                onClick = { difficulty = d },
                                label = { Text(d) },
                            )
                        }
                    }

                    Text("Question Count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(9, 12, 18, 25, 30, 75).forEach { c ->
                            FilterChip(
                                selected = questionCount == c,
                                onClick = { questionCount = c },
                                label = {
                                    Text(
                                        when (c) {
                                            75 -> "75 Qs (180m)"
                                            25 -> "25 Qs (60m)"
                                            else -> "$c Qs"
                                        },
                                        maxLines = 1,
                                    )
                                },
                            )
                        }
                    }

                    Text("Generation Mode", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !useGemmaMode,
                            onClick = { useGemmaMode = false },
                            label = { Text("Grounded Blueprint (Instant)", maxLines = 1) },
                        )
                        FilterChip(
                            selected = useGemmaMode,
                            onClick = { useGemmaMode = true },
                            label = { Text(if (state.localModelStatus.runtimeAvailable) "Local Gemma Variations" else "Gemma (Unavailable • Fallback)", maxLines = 1) },
                        )
                    }
                    if (useGemmaMode && !state.localModelStatus.runtimeAvailable) {
                        Text(
                            "No ready Gemma .litertlm model on 6 GB+ RAM detected — paper will assemble via Grounded Blueprint Mode automatically.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (state.isGeneratingPaper) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Generating ${state.genProgressCompleted} / ${state.genProgressTotal.coerceAtLeast(1)} — ${state.genProgressSubject.ifBlank { "Preparing..." }}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            LinearProgressIndicator(
                                progress = {
                                    if (state.genProgressTotal > 0) {
                                        (state.genProgressCompleted.toFloat() / state.genProgressTotal.toFloat()).coerceIn(0f, 1f)
                                    } else 0f
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(
                                onClick = onCancelGeneration,
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("cancel_paper_generation_button"),
                            ) {
                                Text("Cancel (Keep Grounded Blueprint)")
                            }
                        }
                    } else {
                        Button(
                            onClick = {
                                if (onGenerateWithMode != null) {
                                    onGenerateWithMode(subjectScope, difficulty, questionCount, useGemmaMode)
                                } else {
                                    onGenerate(subjectScope, difficulty, questionCount)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("generate_paper_button"),
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Generate ${ExamTypes.shortName(snap.examType)} Practice Paper")
                        }
                    }
                }
            }
        }

        // Active Paper Questions
        if (activePaper != null && state.activeGeneratedQuestions.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${activePaper.questionCount}-Q ${ExamTypes.shortName(activePaper.examType)} Paper", style = MaterialTheme.typography.titleMedium)
                            Text(activePaper.blueprintLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(
                            onClick = onExportPdf,
                            modifier = Modifier.height(48.dp).testTag("export_practice_pdf_button"),
                        ) {
                            Icon(Icons.Outlined.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("PDF Key")
                        }
                    }
                    Button(
                        onClick = { onStartMockTest(activePaper.id) },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("start_cbt_test_button"),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start CBT Test (${if (activePaper.questionCount == 75) "180m" else if (activePaper.questionCount == 25) "60m" else "Timed"} • +4/−1)")
                    }
                }
            }

            items(state.activeGeneratedQuestions, key = { it.id }) { q ->
                GeneratedQuestionCard(
                    q = q,
                    showSolution = expandedQId == q.id,
                    onToggle = { expandedQId = if (expandedQId == q.id) null else q.id },
                    onRevert = { onRevertQuestion(q) },
                )
            }
        }

        // Saved Generated Papers List
        if (snap.generatedPapers.isNotEmpty()) {
            item {
                Text("Saved Practice Papers (${snap.generatedPapers.size})", style = MaterialTheme.typography.titleMedium)
            }
            items(snap.generatedPapers, key = { "gp_${it.id}" }) { gp ->
                JeeCard(
                    modifier = Modifier.clickable { onOpenSavedPaper(gp.id) }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${gp.targetYear} • ${gp.subjectScope} • ${gp.questionCount} Qs", style = MaterialTheme.typography.titleSmall)
                            Text("${gp.difficultyPreference} • ${gp.syllabusVersion}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(
                            onClick = { onStartMockTest(gp.id) },
                            modifier = Modifier.testTag("saved_paper_start_cbt_${gp.id}"),
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Start CBT Test", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { onDeleteSavedPaper(gp.id) }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete practice paper", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        // Recent CBT Mock Attempts
        if (snap.mockAttempts.isNotEmpty()) {
            item {
                Text("Recent CBT Mock Attempts (${snap.mockAttempts.size})", style = MaterialTheme.typography.titleMedium)
            }
            items(snap.mockAttempts.take(5), key = { "ma_${it.attemptId}" }) { attempt ->
                JeeCard(
                    modifier = Modifier.clickable { onOpenMockResult(attempt.attemptId) }
                        .testTag("mock_attempt_card_${attempt.attemptId}"),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${attempt.totalScore}/${attempt.maxScore} • ${attempt.paperTitle}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Acc: ${attempt.accuracyPct.roundToInt()}% • P:${attempt.physicsScore} C:${attempt.chemistryScore} M:${attempt.mathsScore}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onDeleteMockAttempt(attempt.attemptId) }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete mock attempt", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun GeneratedQuestionCard(
    q: GeneratedQuestionEntity,
    showSolution: Boolean,
    onToggle: () -> Unit,
    onRevert: () -> Unit,
) {
    val ext = LocalJeeColors.current
    val options = remember(q.optionsJson) {
        try {
            val arr = JSONArray(q.optionsJson)
            List(arr.length()) { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    JeeCard(modifier = Modifier.clickable(onClick = onToggle)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Q${q.questionNumber}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    SubjectBadge(q.subject)
                    ConfidenceBadge(q.confidenceLabel)
                }
                StatusPill("+${q.marks}/−${q.negativeMarks}", MaterialTheme.colorScheme.primary)
            }

            Text(
                "${q.chapterName} → ${q.topicName} • ${q.questionType} • ${q.difficulty}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (q.isAiVariation) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = ext.confLow.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth().testTag("generator_gemma_chip_${q.questionNumber}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                Icons.Outlined.WarningAmber,
                                contentDescription = "Verify Gemma variation math",
                                tint = ext.confLow,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                "Local Gemma Variation · Verify Math",
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.confLow,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (q.originalSlotJson.isNotBlank()) {
                            OutlinedButton(
                                onClick = onRevert,
                                modifier = Modifier.height(48.dp).testTag("revert_gemma_q_${q.questionNumber}"),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                            ) {
                                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Revert to PYQ", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            Text(q.questionText, style = MaterialTheme.typography.bodyMedium)

            if (options.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    options.forEach { opt ->
                        Text("  $opt", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Evidence: ${(q.supportingProbability * 100).roundToInt()}% prob • ${q.historicalEvidence} Refs: ${q.sourcePaperRefs}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (showSolution) "Hide Answer & Solution" else "Tap to Reveal Answer & Solution",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(if (showSolution) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }

            AnimatedVisibility(visible = showSolution) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = ext.borderSubtle)
                    Text("Correct Answer: ${q.correctAnswer}", style = MaterialTheme.typography.titleSmall, color = ext.confVeryHigh)
                    Text(q.solution, style = MaterialTheme.typography.bodySmall)
                    Text(q.originLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
