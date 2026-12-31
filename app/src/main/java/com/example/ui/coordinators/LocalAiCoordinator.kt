package com.example.ui.coordinators

import android.app.Application
import android.net.Uri
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.JeeDao
import com.example.data.db.Subjects
import com.example.data.prefs.UserPreferences
import com.example.ml.AssistantMessage
import com.example.ml.LocalLlmManager
import com.example.ml.LocalStudyAssistant
import com.example.ml.PaperGenerator
import com.example.ml.PdfExporter
import com.example.ui.MainUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates expected practice paper generation (with optional on-device Gemma variations
 * & one-tap revert to grounded PYQ), PDF exports, local model staging, and RAG/Gemma assistant chat.
 */
class LocalAiCoordinator(
    private val app: Application,
    private val dao: JeeDao,
    private val userPrefs: UserPreferences,
    private val uiState: MutableStateFlow<MainUiState>,
    private val scope: CoroutineScope,
) {
    private var activeGenerationJob: Job? = null
    private val cancelGenerationFlag = AtomicBoolean(false)

    fun cancelPaperGeneration() {
        cancelGenerationFlag.set(true)
        LocalLlmManager.cancelActiveGeneration()
    }

    fun onCleared() {
        cancelGenerationFlag.set(true)
        LocalLlmManager.unloadOnWorkerNonBlocking()
    }

    fun setLlmBackendMode(modeKey: String) {
        scope.launch {
            userPrefs.setLlmBackendMode(modeKey)
            LocalLlmManager.setBackendMode(modeKey)
            val status = LocalLlmManager.inspectStatus(app)
            uiState.update {
                it.copy(
                    localModelStatus = status,
                    snackbarMessage = "LiteRT-LM backend set to ${LocalLlmManager.LlmBackendMode.fromKey(modeKey).label}.",
                )
            }
        }
    }

    fun generatePracticePaper(
        subjectScope: String,
        difficultyPreference: String,
        questionCount: Int,
        useGemmaMode: Boolean = false,
    ) {
        val jobCancelFlag = AtomicBoolean(false)
        cancelGenerationFlag.set(false)
        activeGenerationJob?.cancel()
        val myJob = scope.launch {
            val snap = uiState.value.currentSnapshot
            val prefs = uiState.value.prefs
            val gemmaAvailable = uiState.value.localModelStatus.runtimeAvailable
            val showInlineProgress = useGemmaMode && gemmaAvailable
            uiState.update {
                it.copy(
                    isBusy = !showInlineProgress,
                    busyMessage = if (showInlineProgress) "" else "Building expected practice paper...",
                    isGeneratingPaper = showInlineProgress,
                    genProgressCompleted = 0,
                    genProgressTotal = questionCount,
                    genProgressSubject = subjectScope,
                )
            }
            try {
                val (newId, questions, gemmaAppliedCount) = withContext(Dispatchers.IO) {
                    val syllabusVer = snap.latestRun?.syllabusVersion ?: "Official"
                    val (finalPaper, qList, appliedVariations) = PaperGenerator.generatePaperWithLocalGemma(
                        context = app,
                        useGemmaMode = useGemmaMode,
                        examType = snap.examType,
                        targetYear = prefs.targetYear,
                        targetSession = prefs.targetSession,
                        subjectScope = subjectScope,
                        difficultyPreference = difficultyPreference,
                        questionCount = questionCount,
                        syllabusVersion = syllabusVer,
                        topicPredictions = snap.topicPredictions,
                        historicalQuestions = snap.questions,
                        category = uiState.value.examCategories.firstOrNull { it.id == snap.examType },
                        cancelFlag = jobCancelFlag,
                        onProgress = { prog ->
                            if (!jobCancelFlag.get()) {
                                uiState.update { st ->
                                    st.copy(
                                        genProgressCompleted = prog.completedSlots,
                                        genProgressTotal = prog.totalSlots,
                                        genProgressSubject = if (prog.isCancelled) "Cancelled — keeping Grounded Blueprint" else prog.currentSubject,
                                    )
                                }
                            }
                        },
                    )
                    val id = dao.insertGeneratedPaper(finalPaper)
                    val savedQs = qList.map { it.copy(paperId = id) }
                    dao.insertGeneratedQuestions(savedQs)
                    val persistedQs = dao.getGeneratedQuestions(id)
                    val refreshed = dao.observeGeneratedPapers(snap.examType).first()
                    uiState.update { st ->
                        val oldSnap = st.snapshotsByExam[snap.examType] ?: snap
                        st.copy(
                            snapshotsByExam = st.snapshotsByExam + (snap.examType to oldSnap.copy(generatedPapers = refreshed)),
                            localModelStatus = LocalLlmManager.inspectStatus(app),
                        )
                    }
                    Triple(id, persistedQs.ifEmpty { savedQs }, appliedVariations)
                }
                val wasCancelled = jobCancelFlag.get() || cancelGenerationFlag.get()
                val msg = when {
                    wasCancelled && gemmaAppliedCount > 0 -> "Cancelled early: kept $gemmaAppliedCount Gemma variation(s), rest Grounded Blueprint."
                    wasCancelled -> "Cancelled: generated ${questions.size}-Q Grounded Blueprint paper."
                    gemmaAppliedCount > 0 -> "Generated ${questions.size}-Q paper ($gemmaAppliedCount local Gemma variation(s); verify math before solving)."
                    useGemmaMode && !gemmaAvailable -> "Generated ${questions.size}-Q Grounded Blueprint paper (local Gemma unavailable — fallback used)."
                    useGemmaMode -> "Generated ${questions.size}-Q Grounded Blueprint paper (Gemma returned no valid JSON variation — fallback used)."
                    else -> "Generated ${questions.size}-question expected practice paper."
                }
                uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        isGeneratingPaper = false,
                        activeGeneratedPaperId = newId,
                        activeGeneratedQuestions = questions,
                        snackbarMessage = msg,
                    )
                }
            } catch (ce: CancellationException) {
                jobCancelFlag.set(true)
                throw ce
            } catch (t: Throwable) {
                uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        isGeneratingPaper = false,
                        snackbarMessage = "Paper generation failed: ${t.message ?: "unexpected error"}",
                    )
                }
            } finally {
                if (activeGenerationJob === coroutineContext[Job]) {
                    uiState.update { it.copy(isBusy = false, busyMessage = "", isGeneratingPaper = false) }
                }
            }
        }
        activeGenerationJob = myJob
    }

    /**
     * One-tap revert of a Gemma-varied question back to its exact original grounded PYQ/blueprint slot.
     */
    fun revertGeneratedQuestion(question: GeneratedQuestionEntity) {
        if (!question.isAiVariation || question.originalSlotJson.isBlank()) return
        val reverted = PaperGenerator.revertGemmaVariation(question)
        scope.launch {
            withContext(Dispatchers.IO) {
                dao.updateGeneratedQuestion(reverted)
            }
            uiState.update { st ->
                val nextActive = st.activeGeneratedQuestions.map {
                    if (it.id == question.id) reverted else it
                }
                val nextMock = st.activeMockQuestions.map {
                    if (it.id == question.id) reverted else it
                }
                st.copy(
                    activeGeneratedQuestions = nextActive,
                    activeMockQuestions = nextMock,
                    snackbarMessage = "Q${question.questionNumber} reverted to grounded PYQ template.",
                )
            }
        }
    }

    fun openGeneratedPaper(paperId: Long) {
        scope.launch {
            val qs = withContext(Dispatchers.IO) { dao.getGeneratedQuestions(paperId) }
            uiState.update { it.copy(activeGeneratedPaperId = paperId, activeGeneratedQuestions = qs) }
        }
    }

    fun deleteGeneratedPaper(paperId: Long) {
        scope.launch {
            val examType = uiState.value.activeExamType
            withContext(Dispatchers.IO) {
                dao.deleteGeneratedPaper(paperId)
                val refreshed = dao.observeGeneratedPapers(examType).first()
                uiState.update { st ->
                    val oldSnap = st.snapshotsByExam[examType] ?: return@update st
                    val cleared = if (st.activeGeneratedPaperId == paperId) {
                        st.copy(activeGeneratedPaperId = null, activeGeneratedQuestions = emptyList())
                    } else st
                    cleared.copy(snapshotsByExam = cleared.snapshotsByExam + (examType to oldSnap.copy(generatedPapers = refreshed)))
                }
            }
            uiState.update { it.copy(snackbarMessage = "Practice paper deleted.") }
        }
    }

    fun exportActivePracticePaperPdf(uri: Uri) {
        val state = uiState.value
        val paperId = state.activeGeneratedPaperId ?: return
        val paper = state.currentSnapshot.generatedPapers.firstOrNull { it.id == paperId } ?: return
        val qs = state.activeGeneratedQuestions
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                PdfExporter.exportPracticePaper(app, uri, paper, qs)
            }
            uiState.update { it.copy(snackbarMessage = res.getOrElse { "Export failed: ${it.message}" }) }
        }
    }

    fun exportIntelligenceReportPdf(uri: Uri) {
        val snap = uiState.value.currentSnapshot
        val run = snap.latestRun ?: run {
            uiState.update { it.copy(snackbarMessage = "Run a prediction first.") }
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                PdfExporter.exportIntelligenceReport(app, uri, run, snap.chapterPredictions, snap.topicPredictions)
            }
            uiState.update { it.copy(snackbarMessage = res.getOrElse { "Export failed: ${it.message}" }) }
        }
    }

    fun importLocalModelUri(uri: Uri) {
        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Checking storage & importing local Gemma model...") }
            val result = LocalLlmManager.importLocalModel(app, uri) { pct ->
                uiState.update { st ->
                    st.copy(busyMessage = "Importing local Gemma model... ${(pct * 100).toInt()}%")
                }
            }
            uiState.update { st ->
                result.fold(
                    onSuccess = { status ->
                        st.copy(
                            isBusy = false,
                            busyMessage = "",
                            localModelStatus = status,
                            snackbarMessage = "Staged ${status.modelFileName ?: "local model"}. ${status.engineLabel}.",
                        )
                    },
                    onFailure = { err ->
                        st.copy(
                            isBusy = false,
                            busyMessage = "",
                            snackbarMessage = err.message ?: "Model import failed.",
                        )
                    },
                )
            }
        }
    }

    fun deleteLocalModel() {
        scope.launch {
            val status = withContext(Dispatchers.IO) {
                LocalLlmManager.deleteLocalModel(app)
            }
            uiState.update {
                it.copy(
                    localModelStatus = status,
                    snackbarMessage = "Removed local model file. Deterministic SQLite RAG active.",
                )
            }
        }
    }

    fun sendAssistantQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val userMsg = AssistantMessage(id = "u-${System.nanoTime()}", isUser = true, text = trimmed)
        val stSnapshot = uiState.value
        val snap = stSnapshot.currentSnapshot
        val other = stSnapshot.otherSnapshot
        val subjects = stSnapshot.activeCategory?.subjectList()
            ?: snap.syllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }

        scope.launch {
            val (mockAttempts, mockAnswers) = withContext(Dispatchers.IO) {
                val attempts = dao.getMockAttemptsForExam(snap.examType)
                val attemptIds = attempts.map { it.attemptId }.toSet()
                val answers = if (attemptIds.isEmpty()) emptyList() else {
                    dao.getAllMockAttemptAnswers().filter { it.attemptId in attemptIds }
                }
                attempts to answers
            }
            val ragReply = LocalStudyAssistant.answer(
                query = trimmed,
                activeExamType = snap.examType,
                examSubjects = subjects,
                predictionRun = snap.latestRun,
                topicPredictions = snap.topicPredictions,
                chapterPredictions = snap.chapterPredictions,
                syllabus = snap.syllabus,
                papers = snap.papers,
                questions = snap.questions,
                backtestMetrics = snap.backtestMetrics,
                otherExamTopicPredictions = other.topicPredictions,
                engineBadge = uiState.value.localModelStatus.engineLabel,
                mockAttempts = mockAttempts,
                mockAnswers = mockAnswers,
            )
            uiState.update { it.copy(chatMessages = it.chatMessages + userMsg + ragReply) }

            if (uiState.value.localModelStatus.runtimeAvailable) {
                val requestExamType = snap.examType
                try {
                    val gemmaMsg = LocalStudyAssistant.answerWithLocalGemma(
                        context = app,
                        query = trimmed,
                        activeExamType = requestExamType,
                        examSubjects = subjects,
                        predictionRun = snap.latestRun,
                        topicPredictions = snap.topicPredictions,
                        chapterPredictions = snap.chapterPredictions,
                        syllabus = snap.syllabus,
                        papers = snap.papers,
                        questions = snap.questions,
                        backtestMetrics = snap.backtestMetrics,
                        otherExamTopicPredictions = other.topicPredictions,
                        engineBadge = uiState.value.localModelStatus.engineLabel,
                        ragBaseAnswer = ragReply,
                        mockAttempts = mockAttempts,
                        mockAnswers = mockAnswers,
                    )
                    val updatedStatus = LocalLlmManager.inspectStatus(app)
                    uiState.update { st ->
                        val sameExam = st.activeExamType == requestExamType
                        val nextMsgs = if (sameExam && gemmaMsg.id != ragReply.id) st.chatMessages + gemmaMsg else st.chatMessages
                        st.copy(chatMessages = nextMsgs, localModelStatus = updatedStatus)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Deterministic SQLite RAG reply is already shown.
                }
            }
        }
    }
}
