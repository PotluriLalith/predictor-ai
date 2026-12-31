package com.example.ui.coordinators

import com.example.data.db.JeeDao
import com.example.ml.CbtQuestionStatus
import com.example.ml.MockExamEngine
import com.example.ui.MainUiState
import com.example.ui.SubScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates interactive 3-hour/1-hour NTA CBT mock test sessions, strict JEE Main
 * +4/-1 scoring, Room persistence, result inspection, and history cleanup.
 */
class MockExamCoordinator(
    private val dao: JeeDao,
    private val uiState: MutableStateFlow<MainUiState>,
    private val scope: CoroutineScope,
) {
    fun startMockTest(paperId: Long) {
        val snap = uiState.value.currentSnapshot
        val paper = snap.generatedPapers.firstOrNull { it.id == paperId } ?: return
        scope.launch {
            val qs = withContext(Dispatchers.IO) { dao.getGeneratedQuestions(paperId) }
            if (qs.isEmpty()) {
                uiState.update { it.copy(snackbarMessage = "This practice paper has no questions to test.") }
                return@launch
            }
            uiState.update {
                it.copy(
                    activeGeneratedPaperId = paperId,
                    activeGeneratedQuestions = qs,
                    activeMockPaper = paper,
                    activeMockQuestions = qs,
                    activeMockStartedAt = System.currentTimeMillis(),
                    activeSubScreen = SubScreen.MOCK_TEST,
                )
            }
        }
    }

    fun submitMockTest(
        responses: Map<Int, String>,
        timeSpentByIndex: Map<Int, Int>,
        statusByIndex: Map<Int, CbtQuestionStatus>,
        autoSubmitted: Boolean = false,
    ) {
        val st = uiState.value
        val paper = st.activeMockPaper ?: return
        val qs = st.activeMockQuestions
        if (qs.isEmpty()) return
        val startedAt = st.activeMockStartedAt.takeIf { it > 0L } ?: (System.currentTimeMillis() - 1000L)
        val completedAt = System.currentTimeMillis()
        val snap = st.currentSnapshot

        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Scoring CBT test (+4/−1) & saving diagnostics...") }
            val (savedAttempt, savedAnswers, attemptsForExam) = withContext(Dispatchers.IO) {
                val scored = MockExamEngine.scoreAttempt(
                    paper = paper,
                    questions = qs,
                    responses = responses,
                    timeSpentByIndex = timeSpentByIndex,
                    statusByIndex = statusByIndex,
                    startedAt = startedAt,
                    completedAt = completedAt,
                    autoSubmitted = autoSubmitted,
                    chapterPredictions = snap.chapterPredictions,
                    topicPredictions = snap.topicPredictions,
                )
                val attemptId = dao.insertMockAttempt(scored.attempt)
                val persistedAnswers = scored.answers.map { it.copy(attemptId = attemptId) }
                dao.insertMockAttemptAnswers(persistedAnswers)
                val stored = scored.attempt.copy(attemptId = attemptId)
                val allAttempts = dao.observeMockAttempts(paper.examType).first()
                Triple(stored, persistedAnswers, allAttempts)
            }
            uiState.update { cur ->
                val oldSnap = cur.snapshotsByExam[paper.examType] ?: snap
                cur.copy(
                    isBusy = false,
                    busyMessage = "",
                    activeMockResultAttempt = savedAttempt,
                    activeMockResultAnswers = savedAnswers,
                    activeSubScreen = SubScreen.MOCK_RESULT,
                    snapshotsByExam = cur.snapshotsByExam + (
                        paper.examType to oldSnap.copy(mockAttempts = attemptsForExam)
                        ),
                    snackbarMessage = if (autoSubmitted) {
                        "Time expired — auto-submitted! Score: ${savedAttempt.totalScore}/${savedAttempt.maxScore}"
                    } else {
                        "CBT test scored: ${savedAttempt.totalScore}/${savedAttempt.maxScore} (${savedAttempt.correctCount}✓ ${savedAttempt.incorrectCount}✗)"
                    },
                )
            }
        }
    }

    fun openMockResult(attemptId: Long) {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val attempt = dao.getMockAttemptById(attemptId) ?: return@withContext null
                val answers = dao.getAnswersForAttempt(attemptId)
                attempt to answers
            } ?: return@launch
            uiState.update {
                it.copy(
                    activeMockResultAttempt = loaded.first,
                    activeMockResultAnswers = loaded.second,
                    activeSubScreen = SubScreen.MOCK_RESULT,
                )
            }
        }
    }

    fun deleteMockAttempt(attemptId: Long) {
        val examType = uiState.value.activeExamType
        scope.launch {
            val refreshed = withContext(Dispatchers.IO) {
                dao.deleteMockAttempt(attemptId)
                dao.observeMockAttempts(examType).first()
            }
            uiState.update { cur ->
                val oldSnap = cur.snapshotsByExam[examType] ?: return@update cur
                val cleared = if (cur.activeMockResultAttempt?.attemptId == attemptId) {
                    cur.copy(
                        activeMockResultAttempt = null,
                        activeMockResultAnswers = emptyList(),
                        activeSubScreen = SubScreen.NONE,
                    )
                } else cur
                cleared.copy(
                    snapshotsByExam = cleared.snapshotsByExam + (examType to oldSnap.copy(mockAttempts = refreshed)),
                    snackbarMessage = "Mock attempt deleted.",
                )
            }
        }
    }
}
