package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.BacktestMetricEntity
import com.example.data.db.BacktestRunEntity
import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.DatasetScopes
import com.example.data.db.ExamCategoryEntity
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.JeeDatabase
import com.example.data.db.MockAttemptAnswerEntity
import com.example.data.db.MockAttemptEntity
import com.example.data.db.PostExamEvaluationEntity
import com.example.data.db.PredictionRunEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.TopicPredictionEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.prefs.UserPreferences
import com.example.data.prefs.UserPrefsState
import com.example.data.seed.JeeReferenceSeeder
import com.example.data.seed.JeeSyllabusCatalog
import com.example.ml.AssistantMessage
import com.example.ml.BacktestEngine
import com.example.ml.BulkProcessingReport
import com.example.ml.CalibrationBin
import com.example.ml.CbtQuestionStatus
import com.example.ml.CoOccurrencePair
import com.example.ml.DistributionBreakdown
import com.example.ml.DocumentParser
import com.example.ml.ExtractedQuestionDraft
import com.example.ml.LocalLlmManager
import com.example.ml.LocalSemanticClassifier
import com.example.ml.ModelAggregateMetric
import com.example.ml.ModelNames
import com.example.ml.ParseDocumentResult
import com.example.ml.PatternChangeAlert
import com.example.ml.PredictionEngine
import com.example.ml.SyllabusVersionSummary
import com.example.ml.YearTrendPoint
import com.example.ui.coordinators.LibraryBackupCoordinator
import com.example.ui.coordinators.LocalAiCoordinator
import com.example.ui.coordinators.MockExamCoordinator
import com.example.ui.coordinators.PaperImportCoordinator
import com.example.ui.coordinators.PaperVerificationCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class AppTab { HOME, PREDICT, PAPERS, GENERATOR, ASSISTANT }
enum class SubScreen { NONE, ACCURACY, HISTORY, SETTINGS, MOCK_TEST, MOCK_RESULT }

data class ExamSnapshotUiState(
    val examType: String = ExamTypes.JEE_MAIN,
    val syllabus: List<SyllabusTopicEntity> = emptyList(),
    val syllabusSummary: SyllabusVersionSummary? = null,
    val papers: List<UploadedPaperEntity> = emptyList(),
    val questions: List<QuestionEntity> = emptyList(),
    val latestRun: PredictionRunEntity? = null,
    val topicPredictions: List<TopicPredictionEntity> = emptyList(),
    val chapterPredictions: List<ChapterPredictionEntity> = emptyList(),
    val coOccurrences: List<CoOccurrencePair> = emptyList(),
    val patternChanges: List<PatternChangeAlert> = emptyList(),
    val distributions: Map<String, DistributionBreakdown> = emptyMap(),
    val yearTrends: List<YearTrendPoint> = emptyList(),
    val latestBacktestRun: BacktestRunEntity? = null,
    val backtestMetrics: List<BacktestMetricEntity> = emptyList(),
    val modelAggregates: List<ModelAggregateMetric> = emptyList(),
    val calibrationBins: List<CalibrationBin> = emptyList(),
    val generatedPapers: List<GeneratedPaperEntity> = emptyList(),
    val mockAttempts: List<MockAttemptEntity> = emptyList(),
    val postExamEvaluations: List<PostExamEvaluationEntity> = emptyList(),
    val classificationEval: LocalSemanticClassifier.ClassificationEvalReport? = null,
)

data class MainUiState(
    val isInitializing: Boolean = true,
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val isImporting: Boolean = false,
    val importProgressCurrent: Int = 0,
    val importProgressTotal: Int = 0,
    val importProgressStage: String = "",
    val snackbarMessage: String? = null,
    val activeTab: AppTab = AppTab.HOME,
    val activeSubScreen: SubScreen = SubScreen.NONE,
    val selectedSubject: String = "All",
    val prefs: UserPrefsState = UserPrefsState(),
    val examCategories: List<ExamCategoryEntity> = emptyList(),
    val snapshotsByExam: Map<String, ExamSnapshotUiState> = emptyMap(),
    val activeGeneratedPaperId: Long? = null,
    val activeGeneratedQuestions: List<GeneratedQuestionEntity> = emptyList(),
    val activeMockPaper: GeneratedPaperEntity? = null,
    val activeMockQuestions: List<GeneratedQuestionEntity> = emptyList(),
    val activeMockStartedAt: Long = 0L,
    val activeMockResultAttempt: MockAttemptEntity? = null,
    val activeMockResultAnswers: List<MockAttemptAnswerEntity> = emptyList(),
    val pendingParseResult: ParseDocumentResult? = null,
    val pendingDrafts: List<ExtractedQuestionDraft> = emptyList(),
    val lastBulkReport: BulkProcessingReport? = null,
    val verifyingPaperId: Long? = null,
    val verifyingPaperQuestions: List<QuestionEntity> = emptyList(),
    val localModelStatus: LocalLlmManager.LocalModelStatus = LocalLlmManager.LocalModelStatus(),
    val chatMessages: List<AssistantMessage> = listOf(
        AssistantMessage(
            id = "welcome",
            isUser = false,
            text = "Welcome! This app starts with an empty library — no synthetic pre-seeded papers. Upload authentic previous papers (digital PDF, scanned PDF, JPG/PNG with offline OCR, DOCX, TXT, CSV, JSON, or ZIP) into My Question Paper Library. Every ranking and citation is computed strictly on-device with zero external AI APIs.",
            citations = listOf("SQLite RAG Fallback", "Zero INTERNET Permission"),
        )
    ),
    val lastBacktestMode: String = "LEAVE_ONE_YEAR_OUT",
    val isGeneratingPaper: Boolean = false,
    val genProgressCompleted: Int = 0,
    val genProgressTotal: Int = 0,
    val genProgressSubject: String = "",
) {
    val activeExamType: String get() = prefs.activeExamType
    val currentSnapshot: ExamSnapshotUiState
        get() = snapshotsByExam[prefs.activeExamType] ?: ExamSnapshotUiState(prefs.activeExamType)
    val mainSnapshot: ExamSnapshotUiState
        get() = snapshotsByExam[ExamTypes.JEE_MAIN] ?: ExamSnapshotUiState(ExamTypes.JEE_MAIN)
    val advSnapshot: ExamSnapshotUiState
        get() = snapshotsByExam[ExamTypes.JEE_ADVANCED] ?: ExamSnapshotUiState(ExamTypes.JEE_ADVANCED)
    val otherSnapshot: ExamSnapshotUiState
        get() = if (prefs.activeExamType == ExamTypes.JEE_ADVANCED) mainSnapshot else advSnapshot
    val activeCategory: ExamCategoryEntity?
        get() = examCategories.firstOrNull { it.id == prefs.activeExamType }
    val verifyingPaper: UploadedPaperEntity?
        get() = currentSnapshot.papers.firstOrNull { it.id == verifyingPaperId }
}

