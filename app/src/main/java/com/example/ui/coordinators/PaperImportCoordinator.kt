package com.example.ui.coordinators

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.db.ExamTypes
import com.example.data.db.JeeDao
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.prefs.UserPreferences
import com.example.ml.BulkProcessingReport
import com.example.ml.DocumentParser
import com.example.ml.ExtractedQuestionDraft
import com.example.ml.PaperGenerator
import com.example.ui.MainUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.max

/**
 * Coordinates two-pass mixed-exam bulk/ZIP/DOCX/PDF+OCR imports, pasted text parsing,
 * manual draft editing, and committing verified papers to Room.
 */
class PaperImportCoordinator(
    private val app: Application,
    private val dao: JeeDao,
    private val userPrefs: UserPreferences,
    private val uiState: MutableStateFlow<MainUiState>,
    private val scope: CoroutineScope,
    private val onRefreshSnapshot: suspend (examType: String, forceRecompute: Boolean) -> Unit,
    private val onEvaluatePostExam: suspend (
        paperId: Long,
        examType: String,
        year: Int,
        session: String,
        shift: String,
        questions: List<QuestionEntity>,
    ) -> String,
) {
    private var activeImportJob: Job? = null

    fun cancelBulkImport() {
        activeImportJob?.cancel()
        activeImportJob = null
        uiState.update {
            it.copy(
                isBusy = false,
                isImporting = false,
                busyMessage = "",
                importProgressStage = "Cancelled",
                snackbarMessage = "Import cancelled. Already-processed files remain saved locally.",
            )
        }
    }

    fun importBulkDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        activeImportJob?.cancel()
        activeImportJob = scope.launch {
            uiState.update {
                it.copy(
                    isBusy = true,
                    isImporting = true,
                    importProgressCurrent = 0,
                    importProgressTotal = uris.size,
                    importProgressStage = "Reading selected file(s)...",
                    busyMessage = "Reading & unpacking ${uris.size} selected file(s)...",
                )
            }
            var report: BulkProcessingReport? = null
            try {
                report = withContext(Dispatchers.IO) {
                    val defaultExam = uiState.value.activeExamType
                    val categoriesById = dao.getExamCategories().associateBy { it.id }
                    val syllabusCache = mutableMapOf<String, List<SyllabusTopicEntity>>()
                    val existingPapersByExam = mutableMapOf<String, MutableList<UploadedPaperEntity>>()
                    val existingQuestionsByExam = mutableMapOf<String, MutableList<QuestionEntity>>()
                    val affectedExams = mutableSetOf<String>()

                    var totalUploaded = 0
                    var processedOk = 0
                    var needsVerify = 0
                    var failedCount = 0
                    var extractedTotal = 0
                    var missingTotal = 0
                    var dupPapers = 0
                    var dupQuestions = 0
                    val details = mutableListOf<String>()

                    suspend fun processSingleEntry(name: String, bytes: ByteArray, mime: String?) {
                        ensureActive()
                        totalUploaded++
                        uiState.update {
                            it.copy(
                                importProgressCurrent = totalUploaded,
                                importProgressTotal = max(it.importProgressTotal, totalUploaded),
                                importProgressStage = "Extracting text & detecting exam...",
                                busyMessage = "Processing #$totalUploaded: $name",
                            )
                        }

                        val hash = DocumentParser.sha256(bytes)
                        val extraction = DocumentParser.extractRawText(app, name, bytes, mime)

                        val preMeta = DocumentParser.detectMetadataOnly(name, extraction.text, defaultExam)
                        val targetExam = preMeta.examType
                        val targetCategory = categoriesById[targetExam]
                        val targetSyllabus = syllabusCache.getOrPut(targetExam) { dao.getSyllabus(targetExam) }
                        val targetSubjects = targetCategory?.subjectList()
                            ?: targetSyllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
                        val targetPapers = existingPapersByExam.getOrPut(targetExam) {
                            dao.getPapers(targetExam).toMutableList()
                        }
                        val targetQuestions = existingQuestionsByExam.getOrPut(targetExam) {
                            dao.getQuestionsForExam(targetExam).toMutableList()
                        }

                        uiState.update {
                            it.copy(importProgressStage = "Classifying as ${ExamTypes.shortName(targetExam)}...")
                        }

                        val parsed = DocumentParser.parseExtractedText(
                            filename = name,
                            sha256Hash = hash,
                            fileSizeBytes = bytes.size.toLong(),
                            mimeType = mime,
                            extraction = extraction,
                            meta = preMeta,
                            syllabus = targetSyllabus,
                            allowedSubjects = targetSubjects,
                            existingPapers = targetPapers,
                            existingQuestions = targetQuestions,
                            defaultMarksPerQuestion = targetCategory?.defaultMarksPerQuestion ?: 4,
                        )

                        if (parsed.failed) {
                            failedCount++
                            details.add("FAILED: $name — ${parsed.extractionNote}")
                            return
                        }
                        if (parsed.isFileDuplicate) {
                            dupPapers++
                            details.add("DUPLICATE SKIPPED (${ExamTypes.shortName(targetExam)}): $name")
                            return
                        }

                        val saveResult = DocumentParser.saveDocumentLocallyResult(app, targetExam, parsed.sha256Hash, name, bytes)
                        val localPath = saveResult.getOrElse { err ->
                            failedCount++
                            details.add("FAILED: $name — local file save failed (${err.message ?: "storage error"}). No DB row inserted.")
                            return
                        }

                        val year = parsed.detectedYear ?: uiState.value.prefs.targetYear
                        val session = parsed.detectedSession
                            ?: if (targetExam == ExamTypes.JEE_ADVANCED) "Paper 1"
                            else if (ExamTypes.isBoardSubjective(targetExam)) "Annual Exam"
                            else "Session 1"
                        val shift = parsed.detectedShift ?: "Shift 1 (Morning)"
                        val code = name.substringBeforeLast(".").take(18)
                        val syllabusVer = targetCategory?.syllabusVersion ?: "Official"

                        val ocrLowConf = parsed.usedOcr && ((parsed.ocrConfidence ?: 0.0) < 0.72)
                        val partialPages = parsed.processedPages < parsed.pageCount
                        val status = when {
                            parsed.drafts.isEmpty() -> VerificationStatuses.NEEDS_VERIFICATION
                            parsed.isExamUncertain -> VerificationStatuses.NEEDS_VERIFICATION
                            parsed.isYearUncertain -> VerificationStatuses.NEEDS_VERIFICATION
                            parsed.truncatedQuestionCount > 0 -> VerificationStatuses.NEEDS_VERIFICATION
                            partialPages -> VerificationStatuses.NEEDS_VERIFICATION
                            parsed.drafts.any { it.topicId.isBlank() } -> VerificationStatuses.NEEDS_VERIFICATION
                            ocrLowConf -> VerificationStatuses.NEEDS_VERIFICATION
                            parsed.drafts.any { it.extractionConfidence < 0.70 } -> VerificationStatuses.NEEDS_VERIFICATION
                            else -> VerificationStatuses.PROCESSED
                        }

                        val compNote = buildString {
                            if (partialPages) append("Only ${parsed.processedPages}/${parsed.pageCount} pages processed. ")
                            if (parsed.truncatedQuestionCount > 0) append("${parsed.truncatedQuestionCount} Q(s) truncated. ")
                            if (parsed.ocrMathWarningCount > 0) append("${parsed.ocrMathWarningCount} OCR math symbol warning(s). ")
                            if (parsed.missingQuestionCount > 0) append("${parsed.missingQuestionCount} missing Q number(s).")
                        }.trim()

                        val bp = PaperGenerator.blueprintFor(
                            examType = targetExam,
                            year = year,
                            session = session,
                            subject = preMeta.subjectScope,
                            paperNumber = parsed.detectedPaperNumber,
                        )
                        val defaultExpectedQs = if (preMeta.subjectScope.equals("All", true)) {
                            bp?.totalQuestions ?: targetCategory?.defaultQuestionCount ?: 0
                        } else if (bp != null && bp.subject.equals(preMeta.subjectScope, true)) {
                            bp.totalQuestions
                        } else {
                            bp?.subjectCounts?.get(preMeta.subjectScope) ?: 0
                        }
                        val paper = UploadedPaperEntity(
                            examType = targetExam,
                            board = preMeta.board,
                            year = year,
                            academicYear = "${year - 1}–${year.toString().takeLast(2)}",
                            session = session,
                            shift = shift,
                            paperNumber = parsed.detectedPaperNumber,
                            paperCode = code,
                            paperSet = parsed.detectedSet,
                            groupName = targetCategory?.streamGroup ?: parsed.detectedStreamGroup,
                            subjectScope = preMeta.subjectScope,
                            language = "English",
                            filename = name,
                            localFilePath = localPath,
                            fileSizeBytes = parsed.fileSizeBytes,
                            fileHash = parsed.sha256Hash,
                            sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                            syllabusVersion = syllabusVer,
                            verificationStatus = status,
                            pageCount = parsed.pageCount,
                            expectedQuestionCount = defaultExpectedQs,
                            totalQuestions = parsed.drafts.size,
                            missingQuestionCount = parsed.missingQuestionCount,
                            duplicateQuestionCount = parsed.duplicateQuestionCount,
                            processedPages = parsed.processedPages,
                            truncatedQuestionCount = parsed.truncatedQuestionCount,
                            completenessNote = compNote,
                            selectedForPrediction = false,
                            notes = parsed.extractionNote,
                        )
                        val paperId = dao.insertPaper(paper)
                        targetPapers.add(paper.copy(id = paperId))
                        affectedExams.add(targetExam)

                        if (parsed.drafts.isNotEmpty()) {
                            val qEntities = parsed.drafts.map { d ->
                                QuestionEntity(
                                    paperId = paperId,
                                    examType = targetExam,
                                    subject = d.subject,
                                    questionNumber = d.questionNumber,
                                    questionText = d.questionText,
                                    questionType = d.questionType,
                                    archetype = d.archetype,
                                    optionsJson = if (d.options.isEmpty()) "" else JSONArray(d.options).toString(),
                                    correctAnswer = d.correctAnswer,
                                    difficulty = d.difficulty,
                                    marks = d.marks,
                                    chapterName = d.chapterName,
                                    topicId = d.topicId,
                                    secondaryTopicId = d.secondaryTopicId,
                                    isMultiConcept = d.isMultiConcept,
                                    extractionConfidence = d.extractionConfidence,
                                    mappingConfidence = d.mappingConfidence,
                                    pageNumber = d.pageNumber,
                                    isVerified = false,
                                    isUnreadable = false,
                                    isDuplicate = d.isDuplicateSuspect,
                                    hasDiagramRef = d.hasDiagramRef,
                                    sourceReference = "$code • Q${d.questionNumber}",
                                )
                            }
                            dao.insertQuestions(qEntities)
                            targetQuestions.addAll(qEntities)
                        }

                        extractedTotal += parsed.drafts.size
                        missingTotal += parsed.missingQuestionCount
                        dupQuestions += parsed.duplicateQuestionCount
                        if (status == VerificationStatuses.PROCESSED) processedOk++ else needsVerify++
                        val ocrTag = if (parsed.usedOcr) " [OCR]" else ""
                        details.add("${VerificationStatuses.displayLabel(status).uppercase()} → ${ExamTypes.shortName(targetExam)}: $name (${parsed.drafts.size} Qs)$ocrTag")
                    }

                    for (uri in uris) {
                        ensureActive()
                        val name = resolveDisplayName(uri)
                        val mime = app.contentResolver.getType(uri)
                        val isZip = name.lowercase().endsWith(".zip") || mime == "application/zip" || mime == "application/x-zip-compressed"
                        val reportedSize = resolveFileSize(uri)

                        if (!isZip && reportedSize > DocumentParser.MAX_FILE_BYTES) {
                            totalUploaded++
                            failedCount++
                            details.add("FAILED: $name (exceeds 20 MB limit)")
                            continue
                        }

                        if (isZip) {
                            val zipReport = runCatching {
                                app.contentResolver.openInputStream(uri)?.use { ins ->
                                    DocumentParser.processZipStream(ins) { entry ->
                                        processSingleEntry(entry.filename, entry.bytes, entry.mimeType)
                                    }
                                }
                            }.getOrNull()
                            if (zipReport == null || zipReport.processedCount == 0) {
                                totalUploaded++
                                failedCount++
                                details.add("FAILED: $name (no supported files inside ZIP)")
                            } else {
                                details.add("ZIP: Stream-processed ${zipReport.processedCount} paper(s) from $name (${zipReport.skippedUnsupported} ignored, ${zipReport.skippedOversized} oversized)")
                                zipReport.hitLimitNote?.let { details.add("ZIP LIMIT: $it") }
                            }
                        } else {
                            val bytes = readBytesBounded(uri, DocumentParser.MAX_FILE_BYTES)
                            if (bytes == null || bytes.isEmpty()) {
                                totalUploaded++
                                failedCount++
                                details.add("FAILED: $name (unreadable or exceeds 20 MB limit)")
                                continue
                            }
                            processSingleEntry(name, bytes, mime)
                        }
                    }

                    affectedExams.add(defaultExam)
                    affectedExams.forEach { examId ->
                        onRefreshSnapshot(examId, false)
                    }

                    BulkProcessingReport(
                        totalUploaded = totalUploaded,
                        successfullyProcessed = processedOk,
                        needsVerification = needsVerify,
                        failed = failedCount,
                        totalExtractedQuestions = extractedTotal,
                        missingQuestions = missingTotal,
                        duplicatePapers = dupPapers,
                        duplicateQuestions = dupQuestions,
                        details = details,
                    )
                }
            } catch (_: CancellationException) {
                return@launch
            }
            uiState.update {
                it.copy(
                    isBusy = false,
                    isImporting = false,
                    busyMessage = "",
                    importProgressStage = "",
                    lastBulkReport = report,
                    snackbarMessage = report?.let { r ->
                        "Processed ${r.successfullyProcessed + r.needsVerification}/${r.totalUploaded} papers (${r.totalExtractedQuestions} Qs extracted)."
                    },
                )
            }
        }
    }

    fun importPastedText(title: String, text: String) {
        if (text.isBlank()) {
            uiState.update { it.copy(snackbarMessage = "Paste question paper text first.") }
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val examType = uiState.value.activeExamType
                val syllabus = dao.getSyllabus(examType)
                val papers = dao.getPapers(examType)
                val questions = dao.getQuestionsForExam(examType)
                DocumentParser.parseDocument(
                    filename = title.ifBlank { "Pasted_Paper.txt" },
                    bytes = text.toByteArray(Charsets.UTF_8),
                    mimeType = "text/plain",
                    defaultExamType = examType,
                    syllabus = syllabus,
                    existingPapers = papers,
                    existingQuestions = questions,
                )
            }
            uiState.update { it.copy(pendingParseResult = result, pendingDrafts = result.drafts) }
        }
    }

    fun updatePendingDraft(index: Int, updated: ExtractedQuestionDraft) {
        uiState.update { state ->
            val list = state.pendingDrafts.toMutableList()
            if (index in list.indices) list[index] = updated
            state.copy(pendingDrafts = list)
        }
    }

    fun removePendingDraft(index: Int) {
        uiState.update { state ->
            val list = state.pendingDrafts.toMutableList()
            if (index in list.indices) list.removeAt(index)
            state.copy(pendingDrafts = list)
        }
    }

    fun addManualDraft() {
        val snap = uiState.value.currentSnapshot
        val firstTopic = snap.syllabus.firstOrNull { it.syllabusStatus != SyllabusStatuses.DISCONTINUED } ?: snap.syllabus.firstOrNull()
        val nextNum = (uiState.value.pendingDrafts.maxOfOrNull { it.questionNumber } ?: 0) + 1
        val draft = ExtractedQuestionDraft(
            questionNumber = nextNum,
            subject = firstTopic?.subject ?: Subjects.PHYSICS,
            chapterName = firstTopic?.chapterName ?: "Electrostatics",
            topicId = firstTopic?.id.orEmpty(),
            topicName = firstTopic?.topicName ?: "General",
            questionText = "",
            questionType = if (uiState.value.activeExamType == ExamTypes.JEE_ADVANCED) "Single-Correct MCQ" else "MCQ",
            archetype = "Conceptual MCQ",
            options = emptyList(),
            correctAnswer = "",
            difficulty = "Moderate",
            marks = uiState.value.activeCategory?.defaultMarksPerQuestion ?: 4,
            extractionConfidence = 1.0,
            mappingConfidence = 1.0,
            pageNumber = 1,
            hasDiagramRef = false,
            isDuplicateSuspect = false,
        )
        uiState.update { it.copy(pendingDrafts = it.pendingDrafts + draft) }
    }

    fun dismissPendingImport() {
        uiState.update { it.copy(pendingParseResult = null, pendingDrafts = emptyList()) }
    }

    fun commitPendingPaper(
        examType: String,
        year: Int,
        session: String,
        shift: String,
        paperCode: String,
        evaluateAsPostExam: Boolean,
    ) {
        val parse = uiState.value.pendingParseResult ?: return
        val drafts = uiState.value.pendingDrafts.filter { it.questionText.isNotBlank() }
        if (drafts.isEmpty()) {
            uiState.update { it.copy(snackbarMessage = "Add at least one non-empty question before saving.") }
            return
        }

        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Saving verified paper into library...") }
            val evalMessage = withContext(Dispatchers.IO) {
                val syllabusVer = dao.getExamCategories().firstOrNull { it.id == examType }?.syllabusVersion ?: "Official"
                val paperId = dao.insertPaper(
                    UploadedPaperEntity(
                        examType = examType,
                        board = ExamTypes.defaultBoard(examType),
                        year = year,
                        academicYear = "${year - 1}–${year.toString().takeLast(2)}",
                        session = session,
                        shift = shift,
                        paperNumber = parse.detectedPaperNumber,
                        paperCode = paperCode.ifBlank { "${examType.take(4)}-$year" },
                        paperSet = parse.detectedSet,
                        filename = parse.filename,
                        fileSizeBytes = parse.fileSizeBytes,
                        fileHash = parse.sha256Hash,
                        sourceType = if (evaluateAsPostExam) SourceTypes.POST_EXAM_EVAL else SourceTypes.USER_OFFICIAL_UPLOAD,
                        syllabusVersion = syllabusVer,
                        verificationStatus = if (evaluateAsPostExam) VerificationStatuses.NEEDS_VERIFICATION else VerificationStatuses.VERIFIED,
                        pageCount = parse.pageCount,
                        totalQuestions = drafts.size,
                        missingQuestionCount = parse.missingQuestionCount,
                        duplicateQuestionCount = parse.duplicateQuestionCount,
                        processedPages = parse.processedPages,
                        truncatedQuestionCount = parse.truncatedQuestionCount,
                        selectedForPrediction = !evaluateAsPostExam,
                        notes = if (evaluateAsPostExam) "Post-exam evaluation queued before training." else "Verified inside app.",
                    )
                )
                val qEntities = drafts.map { d ->
                    QuestionEntity(
                        paperId = paperId,
                        examType = examType,
                        subject = d.subject,
                        questionNumber = d.questionNumber,
                        questionText = d.questionText,
                        questionType = d.questionType,
                        archetype = d.archetype,
                        optionsJson = if (d.options.isEmpty()) "" else JSONArray(d.options).toString(),
                        correctAnswer = d.correctAnswer,
                        difficulty = d.difficulty,
                        marks = d.marks,
                        chapterName = d.chapterName,
                        topicId = d.topicId,
                        extractionConfidence = d.extractionConfidence,
                        mappingConfidence = d.mappingConfidence,
                        pageNumber = d.pageNumber,
                        isVerified = !evaluateAsPostExam,
                        isUnreadable = false,
                        isDuplicate = d.isDuplicateSuspect,
                        hasDiagramRef = d.hasDiagramRef,
                        sourceReference = "$paperCode • Q${d.questionNumber}",
                    )
                }
                dao.insertQuestions(qEntities)

                val msg = if (evaluateAsPostExam) {
                    onEvaluatePostExam(paperId, examType, year, session, shift, qEntities)
                } else {
                    "Saved & verified ${qEntities.size} questions inside library."
                }
                // Keep snapshot fresh using current prefs
                userPrefs.state.first()
                onRefreshSnapshot(examType, !evaluateAsPostExam)
                msg
            }
            uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    pendingParseResult = null,
                    pendingDrafts = emptyList(),
                    snackbarMessage = evalMessage,
                )
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        return try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast("/") ?: "paper_file"
        } catch (_: Exception) {
            "paper_file"
        }
    }

    private fun resolveFileSize(uri: Uri): Long {
        return try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    private fun readBytesBounded(uri: Uri, maxBytes: Int): ByteArray? {
        return runCatching {
            app.contentResolver.openInputStream(uri)?.use { ins ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                var read: Int
                while (ins.read(buf).also { read = it } != -1) {
                    total += read
                    if (total > maxBytes) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }
}
