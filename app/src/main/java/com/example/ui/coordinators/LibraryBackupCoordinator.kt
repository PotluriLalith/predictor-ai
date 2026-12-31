package com.example.ui.coordinators

import android.app.Application
import android.net.Uri
import com.example.data.backup.LibraryBackupManager
import com.example.data.db.JeeDatabase
import com.example.data.prefs.UserPreferences
import com.example.data.seed.JeeReferenceSeeder
import com.example.ui.MainUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Coordinates versioned full ZIP v3 backup/restore (DB + original files + mock history)
 * and safe full library clears.
 */
class LibraryBackupCoordinator(
    private val app: Application,
    private val db: JeeDatabase,
    private val userPrefs: UserPreferences,
    private val uiState: MutableStateFlow<MainUiState>,
    private val scope: CoroutineScope,
    private val onRefreshSnapshot: suspend (examType: String, forceRecompute: Boolean) -> Unit,
) {
    private val dao = db.jeeDao()

    fun exportLibraryBackupZip(uri: Uri) {
        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Exporting full ZIP v3 backup (DB + original files + mocks)...") }
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val out = app.contentResolver.openOutputStream(uri)
                        ?: error("Cannot open output stream for backup file.")
                    val summary = out.use { stream ->
                        LibraryBackupManager.exportBackupZip(
                            db = db,
                            outputStream = stream,
                        ).getOrThrow()
                    }
                    "Exported backup v${summary.version}: ${summary.papersCount} papers (${summary.filesCount} files), ${summary.questionsCount} Qs, ${summary.syllabusTopicsCount} syllabus topics."
                }
            }
            uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    snackbarMessage = res.getOrElse { "Backup failed: ${it.message}" },
                )
            }
        }
    }

    fun restoreLibraryBackup(uri: Uri) {
        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Validating & restoring backup transactionally...") }
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val ins = app.contentResolver.openInputStream(uri)
                        ?: error("Cannot open selected backup file.")
                    val summary = ins.use { stream ->
                        LibraryBackupManager.restoreBackup(
                            db = db,
                            filesDir = app.filesDir,
                            cacheDir = app.cacheDir,
                            inputStream = stream,
                        ).getOrThrow()
                    }
                    val prefs = userPrefs.state.first()
                    uiState.update { it.copy(examCategories = dao.getExamCategories()) }
                    onRefreshSnapshot(prefs.activeExamType, true)
                    buildString {
                        append("Restored ${summary.papersCount} new papers")
                        if (summary.skippedExistingPapers > 0) append(" (${summary.skippedExistingPapers} existing skipped)")
                        append(", ${summary.questionsCount} Qs, ${summary.filesCount} original files.")
                        if (summary.failClosedCount > 0) {
                            append(" ${summary.failClosedCount} record(s) flagged NEEDS_VERIFICATION due to missing safety flags.")
                        }
                        if (summary.usedLegacyJson) append(" (Legacy JSON v1 imported.)")
                    }
                }
            }
            uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    snackbarMessage = res.getOrElse { "Restore failed (DB unchanged): ${it.message}" },
                )
            }
        }
    }

    fun clearLibraryData() {
        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Clearing local paper library...") }
            withContext(Dispatchers.IO) {
                val paperDir = File(app.filesDir, "paper_library")
                if (paperDir.exists()) {
                    runCatching { paperDir.deleteRecursively() }
                }
                dao.clearAllPostExamEvaluations()
                dao.clearAllMockAttempts()
                dao.clearAllGeneratedPapers()
                dao.clearAllBacktests()
                dao.clearAllPredictions()
                dao.clearAllPapers()
                JeeReferenceSeeder.seedIfEmpty(dao)
                val prefs = userPrefs.state.first()
                uiState.update { it.copy(examCategories = dao.getExamCategories()) }
                onRefreshSnapshot(prefs.activeExamType, false)
            }
            uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    activeGeneratedPaperId = null,
                    activeGeneratedQuestions = emptyList(),
                    activeMockPaper = null,
                    activeMockQuestions = emptyList(),
                    activeMockResultAttempt = null,
                    activeMockResultAnswers = emptyList(),
                    snackbarMessage = "Local library, mock history & stored files cleared. Upload papers to begin fresh analysis.",
                )
            }
        }
    }
}
