package com.example

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.HistoryEdu
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppTab
import com.example.ui.JeeViewModel
import com.example.ui.SubScreen
import com.example.ui.screens.AccuracyScreen
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MockResultScreen
import com.example.ui.screens.MockTestScreen
import com.example.ui.screens.PaperGeneratorScreen
import com.example.ui.screens.PapersScreen
import com.example.ui.screens.PredictScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.JeePredictorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: JeeViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()
            val darkTheme = when (state.prefs.themeMode) {
                "LIGHT" -> false
                "DARK" -> true
                else -> isSystemInDarkTheme()
            }
            JeePredictorTheme(darkTheme = darkTheme) {
                JeePredictorApp(vm = vm, state = state)
            }
        }
    }
}

private data class NavItem(
    val tab: AppTab,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val testTag: String,
)

private val NAV_ITEMS = listOf(
    NavItem(AppTab.HOME, "Home", Icons.Outlined.Home, Icons.Filled.Home, "nav_home"),
    NavItem(AppTab.PREDICT, "Predict", Icons.Outlined.Analytics, Icons.Filled.Analytics, "nav_predict"),
    NavItem(AppTab.PAPERS, "Library", Icons.Outlined.UploadFile, Icons.Filled.UploadFile, "nav_papers"),
    NavItem(AppTab.GENERATOR, "Paper", Icons.Outlined.Description, Icons.Filled.Description, "nav_generator"),
    NavItem(AppTab.ASSISTANT, "Ask", Icons.Outlined.AutoAwesome, Icons.Filled.AutoAwesome, "nav_assistant"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JeePredictorApp(
    vm: JeeViewModel,
    state: com.example.ui.MainUiState,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.clearSnackbar()
        }
    }

    // Zero-permission SAF Multi-Document Picker (PDF, DOCX, TXT, CSV, JSON, ZIP)
    val docPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            vm.importBulkDocuments(uris)
        }
    }

    // Zero-permission Android Multi-Photo Picker for scanned paper images
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            vm.importBulkDocuments(uris)
        }
    }

    // Native PDF export launchers
    val exportPracticePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { vm.exportActivePracticePaperPdf(it) }
    }

    val exportReportPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { vm.exportIntelligenceReportPdf(it) }
    }

    val exportBackupZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let { vm.exportLibraryBackupZip(it) }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { vm.restoreLibraryBackup(it) }
    }

    val importLocalModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { vm.importLocalModelUri(it) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val isExpanded = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (state.activeSubScreen == SubScreen.NONE) {
                    TopAppBar(
                        title = {
                            Text(
                                text = when (state.activeTab) {
                                    AppTab.HOME -> "JEE Predictor AI"
                                    AppTab.PREDICT -> "Predictions"
                                    AppTab.PAPERS -> "My Question Paper Library"
                                    AppTab.GENERATOR -> "Practice Paper"
                                    AppTab.ASSISTANT -> "Study Assistant"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            IconButton(
                                onClick = { vm.openSubScreen(SubScreen.ACCURACY) },
                                modifier = Modifier.testTag("topbar_accuracy_button"),
                            ) {
                                Icon(Icons.Outlined.Verified, contentDescription = "Accuracy and Backtesting")
                            }
                            IconButton(
                                onClick = { vm.openSubScreen(SubScreen.HISTORY) },
                                modifier = Modifier.testTag("topbar_history_button"),
                            ) {
                                Icon(Icons.Outlined.HistoryEdu, contentDescription = "Historical Analysis")
                            }
                            IconButton(
                                onClick = { vm.openSubScreen(SubScreen.SETTINGS) },
                                modifier = Modifier.testTag("topbar_settings_button"),
                            ) {
                                Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                }
            },
            bottomBar = {
                if (!isExpanded && state.activeSubScreen == SubScreen.NONE) {
                    NavigationBar {
                        NAV_ITEMS.forEach { item ->
                            val selected = state.activeTab == item.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { vm.selectTab(item.tab) },
                                icon = {
                                    Icon(
                                        if (selected) item.selectedIcon else item.icon,
                                        contentDescription = item.label,
                                    )
                                },
                                label = { Text(item.label, maxLines = 1) },
                                modifier = Modifier.testTag(item.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpanded && state.activeSubScreen == SubScreen.NONE) {
                    NavigationRail {
                        Spacer(Modifier.height(12.dp))
                        NAV_ITEMS.forEach { item ->
                            val selected = state.activeTab == item.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { vm.selectTab(item.tab) },
                                icon = {
                                    Icon(
                                        if (selected) item.selectedIcon else item.icon,
                                        contentDescription = item.label,
                                    )
                                },
                                label = { Text(item.label, maxLines = 1) },
                                modifier = Modifier.testTag(item.testTag),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val contentModifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 760.dp)

                    when (state.activeSubScreen) {
                        SubScreen.ACCURACY -> AccuracyScreen(
                            state = state,
                            onSelectExam = vm::selectExamType,
                            onRunBacktest = { mode -> vm.runAnalysis(evaluationMode = mode) },
                            onBack = vm::navigateBackFromSubScreen,
                            modifier = contentModifier,
                        )
                        SubScreen.HISTORY -> HistoryScreen(
                            state = state,
                            onSelectExam = vm::selectExamType,
                            onBack = vm::navigateBackFromSubScreen,
                            modifier = contentModifier,
                        )
                        SubScreen.SETTINGS -> SettingsScreen(
                            state = state,
                            onSetThemeMode = vm::setThemeMode,
                            onToggleModel = vm::toggleModelEnabled,
                            onExportBackup = {
                                exportBackupZipLauncher.launch(com.example.data.backup.LibraryBackupManager.DEFAULT_EXPORT_FILENAME)
                            },
                            onRestoreBackup = {
                                restoreBackupLauncher.launch(
                                    arrayOf("application/zip", "application/x-zip-compressed", "application/json", "text/plain", "*/*")
                                )
                            },
                            onClearLibrary = vm::clearLibraryData,
                            onBack = vm::navigateBackFromSubScreen,
                            onToggleStrictSyllabus = vm::setStrictLatestSyllabus,
                            onToggleNtaPriors = vm::setUseNtaPriors,
                            onSetLlmBackendMode = vm::setLlmBackendMode,
                            modifier = contentModifier,
                        )
                        SubScreen.MOCK_TEST -> {
                            val mockPaper = state.activeMockPaper
                            if (mockPaper != null) {
                                MockTestScreen(
                                    paper = mockPaper,
                                    questions = state.activeMockQuestions,
                                    onSubmit = { responses, timeSpent, statuses, autoSubmitted ->
                                        vm.submitMockTest(responses, timeSpent, statuses, autoSubmitted)
                                    },
                                    onExit = vm::navigateBackFromSubScreen,
                                    modifier = contentModifier,
                                )
                            } else {
                                vm.navigateBackFromSubScreen()
                            }
                        }
                        SubScreen.MOCK_RESULT -> {
                            val attempt = state.activeMockResultAttempt
                            if (attempt != null) {
                                MockResultScreen(
                                    attempt = attempt,
                                    answers = state.activeMockResultAnswers,
                                    chapterPredictions = state.currentSnapshot.chapterPredictions,
                                    topicPredictions = state.currentSnapshot.topicPredictions,
                                    onRetake = { vm.startMockTest(attempt.paperId) },
                                    onAskAssistantWeakChapters = {
                                        vm.sendAssistantQuery("Analyze my weakest chapters from mock tests")
                                        vm.selectTab(AppTab.ASSISTANT)
                                    },
                                    onDone = vm::navigateBackFromSubScreen,
                                    modifier = contentModifier,
                                )
                            } else {
                                vm.navigateBackFromSubScreen()
                            }
                        }
                        SubScreen.NONE -> when (state.activeTab) {
                            AppTab.HOME -> HomeScreen(
                                state = state,
                                onSelectExam = vm::selectExamType,
                                onCreateCustomExam = vm::createCustomExamCategory,
                                onRunAnalysis = { vm.runAnalysis() },
                                onNavigateTab = vm::selectTab,
                                onOpenSubScreen = vm::openSubScreen,
                                modifier = contentModifier,
                            )
                            AppTab.PREDICT -> {
                                val eligiblePapers = vm.eligiblePapersForPrediction(state.currentSnapshot.papers, state.prefs)
                                val eligibleIds = eligiblePapers.map { it.id }.toSet()
                                val eligibleQs = state.currentSnapshot.questions.count {
                                    it.paperId in eligibleIds && it.isVerified && !it.isUnreadable && !it.isDuplicate
                                }
                                PredictScreen(
                                    state = state,
                                    onSelectExam = vm::selectExamType,
                                    onSelectSubject = vm::selectSubject,
                                    onSelectTargetYear = vm::setTargetYear,
                                    onSelectDatasetScope = vm::setDatasetScope,
                                    onUpdateYearRange = vm::setYearRangeFilter,
                                    onPredictNow = { vm.runAnalysis() },
                                    onOpenLibrary = { vm.selectTab(AppTab.PAPERS) },
                                    onExportReportPdf = {
                                        val code = "${state.activeExamType}_Report_${state.prefs.targetYear}.pdf"
                                        exportReportPdfLauncher.launch(code)
                                    },
                                    onOpenAccuracy = { vm.openSubScreen(SubScreen.ACCURACY) },
                                    eligiblePaperCount = eligiblePapers.size,
                                    eligibleQuestionCount = eligibleQs,
                                    modifier = contentModifier,
                                )
                            }
                            AppTab.PAPERS -> PapersScreen(
                                state = state,
                                onSelectExam = vm::selectExamType,
                                onCreateCustomExam = vm::createCustomExamCategory,
                                onPickBulkDocuments = {
                                    docPickerLauncher.launch(
                                        arrayOf(
                                            "application/pdf",
                                            "application/zip",
                                            "application/x-zip-compressed",
                                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                            "text/plain",
                                            "text/csv",
                                            "application/json",
                                            "*/*",
                                        )
                                    )
                                },
                                onPickBulkImages = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onCancelImport = vm::cancelBulkImport,
                                onImportPastedText = vm::importPastedText,
                                onUpdateDraft = vm::updatePendingDraft,
                                onRemoveDraft = vm::removePendingDraft,
                                onAddManualDraft = vm::addManualDraft,
                                onDismissPending = vm::dismissPendingImport,
                                onCommitPending = vm::commitPendingPaper,
                                onDismissBulkReport = vm::dismissBulkReport,
                                onOpenPaperForVerification = vm::openPaperForVerification,
                                onClosePaperVerification = vm::closePaperVerification,
                                onSavePaperMetadata = vm::updatePaperMetadata,
                                onReassignExam = vm::reassignPaperExam,
                                onVerifyAndTrustPaper = { paper, confirmPartial ->
                                    vm.verifyPaperAndTrustForPredictions(paper, confirmPartial)
                                },
                                onTogglePaperSelected = vm::togglePaperSelected,
                                onUpdateQuestion = vm::updateQuestionRecord,
                                onAddQuestionToPaper = vm::addQuestionToPaper,
                                onDeleteQuestionFromPaper = vm::deleteQuestionFromPaper,
                                onLinkAnswerKey = vm::linkAnswerKeyToPaper,
                                onVerifyAllMappedQuestions = vm::verifyAllMappedQuestionsInPaper,
                                onAddSyllabusTopic = vm::addCustomSyllabusTopic,
                                onDeleteSyllabusTopic = vm::deleteSyllabusTopic,
                                onPromoteEvaluation = vm::promoteEvaluatedPaper,
                                onDeletePaper = vm::deletePaper,
                                modifier = contentModifier,
                            )
                            AppTab.GENERATOR -> PaperGeneratorScreen(
                                state = state,
                                onSelectExam = vm::selectExamType,
                                onGenerate = { scope, diff, count -> vm.generatePracticePaper(scope, diff, count, false) },
                                onGenerateWithMode = vm::generatePracticePaper,
                                onCancelGeneration = vm::cancelPaperGeneration,
                                onOpenSavedPaper = vm::openGeneratedPaper,
                                onDeleteSavedPaper = vm::deleteGeneratedPaper,
                                onExportPdf = {
                                    exportPracticePdfLauncher.launch(
                                        "${state.activeExamType}_Expected_Practice_${state.prefs.targetYear}.pdf"
                                    )
                                },
                                onStartMockTest = vm::startMockTest,
                                onOpenMockResult = vm::openMockResult,
                                onDeleteMockAttempt = vm::deleteMockAttempt,
                                onRevertQuestion = vm::revertGeneratedQuestion,
                                modifier = contentModifier,
                            )
                            AppTab.ASSISTANT -> AssistantScreen(
                                state = state,
                                onSendQuery = vm::sendAssistantQuery,
                                onImportLocalModel = { importLocalModelLauncher.launch(arrayOf("*/*")) },
                                onDeleteLocalModel = vm::deleteLocalModel,
                                modifier = contentModifier,
                            )
                        }
                    }
                }
            }
        }

        // Loading / Busy / Import Progress Overlay
        if (state.isInitializing || state.isBusy) {
            Surface(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (state.isImporting) {
                        Text(
                            text = "Processing ${state.importProgressCurrent}/${state.importProgressTotal.coerceAtLeast(1)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = {
                                if (state.importProgressTotal > 0) {
                                    (state.importProgressCurrent.toFloat() / state.importProgressTotal).coerceIn(0f, 1f)
                                } else 0f
                            },
                            modifier = Modifier.fillMaxWidth().widthIn(max = 360.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = state.importProgressStage.ifBlank { state.busyMessage },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(
                            onClick = vm::cancelBulkImport,
                            modifier = Modifier.height(48.dp).testTag("cancel_import_overlay_button"),
                        ) {
                            Text("Cancel Import")
                        }
                    } else {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = state.busyMessage.ifBlank { "Running local prediction engine..." },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }
    }
}

private fun resolveFileName(context: android.content.Context, uri: Uri): String {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast("/") ?: "uploaded_paper"
    } catch (_: Exception) {
        "uploaded_paper"
    }
}
