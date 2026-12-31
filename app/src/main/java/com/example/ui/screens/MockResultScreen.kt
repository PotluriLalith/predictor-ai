package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.MockAttemptAnswerEntity
import com.example.data.db.MockAttemptEntity
import com.example.data.db.TopicPredictionEntity
import com.example.ml.MockExamEngine
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.theme.LocalJeeColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MockResultScreen(
    attempt: MockAttemptEntity,
    answers: List<MockAttemptAnswerEntity>,
    chapterPredictions: List<ChapterPredictionEntity>,
    topicPredictions: List<TopicPredictionEntity>,
    onRetake: () -> Unit,
    onAskAssistantWeakChapters: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDone)

    val subjectStats = remember(answers) { MockExamEngine.computeSubjectStats(answers) }
    val weakChapters = remember(answers, chapterPredictions, topicPredictions) {
        MockExamEngine.rankWeakChapters(answers, chapterPredictions, topicPredictions).take(8)
    }
    var reviewFilter by remember { mutableStateOf("All") }
    var expandedNumber by remember { mutableStateOf<Int?>(null) }

    val filteredAnswers = remember(answers, reviewFilter) {
        when (reviewFilter) {
            "Wrong" -> answers.filter { it.isAttempted && !it.isCorrect && it.maxMarks > 0 }
            "Unattempted" -> answers.filter { !it.isAttempted }
            "Correct" -> answers.filter { it.isAttempted && it.isCorrect }
            else -> answers
        }
    }
    val ext = LocalJeeColors.current

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Mock Test Report", maxLines = 1) },
            navigationIcon = {
                IconButton(onClick = onDone, modifier = Modifier.testTag("mock_result_back_button")) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
            },
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Hero Score Card
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(attempt.paperTitle, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Duration: ${formatElapsed(attempt.durationSec)}${if (attempt.autoSubmitted) " • Auto-submitted" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill("${attempt.accuracyPct.roundToInt()}% Acc", MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            "${attempt.totalScore} / ${attempt.maxScore}",
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = if (attempt.totalScore >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("mock_result_score_text"),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill("${attempt.correctCount} Correct", ext.confVeryHigh)
                            StatusPill("${attempt.incorrectCount} Wrong", MaterialTheme.colorScheme.error)
                            StatusPill("${attempt.unattemptedCount} Left", MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }

            // Action Buttons
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onAskAssistantWeakChapters,
                        modifier = Modifier.weight(1.3f).height(48.dp).testTag("mock_result_ask_weak_button"),
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Analyze Weak Topics")
                    }
                    OutlinedButton(
                        onClick = onRetake,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("mock_result_retake_button"),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retake")
                    }
                }
            }

            // Subject Breakdown
            item {
                Text("Subject Breakdown", style = MaterialTheme.typography.titleMedium)
            }
            items(subjectStats, key = { "subj_${it.subject}" }) { stat ->
                JeeCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SubjectBadge(stat.subject)
                            Text(
                                "${stat.correctCount}✓  ${stat.incorrectCount}✗  ${stat.unattemptedCount}—  •  ${formatElapsed(stat.timeSpentSec)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${stat.score} / ${stat.maxScore}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "${stat.accuracyPct.roundToInt()}% acc",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Weakest Chapters Ranked by Negative Marks + Misses × Predicted Probability
            if (weakChapters.isNotEmpty()) {
                item {
                    Column {
                        Text("Weakest Chapters (Fix First)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Ranked by negative marks lost + misses × predicted exam probability.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(weakChapters, key = { "wk_${it.subject}_${it.chapterName}" }) { wk ->
                    JeeCard {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(wk.chapterName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(wk.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            StatusPill("${wk.accuracyPct.roundToInt()}%", ext.confLow)
                        }
                    }
                }
            }

            // Question-by-Question Review
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Solution Review (${filteredAnswers.size})", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("All", "Wrong", "Unattempted", "Correct").forEach { f ->
                            FilterChip(
                                selected = reviewFilter == f,
                                onClick = { reviewFilter = f },
                                label = { Text(f) },
                            )
                        }
                    }
                }
            }

            items(filteredAnswers, key = { "ans_${it.questionNumber}" }) { ans ->
                val expanded = expandedNumber == ans.questionNumber
                JeeCard(modifier = Modifier.clickable { expandedNumber = if (expanded) null else ans.questionNumber }) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Q${ans.questionNumber}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                SubjectBadge(ans.subject)
                            }
                            val markColor = when {
                                ans.marksAwarded > 0 -> ext.confVeryHigh
                                ans.marksAwarded < 0 -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.outline
                            }
                            StatusPill(
                                text = when {
                                    ans.marksAwarded > 0 -> "+${ans.marksAwarded}"
                                    ans.marksAwarded < 0 -> "${ans.marksAwarded}"
                                    else -> "0"
                                },
                                color = markColor,
                            )
                        }
                        if (ans.isAiVariation) {
                            Surface(color = ext.confLow.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = ext.confLow, modifier = Modifier.size(14.dp))
                                    Text("Local Gemma Variation · Verify Math", style = MaterialTheme.typography.labelSmall, color = ext.confLow)
                                }
                            }
                        }
                        Text(ans.questionText, style = MaterialTheme.typography.bodyMedium)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Your: ${ans.selectedResponse.ifBlank { "Skipped" }}  •  Key: ${ans.correctAnswer}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                        }
                        AnimatedVisibility(visible = expanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                HorizontalDivider(color = ext.borderSubtle)
                                Text(ans.solution, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "Chapter: ${ans.chapterName} • Time: ${ans.timeSpentSec}s • Refs: ${ans.sourcePaperRefs}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

private fun formatElapsed(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val rem = s % 60
    return if (h > 0) "${h}h ${m}m" else if (m > 0) "${m}m ${rem}s" else "${rem}s"
}
