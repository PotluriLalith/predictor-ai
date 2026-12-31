package com.example.data.backup

import androidx.room.withTransaction
import com.example.data.db.ExamCategoryEntity
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.JeeDao
import com.example.data.db.JeeDatabase
import com.example.data.db.MockAttemptAnswerEntity
import com.example.data.db.MockAttemptEntity
import com.example.data.db.PostExamEvaluationEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.ml.DocumentParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Versioned, transactional, ZIP-bomb-hardened backup & restore manager.
 *
 * Archive format (`backup_v2.zip`):
 * - `manifest.json`: schema version, app label, timestamp, counts.
 * - `data.json`: complete metadata for categories, ALL syllabus topics (including custom),
 *   ALL uploaded paper fields, ALL question fields (verification, duplicate, unreadable,
 *   multi-concept, confidence, page, diagram, options, archetype, marks, sourceRef),
 *   generated practice papers/questions, and post-exam evaluations.
 * - `papers/<examType>/<sha12>_<safeName>`: original uploaded paper documents streamed from disk.
 *
 * Legacy `.json` backups (v1–v3) remain readable with strict fail-closed safety defaults.
 */
object LibraryBackupManager {

    const val BACKUP_VERSION = 3
    const val MAX_BACKUP_DECOMPRESSED_BYTES = 150L * 1024L * 1024L // 150 MB global cap
    const val MAX_BACKUP_ENTRY_BYTES = 20 * 1024 * 1024 // 20 MB per original file
    const val MAX_DATA_JSON_BYTES = 20 * 1024 * 1024 // 20 MB JSON metadata cap
    const val MAX_BACKUP_TOTAL_ENTRIES = 500
    const val DEFAULT_EXPORT_FILENAME = "exam_predictor_backup_v3.zip"

    private val VALID_VERIFICATION_STATUSES = setOf(
        VerificationStatuses.UPLOADED,
        VerificationStatuses.PROCESSING,
        VerificationStatuses.PROCESSED,
        VerificationStatuses.NEEDS_VERIFICATION,
        VerificationStatuses.VERIFIED,
        VerificationStatuses.FAILED,
    )

    data class BackupSummary(
        val version: Int,
        val categoriesCount: Int,
        val syllabusTopicsCount: Int,
        val papersCount: Int,
        val skippedExistingPapers: Int = 0,
        val questionsCount: Int,
        val filesCount: Int,
        val generatedPapersCount: Int = 0,
        val postExamEvaluationsCount: Int = 0,
        val mockAttemptsCount: Int = 0,
        val mockAnswersCount: Int = 0,
        val failClosedCount: Int = 0,
        val usedLegacyJson: Boolean = false,
    )

    internal data class PaperBackupRecord(
        val oldId: Long,
        val entity: UploadedPaperEntity,
        val archivePath: String?,
        val failClosedApplied: Boolean,
    )

    internal data class QuestionBackupRecord(
        val oldPaperId: Long,
        val entity: QuestionEntity,
        val failClosedApplied: Boolean,
    )

    internal data class GeneratedPaperBackupRecord(
        val oldId: Long,
        val entity: GeneratedPaperEntity,
    )

    internal data class GeneratedQuestionBackupRecord(
        val oldPaperId: Long,
        val entity: GeneratedQuestionEntity,
    )

    internal data class MockAttemptBackupRecord(
        val oldAttemptId: Long,
        val oldGeneratedPaperId: Long,
        val entity: MockAttemptEntity,
    )

    internal data class MockAttemptAnswerBackupRecord(
        val oldAttemptId: Long,
        val entity: MockAttemptAnswerEntity,
    )

    internal data class ParsedBackup(
        val version: Int,
        val categories: List<ExamCategoryEntity>,
        val syllabusTopics: List<SyllabusTopicEntity>,
        val papers: List<PaperBackupRecord>,
        val questions: List<QuestionBackupRecord>,
        val generatedPapers: List<GeneratedPaperBackupRecord>,
        val generatedQuestions: List<GeneratedQuestionBackupRecord>,
        val postExamEvaluations: List<PostExamEvaluationEntity>,
        val mockAttempts: List<MockAttemptBackupRecord> = emptyList(),
        val mockAnswers: List<MockAttemptAnswerBackupRecord> = emptyList(),
        val failClosedCount: Int,
    )

    /**
     * Streams a complete v2 ZIP backup (database + original paper files) directly to [outputStream].
     * Original documents are copied in 8 KB chunks to stay safe on low-memory devices.
     */
    suspend fun exportBackupZip(
        db: JeeDatabase,
        outputStream: OutputStream,
    ): Result<BackupSummary> = runCatching {
        val dao = db.jeeDao()
        val categories = dao.getExamCategories()
        val syllabus = dao.getAllSyllabus()
        val papers = dao.getAllPapers()
        val questions = dao.getAllQuestions()
        val genPapers = dao.getAllGeneratedPapers()
        val genQuestions = dao.getAllGeneratedQuestions()
        val evaluations = dao.getAllPostExamEvaluations()
        val mockAttempts = dao.getAllMockAttempts()
        val mockAnswers = dao.getAllMockAttemptAnswers()

        val archivePathsByPaperId = mutableMapOf<Long, String>()
        val filesToWrite = mutableListOf<Pair<String, File>>()
        val usedPaths = mutableSetOf<String>()

        papers.forEach { p ->
            val src = if (p.localFilePath.isNotBlank()) File(p.localFilePath) else null
            if (src != null && src.exists() && src.isFile && src.length() in 1L..MAX_BACKUP_ENTRY_BYTES.toLong()) {
                val safeExam = p.examType.replace(Regex("[^A-Za-z0-9_]"), "_").take(40).ifBlank { "EXAM" }
                val safeName = p.filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "paper.bin" }
                var candidate = "papers/$safeExam/${p.fileHash.take(12).ifBlank { "p${p.id}" }}_$safeName"
                var suffix = 1
                while (!usedPaths.add(candidate)) {
                    candidate = "papers/$safeExam/${p.fileHash.take(12)}_${suffix}_$safeName"
                    suffix++
                }
                archivePathsByPaperId[p.id] = candidate
                filesToWrite.add(candidate to src)
            }
        }

        val dataJson = serializeDataJson(
            categories = categories,
            syllabus = syllabus,
            papers = papers,
            archivePathsByPaperId = archivePathsByPaperId,
            questions = questions,
            genPapers = genPapers,
            genQuestions = genQuestions,
            evaluations = evaluations,
            mockAttempts = mockAttempts,
            mockAnswers = mockAnswers,
        )