class JeeViewModel(application: Application) : AndroidViewModel(application) {

    private val db = JeeDatabase.getInstance(application)
    private val dao = db.jeeDao()
    private val userPrefs = UserPreferences(application)

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val verificationCoordinator = PaperVerificationCoordinator(
        dao = dao,
        userPrefs = userPrefs,
        uiState = _uiState,
        scope = viewModelScope,
        onRefreshSnapshot = { examType, forceRecompute ->
            refreshExamSnapshot(examType, userPrefs.state.first(), forceRecompute = forceRecompute)
        },
        onInvalidatePredictions = ::invalidatePredictions,
        onCheckCompleteness = ::checkPaperCompleteness,
    )

    private val importCoordinator = PaperImportCoordinator(
        app = application,
        dao = dao,
        userPrefs = userPrefs,
        uiState = _uiState,
        scope = viewModelScope,
        onRefreshSnapshot = { examType, forceRecompute ->
            refreshExamSnapshot(examType, userPrefs.state.first(), forceRecompute = forceRecompute)
        },
        onEvaluatePostExam = verificationCoordinator::evaluatePaperAgainstLatestPrediction,
    )

    private val mockCoordinator = MockExamCoordinator(
        dao = dao,
        uiState = _uiState,
        scope = viewModelScope,
    )

    private val aiCoordinator = LocalAiCoordinator(
        app = application,
        dao = dao,
        userPrefs = userPrefs,
        uiState = _uiState,
        scope = viewModelScope,
    )

    private val backupCoordinator = LibraryBackupCoordinator(
        app = application,
        db = db,
        userPrefs = userPrefs,
        uiState = _uiState,
        scope = viewModelScope,
        onRefreshSnapshot = { examType, forceRecompute ->
            refreshExamSnapshot(examType, userPrefs.state.first(), forceRecompute = forceRecompute)
        },
    )

    init {
        viewModelScope.launch {
            userPrefs.state.collect { prefs ->
                LocalLlmManager.setBackendMode(prefs.llmBackendMode)
                _uiState.update { it.copy(prefs = prefs) }
            }
        }
        viewModelScope.launch { initializeApp() }
    }

    override fun onCleared() {
        aiCoordinator.onCleared()
        super.onCleared()
    }

