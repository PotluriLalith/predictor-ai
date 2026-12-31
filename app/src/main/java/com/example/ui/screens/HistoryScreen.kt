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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.example.data.db.SyllabusStatuses
import com.example.ui.MainUiState
import com.example.ui.components.ExamCategorySelector
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.components.YearTrendLineChart
import com.example.ui.theme.LocalJeeColors
import kotlin.math.roundToInt

@Composable
fun HistoryScreen(
    state: MainUiState,
    onSelectExam: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val snap = state.currentSnapshot
    val ext = LocalJeeColors.current
    val summary = snap.syllabusSummary
    val changedTopics = snap.syllabus.filter {
        it.syllabusStatus == SyllabusStatuses.DISCONTINUED || it.syllabusStatus == SyllabusStatuses.REDUCED
    }
    val recurringTopics = snap.topicPredictions
        .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
        .sortedByDescending { it.sampleOccurrences }
        .take(10)

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("history_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Historical Analysis & Syllabus", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Multi-year trends, recurrence & syllabus transitions",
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

            // Year-wise Difficulty & Numerical Trends
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Multi-Year Paper Evolution (${ExamTypes.shortName(snap.examType)})", style = MaterialTheme.typography.titleMedium)
                        YearTrendLineChart(points = snap.yearTrends)
                    }
                }
            }

            // Syllabus Summary
            summary?.let { s ->
                item {
                    JeeCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Syllabus-Version Intelligence", style = MaterialTheme.typography.titleMedium)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                StatusPill("Active ${s.activeCount}", ext.confVeryHigh)
                                StatusPill("Reduced ${s.reducedCount}", ext.confMedium)
                                StatusPill("Removed ${s.discontinuedCount}", MaterialTheme.colorScheme.error)
                            }
                            Text(
                                "Active version: ${snap.latestRun?.syllabusVersion ?: "Current"}. Discontinued chapters remain archived for historical honesty but are zero-weighted in forward predictions.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Discontinued & Reduced Syllabus Details
            if (changedTopics.isNotEmpty()) {
                item {
                    Text("Syllabus Changes & Mappings", style = MaterialTheme.typography.titleMedium)
                }
                items(changedTopics, key = { it.id }) { t ->
                    JeeCard {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                SubjectBadge(t.subject)
                                StatusPill(
                                    text = if (t.syllabusStatus == SyllabusStatuses.DISCONTINUED) "Removed ${t.discontinuedYear ?: "2024"}+" else "Reduced",
                                    color = if (t.syllabusStatus == SyllabusStatuses.DISCONTINUED) MaterialTheme.colorScheme.error else ext.confMedium,
                                )
                            }
                            Text("${t.chapterName} → ${t.topicName}", style = MaterialTheme.typography.titleSmall)
                            if (t.mappingNote.isNotBlank()) {
                                Text(t.mappingNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // Most Recurring Historical Topics
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Highest Historical Recurrence", style = MaterialTheme.typography.titleMedium)
                        recurringTopics.forEach { tp ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tp.topicName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text("${tp.chapterName} • Gap ${tp.recurrenceGapYears} yr • ${tp.trendLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    "${tp.sampleOccurrences} Qs (${(tp.historicalRate * 100).roundToInt()}%)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            HorizontalDivider(color = ext.borderSubtle.copy(alpha = 0.6f))
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