        val manifestJson = JSONObject().apply {
            put("app", "JEE Predictor AI")
            put("format", "exam_predictor_backup")
            put("version", BACKUP_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("counts", JSONObject().apply {
                put("categories", categories.size)
                put("syllabusTopics", syllabus.size)
                put("papers", papers.size)
                put("questions", questions.size)
                put("attachedFiles", filesToWrite.size)
                put("generatedPapers", genPapers.size)
                put("generatedQuestions", genQuestions.size)
                put("postExamEvaluations", evaluations.size)
                put("mockAttempts", mockAttempts.size)
                put("mockAnswers", mockAnswers.size)
            })
        }

        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            // 1. manifest.json
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestJson.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // 2. data.json
            zos.putNextEntry(ZipEntry("data.json"))
            zos.write(dataJson.toString().toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // 3. Original paper files streamed chunk-by-chunk
            val buf = ByteArray(8192)
            for ((entryPath, srcFile) in filesToWrite) {
                zos.putNextEntry(ZipEntry(entryPath))
                srcFile.inputStream().use { ins ->
                    var read: Int
                    while (ins.read(buf).also { read = it } != -1) {
                        zos.write(buf, 0, read)
                    }
                }
                zos.closeEntry()
            }
            zos.finish()
        }

        BackupSummary(
            version = BACKUP_VERSION,
            categoriesCount = categories.size,
            syllabusTopicsCount = syllabus.size,
            papersCount = papers.size,
            questionsCount = questions.size,
            filesCount = filesToWrite.size,
            generatedPapersCount = genPapers.size,
            postExamEvaluationsCount = evaluations.size,
            mockAttemptsCount = mockAttempts.size,
            mockAnswersCount = mockAnswers.size,
            usedLegacyJson = false,
        )
    }

    /**
     * Restores a v2 ZIP backup OR a legacy JSON backup cleanly:
     * 1. Streams & validates all entries into a temporary staging dir (bounded against ZIP bombs).
     * 2. Parses & validates the entire JSON payload BEFORE touching the database.
     * 3. Applies fail-closed verification/duplicate/unreadable defaults on any missing safety flags.
     * 4. Commits all Room writes inside a single atomic `db.withTransaction { ... }`.
     * 5. Rolls back newly copied files if the transaction fails, and always deletes temp staging files.
     */
    suspend fun restoreBackup(
        db: JeeDatabase,
        filesDir: File,
        cacheDir: File,
        inputStream: InputStream,
        maxTotalDecompressedBytes: Long = MAX_BACKUP_DECOMPRESSED_BYTES,
        maxEntryBytes: Int = MAX_BACKUP_ENTRY_BYTES,
        maxTotalEntries: Int = MAX_BACKUP_TOTAL_ENTRIES,
    ): Result<BackupSummary> = runCatching {
        val stagingDir = File(cacheDir, "backup_restore_${UUID.randomUUID()}")
        if (!stagingDir.mkdirs()) {
            error("Could not create temporary staging directory for backup restore.")
        }
        try {
            val buffered = BufferedInputStream(inputStream)
            buffered.mark(4)
            val header = ByteArray(4)
            val headerRead = buffered.read(header)
            buffered.reset()
            require(headerRead > 0) { "Backup file is empty." }

            val isZip = headerRead >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()

            val dataJsonStr: String
            val stagedFiles = mutableMapOf<String, File>()

            if (isZip) {
                val extracted = extractAndStageZip(
                    inputStream = buffered,
                    stagingDir = stagingDir,
                    maxTotalDecompressedBytes = maxTotalDecompressedBytes,
                    maxEntryBytes = maxEntryBytes,
                    maxTotalEntries = maxTotalEntries,
                )
                dataJsonStr = extracted.dataJson
                    ?: error("Invalid backup archive: missing data.json.")
                stagedFiles.putAll(extracted.stagedPaperFiles)
            } else {
                dataJsonStr = readStreamBoundedString(buffered, MAX_DATA_JSON_BYTES)
                    ?: error("Legacy JSON backup exceeds 20 MB limit.")
            }

            val parsed = parseAndValidateBackupJson(dataJsonStr)
            val summary = applyBackupTransactionally(
                db = db,
                filesDir = filesDir,
                stagedFiles = stagedFiles,
                parsed = parsed,
                usedLegacyJson = !isZip,
            )
            summary
        } finally {
            runCatching { stagingDir.deleteRecursively() }
        }
    }

    private data class ZipExtractResult(
        val dataJson: String?,
        val stagedPaperFiles: Map<String, File>,
    )

    private fun extractAndStageZip(
        inputStream: InputStream,
        stagingDir: File,
        maxTotalDecompressedBytes: Long,
        maxEntryBytes: Int,
        maxTotalEntries: Int,
    ): ZipExtractResult {
        var totalEntriesSeen = 0
        var totalDecompressed = 0L
        var dataJson: String? = null
        val stagedFiles = mutableMapOf<String, File>()
        val buf = ByteArray(8192)
        val canonicalStaging = stagingDir.canonicalFile

        ZipInputStream(inputStream).use { zis ->
            while (true) {
                if (totalEntriesSeen >= maxTotalEntries) {
                    error("Backup archive exceeded entry safety limit ($maxTotalEntries entries).")
                }
                val entry = zis.nextEntry ?: break
                totalEntriesSeen++

                val rawName = entry.name.replace('\\', '/')
                if (rawName.startsWith("/") || rawName.contains("..") || rawName.contains(':')) {
                    error("Unsafe path detected in backup archive: '${entry.name}'.")
                }

                if (entry.isDirectory) {
                    val drained = DocumentParser.drainRemainingEntryBounded(
                        zis = zis,
                        remainingBudget = maxTotalDecompressedBytes - totalDecompressed,
                        buf = buf,
                    )
                    if (drained < 0L) {
                        error("Backup archive exceeded decompressed safety limit ($maxTotalDecompressedBytes bytes).")
                    }
                    totalDecompressed += drained
                    continue
                }

                when {
                    rawName == "data.json" -> {
                        val bytes = readZipEntryBoundedBytes(
                            zis = zis,
                            maxEntryBytes = MAX_DATA_JSON_BYTES,
                            remainingGlobalBudget = maxTotalDecompressedBytes - totalDecompressed,
                            buf = buf,
                        )
                        totalDecompressed += bytes.size.toLong()
                        dataJson = bytes.toString(Charsets.UTF_8)
                    }
                    rawName == "manifest.json" -> {
                        // Validate bounded size & check version if present.
                        val bytes = readZipEntryBoundedBytes(
                            zis = zis,
                            maxEntryBytes = 256 * 1024,
                            remainingGlobalBudget = maxTotalDecompressedBytes - totalDecompressed,
                            buf = buf,
                        )
                        totalDecompressed += bytes.size.toLong()
                        val manifest = JSONObject(bytes.toString(Charsets.UTF_8))
                        val ver = manifest.optInt("version", 0)
                        if (ver > BACKUP_VERSION) {
                            error("Backup version $ver is newer than supported version $BACKUP_VERSION.")
                        }
                    }
                    rawName.startsWith("papers/") -> {
                        val outFile = File(stagingDir, rawName).canonicalFile
                        if (!outFile.path.startsWith(canonicalStaging.path + File.separator)) {
                            error("Zip-Slip path rejected: '$rawName'.")
                        }
                        outFile.parentFile?.let { if (!it.exists() && !it.mkdirs()) error("Could not stage file dir.") }
                        var entryBytes = 0L
                        outFile.outputStream().use { fos ->
                            var read: Int
                            while (zis.read(buf).also { read = it } != -1) {
                                entryBytes += read
                                totalDecompressed += read
                                if (entryBytes > maxEntryBytes.toLong()) {
                                    error("Paper file '$rawName' exceeds max entry size ($maxEntryBytes bytes).")
                                }
                                if (totalDecompressed > maxTotalDecompressedBytes) {
                                    error("Backup archive exceeded decompressed safety limit ($maxTotalDecompressedBytes bytes).")
                                }
                                fos.write(buf, 0, read)
                            }
                        }
                        stagedFiles[rawName] = outFile
                    }
                    else -> {
                        // Unsupported entry: drain strictly within remaining budget; NEVER call closeEntry().
                        val drained = DocumentParser.drainRemainingEntryBounded(
                            zis = zis,
                            remainingBudget = maxTotalDecompressedBytes - totalDecompressed,
                            buf = buf,
                        )
                        if (drained < 0L) {
                            error("Backup archive exceeded decompressed safety limit on unsupported entry '$rawName'.")
                        }
                        totalDecompressed += drained
                    }
                }
            }
        }
        return ZipExtractResult(dataJson = dataJson, stagedPaperFiles = stagedFiles)
    }