    private suspend fun initializeApp() {
        _uiState.update { it.copy(isInitializing = true, busyMessage = "Loading local question paper library...") }
        withContext(Dispatchers.IO) {
            DocumentParser.ensurePdfBoxInitialized(getApplication())
            JeeReferenceSeeder.seedIfEmpty(dao)
            val categories = dao.getExamCategories()
            val modelStatus = LocalLlmManager.inspectStatus(getApplication())
            _uiState.update { it.copy(examCategories = categories, localModelStatus = modelStatus) }
            val prefs = userPrefs.state.first()
            refreshExamSnapshot(prefs.activeExamType, prefs, forceRecompute = false, runBacktestIfMissing = false)
            if (prefs.activeExamType != ExamTypes.JEE_MAIN) {
                refreshExamSnapshot(ExamTypes.JEE_MAIN, prefs, forceRecompute = false)
            }
            if (prefs.activeExamType != ExamTypes.JEE_ADVANCED) {
                refreshExamSnapshot(ExamTypes.JEE_ADVANCED, prefs, forceRecompute = false)
            }
        }
        _uiState.update { it.copy(isInitializing = false, busyMessage = "") }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab, activeSubScreen = SubScreen.NONE) }
    }

    fun openSubScreen(screen: SubScreen) {
        _uiState.update { it.copy(activeSubScreen = screen) }
    }

    fun navigateBackFromSubScreen() {
        _uiState.update { it.copy(activeSubScreen = SubScreen.NONE) }
    }

    fun selectExamType(examType: String) {
        viewModelScope.launch {
            userPrefs.setActiveExamType(examType)
            _uiState.update {
                it.copy(
                    selectedSubject = "All",
                    activeGeneratedPaperId = null,
                    activeGeneratedQuestions = emptyList(),
                    verifyingPaperId = null,
                    verifyingPaperQuestions = emptyList(),
                )
            }
            withContext(Dispatchers.IO) {
                val prefs = userPrefs.state.first()
                refreshExamSnapshot(examType, prefs, forceRecompute = false)
            }
        }
    }

    fun selectSubject(subject: String) = _uiState.update { it.copy(selectedSubject = subject) }
    fun clearSnackbar() = _uiState.update { it.copy(snackbarMessage = null) }
    fun showMessage(msg: String) = _uiState.update { it.copy(snackbarMessage = msg) }
    fun dismissBulkReport() = _uiState.update { it.copy(lastBulkReport = null) }

    fun setTargetYear(year: Int) {
        viewModelScope.launch {
            userPrefs.setTargetYear(year)
            withContext(Dispatchers.IO) { invalidatePredictions(_uiState.value.activeExamType) }
            runAnalysis(targetYearOverride = year)
        }
    }

    fun setDatasetScope(scope: String) {
        viewModelScope.launch {
            userPrefs.setDatasetScope(scope)
            val prefs = userPrefs.state.first()
            withContext(Dispatchers.IO) {
                invalidatePredictions(prefs.activeExamType)
                refreshExamSnapshot(prefs.activeExamType, prefs, forceRecompute = true)
            }
            val label = when (scope) {
                DatasetScopes.SELECTED_PAPERS -> "Selected papers only"
                else -> "Verified uploaded papers only"
            }
            showMessage("Dataset switched to: $label")
        }
    }

    fun setYearRangeFilter(fromYear: Int, toYear: Int) {
        viewModelScope.launch {
            userPrefs.setYearRange(fromYear.coerceAtMost(toYear), maxOf(fromYear, toYear))
            val prefs = userPrefs.state.first()
            withContext(Dispatchers.IO) {
                invalidatePredictions(prefs.activeExamType)
                refreshExamSnapshot(prefs.activeExamType, prefs, forceRecompute = true)
            }
        }
    }

    fun setIncludeReferenceData(include: Boolean) {
        setDatasetScope(if (include) DatasetScopes.EXAM_WITH_REFERENCE else DatasetScopes.VERIFIED_UPLOADED_ONLY)
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { userPrefs.setThemeMode(mode) }
    }

    fun setStrictLatestSyllabus(enabled: Boolean) {
        viewModelScope.launch {
            userPrefs.setStrictLatestSyllabus(enabled)
            val prefs = userPrefs.state.first()
            withContext(Dispatchers.IO) { invalidatePredictions(prefs.activeExamType) }
            refreshExamSnapshot(prefs.activeExamType, prefs, forceRecompute = true)
        }
    }

    fun setUseNtaPriors(enabled: Boolean) {
        viewModelScope.launch {
            userPrefs.setUseNtaPriors(enabled)
            val prefs = userPrefs.state.first()
            withContext(Dispatchers.IO) { invalidatePredictions(prefs.activeExamType) }
            refreshExamSnapshot(prefs.activeExamType, prefs, forceRecompute = true)
        }
    }

    fun toggleModelEnabled(modelName: String) {
        viewModelScope.launch {
            userPrefs.toggleModelEnabled(modelName)
            val prefs = userPrefs.state.first()
            withContext(Dispatchers.IO) { invalidatePredictions(prefs.activeExamType) }
            runAnalysis(disabledOverride = prefs.disabledModels)
        }
    }

    fun createCustomExamCategory(
        name: String,
        board: String,
        marksPerQ: Int,
        negativeMarks: Int,
        streamGroup: String = JeeSyllabusCatalog.StreamGroups.MPC,
        subjectsCsv: String = "",
    ) {
        val clean = name.trim()
        if (clean.length < 2) return showMessage("Enter a valid examination name.")
        val resolvedSubjectsCsv = subjectsCsv.trim().ifBlank { JeeSyllabusCatalog.StreamGroups.defaultSubjects(streamGroup) }
        val subjectsList = resolvedSubjectsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { Subjects.ALL }
        val id = "CUSTOM_" + clean.uppercase().replace(Regex("[^A-Z0-9]+"), "_").take(24)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dao.insertExamCategory(
                    ExamCategoryEntity(
                        id = id,
                        displayName = clean,
                        board = board.ifBlank { "Custom" },
                        isCustom = true,
                        defaultMarksPerQuestion = marksPerQ.coerceAtLeast(1),
                        negativeMarksPerWrong = negativeMarks.coerceAtLeast(0),
                        subjectsCsv = subjectsList.joinToString(","),
                        syllabusVersion = "$clean Official",
                        streamGroup = streamGroup,
                        paperPatternLabel = if (negativeMarks > 0) "Custom (+$marksPerQ / −$negativeMarks)" else "Custom (+$marksPerQ / 0, No Negative)",
                        sectionStructure = subjectsList.joinToString(", "),
                    )
                )
                val starterTopics = JeeSyllabusCatalog.starterTopicsForStream(id, streamGroup, "$clean Official")
                if (starterTopics.isNotEmpty()) {
                    dao.insertSyllabusTopics(starterTopics)
                } else {
                    subjectsList.forEachIndexed { idx, subj ->
                        dao.insertSyllabusTopic(
                            SyllabusTopicEntity(
                                id = "${id.lowercase()}_core_$idx",
                                examType = id,
                                subject = subj,
                                unitName = subj,
                                chapterName = "$subj Core",
                                topicName = "General $subj",
                                subtopicName = "Auto-expanded from uploaded papers",
                                syllabusVersion = "$clean Official",
                                syllabusStatus = SyllabusStatuses.ACTIVE,
                                effectiveFromYear = 2019,
                                keywordsCsv = subj.lowercase(),
                            )
                        )
                    }
                }
                _uiState.update { it.copy(examCategories = dao.getExamCategories()) }
            }
            selectExamType(id)
            showMessage("Created isolated $streamGroup library for $clean.")
        }
    }

    fun checkPaperCompleteness(paper: UploadedPaperEntity, paperQuestions: List<QuestionEntity>): List<String> {
        val issues = mutableListOf<String>()
        if (paper.pageCount > 1 && paper.processedPages in 0 until paper.pageCount) {
            issues.add("Only ${paper.processedPages}/${paper.pageCount} page(s) were processed.")
        }
        if (paper.truncatedQuestionCount > 0) issues.add("${paper.truncatedQuestionCount} question(s) exceeded the extraction cap and were truncated.")
        if (paper.missingQuestionCount > 0) issues.add("${paper.missingQuestionCount} question number gap(s) detected in extracted sequence.")
        if (paper.expectedQuestionCount > 0 && paperQuestions.size < paper.expectedQuestionCount) {
            issues.add("Extracted ${paperQuestions.size} of ${paper.expectedQuestionCount} expected question(s).")
        }
        val unreadableCount = paperQuestions.count { it.isUnreadable }
        if (unreadableCount > 0) issues.add("$unreadableCount question(s) marked unreadable.")
        val unassignedCount = paperQuestions.count { !it.isUnreadable && !it.isDuplicate && it.topicId.isBlank() }
        if (unassignedCount > 0) issues.add("$unassignedCount question(s) need manual topic assignment (classifier abstained).")
        val unverifiedCount = paperQuestions.count { !it.isVerified && !it.isUnreadable && !it.isDuplicate }
        if (unverifiedCount > 0) issues.add("$unverifiedCount question(s) are unverified (forces positive-only partial status).")
        if (paper.missingPagesCsv.isNotBlank()) issues.add("Missing page(s) recorded: ${paper.missingPagesCsv}.")
        if (paper.unknownQuestionRangesCsv.isNotBlank()) issues.add("Unknown question range(s) recorded: ${paper.unknownQuestionRangesCsv}.")
        return issues
    }

    fun isPaperCompleteForPrediction(paper: UploadedPaperEntity): Boolean =
        !PredictionEngine.isPaperStructurallyIncomplete(paper)

    fun computeDatasetHash(
        examType: String,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        syllabus: List<SyllabusTopicEntity>,
        prefs: UserPrefsState,
    ): String {
        val payload = buildString {
            append("SCHEMA=11")
            append("|STRICT=${prefs.strictLatestSyllabus}|PRIOR=${prefs.useNtaPriors}")
            append("|M=").append(PredictionEngine.MODEL_VERSION)
            append("|CAL=").append(PredictionEngine.CALIBRATION_VERSION)
            append("|E=").append(examType).append("|TY=").append(prefs.targetYear).append("|TS=").append(prefs.targetSession)
            append("|SC=").append(prefs.datasetScope).append("|YR=").append(prefs.fromYearFilter).append('-').append(prefs.effectiveToYear)
            append("|YEXP=").append(prefs.toYearFilterExplicit).append("|DM=").append(prefs.disabledModels.sorted().joinToString(","))
            papers.sortedBy { it.id }.forEach { p ->
                append("|P:").append(p.id).append(':').append(p.fileHash).append(':').append(p.year).append(':').append(p.session)
                    .append(':').append(p.shift).append(':').append(p.subjectScope).append(':').append(p.verificationStatus)
                    .append(':').append(p.selectedForPrediction).append(':').append(p.processedPages).append('/').append(p.pageCount)
                    .append(':').append(p.expectedQuestionCount).append(':').append(p.missingQuestionCount).append(':').append(p.truncatedQuestionCount)
                    .append(':').append(p.partialCoverageConfirmed).append(':').append(p.missingPagesCsv).append(':').append(p.coveredSubjectsCsv)
                    .append(':').append(p.coveredSectionsCsv).append(':').append(p.coveredQuestionRangesCsv).append(':').append(p.unknownQuestionRangesCsv)
                    .append(':').append(p.confirmedTopicIdsCsv).append(':').append(p.coverageConfirmedBy).append(':').append(p.coverageConfirmedScopeNote)
                    .append(':').append(p.coverageConfirmedAt)
            }
            questions.sortedBy { it.id }.forEach { q ->
                append("|Q:").append(q.id).append(':').append(q.paperId).append(':').append(q.subject).append(':').append(q.chapterName)
                    .append(':').append(q.topicId).append(':').append(q.secondaryTopicId.orEmpty()).append(':').append(q.isMultiConcept)
                    .append(':').append(q.isVerified).append(':').append(q.isUnreadable).append(':').append(q.isDuplicate)
                    .append(':').append(q.marks).append(':').append(q.difficulty).append(':').append(q.questionType)
                    .append(':').append(q.archetype).append(':').append(q.optionsJson).append(':').append(q.correctAnswer).append(':').append(q.questionText)
            }
            syllabus.sortedBy { it.id }.forEach { s ->
                append("|S:").append(s.id).append(':').append(s.subject).append(':').append(s.chapterName).append(':').append(s.topicName)
                    .append(':').append(s.subtopicName).append(':').append(s.syllabusStatus).append(':').append(s.effectiveFromYear)
                    .append(':').append(s.discontinuedYear ?: -1).append(':').append(s.keywordsCsv).append(':').append(s.conceptTagsCsv)
                    .append(':').append(s.officialChapterRef)
            }
        }
        return DocumentParser.sha256(payload.toByteArray(Charsets.UTF_8))
    }

    private suspend fun invalidatePredictions(examType: String) {
        dao.markPredictionRunsStale(examType)
        _uiState.update { st ->
            val oldSnap = st.snapshotsByExam[examType] ?: return@update st
            val oldRun = oldSnap.latestRun ?: return@update st
            st.copy(snapshotsByExam = st.snapshotsByExam + (examType to oldSnap.copy(latestRun = oldRun.copy(isStale = true))))
        }
    }

    fun eligiblePapersForPrediction(allPapers: List<UploadedPaperEntity>, prefs: UserPrefsState): List<UploadedPaperEntity> {
        return allPapers.filter { p ->
            if (p.year !in prefs.fromYearFilter..prefs.effectiveToYear) return@filter false
            if (!PredictionEngine.isPaperStrictlyBeforeTarget(p, prefs.targetYear, prefs.targetSession)) return@filter false
            if (p.sourceType == SourceTypes.CURATED_REFERENCE) return@filter false
            if (!isPaperCompleteForPrediction(p) && !p.partialCoverageConfirmed) return@filter false
            when (prefs.datasetScope) {
                DatasetScopes.SELECTED_PAPERS -> p.selectedForPrediction && p.verificationStatus == VerificationStatuses.VERIFIED
                else -> p.verificationStatus == VerificationStatuses.VERIFIED
            }
        }
    }

    fun runAnalysis(
        examType: String = _uiState.value.activeExamType,
        evaluationMode: String = _uiState.value.lastBacktestMode,
        targetYearOverride: Int? = null,
        disabledOverride: Set<String>? = null,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Analyzing ${ExamTypes.shortName(examType)} library & validating models...") }
            val prefs = userPrefs.state.first().let {
                it.copy(targetYear = targetYearOverride ?: it.targetYear, disabledModels = disabledOverride ?: it.disabledModels)
            }
            withContext(Dispatchers.IO) {
                refreshExamSnapshot(examType, prefs, evaluationMode = evaluationMode, forceRecompute = true)
            }
            val used = _uiState.value.snapshotsByExam[examType]?.latestRun?.paperCountUsed ?: 0
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    lastBacktestMode = evaluationMode,
                    snackbarMessage = if (used > 0) "Prediction updated using $used verified paper(s)." else "0 verified papers matched this dataset scope. Upload & verify papers or switch scope.",
                )
            }
        }
    }

    private suspend fun refreshExamSnapshot(
        examType: String,
        prefs: UserPrefsState,
        evaluationMode: String = "LEAVE_ONE_YEAR_OUT",
        runBacktestIfMissing: Boolean = false,
        forceRecompute: Boolean = false,
    ) {
        val syllabus = dao.getSyllabus(examType)
        val allPapers = dao.getPapers(examType)
        val trainingPapers = eligiblePapersForPrediction(allPapers, prefs)
        val allQuestions = dao.getQuestionsForExam(examType)
        val paperIds = trainingPapers.map { it.id }.toSet()
        val trainingQuestions = allQuestions.filter { it.paperId in paperIds && it.isVerified && !it.isUnreadable && !it.isDuplicate }

        var btRun = dao.observeLatestBacktestRun(examType).first()
        var btMetrics = btRun?.let { dao.getBacktestMetrics(it.id) }.orEmpty()
        var predRun = dao.getLatestPredictionRun(examType)
        var topicPreds = predRun?.let { dao.getTopicPredictions(it.id) }.orEmpty()
        var chapterPreds = predRun?.let { dao.getChapterPredictions(it.id) }.orEmpty()

        val currentHash = computeDatasetHash(examType, allPapers, allQuestions, syllabus, prefs)
        val independentYearsCount = trainingPapers.map { it.year }.distinct().size
        val shouldRun = forceRecompute || (runBacktestIfMissing && (btRun == null || predRun == null))

        var calibrationBins: List<CalibrationBin>
        if (shouldRun) {
            val bt = BacktestEngine.runBacktest(examType, syllabus, trainingPapers, trainingQuestions, evaluationMode, prefs.disabledModels)
            calibrationBins = bt.calibrationBins
            val datasetVer = "DS-${examType.take(4)}-P${trainingPapers.size}-Y${independentYearsCount}-Q${trainingQuestions.size}"
            val qsByPaper = trainingQuestions.groupBy { it.paperId }
            val partialExcludedCount = trainingPapers.count { !PredictionEngine.isPaperCompleteWithQuestions(it, qsByPaper[it.id].orEmpty()) }
            val weightsJson = JSONObject().apply { bt.learnedWeights.forEach { (k, v) -> put(k, v) } }.toString()
            val featureCfgJson = JSONObject().apply {
                put("disabledModels", JSONArray(prefs.disabledModels.sorted()))
                put("rhoSensitivityGrid", JSONArray(PredictionEngine.RHO_SENSITIVITY_GRID))
                put("evaluationMode", bt.evaluationMode)
                put("effectiveToYear", prefs.effectiveToYear)
                put("toYearExplicit", prefs.toYearFilterExplicit)
            }.toString()

            dao.clearBacktestsForExam(examType)
            val newBtId = dao.insertBacktestRun(
                BacktestRunEntity(
                    examType = examType, modelVersion = PredictionEngine.MODEL_VERSION, evaluationMode = bt.evaluationMode,
                    heldOutYearsCsv = bt.heldOutYears.joinToString(","), testPaperCount = bt.testPaperCount, testShiftCount = bt.testShiftCount,
                    selectedModel = bt.selectedModel, baselineComparisonNote = bt.baselineComparisonNote, calibrationBinsJson = bt.calibrationBinsJson,
                    limitationsNote = bt.limitationsNote, datasetVersion = datasetVer, empiricalCoverage90 = bt.empiricalCoverage90,
                    coverageWilsonLow = bt.coverageWilsonLow, coverageWilsonHigh = bt.coverageWilsonHigh, coverageSampleCount = bt.coverageSampleCount,
                    residualCalibrationNote = bt.residualCalibrationNote, coverageCiMethod = bt.coverageCiMethod,
                    exactDuplicateRecurrenceCount = bt.exactDuplicateRecurrenceCount, nearDuplicateRecurrenceCount = bt.nearDuplicateRecurrenceCount,
                    metricAggregationMode = bt.metricAggregationMode, microBrierScore = bt.microBrierScore, macroBrierScore = bt.macroBrierScore,
                    outerCoverageTarget = bt.outerCoverageTarget, excludedIncompleteTestPapers = bt.excludedIncompleteTestPapers,
                    partialTestPositiveOnlyCount = bt.partialTestPositiveOnlyCount, genuineExactRepeatCount = bt.genuineExactRepeatCount,
                    empiricalRhoEstimate = bt.empiricalRhoEstimate, jsSimilarity = bt.jsSimilarity, cosineSimilarity = bt.cosineSimilarity,
                    top15Recall = bt.top15Recall, baselineLiftPct = bt.baselineLiftPct, confidenceTier = bt.confidenceTier,
                )
            )
            dao.insertBacktestMetrics(bt.metrics.map { it.copy(backtestRunId = newBtId) })
            btRun = dao.observeLatestBacktestRun(examType).first()
            btMetrics = btRun?.let { dao.getBacktestMetrics(it.id) }.orEmpty()

            val years = trainingPapers.map { it.year }.distinct().sorted()
            val yearLabel = if (years.isNotEmpty()) "${years.first()}–${years.last()}" else "No verified papers"
            val syllabusVer = dao.getExamCategories().firstOrNull { it.id == examType }?.syllabusVersion
                ?: if (examType == ExamTypes.JEE_MAIN && prefs.targetYear < 2024) JeeSyllabusCatalog.MAIN_SYLLABUS_OLD else "Official"

            dao.clearPredictionsForExam(examType)
            val newRunId = dao.insertPredictionRun(
                PredictionRunEntity(
                    examType = examType, targetYear = prefs.targetYear,
                    targetSession = if (examType == ExamTypes.JEE_ADVANCED) "Paper 1 & 2" else prefs.targetSession,
                    syllabusVersion = syllabusVer, modelVersion = PredictionEngine.MODEL_VERSION, selectedModel = bt.selectedModel,
                    ensembleBeatBaseline = bt.ensembleBeatBaseline, datasetVersion = datasetVer, datasetScope = prefs.datasetScope,
                    includeReferenceData = prefs.datasetScope == DatasetScopes.EXAM_WITH_REFERENCE, paperCountUsed = trainingPapers.size,
                    shiftCountUsed = trainingPapers.map { "${it.year}-${it.session}-${it.shift}" }.distinct().size,
                    questionCountUsed = trainingQuestions.size, yearRangeLabel = yearLabel, summaryNote = bt.baselineComparisonNote,
                    datasetHash = currentHash, independentYearsUsed = independentYearsCount, isStale = false,
                    calibrationVersion = PredictionEngine.CALIBRATION_VERSION, modelWeightsJson = weightsJson,
                    trainingPaperIdsCsv = trainingPapers.map { it.id }.sorted().joinToString(","), featureConfigJson = featureCfgJson,
                    partialPapersExcludedFromAbsence = partialExcludedCount,
                )
            )
            val (tPreds, cPreds, _) = PredictionEngine.generatePredictions(
                examType = examType, targetYear = prefs.targetYear, syllabus = syllabus, papers = trainingPapers,
                questions = trainingQuestions, modelWeights = bt.learnedWeights, selectedModel = bt.selectedModel,
                predictionRunId = newRunId, disabledModels = prefs.disabledModels, ensembleResidualQ90 = bt.ensembleResidualQ90,
                targetSession = if (examType == ExamTypes.JEE_ADVANCED) "Paper 1 & 2" else prefs.targetSession,
                strictLatestSyllabus = prefs.strictLatestSyllabus, useNtaPriors = prefs.useNtaPriors,
            )
            dao.insertTopicPredictions(tPreds)
            dao.insertChapterPredictions(cPreds)
            predRun = dao.getLatestPredictionRun(examType)
            topicPreds = tPreds
            chapterPreds = cPreds
        } else {
            calibrationBins = parseCalibrationBins(btRun?.calibrationBinsJson.orEmpty())
            if (predRun != null && (predRun.datasetHash.isBlank() || predRun.datasetHash != currentHash) && !predRun.isStale) {
                dao.markPredictionRunsStale(examType)
                predRun = predRun.copy(isStale = true)
            }
        }

        val activeCatSubjects = dao.getExamCategories().firstOrNull { it.id == examType }?.subjectList()
            ?: syllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
        val mockAttempts = dao.observeMockAttempts(examType).first()
        val snapshot = ExamSnapshotUiState(
            examType = examType,
            syllabus = syllabus,
            syllabusSummary = SyllabusVersionSummary(
                examType = examType, totalTopics = syllabus.size,
                activeCount = syllabus.count { it.syllabusStatus == SyllabusStatuses.ACTIVE },
                reducedCount = syllabus.count { it.syllabusStatus == SyllabusStatuses.REDUCED },
                addedCount = syllabus.count { it.syllabusStatus == SyllabusStatuses.ADDED },
                renamedCount = syllabus.count { it.syllabusStatus == SyllabusStatuses.RENAMED },
                discontinuedCount = syllabus.count { it.syllabusStatus == SyllabusStatuses.DISCONTINUED },
            ),
            papers = allPapers.sortedWith(compareByDescending<UploadedPaperEntity> { it.year }.thenByDescending { it.createdAt }),
            questions = allQuestions,
            latestRun = predRun,
            topicPredictions = topicPreds,
            chapterPredictions = chapterPreds,
            coOccurrences = PredictionEngine.computeCoOccurrences(syllabus, trainingPapers, trainingQuestions),
            patternChanges = PredictionEngine.detectPatternChanges(examType, trainingPapers, trainingQuestions),
            distributions = PredictionEngine.computeDistributions(trainingPapers, trainingQuestions, activeCatSubjects),
            yearTrends = computeYearTrends(trainingPapers, trainingQuestions),
            latestBacktestRun = btRun,
            backtestMetrics = btMetrics,
            modelAggregates = aggregateBacktestMetrics(btMetrics),
            calibrationBins = calibrationBins,
            generatedPapers = dao.observeGeneratedPapers(examType).first(),
            mockAttempts = mockAttempts,
            postExamEvaluations = dao.observePostExamEvaluations(examType).first(),
            classificationEval = if (trainingQuestions.isNotEmpty() && syllabus.isNotEmpty()) {
                LocalSemanticClassifier.evaluateClassificationAccuracy(trainingQuestions, syllabus, activeCatSubjects)
            } else null,
        )
        _uiState.update { state -> state.copy(snapshotsByExam = state.snapshotsByExam + (examType to snapshot)) }
    }

    private fun aggregateBacktestMetrics(rows: List<BacktestMetricEntity>): List<ModelAggregateMetric> {
        val baselineSet = setOf(ModelNames.BASELINE_SUBJECT_PRIOR, ModelNames.BASELINE_RANDOM, ModelNames.BASELINE_FREQ, ModelNames.BASELINE_RECENT)
        return rows.filter { it.subject == "All" && it.heldOutYear > 0 }.groupBy { it.modelName }.map { (model, list) ->
            ModelAggregateMetric(
                modelName = model, precision = list.map { it.precision }.average(), recall = list.map { it.recall }.average(),
                f1Score = list.map { it.f1Score }.average(), macroF1 = list.map { it.macroF1 }.average(),
                top5Recall = list.map { it.top5Recall }.average(), top5Precision = list.map { it.top5Precision }.average(),
                top10Recall = list.map { it.top10Recall }.average(), top10Precision = list.map { it.top10Precision }.average(),
                chapterRecall = list.map { it.chapterRecall }.average(), brierScore = list.map { it.brierScore }.average(),
                logLoss = list.map { it.logLoss }.average(), ece = list.map { it.ece }.average(),
                countMae = list.map { it.countMae }.average(), chapterL1Error = list.map { it.chapterL1Error }.average(),
                ci90Coverage = list.map { it.ci90Coverage }.filter { it >= 0.0 }.let { if (it.isNotEmpty()) it.average() else BacktestEngine.CI_NOT_APPLICABLE },
                sampleSize = list.sumOf { it.sampleSize }, isBaseline = model in baselineSet,
            )
        }.sortedBy { it.brierScore }
    }

    private fun parseCalibrationBins(json: String): List<CalibrationBin> = try {
        val arr = JSONArray(json)
        List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            CalibrationBin(obj.optString("label"), obj.optDouble("pred"), obj.optDouble("obs"), obj.optInt("count"))
        }
    } catch (_: Exception) { emptyList() }

    private fun computeYearTrends(papers: List<UploadedPaperEntity>, questions: List<QuestionEntity>): List<YearTrendPoint> {
        val yearByPaper = papers.associate { it.id to it.year }
        return questions.filter { !it.isUnreadable && !it.isDuplicate && yearByPaper.containsKey(it.paperId) }
            .groupBy { yearByPaper[it.paperId]!! }.entries.sortedBy { it.key }.map { (year, qs) ->
                val n = max(1, qs.size).toDouble()
                YearTrendPoint(
                    year = year, questionCount = qs.size,
                    easyPct = qs.count { it.difficulty == "Easy" } / n * 100.0,
                    moderatePct = qs.count { it.difficulty == "Moderate" } / n * 100.0,
                    difficultPct = qs.count { it.difficulty == "Difficult" } / n * 100.0,
                    numericalPct = qs.count { it.questionType.contains("Numerical", true) } / n * 100.0,
                )
            }
    }

    // --- Delegated Coordinators ---
    fun cancelBulkImport() = importCoordinator.cancelBulkImport()
    fun importBulkDocuments(uris: List<Uri>) = importCoordinator.importBulkDocuments(uris)
    fun importPastedText(title: String, text: String) = importCoordinator.importPastedText(title, text)
    fun updatePendingDraft(index: Int, updated: ExtractedQuestionDraft) = importCoordinator.updatePendingDraft(index, updated)
    fun removePendingDraft(index: Int) = importCoordinator.removePendingDraft(index)
    fun addManualDraft() = importCoordinator.addManualDraft()
    fun dismissPendingImport() = importCoordinator.dismissPendingImport()
    fun commitPendingPaper(examType: String, year: Int, session: String, shift: String, paperCode: String, evaluateAsPostExam: Boolean) =
        importCoordinator.commitPendingPaper(examType, year, session, shift, paperCode, evaluateAsPostExam)

    fun startMockTest(paperId: Long) = mockCoordinator.startMockTest(paperId)
    fun submitMockTest(responses: Map<Int, String>, timeSpentByIndex: Map<Int, Int>, statusByIndex: Map<Int, CbtQuestionStatus>, autoSubmitted: Boolean = false) =
        mockCoordinator.submitMockTest(responses, timeSpentByIndex, statusByIndex, autoSubmitted)
    fun openMockResult(attemptId: Long) = mockCoordinator.openMockResult(attemptId)
    fun deleteMockAttempt(attemptId: Long) = mockCoordinator.deleteMockAttempt(attemptId)

    fun cancelPaperGeneration() = aiCoordinator.cancelPaperGeneration()
    fun setLlmBackendMode(modeKey: String) = aiCoordinator.setLlmBackendMode(modeKey)
    fun generatePracticePaper(subjectScope: String, difficultyPreference: String, questionCount: Int, useGemmaMode: Boolean = false) =
        aiCoordinator.generatePracticePaper(subjectScope, difficultyPreference, questionCount, useGemmaMode)
    fun revertGeneratedQuestion(question: GeneratedQuestionEntity) = aiCoordinator.revertGeneratedQuestion(question)
    fun openGeneratedPaper(paperId: Long) = aiCoordinator.openGeneratedPaper(paperId)
    fun deleteGeneratedPaper(paperId: Long) = aiCoordinator.deleteGeneratedPaper(paperId)
    fun exportActivePracticePaperPdf(uri: Uri) = aiCoordinator.exportActivePracticePaperPdf(uri)
    fun exportIntelligenceReportPdf(uri: Uri) = aiCoordinator.exportIntelligenceReportPdf(uri)
    fun importLocalModelUri(uri: Uri) = aiCoordinator.importLocalModelUri(uri)
    fun deleteLocalModel() = aiCoordinator.deleteLocalModel()
    fun sendAssistantQuery(query: String) = aiCoordinator.sendAssistantQuery(query)

    fun exportLibraryBackupZip(uri: Uri) = backupCoordinator.exportLibraryBackupZip(uri)
    fun restoreLibraryBackup(uri: Uri) = backupCoordinator.restoreLibraryBackup(uri)
    fun clearLibraryData() = backupCoordinator.clearLibraryData()
    fun resetToFreshReferenceArchive() = clearLibraryData()

    // --- Paper Verification Editor & Syllabus CRUD (delegated to PaperVerificationCoordinator) ---
    fun openPaperForVerification(paperId: Long) = verificationCoordinator.openPaperForVerification(paperId)
    fun closePaperVerification() = verificationCoordinator.closePaperVerification()
    fun updatePaperMetadata(updated: UploadedPaperEntity) = verificationCoordinator.updatePaperMetadata(updated)
    fun reassignPaperExam(paper: UploadedPaperEntity, newExamType: String) = verificationCoordinator.reassignPaperExam(paper, newExamType)
    fun verifyAllMappedQuestionsInPaper(paperId: Long) = verificationCoordinator.verifyAllMappedQuestionsInPaper(paperId)
    fun verifyPaperAndTrustForPredictions(paper: UploadedPaperEntity, confirmPartialCoverage: Boolean = false) =
        verificationCoordinator.verifyPaperAndTrustForPredictions(paper, confirmPartialCoverage)
    fun togglePaperSelected(paperId: Long, selected: Boolean) = verificationCoordinator.togglePaperSelected(paperId, selected)
    fun updateQuestionRecord(question: QuestionEntity) = verificationCoordinator.updateQuestionRecord(question)
    fun addQuestionToPaper(paper: UploadedPaperEntity, subject: String, chapter: String, text: String, answer: String, difficulty: String) =
        verificationCoordinator.addQuestionToPaper(paper, subject, chapter, text, answer, difficulty)
    fun deleteQuestionFromPaper(q: QuestionEntity) = verificationCoordinator.deleteQuestionFromPaper(q)
    fun promoteEvaluatedPaper(eval: PostExamEvaluationEntity) = verificationCoordinator.promoteEvaluatedPaper(eval)
    fun linkAnswerKeyToPaper(paper: UploadedPaperEntity, rawKeyText: String) = verificationCoordinator.linkAnswerKeyToPaper(paper, rawKeyText)
    fun addCustomSyllabusTopic(examType: String, subject: String, chapterName: String, topicName: String, subtopicName: String, keywords: String) =
        verificationCoordinator.addCustomSyllabusTopic(examType, subject, chapterName, topicName, subtopicName, keywords)
    fun deleteSyllabusTopic(examType: String, topicId: String) = verificationCoordinator.deleteSyllabusTopic(examType, topicId)
    fun deletePaper(paper: UploadedPaperEntity) = verificationCoordinator.deletePaper(paper)
}
