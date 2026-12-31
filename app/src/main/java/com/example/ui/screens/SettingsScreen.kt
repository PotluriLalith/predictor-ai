package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ml.ModelNames
import com.example.ml.PredictionEngine
import com.example.ui.MainUiState
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard

@Composable
fun SettingsScreen(
    state: MainUiState,
    onSetThemeMode: (String) -> Unit,
    onToggleModel: (String) -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onClearLibrary: () -> Unit,
    onBack: () -> Unit,
    onToggleStrictSyllabus: (Boolean) -> Unit = {},
    onToggleNtaPriors: (Boolean) -> Unit = {},
    onSetLlmBackendMode: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    var showResetConfirm by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Settings & Local Engine", style = MaterialTheme.typography.titleLarge)
                Text("Models, privacy, backups & appearance", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                HonestyBanner(
                    text = "Privacy Guarantee: Zero INTERNET permission in AndroidManifest, zero external AI API keys. Uploaded papers, OCR text, and SQLite models remain strictly on this device."
                )
            }

            // Data Integrity Notice
            item {
                JeeCard {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Authentic User-Uploaded Data Only", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Synthetic historical question papers are never seeded into production predictions or accuracy checks. Only your verified uploads enter model training.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ML Model Toggles
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Ensemble Candidate Models", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Disable any model that reduces backtesting performance. Engine: ${PredictionEngine.MODEL_VERSION} • Local DB schema v10",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ModelNames.TOGGLEABLE_MODELS.forEach { model ->
                            val enabled = model !in state.prefs.disabledModels
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(model, style = MaterialTheme.typography.bodyMedium)
                                Switch(checked = enabled, onCheckedChange = { onToggleModel(model) })
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Strict Latest NTA Syllabus", style = MaterialTheme.typography.bodyMedium)
                                Text("Hide deleted 2024+ chapters from upcoming forecasts", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = state.prefs.strictLatestSyllabus,
                                onCheckedChange = onToggleStrictSyllabus,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("NTA Cold-Start Blueprint Priors", style = MaterialTheme.typography.bodyMedium)
                                Text("Statistical metadata only (never fake papers) for 0–5 uploads", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = state.prefs.useNtaPriors,
                                onCheckedChange = onToggleNtaPriors,
                            )
                        }
                    }
                }
            }

            // On-Device Gemma Backend Acceleration
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("On-Device Gemma Acceleration", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "LiteRT-LM backend preference (active: ${state.localModelStatus.backendLabel}). Auto tries GPU first and falls back cleanly to CPU.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            com.example.ml.LocalLlmManager.LlmBackendMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = state.prefs.llmBackendMode == mode.key,
                                    onClick = { onSetLlmBackendMode(mode.key) },
                                    label = { Text(mode.label, maxLines = 1) },
                                )
                            }
                        }
                    }
                }
            }

            // Theme
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Theme Mode", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("SYSTEM" to "System", "LIGHT" to "Light", "DARK" to "Dark").forEach { (key, label) ->
                                FilterChip(
                                    selected = state.prefs.themeMode == key,
                                    onClick = { onSetThemeMode(key) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
            }

            // Local Backup & Reset
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Local Data Management", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Active exam libraries: ${state.examCategories.size} • Main: ${state.mainSnapshot.papers.size} papers • Advanced: ${state.advSnapshot.papers.size} papers",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onExportBackup,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("export_backup_button"),
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Export Full Backup (ZIP)")
                        }
                        OutlinedButton(
                            onClick = onRestoreBackup,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("restore_backup_button"),
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Restore Backup (ZIP / JSON)")
                        }
                        OutlinedButton(
                            onClick = { showResetConfirm = true },
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("clear_library_button"),
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Clear Local Library Data")
                        }
                    }
                }
            }

            // Open Source & Architecture Note
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Engine & Licensing Info", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "• PDF Extraction: Apache PDFBox-Android (Apache 2.0)\n• Offline OCR: Bundled Google ML Kit Text Recognition + Android PdfRenderer\n• Semantic Classifier: Local BM25 + char 3-gram cosine similarity & near-duplicate detection\n• On-device SQLite via AndroidX Room (Apache 2.0)\n• Statistical & ML Engine: Kotlin Beta-Binomial, Exponential Recency Decay, L2 Logistic Regression & Inverse-Brier Ensemble\n• Study Assistant: ${state.localModelStatus.engineLabel} (optional .gguf/.task staging in Assistant tab; zero cloud APIs)\n• PDF Export: Android native PdfDocument API\n• Bundled Fonts: Space Grotesk, Inter, JetBrains Mono (SIL OFL)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Clear Local Library Data?") },
            text = { Text("This deletes all uploaded papers, extracted questions, evaluations, predictions, and generated practice papers from this device. Built-in exam categories and official syllabi remain intact.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        onClearLibrary()
                    }
                ) { Text("Clear Data") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            },
        )
    }
}
