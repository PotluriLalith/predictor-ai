package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.ml.CbtQuestionStatus
import com.example.ml.MockExamEngine
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalJeeColors
import kotlinx.coroutines.delay
import org.json.JSONArray

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MockTestScreen(
    paper: GeneratedPaperEntity,
    questions: List<GeneratedQuestionEntity>,
    onSubmit: (
        responses: Map<Int, String>,
        timeSpentByIndex: Map<Int, Int>,
        statusByIndex: Map<Int, CbtQuestionStatus>,
        autoSubmitted: Boolean,
    ) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sortedQuestions = remember(questions) { questions.sortedBy { it.questionNumber } }
    val subjects = remember(sortedQuestions) {
        sortedQuestions.map { it.subject }.distinct().ifEmpty { listOf("General") }
    }

    val totalSeconds = remember(sortedQuestions.size) {
        MockExamEngine.durationSecondsForPaper(sortedQuestions.size)
    }
    var remainingSeconds by rememberSaveable(paper.id) { mutableIntStateOf(totalSeconds) }
    var isPaused by rememberSaveable(paper.id) { mutableStateOf(false) }
    var hasSubmitted by rememberSaveable(paper.id) { mutableStateOf(false) }

    var currentIndex by rememberSaveable(paper.id) { mutableIntStateOf(0) }
    val responses = remember(paper.id) { mutableStateMapOf<Int, String>() }
    val statuses = remember(paper.id) {
        mutableStateMapOf<Int, CbtQuestionStatus>().apply {
            sortedQuestions.indices.forEach { idx ->
                this[idx] = if (idx == 0) CbtQuestionStatus.NOT_ANSWERED else CbtQuestionStatus.NOT_VISITED
            }
        }
    }
    val timeSpent = remember(paper.id) { mutableStateMapOf<Int, Int>() }

    var showPaletteSheet by remember { mutableStateOf(false) }
    var showSubmitDialog by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }

    fun finishExam(autoSubmitted: Boolean) {
        if (hasSubmitted) return
        hasSubmitted = true
        onSubmit(responses.toMap(), timeSpent.toMap(), statuses.toMap(), autoSubmitted)
    }

    BackHandler { showExitDialog = true }

    // 1-second CBT countdown & active question time tracker
    LaunchedEffect(isPaused, hasSubmitted, currentIndex) {
        while (!isPaused && !hasSubmitted && remainingSeconds > 0) {
            delay(1000L)
            remainingSeconds = (remainingSeconds - 1).coerceAtLeast(0)
            timeSpent[currentIndex] = (timeSpent[currentIndex] ?: 0) + 1
            if (remainingSeconds == 0) {
                finishExam(autoSubmitted = true)
            }
        }
    }

    fun jumpToQuestion(targetIdx: Int) {
        if (targetIdx !in sortedQuestions.indices) return
        if (statuses[targetIdx] == CbtQuestionStatus.NOT_VISITED) {
            statuses[targetIdx] = CbtQuestionStatus.NOT_ANSWERED
        }
        currentIndex = targetIdx
    }

    if (sortedQuestions.isEmpty()) {
        Column(
            modifier = modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No questions available for this CBT test.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onExit, modifier = Modifier.height(48.dp)) { Text("Back") }
        }
        return
    }

    val currentQ = sortedQuestions[currentIndex.coerceIn(0, sortedQuestions.lastIndex)]
    val isNumerical = MockExamEngine.isNumericalQuestion(currentQ)
    val options = remember(currentQ.optionsJson) {
        try {
            val arr = JSONArray(currentQ.optionsJson)
            List(arr.length()) { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }
    val selectedSubjectTab = subjects.indexOf(currentQ.subject).coerceAtLeast(0)
    val currentResp = responses[currentIndex].orEmpty()
    val answeredCount = statuses.values.count {
        it == CbtQuestionStatus.ANSWERED || it == CbtQuestionStatus.ANSWERED_AND_MARKED
    }
    val markedCount = statuses.values.count {
        it == CbtQuestionStatus.MARKED_FOR_REVIEW || it == CbtQuestionStatus.ANSWERED_AND_MARKED
    }
    val ext = LocalJeeColors.current

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // NTA CBT Header Bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = { showExitDialog = true },
                    modifier = Modifier.testTag("cbt_exit_button"),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Exit Mock Test")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${ExamTypes.shortName(paper.examType)} CBT Mock",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Time Left: ${formatTimer(remainingSeconds)}${if (isPaused) " • PAUSED" else ""}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (remainingSeconds <= 300) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("cbt_timer_text"),
                    )
                }
                IconButton(
                    onClick = { isPaused = !isPaused },
                    modifier = Modifier.testTag("cbt_pause_button"),
                ) {
                    Icon(
                        if (isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                        contentDescription = if (isPaused) "Resume Timer" else "Pause Timer",
                    )
                }
                IconButton(
                    onClick = { showPaletteSheet = true },
                    modifier = Modifier.testTag("cbt_palette_button"),
                ) {
                    Icon(Icons.Outlined.GridView, contentDescription = "Open Question Palette")
                }
                TextButton(
                    onClick = { showSubmitDialog = true },
                    modifier = Modifier.height(48.dp).testTag("cbt_submit_button"),
                ) {
                    Text("Submit", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Subject Tabs
        TabRow(selectedTabIndex = selectedSubjectTab) {
            subjects.forEachIndexed { tabIdx, subj ->
                val indicesInSubj = sortedQuestions.mapIndexedNotNull { idx, q -> if (q.subject == subj) idx else null }
                val solvedInSubj = indicesInSubj.count { idx ->
                    val s = statuses[idx]
                    s == CbtQuestionStatus.ANSWERED || s == CbtQuestionStatus.ANSWERED_AND_MARKED
                }
                Tab(
                    selected = selectedSubjectTab == tabIdx,
                    onClick = { indicesInSubj.firstOrNull()?.let(::jumpToQuestion) },
                    text = {
                        Text(
                            "${subj.take(5)} ($solvedInSubj/${indicesInSubj.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.testTag("cbt_subject_tab_${subj.lowercase()}"),
                )
            }
        }

        // Main Question Body
        if (isPaused) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Test Paused", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Answered $answeredCount of ${sortedQuestions.size} • Marked $markedCount",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { isPaused = false },
                    modifier = Modifier.height(48.dp).testTag("cbt_resume_button"),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Resume CBT Test")
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Q${currentQ.questionNumber} / ${sortedQuestions.size}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        StatusPill(
                            text = if (isNumerical) "Sec B • Numerical" else "Sec A • MCQ",
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    StatusPill(
                        text = if (paper.examType == ExamTypes.JEE_MAIN) "+4 / −1" else "+${currentQ.marks} / −${currentQ.negativeMarks}",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (currentQ.isAiVariation) {
                    Surface(
                        color = ext.confLow.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, ext.confLow.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth().testTag("cbt_gemma_warning_chip"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Outlined.WarningAmber,
                                contentDescription = "AI variation warning",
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
                    }
                }

                Text(
                    "${currentQ.subject} • ${currentQ.chapterName} • ${currentQ.difficulty}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                JeeCard {
                    Text(
                        text = currentQ.questionText,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(16.dp),
                    )
                }

                if (isNumerical) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = currentResp,
                            onValueChange = { input ->
                                val filtered = input.filter { it.isDigit() || it == '.' || it == '-' }
                                responses[currentIndex] = filtered
                            },
                            label = { Text("Enter Numerical Answer") },
                            placeholder = { Text("e.g., 42 or 3.14") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth().testTag("cbt_numerical_input"),
                        )
                        Text(
                            "JEE Main 2025–2027 Rule: Mandatory numerical (+4 correct within ±0.01, −1 incorrect, 0 unattempted).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val keys = listOf("A", "B", "C", "D")
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        keys.forEachIndexed { optIdx, key ->
                            val labelText = options.getOrNull(optIdx)?.takeIf { it.isNotBlank() } ?: "Option $key"
                            val isSelected = currentResp.equals(key, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else ext.borderSubtle,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { responses[currentIndex] = key }
                                    .testTag("cbt_option_$key"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            key,
                                            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                    Text(labelText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom NTA Action Controls
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            responses.remove(currentIndex)
                            statuses[currentIndex] = MockExamEngine.nextPaletteStatus(hasResponse = false, markForReview = false)
                        },
                        modifier = Modifier.height(48.dp).testTag("cbt_clear_button"),
                    ) {
                        Text("Clear")
                    }
                    OutlinedButton(
                        onClick = {
                            val hasResp = responses[currentIndex].orEmpty().isNotBlank()
                            statuses[currentIndex] = MockExamEngine.nextPaletteStatus(hasResponse = hasResp, markForReview = true)
                            if (currentIndex < sortedQuestions.lastIndex) jumpToQuestion(currentIndex + 1)
                        },
                        modifier = Modifier.height(48.dp).testTag("cbt_mark_review_button"),
                    ) {
                        Text("Mark & Next")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { if (currentIndex > 0) jumpToQuestion(currentIndex - 1) },
                        enabled = currentIndex > 0,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("cbt_prev_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Previous")
                    }
                    Button(
                        onClick = {
                            val hasResp = responses[currentIndex].orEmpty().isNotBlank()
                            statuses[currentIndex] = MockExamEngine.nextPaletteStatus(hasResponse = hasResp, markForReview = false)
                            if (currentIndex < sortedQuestions.lastIndex) jumpToQuestion(currentIndex + 1) else showSubmitDialog = true
                        },
                        modifier = Modifier.weight(1.4f).height(48.dp).testTag("cbt_save_next_button"),
                    ) {
                        Text(if (currentIndex < sortedQuestions.lastIndex) "Save & Next" else "Save & Submit")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    if (showPaletteSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPaletteSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Question Palette (${sortedQuestions.size} Qs)", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CbtQuestionStatus.entries.forEach { st ->
                        val cnt = statuses.values.count { it == st }
                        FilterChip(
                            selected = false,
                            onClick = {},
                            label = { Text("${st.label}: $cnt", style = MaterialTheme.typography.labelSmall) },
                            leadingIcon = {
                                Box(
                                    Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(paletteColor(st))
                                )
                            },
                        )
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 52.dp),
                    modifier = Modifier.fillMaxWidth().height(280.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(sortedQuestions.indices.toList()) { idx ->
                        val st = statuses[idx] ?: CbtQuestionStatus.NOT_VISITED
                        val isCurrent = idx == currentIndex
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = paletteColor(st),
                            border = if (isCurrent) BorderStroke(2.5.dp, MaterialTheme.colorScheme.onBackground) else null,
                            modifier = Modifier
                                .height(48.dp)
                                .clickable {
                                    jumpToQuestion(idx)
                                    showPaletteSheet = false
                                }
                                .testTag("cbt_palette_q_${idx + 1}"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    "${sortedQuestions[idx].questionNumber}",
                                    fontWeight = FontWeight.Bold,
                                    color = paletteContentColor(st),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showSubmitDialog) {
        val unattempted = sortedQuestions.indices.count { responses[it].orEmpty().isBlank() }
        AlertDialog(
            onDismissRequest = { showSubmitDialog = false },
            title = { Text("Submit CBT Mock Test?") },
            text = {
                Text("Answered: $answeredCount • Marked for review: $markedCount • Unattempted: $unattempted.\n\nScoring uses strict JEE Main +4/−1 rules for both MCQ and Numerical sections.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSubmitDialog = false
                        finishExam(autoSubmitted = false)
                    },
                    modifier = Modifier.height(48.dp).testTag("cbt_confirm_submit_button"),
                ) {
                    Text("Submit & Score")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSubmitDialog = false },
                    modifier = Modifier.height(48.dp),
                ) { Text("Continue Test") }
            },
        )
    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("Exit Mock Test?") },
            text = { Text("Leaving now discards this unsubmitted attempt. Submit first if you want your score and weak-chapter report saved.") },
            confirmButton = {
                Button(
                    onClick = {
                        showExitDialog = false
                        onExit()
                    },
                    modifier = Modifier.height(48.dp),
                ) { Text("Exit Without Saving") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showExitDialog = false },
                    modifier = Modifier.height(48.dp),
                ) { Text("Stay") }
            },
        )
    }
}

private fun formatTimer(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@Composable
private fun paletteColor(status: CbtQuestionStatus): Color = when (status) {
    CbtQuestionStatus.NOT_VISITED -> MaterialTheme.colorScheme.surfaceVariant
    CbtQuestionStatus.NOT_ANSWERED -> Color(0xFFD93025)
    CbtQuestionStatus.ANSWERED -> Color(0xFF188038)
    CbtQuestionStatus.MARKED_FOR_REVIEW -> Color(0xFF7B1FA2)
    CbtQuestionStatus.ANSWERED_AND_MARKED -> Color(0xFF00897B)
}

@Composable
private fun paletteContentColor(status: CbtQuestionStatus): Color = when (status) {
    CbtQuestionStatus.NOT_VISITED -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> Color.White
}
