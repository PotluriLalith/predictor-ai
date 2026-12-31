package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.db.ExamTypes
import com.example.ml.AssistantMessage
import com.example.ui.MainUiState
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalJeeColors

@Composable
fun AssistantScreen(
    state: MainUiState,
    onSendQuery: (String) -> Unit,
    onImportLocalModel: () -> Unit,
    onDeleteLocalModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ext = LocalJeeColors.current
    var input by remember { mutableStateOf("") }
    var showModelManager by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val modelStatus = state.localModelStatus
    val firstSubject = state.activeCategory?.subjectList()?.firstOrNull() ?: "Physics"

    val quickPrompts = remember(firstSubject) {
        listOf(
            "Top $firstSubject topics",
            "Show repeating question patterns",
            "How is chapter weightage estimated?",
            "Show honest backtest accuracy",
            "Which topics were removed from syllabus?",
            "Create a 7-day revision plan",
            "Compare JEE Main vs JEE Advanced",
            "Which topics show increasing trends?",
        )
    }

    LaunchedEffect(state.chatMessages.size) {
        if (state.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.chatMessages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Header strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Offline Study Assistant", style = MaterialTheme.typography.titleLarge)
                Text(
                    "SQLite RAG • ${ExamTypes.shortName(state.activeExamType)} local archive",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val isStaged = modelStatus.modelFileName != null
            val isReady = isStaged && modelStatus.runtimeAvailable
            StatusPill(
                text = when {
                    isReady -> "Runtime Ready"
                    isStaged -> "Staged • SQLite RAG"
                    else -> "SQLite RAG Only"
                },
                color = if (isReady) ext.confVeryHigh else ext.confMedium,
            )
        }

        // Collapsible Local Model Manager
        JeeCard(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .clickable { showModelManager = !showModelManager },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(modelStatus.engineLabel, style = MaterialTheme.typography.labelLarge)
                            Text(
                                "RAM: ${modelStatus.availableRamMb} MB free / ${modelStatus.totalRamMb} MB • Zero cloud calls",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Icon(
                        if (showModelManager) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = "Toggle local model manager",
                    )
                }
                AnimatedVisibility(visible = showModelManager) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            text = modelStatus.detailNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val stagedName = modelStatus.modelFileName
                        if (stagedName != null) {
                            val sizeMb = (modelStatus.modelSizeBytes / (1024.0 * 1024.0)).let { "%.1f".format(it) }
                            val hashInfo = modelStatus.hashLabel.ifBlank { "Partial SHA-256 ${modelStatus.sha256Prefix} (first 2 MB + size)" }
                            Text(
                                text = "Staged: $stagedName ($sizeMb MB) • $hashInfo",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onImportLocalModel,
                                modifier = Modifier.weight(1f).height(48.dp).testTag("import_local_model_button"),
                            ) {
                                Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Stage .gguf/.task", maxLines = 1)
                            }
                            if (stagedName != null) {
                                TextButton(
                                    onClick = onDeleteLocalModel,
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.height(48.dp).testTag("delete_local_model_button"),
                                ) {
                                    Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Remove")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Messages
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.chatMessages, key = { it.id }) { msg ->
                ChatBubble(msg)
            }
        }

        // Quick Prompt Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            quickPrompts.forEach { prompt ->
                AssistChip(
                    onClick = { onSendQuery(prompt) },
                    label = { Text(prompt, maxLines = 1) },
                )
            }
        }

        // Composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Ask about topics, trends, syllabus, or plan...") },
                modifier = Modifier.weight(1f).testTag("assistant_query_input"),
                singleLine = true,
            )
            FilledIconButton(
                onClick = {
                    if (input.isNotBlank()) {
                        onSendQuery(input)
                        input = ""
                    }
                },
                modifier = Modifier.size(48.dp).testTag("assistant_send_button"),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send question")
            }
        }
    }
}

@Composable
private fun ChatBubble(msg: AssistantMessage) {
    val bg = if (msg.isUser) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surface
    }
    val fg = if (msg.isUser) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (msg.isUser) 16.dp else 4.dp,
                bottomEnd = if (msg.isUser) 4.dp else 16.dp,
            ),
            color = bg,
            tonalElevation = if (msg.isUser) 0.dp else 1.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(if (msg.isUser) 0.84f else 0.94f),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = fg)
                if (!msg.isUser && msg.citations.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
                        msg.citations.take(3).forEach { cite ->
                            Text(
                                text = cite,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