    private fun readZipEntryBoundedBytes(
        zis: ZipInputStream,
        maxEntryBytes: Int,
        remainingGlobalBudget: Long,
        buf: ByteArray,
    ): ByteArray {
        if (remainingGlobalBudget < 0L) {
            error("Backup archive exceeded global decompressed limit.")
        }
        val cap = minOf(maxEntryBytes.toLong(), remainingGlobalBudget)
        val baos = ByteArrayOutputStream()
        var total = 0L
        var read: Int
        while (zis.read(buf).also { read = it } != -1) {
            total += read
            if (total > cap) {
                error("Backup entry exceeded safety limit ($cap bytes).")
            }
            baos.write(buf, 0, read)
        }
        return baos.toByteArray()
    }

    private fun readStreamBoundedString(inputStream: InputStream, maxBytes: Int): String? {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        var read: Int
        while (inputStream.read(buf).also { read = it } != -1) {
            total += read
            if (total > maxBytes) return null
            baos.write(buf, 0, read)
        }
        return baos.toByteArray().toString(Charsets.UTF_8)
    }

    internal fun parseAndValidateBackupJson(jsonStr: String): ParsedBackup {
        val root = JSONObject(jsonStr)
        val version = root.optInt("version", 1)
        var failClosedCount = 0

        // 1. Categories
        val categories = mutableListOf<ExamCategoryEntity>()
        val catsArr = root.optJSONArray("categories") ?: JSONArray()
        for (i in 0 until catsArr.length()) {
            val c = catsArr.getJSONObject(i)
            val id = c.getString("id").trim()
            val displayName = c.getString("displayName").trim()
            require(id.isNotEmpty() && displayName.isNotEmpty()) {
                "Invalid category record at index $i: id and displayName must be non-empty."
            }
            categories.add(
                ExamCategoryEntity(
                    id = id,
                    displayName = displayName,
                    board = c.optString("board", "Custom"),
                    isCustom = c.optBoolean("isCustom", false),
                    defaultMarksPerQuestion = c.optInt("defaultMarks", c.optInt("defaultMarksPerQuestion", 4)),
                    negativeMarksPerWrong = c.optInt("negativeMarks", c.optInt("negativeMarksPerWrong", 1)),
                    subjectsCsv = c.optString("subjectsCsv", "Physics,Chemistry,Mathematics"),
                    syllabusVersion = c.optString("syllabusVersion", "Official"),
                    streamGroup = c.optString("streamGroup", "MPC"),
                    paperPatternLabel = c.optString("paperPatternLabel", "Objective MCQ + Numerical"),
                    sectionStructure = c.optString("sectionStructure", "Sec A: MCQ, Sec B: Numerical"),
                    questionFormatsCsv = c.optString("questionFormatsCsv", "MCQ,Numerical"),
                    defaultQuestionCount = c.optInt("defaultQuestionCount", 75),
                    createdAt = c.optLong("createdAt", System.currentTimeMillis()),
                )
            )
        }

        // 2. Syllabus Topics (including custom topics!)
        val syllabusTopics = mutableListOf<SyllabusTopicEntity>()
        val sylArr = root.optJSONArray("syllabusTopics") ?: JSONArray()
        for (i in 0 until sylArr.length()) {
            val s = sylArr.getJSONObject(i)
            val id = s.getString("id").trim()
            val examType = s.getString("examType").trim()
            val subject = s.getString("subject").trim()
            val topicName = s.getString("topicName").trim()
            require(id.isNotEmpty() && examType.isNotEmpty() && subject.isNotEmpty() && topicName.isNotEmpty()) {
                "Invalid syllabus topic at index $i: missing required fields."
            }
            syllabusTopics.add(
                SyllabusTopicEntity(
                    id = id,
                    examType = examType,
                    subject = subject,
                    unitName = s.optString("unitName", "General"),
                    chapterName = s.optString("chapterName", "General"),
                    topicName = topicName,
                    subtopicName = s.optString("subtopicName", topicName),
                    syllabusVersion = s.optString("syllabusVersion", "Official"),
                    syllabusStatus = s.optString("syllabusStatus", SyllabusStatuses.ACTIVE),
                    effectiveFromYear = s.optInt("effectiveFromYear", 2020),
                    discontinuedYear = if (s.has("discontinuedYear") && !s.isNull("discontinuedYear")) s.getInt("discontinuedYear") else null,
                    mappingNote = s.optString("mappingNote", ""),
                    keywordsCsv = s.optString("keywordsCsv", ""),
                    officialChapterRef = s.optString("officialChapterRef", ""),
                    conceptTagsCsv = s.optString("conceptTagsCsv", ""),
                    renamedFromId = s.optString("renamedFromId", ""),
                    parentTopicCode = s.optString("parentTopicCode", ""),
                )
            )
        }

        // 3. Papers (fail-closed defaults!)
        val papers = mutableListOf<PaperBackupRecord>()
        val papersArr = root.optJSONArray("papers") ?: JSONArray()
        val seenHashes = mutableSetOf<String>()
        for (i in 0 until papersArr.length()) {
            val p = papersArr.getJSONObject(i)
            val examType = p.getString("examType").trim()
            val fileHash = p.getString("fileHash").trim()
            val year = p.getInt("year")
            require(examType.isNotEmpty() && fileHash.isNotEmpty() && year in 1990..2100) {
                "Invalid paper record at index $i."
            }
            if (!seenHashes.add(fileHash)) {
                // Skip duplicate paper record inside the same backup payload.
                continue
            }
            var paperFailClosed = false
            val rawStatus = if (p.has("verificationStatus") && !p.isNull("verificationStatus")) {
                p.optString("verificationStatus", "").trim()
            } else ""
            val verificationStatus = if (rawStatus in VALID_VERIFICATION_STATUSES) {
                rawStatus
            } else {
                paperFailClosed = true
                VerificationStatuses.NEEDS_VERIFICATION
            }
            val selectedForPrediction = if (p.has("selectedForPrediction") && !p.isNull("selectedForPrediction")) {
                p.getBoolean("selectedForPrediction")
            } else {
                paperFailClosed = true
                false
            }
            if (paperFailClosed) failClosedCount++

            val archivePath = if (p.has("archivePath") && !p.isNull("archivePath")) {
                p.getString("archivePath").takeIf { it.startsWith("papers/") && !it.contains("..") && !it.contains('\\') }
            } else null

            papers.add(
                PaperBackupRecord(
                    oldId = p.optLong("oldId", -(i + 1L)),
                    entity = UploadedPaperEntity(
                        examType = examType,
                        board = p.optString("board", ""),
                        year = year,
                        academicYear = p.optString("academicYear", ""),
                        session = p.optString("session", "Session 1"),
                        shift = p.optString("shift", "Shift 1"),
                        paperNumber = p.optString("paperNumber", "Paper 1"),
                        paperCode = p.optString("paperCode", "RESTORED"),
                        paperSet = p.optString("paperSet", "Set A"),
                        groupName = p.optString("groupName", "MPC"),
                        subjectScope = p.optString("subjectScope", "All"),
                        language = p.optString("language", "English"),
                        filename = p.optString("filename", "restored.txt"),
                        localFilePath = "", // filled after staged file placement
                        fileSizeBytes = p.optLong("fileSizeBytes", 0L),
                        fileHash = fileHash,
                        sourceType = p.optString("sourceType", SourceTypes.USER_OFFICIAL_UPLOAD),
                        syllabusVersion = p.optString("syllabusVersion", "Official"),
                        verificationStatus = verificationStatus,
                        pageCount = p.optInt("pageCount", 1).coerceAtLeast(1),
                        totalQuestions = p.optInt("totalQuestions", 0).coerceAtLeast(0),
                        missingQuestionCount = p.optInt("missingQuestionCount", 0).coerceAtLeast(0),
                        duplicateQuestionCount = p.optInt("duplicateQuestionCount", 0).coerceAtLeast(0),
                        processedPages = p.optInt("processedPages", p.optInt("pageCount", 1)).coerceAtLeast(0),
                        expectedQuestionCount = p.optInt("expectedQuestionCount", 0).coerceAtLeast(0),
                        truncatedQuestionCount = p.optInt("truncatedQuestionCount", 0).coerceAtLeast(0),
                        partialCoverageConfirmed = p.optBoolean("partialCoverageConfirmed", false),
                        completenessNote = p.optString("completenessNote", ""),
                        missingPagesCsv = p.optString("missingPagesCsv", ""),
                        coveredSubjectsCsv = p.optString("coveredSubjectsCsv", ""),
                        coveredSectionsCsv = p.optString("coveredSectionsCsv", ""),
                        coveredQuestionRangesCsv = p.optString("coveredQuestionRangesCsv", ""),
                        unknownQuestionRangesCsv = p.optString("unknownQuestionRangesCsv", ""),
                        confirmedTopicIdsCsv = p.optString("confirmedTopicIdsCsv", ""),
                        coverageConfirmedBy = p.optString("coverageConfirmedBy", ""),
                        coverageConfirmedScopeNote = p.optString("coverageConfirmedScopeNote", ""),
                        coverageConfirmedAt = p.optLong("coverageConfirmedAt", 0L),
                        selectedForPrediction = selectedForPrediction && verificationStatus == VerificationStatuses.VERIFIED,
                        notes = p.optString("notes", "Restored from backup."),
                        createdAt = p.optLong("createdAt", System.currentTimeMillis()),
                    ),
                    archivePath = archivePath,
                    failClosedApplied = paperFailClosed,
                )
            )
        }

        // 4. Questions (fail-closed defaults for isVerified, isUnreadable, isDuplicate!)
        val questions = mutableListOf<QuestionBackupRecord>()
        val qsArr = root.optJSONArray("questions") ?: JSONArray()
        val degradedPaperOldIds = mutableSetOf<Long>()
        for (i in 0 until qsArr.length()) {
            val q = qsArr.getJSONObject(i)
            val oldPaperId = q.optLong("oldPaperId", Long.MIN_VALUE)
            val examType = q.getString("examType").trim()
            val subject = q.getString("subject").trim()
            val questionText = q.getString("questionText")
            require(examType.isNotEmpty() && subject.isNotEmpty() && questionText.isNotBlank()) {
                "Invalid question record at index $i: missing required fields."
            }

            val hasIsVerified = q.has("isVerified") && !q.isNull("isVerified")
            val hasIsUnreadable = q.has("isUnreadable") && !q.isNull("isUnreadable")
            val hasIsDuplicate = q.has("isDuplicate") && !q.isNull("isDuplicate")

            val qFailClosed = !hasIsVerified || !hasIsUnreadable || !hasIsDuplicate
            val isUnreadable = if (hasIsUnreadable) q.getBoolean("isUnreadable") else false
            val isDuplicate = if (hasIsDuplicate) q.getBoolean("isDuplicate") else false
            val isVerified = if (qFailClosed) {
                false
            } else {
                q.getBoolean("isVerified") && !isUnreadable && !isDuplicate
            }
            if (qFailClosed) {
                failClosedCount++
                if (!hasIsUnreadable || !hasIsDuplicate) {
                    degradedPaperOldIds.add(oldPaperId)
                }
            }

            questions.add(
                QuestionBackupRecord(
                    oldPaperId = oldPaperId,
                    entity = QuestionEntity(
                        paperId = 0L, // remapped inside transaction
                        examType = examType,
                        subject = subject,
                        questionNumber = q.optInt("questionNumber", 1),
                        questionText = questionText,
                        questionType = q.optString("questionType", "MCQ"),
                        archetype = q.optString("archetype", "Conceptual MCQ"),
                        optionsJson = q.optString("optionsJson", ""),
                        correctAnswer = q.optString("correctAnswer", ""),
                        solution = q.optString("solution", ""),
                        difficulty = q.optString("difficulty", "Moderate"),
                        conceptualDifficulty = q.optString("conceptualDifficulty", "Moderate"),
                        calculationDifficulty = q.optString("calculationDifficulty", "Moderate"),
                        reasoningSteps = q.optInt("reasoningSteps", 2),
                        marks = q.optInt("marks", 4),
                        chapterName = q.optString("chapterName", "General"),
                        topicId = q.optString("topicId", ""),
                        secondaryTopicId = if (q.has("secondaryTopicId") && !q.isNull("secondaryTopicId")) q.getString("secondaryTopicId") else null,
                        isMultiConcept = q.optBoolean("isMultiConcept", false),
                        extractionConfidence = q.optDouble("extractionConfidence", 1.0).coerceIn(0.0, 1.0),
                        mappingConfidence = q.optDouble("mappingConfidence", 1.0).coerceIn(0.0, 1.0),
                        pageNumber = q.optInt("pageNumber", 1).coerceAtLeast(1),
                        isVerified = isVerified,
                        isUnreadable = isUnreadable,
                        isDuplicate = isDuplicate,
                        hasDiagramRef = q.optBoolean("hasDiagramRef", false),
                        sourceReference = q.optString("sourceReference", ""),
                    ),
                    failClosedApplied = qFailClosed,
                )
            )
        }

        // Degrade any parent paper whose questions were missing safety flags (`isUnreadable` / `isDuplicate`).
        val finalPapers = papers.map { pr ->
            if (pr.oldId in degradedPaperOldIds) {
                pr.copy(
                    entity = pr.entity.copy(
                        verificationStatus = VerificationStatuses.NEEDS_VERIFICATION,
                        selectedForPrediction = false,
                        notes = (pr.entity.notes + " [Restored with missing safety flags — re-verify before training]").trim(),
                    ),
                    failClosedApplied = true,
                )
            } else pr
        }

        // 5. Generated Practice Papers & Questions
        val genPapers = mutableListOf<GeneratedPaperBackupRecord>()
        val gpArr = root.optJSONArray("generatedPapers") ?: JSONArray()
        for (i in 0 until gpArr.length()) {
            val g = gpArr.getJSONObject(i)
            genPapers.add(
                GeneratedPaperBackupRecord(
                    oldId = g.optLong("oldId", -(i + 1L)),
                    entity = GeneratedPaperEntity(
                        examType = g.getString("examType"),
                        targetYear = g.getInt("targetYear"),
                        targetSession = g.optString("targetSession", "Session 1"),
                        subjectScope = g.optString("subjectScope", "All"),
                        difficultyPreference = g.optString("difficultyPreference", "Balanced"),
                        questionCount = g.optInt("questionCount", 0),
                        blueprintLabel = g.optString("blueprintLabel", ""),
                        syllabusVersion = g.optString("syllabusVersion", "Official"),
                        disclaimer = g.optString("disclaimer", ""),
                        createdAt = g.optLong("createdAt", System.currentTimeMillis()),
                    ),
                )
            )
        }

        val genQuestions = mutableListOf<GeneratedQuestionBackupRecord>()
        val gqArr = root.optJSONArray("generatedQuestions") ?: JSONArray()
        for (i in 0 until gqArr.length()) {
            val gq = gqArr.getJSONObject(i)
            genQuestions.add(
                GeneratedQuestionBackupRecord(
                    oldPaperId = gq.optLong("oldPaperId", Long.MIN_VALUE),
                    entity = GeneratedQuestionEntity(
                        paperId = 0L,
                        questionNumber = gq.optInt("questionNumber", 1),
                        subject = gq.getString("subject"),
                        chapterName = gq.optString("chapterName", ""),
                        topicId = gq.optString("topicId", ""),
                        topicName = gq.optString("topicName", ""),
                        questionType = gq.optString("questionType", "MCQ"),
                        archetype = gq.optString("archetype", ""),
                        difficulty = gq.optString("difficulty", "Moderate"),
                        marks = gq.optInt("marks", 4),
                        negativeMarks = gq.optInt("negativeMarks", 1),
                        questionText = gq.getString("questionText"),
                        optionsJson = gq.optString("optionsJson", ""),
                        correctAnswer = gq.optString("correctAnswer", ""),
                        solution = gq.optString("solution", ""),
                        supportingProbability = gq.optDouble("supportingProbability", 0.0),
                        confidenceLabel = gq.optString("confidenceLabel", ""),
                        historicalEvidence = gq.optString("historicalEvidence", ""),
                        sourcePaperRefs = gq.optString("sourcePaperRefs", ""),
                        originLabel = gq.optString("originLabel", ""),
                        isAiVariation = gq.optBoolean("isAiVariation", false),
                        originalSlotJson = gq.optString("originalSlotJson", ""),
                    ),
                )
            )
        }

        // 6. Post-Exam Evaluations
        val evaluations = mutableListOf<PostExamEvaluationEntity>()
        val evArr = root.optJSONArray("postExamEvaluations") ?: JSONArray()
        for (i in 0 until evArr.length()) {
            val e = evArr.getJSONObject(i)
            evaluations.add(
                PostExamEvaluationEntity(
                    paperId = e.optLong("paperId", 0L),
                    predictionRunId = e.optLong("predictionRunId", 0L),
                    examType = e.getString("examType"),
                    year = e.getInt("year"),
                    session = e.optString("session", ""),
                    shift = e.optString("shift", ""),
                    totalActualQuestions = e.optInt("totalActualQuestions", 0),
                    matchedTopicHits = e.optInt("matchedTopicHits", 0),
                    missedTopicCount = e.optInt("missedTopicCount", 0),
                    topicRecall = e.optDouble("topicRecall", 0.0),
                    chapterWeightageMae = e.optDouble("chapterWeightageMae", 0.0),
                    difficultyMatchRate = e.optDouble("difficultyMatchRate", 0.0),
                    archetypeMatchRate = e.optDouble("archetypeMatchRate", 0.0),
                    missedTopicsCsv = e.optString("missedTopicsCsv", ""),
                    hitTopicsCsv = e.optString("hitTopicsCsv", ""),
                    summaryText = e.optString("summaryText", ""),
                    promotedToTraining = e.optBoolean("promotedToTraining", false),
                    createdAt = e.optLong("createdAt", System.currentTimeMillis()),
                )
            )
        }

        // 7. CBT Mock Attempts & Answers (added in backup v3; absent arrays default cleanly for v1/v2)
        val mockAttempts = mutableListOf<MockAttemptBackupRecord>()
        val maArr = root.optJSONArray("mockAttempts") ?: JSONArray()
        for (i in 0 until maArr.length()) {
            val ma = maArr.getJSONObject(i)
            mockAttempts.add(
                MockAttemptBackupRecord(
                    oldAttemptId = ma.optLong("oldAttemptId", -(i + 1L)),
                    oldGeneratedPaperId = ma.optLong("oldPaperId", ma.optLong("oldGeneratedPaperId", 0L)),
                    entity = MockAttemptEntity(
                        attemptId = 0L,
                        paperId = 0L,
                        paperTitle = ma.optString("paperTitle", "CBT Mock Paper"),
                        examType = ma.optString("examType", "JEE_MAIN"),
                        startedAt = ma.optLong("startedAt", 0L),
                        completedAt = ma.optLong("completedAt", System.currentTimeMillis()),
                        durationSec = ma.optInt("durationSec", 0),
                        totalScore = ma.optInt("totalScore", 0),
                        maxScore = ma.optInt("maxScore", 0),
                        physicsScore = ma.optInt("physicsScore", 0),
                        chemistryScore = ma.optInt("chemistryScore", 0),
                        mathsScore = ma.optInt("mathsScore", 0),
                        correctCount = ma.optInt("correctCount", 0),
                        incorrectCount = ma.optInt("incorrectCount", 0),
                        unattemptedCount = ma.optInt("unattemptedCount", 0),
                        accuracyPct = ma.optDouble("accuracyPct", 0.0),
                        blueprintMode = ma.optString("blueprintMode", "Grounded Blueprint"),
                        autoSubmitted = ma.optBoolean("autoSubmitted", false),
                    ),
                )
            )
        }

        val mockAnswers = mutableListOf<MockAttemptAnswerBackupRecord>()
        val mansArr = root.optJSONArray("mockAnswers") ?: JSONArray()
        for (i in 0 until mansArr.length()) {
            val ans = mansArr.getJSONObject(i)
            val legacyResp = ans.optString("selectedOption", "").ifBlank { ans.optString("numericResponse", "") }
            val selectedResp = ans.optString("selectedResponse", legacyResp)
            mockAnswers.add(
                MockAttemptAnswerBackupRecord(
                    oldAttemptId = ans.optLong("oldAttemptId", Long.MIN_VALUE),
                    entity = MockAttemptAnswerEntity(
                        id = 0L,
                        attemptId = 0L,
                        questionNumber = ans.optInt("questionNumber", ans.optInt("questionIndex", i + 1)),
                        subject = ans.optString("subject", "Physics"),
                        chapterName = ans.optString("chapterName", ans.optString("chapterId", "")),
                        topicId = ans.optString("topicId", ""),
                        topicName = ans.optString("topicName", ""),
                        questionType = ans.optString("questionType", "MCQ"),
                        questionText = ans.optString("questionText", ""),
                        optionsJson = ans.optString("optionsJson", ""),
                        selectedResponse = selectedResp,
                        correctAnswer = ans.optString("correctAnswer", ""),
                        solution = ans.optString("solution", ""),
                        isAttempted = ans.optBoolean("isAttempted", selectedResp.isNotBlank()),
                        isCorrect = ans.optBoolean("isCorrect", false),
                        marksAwarded = ans.optInt("marksAwarded", 0),
                        maxMarks = ans.optInt("maxMarks", 4),
                        timeSpentSec = ans.optInt("timeSpentSec", 0),
                        paletteStatus = ans.optString("paletteStatus", ans.optString("status", "NOT_VISITED")),
                        isAiVariation = ans.optBoolean("isAiVariation", false),
                        sourcePaperRefs = ans.optString("sourcePaperRefs", ""),
                    ),
                )
            )
        }

        return ParsedBackup(
            version = version,
            categories = categories,
            syllabusTopics = syllabusTopics,
            papers = finalPapers,
            questions = questions,
            generatedPapers = genPapers,
            generatedQuestions = genQuestions,
            postExamEvaluations = evaluations,
            mockAttempts = mockAttempts,
            mockAnswers = mockAnswers,
            failClosedCount = failClosedCount,
        )
    }

    internal suspend fun applyBackupTransactionally(
        db: JeeDatabase,
        filesDir: File,
        stagedFiles: Map<String, File>,
        parsed: ParsedBackup,
        usedLegacyJson: Boolean,
        onBeforeCommitForTest: (() -> Unit)? = null,
    ): BackupSummary {
        val dao: JeeDao = db.jeeDao()
        val newlyWrittenFiles = mutableListOf<File>()
        var restoredPapers = 0
        var skippedExistingPapers = 0
        var restoredQuestions = 0
        var restoredFilesCount = 0
        var restoredGenPapers = 0
        var restoredEvaluations = 0
        var restoredMockAttempts = 0
        var restoredMockAnswers = 0

        try {
            db.withTransaction {
                if (parsed.categories.isNotEmpty()) {
                    dao.insertExamCategories(parsed.categories)
                }
                if (parsed.syllabusTopics.isNotEmpty()) {
                    dao.insertSyllabusTopics(parsed.syllabusTopics)
                }

                // Map oldId -> newPaperId ONLY for newly inserted papers!
                // Existing papers (matched by fileHash) are intentionally skipped for question inserts
                // so repeated restores never duplicate questions.
                val newPaperIdMap = mutableMapOf<Long, Long>()

                for (paperRec in parsed.papers) {
                    val p = paperRec.entity
                    val existing = dao.findPaperByHash(p.fileHash)
                    val stagedFile = paperRec.archivePath?.let { stagedFiles[it] }

                    if (existing != null) {
                        skippedExistingPapers++
                        // Heal missing original file on disk without duplicating DB rows.
                        val existingFileMissing = existing.localFilePath.isBlank() || !File(existing.localFilePath).exists()
                        if (existingFileMissing && stagedFile != null && stagedFile.exists()) {
                            val copied = copyStagedPaperFile(filesDir, p.examType, p.fileHash, p.filename, stagedFile)
                            if (copied != null) {
                                newlyWrittenFiles.add(copied)
                                dao.updatePaper(existing.copy(localFilePath = copied.absolutePath, fileSizeBytes = copied.length()))
                                restoredFilesCount++
                            }
                        }
                        continue
                    }

                    val copiedFile = if (stagedFile != null && stagedFile.exists()) {
                        copyStagedPaperFile(filesDir, p.examType, p.fileHash, p.filename, stagedFile)?.also {
                            newlyWrittenFiles.add(it)
                            restoredFilesCount++
                        }
                    } else null

                    val newId = dao.insertPaper(
                        p.copy(
                            localFilePath = copiedFile?.absolutePath ?: "",
                            fileSizeBytes = copiedFile?.length() ?: p.fileSizeBytes,
                        )
                    )
                    newPaperIdMap[paperRec.oldId] = newId
                    restoredPapers++
                }

                val qBatch = mutableListOf<QuestionEntity>()
                for (qRec in parsed.questions) {
                    val newPaperId = newPaperIdMap[qRec.oldPaperId] ?: continue
                    qBatch.add(qRec.entity.copy(paperId = newPaperId))
                }
                if (qBatch.isNotEmpty()) {
                    dao.insertQuestions(qBatch)
                    restoredQuestions = qBatch.size
                }

                // Generated papers (skip exact duplicates by createdAt + examType + blueprintLabel)
                val existingGenKeys = dao.getAllGeneratedPapers()
                    .map { "${it.examType}|${it.createdAt}|${it.blueprintLabel}|${it.questionCount}" }
                    .toMutableSet()
                val newGenIdMap = mutableMapOf<Long, Long>()
                for (gp in parsed.generatedPapers) {
                    val g = gp.entity
                    val key = "${g.examType}|${g.createdAt}|${g.blueprintLabel}|${g.questionCount}"
                    if (!existingGenKeys.add(key)) continue
                    val newGenId = dao.insertGeneratedPaper(g)
                    newGenIdMap[gp.oldId] = newGenId
                    restoredGenPapers++
                }
                val gqBatch = parsed.generatedQuestions.mapNotNull { gq ->
                    val newGenId = newGenIdMap[gq.oldPaperId] ?: return@mapNotNull null
                    gq.entity.copy(paperId = newGenId)
                }
                if (gqBatch.isNotEmpty()) {
                    dao.insertGeneratedQuestions(gqBatch)
                }

                // Post-exam evaluations (skip exact duplicates)
                val existingEvalKeys = dao.getAllPostExamEvaluations()
                    .map { "${it.examType}|${it.year}|${it.session}|${it.shift}|${it.createdAt}" }
                    .toMutableSet()
                for (ev in parsed.postExamEvaluations) {
                    val key = "${ev.examType}|${ev.year}|${ev.session}|${ev.shift}|${ev.createdAt}"
                    if (!existingEvalKeys.add(key)) continue
                    dao.insertPostExamEvaluation(ev)
                    restoredEvaluations++
                }

                // CBT Mock Attempts & Answers (skip exact duplicates by examType + completedAt + paperTitle + totalScore)
                val existingMockKeys = dao.getAllMockAttempts()
                    .map { "${it.examType}|${it.completedAt}|${it.paperTitle}|${it.totalScore}" }
                    .toMutableSet()
                val newAttemptIdMap = mutableMapOf<Long, Long>()
                for (maRec in parsed.mockAttempts) {
                    val ma = maRec.entity
                    val key = "${ma.examType}|${ma.completedAt}|${ma.paperTitle}|${ma.totalScore}"
                    if (!existingMockKeys.add(key)) continue
                    val mappedPaperId = newGenIdMap[maRec.oldGeneratedPaperId] ?: 0L
                    val newId = dao.insertMockAttempt(ma.copy(paperId = mappedPaperId))
                    newAttemptIdMap[maRec.oldAttemptId] = newId
                    restoredMockAttempts++
                }
                val mansBatch = parsed.mockAnswers.mapNotNull { ansRec ->
                    val newAttemptId = newAttemptIdMap[ansRec.oldAttemptId] ?: return@mapNotNull null
                    ansRec.entity.copy(attemptId = newAttemptId)
                }
                if (mansBatch.isNotEmpty()) {
                    dao.insertMockAttemptAnswers(mansBatch)
                    restoredMockAnswers = mansBatch.size
                }

                onBeforeCommitForTest?.invoke()
            }
        } catch (t: Throwable) {
            // Roll back any newly written files so DB and filesystem stay consistent.
            newlyWrittenFiles.forEach { runCatching { it.delete() } }
            throw t
        }

        return BackupSummary(
            version = parsed.version,
            categoriesCount = parsed.categories.size,
            syllabusTopicsCount = parsed.syllabusTopics.size,
            papersCount = restoredPapers,
            skippedExistingPapers = skippedExistingPapers,
            questionsCount = restoredQuestions,
            filesCount = restoredFilesCount,
            generatedPapersCount = restoredGenPapers,
            postExamEvaluationsCount = restoredEvaluations,
            mockAttemptsCount = restoredMockAttempts,
            mockAnswersCount = restoredMockAnswers,
            failClosedCount = parsed.failClosedCount,
            usedLegacyJson = usedLegacyJson,
        )
    }

    private fun copyStagedPaperFile(
        filesDir: File,
        examType: String,
        fileHash: String,
        filename: String,
        stagedFile: File,
    ): File? {
        val safeExam = examType.replace(Regex("[^A-Za-z0-9_]"), "_").take(40).ifBlank { "EXAM" }
        val dir = File(filesDir, "paper_library/$safeExam")
        if (!dir.exists() && !dir.mkdirs()) return null
        val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "paper.bin" }
        val target = File(dir, "${fileHash.take(12).ifBlank { "restored" }}_$safeName")
        if (target.exists() && target.length() > 0L) return target
        val tmp = File(dir, ".tmp_${UUID.randomUUID()}_$safeName")
        stagedFile.copyTo(tmp, overwrite = true)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return if (target.exists() && target.length() > 0L) target else null
    }

    private fun serializeDataJson(
        categories: List<ExamCategoryEntity>,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        archivePathsByPaperId: Map<Long, String>,
        questions: List<QuestionEntity>,
        genPapers: List<GeneratedPaperEntity>,
        genQuestions: List<GeneratedQuestionEntity>,
        evaluations: List<PostExamEvaluationEntity>,
        mockAttempts: List<MockAttemptEntity>,
        mockAnswers: List<MockAttemptAnswerEntity>,
    ): JSONObject = JSONObject().apply {
        put("app", "JEE Predictor AI")
        put("version", BACKUP_VERSION)
        put("exportedAt", System.currentTimeMillis())

        put("categories", JSONArray().apply {
            categories.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("displayName", c.displayName)
                    put("board", c.board)
                    put("isCustom", c.isCustom)
                    put("defaultMarksPerQuestion", c.defaultMarksPerQuestion)
                    put("negativeMarksPerWrong", c.negativeMarksPerWrong)
                    put("subjectsCsv", c.subjectsCsv)
                    put("syllabusVersion", c.syllabusVersion)
                    put("streamGroup", c.streamGroup)
                    put("paperPatternLabel", c.paperPatternLabel)
                    put("sectionStructure", c.sectionStructure)
                    put("questionFormatsCsv", c.questionFormatsCsv)
                    put("defaultQuestionCount", c.defaultQuestionCount)
                    put("createdAt", c.createdAt)
                })
            }
        })

        put("syllabusTopics", JSONArray().apply {
            syllabus.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("examType", s.examType)
                    put("subject", s.subject)
                    put("unitName", s.unitName)
                    put("chapterName", s.chapterName)
                    put("topicName", s.topicName)
                    put("subtopicName", s.subtopicName)
                    put("syllabusVersion", s.syllabusVersion)
                    put("syllabusStatus", s.syllabusStatus)
                    put("effectiveFromYear", s.effectiveFromYear)
                    if (s.discontinuedYear != null) put("discontinuedYear", s.discontinuedYear) else put("discontinuedYear", JSONObject.NULL)
                    put("mappingNote", s.mappingNote)
                    put("keywordsCsv", s.keywordsCsv)
                    put("officialChapterRef", s.officialChapterRef)
                    put("conceptTagsCsv", s.conceptTagsCsv)
                    put("renamedFromId", s.renamedFromId)
                    put("parentTopicCode", s.parentTopicCode)
                })
            }
        })

        put("papers", JSONArray().apply {
            papers.forEach { p ->
                put(JSONObject().apply {
                    put("oldId", p.id)
                    put("examType", p.examType)
                    put("board", p.board)
                    put("year", p.year)
                    put("academicYear", p.academicYear)
                    put("session", p.session)
                    put("shift", p.shift)
                    put("paperNumber", p.paperNumber)
                    put("paperCode", p.paperCode)
                    put("paperSet", p.paperSet)
                    put("groupName", p.groupName)
                    put("subjectScope", p.subjectScope)
                    put("language", p.language)
                    put("filename", p.filename)
                    put("fileSizeBytes", p.fileSizeBytes)
                    put("fileHash", p.fileHash)
                    put("sourceType", p.sourceType)
                    put("syllabusVersion", p.syllabusVersion)
                    put("verificationStatus", p.verificationStatus)
                    put("pageCount", p.pageCount)
                    put("totalQuestions", p.totalQuestions)
                    put("missingQuestionCount", p.missingQuestionCount)
                    put("duplicateQuestionCount", p.duplicateQuestionCount)
                    put("processedPages", p.processedPages)
                    put("expectedQuestionCount", p.expectedQuestionCount)
                    put("truncatedQuestionCount", p.truncatedQuestionCount)
                    put("partialCoverageConfirmed", p.partialCoverageConfirmed)
                    put("completenessNote", p.completenessNote)
                    put("missingPagesCsv", p.missingPagesCsv)
                    put("coveredSubjectsCsv", p.coveredSubjectsCsv)
                    put("coveredSectionsCsv", p.coveredSectionsCsv)
                    put("coveredQuestionRangesCsv", p.coveredQuestionRangesCsv)
                    put("unknownQuestionRangesCsv", p.unknownQuestionRangesCsv)
                    put("confirmedTopicIdsCsv", p.confirmedTopicIdsCsv)
                    put("coverageConfirmedBy", p.coverageConfirmedBy)
                    put("coverageConfirmedScopeNote", p.coverageConfirmedScopeNote)
                    put("coverageConfirmedAt", p.coverageConfirmedAt)
                    put("selectedForPrediction", p.selectedForPrediction)
                    put("notes", p.notes)
                    put("createdAt", p.createdAt)
                    val ap = archivePathsByPaperId[p.id]
                    if (ap != null) put("archivePath", ap) else put("archivePath", JSONObject.NULL)
                })
            }
        })

        put("questions", JSONArray().apply {
            questions.forEach { q ->
                put(JSONObject().apply {
                    put("oldPaperId", q.paperId)
                    put("examType", q.examType)
                    put("subject", q.subject)
                    put("questionNumber", q.questionNumber)
                    put("questionText", q.questionText)
                    put("questionType", q.questionType)
                    put("archetype", q.archetype)
                    put("optionsJson", q.optionsJson)
                    put("correctAnswer", q.correctAnswer)
                    put("solution", q.solution)
                    put("difficulty", q.difficulty)
                    put("conceptualDifficulty", q.conceptualDifficulty)
                    put("calculationDifficulty", q.calculationDifficulty)
                    put("reasoningSteps", q.reasoningSteps)
                    put("marks", q.marks)
                    put("chapterName", q.chapterName)
                    put("topicId", q.topicId)
                    if (q.secondaryTopicId != null) put("secondaryTopicId", q.secondaryTopicId) else put("secondaryTopicId", JSONObject.NULL)
                    put("isMultiConcept", q.isMultiConcept)
                    put("extractionConfidence", q.extractionConfidence)
                    put("mappingConfidence", q.mappingConfidence)
                    put("pageNumber", q.pageNumber)
                    put("isVerified", q.isVerified)
                    put("isUnreadable", q.isUnreadable)
                    put("isDuplicate", q.isDuplicate)
                    put("hasDiagramRef", q.hasDiagramRef)
                    put("sourceReference", q.sourceReference)
                })
            }
        })

        put("generatedPapers", JSONArray().apply {
            genPapers.forEach { gp ->
                put(JSONObject().apply {
                    put("oldId", gp.id)
                    put("examType", gp.examType)
                    put("targetYear", gp.targetYear)
                    put("targetSession", gp.targetSession)
                    put("subjectScope", gp.subjectScope)
                    put("difficultyPreference", gp.difficultyPreference)
                    put("questionCount", gp.questionCount)
                    put("blueprintLabel", gp.blueprintLabel)
                    put("syllabusVersion", gp.syllabusVersion)
                    put("disclaimer", gp.disclaimer)
                    put("createdAt", gp.createdAt)
                })
            }
        })

        put("generatedQuestions", JSONArray().apply {
            genQuestions.forEach { gq ->
                put(JSONObject().apply {
                    put("oldPaperId", gq.paperId)
                    put("questionNumber", gq.questionNumber)
                    put("subject", gq.subject)
                    put("chapterName", gq.chapterName)
                    put("topicId", gq.topicId)
                    put("topicName", gq.topicName)
                    put("questionType", gq.questionType)
                    put("archetype", gq.archetype)
                    put("difficulty", gq.difficulty)
                    put("marks", gq.marks)
                    put("negativeMarks", gq.negativeMarks)
                    put("questionText", gq.questionText)
                    put("optionsJson", gq.optionsJson)
                    put("correctAnswer", gq.correctAnswer)
                    put("solution", gq.solution)
                    put("supportingProbability", gq.supportingProbability)
                    put("confidenceLabel", gq.confidenceLabel)
                    put("historicalEvidence", gq.historicalEvidence)
                    put("sourcePaperRefs", gq.sourcePaperRefs)
                    put("originLabel", gq.originLabel)
                    put("isAiVariation", gq.isAiVariation)
                    put("originalSlotJson", gq.originalSlotJson)
                })
            }
        })

        put("postExamEvaluations", JSONArray().apply {
            evaluations.forEach { ev ->
                put(JSONObject().apply {
                    put("paperId", ev.paperId)
                    put("predictionRunId", ev.predictionRunId)
                    put("examType", ev.examType)
                    put("year", ev.year)
                    put("session", ev.session)
                    put("shift", ev.shift)
                    put("totalActualQuestions", ev.totalActualQuestions)
                    put("matchedTopicHits", ev.matchedTopicHits)
                    put("missedTopicCount", ev.missedTopicCount)
                    put("topicRecall", ev.topicRecall)
                    put("chapterWeightageMae", ev.chapterWeightageMae)
                    put("difficultyMatchRate", ev.difficultyMatchRate)
                    put("archetypeMatchRate", ev.archetypeMatchRate)
                    put("missedTopicsCsv", ev.missedTopicsCsv)
                    put("hitTopicsCsv", ev.hitTopicsCsv)
                    put("summaryText", ev.summaryText)
                    put("promotedToTraining", ev.promotedToTraining)
                    put("createdAt", ev.createdAt)
                })
            }
        })

        put("mockAttempts", JSONArray().apply {
            mockAttempts.forEach { ma ->
                put(JSONObject().apply {
                    put("oldAttemptId", ma.attemptId)
                    put("oldPaperId", ma.paperId)
                    put("paperTitle", ma.paperTitle)
                    put("examType", ma.examType)
                    put("startedAt", ma.startedAt)
                    put("completedAt", ma.completedAt)
                    put("durationSec", ma.durationSec)
                    put("totalScore", ma.totalScore)
                    put("maxScore", ma.maxScore)
                    put("physicsScore", ma.physicsScore)
                    put("chemistryScore", ma.chemistryScore)
                    put("mathsScore", ma.mathsScore)
                    put("correctCount", ma.correctCount)
                    put("incorrectCount", ma.incorrectCount)
                    put("unattemptedCount", ma.unattemptedCount)
                    put("accuracyPct", ma.accuracyPct)
                    put("blueprintMode", ma.blueprintMode)
                    put("autoSubmitted", ma.autoSubmitted)
                })
            }
        })

        put("mockAnswers", JSONArray().apply {
            mockAnswers.forEach { ans ->
                put(JSONObject().apply {
                    put("oldAttemptId", ans.attemptId)
                    put("questionNumber", ans.questionNumber)
                    put("subject", ans.subject)
                    put("chapterName", ans.chapterName)
                    put("topicId", ans.topicId)
                    put("topicName", ans.topicName)
                    put("questionType", ans.questionType)
                    put("questionText", ans.questionText)
                    put("optionsJson", ans.optionsJson)
                    put("selectedResponse", ans.selectedResponse)
                    put("correctAnswer", ans.correctAnswer)
                    put("solution", ans.solution)
                    put("isAttempted", ans.isAttempted)
                    put("isCorrect", ans.isCorrect)
                    put("marksAwarded", ans.marksAwarded)
                    put("maxMarks", ans.maxMarks)
                    put("timeSpentSec", ans.timeSpentSec)
                    put("paletteStatus", ans.paletteStatus)
                    put("isAiVariation", ans.isAiVariation)
                    put("sourcePaperRefs", ans.sourcePaperRefs)
                })
            }
        })
    }
}
