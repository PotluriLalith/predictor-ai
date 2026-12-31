package com.example.ml

import android.content.Context
import android.util.Xml
import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.seed.JeeSyllabusCatalog
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

object DocumentParser {

    const val MAX_FILE_BYTES = 20 * 1024 * 1024 // 20 MB safety cap per document
    const val MAX_ZIP_ENTRIES = 120 // accepted paper entries cap
    const val MAX_ZIP_TOTAL_ENTRIES = 200 // all entries including unsupported/directories
    const val MAX_TOTAL_ZIP_DECOMPRESSED_BYTES = 100L * 1024L * 1024L // 100 MB total decompressed cap
    const val MAX_DOCX_XML_BYTES = 10 * 1024 * 1024 // 10 MB XML safety cap
    const val MAX_PDF_TEXT_PAGES = 80
    const val MAX_QUESTIONS_PER_DOC = 500
    const val MAX_QUESTION_TEXT_CHARS = 6000
    private val SUPPORTED_EXTS = setOf("pdf", "txt", "md", "csv", "json", "docx", "jpg", "jpeg", "png")
    private val OCR_MATH_WARNING_REGEX = Regex("""[∑∫√∞≠≤≥±×÷θλμσΔπ\uFFFD]|(?:\b[a-zA-Z]\s*[_^]\s*[\w{])""")
    private val pdfBoxReady = AtomicBoolean(false)

    data class UnpackedEntry(
        val filename: String,
        val bytes: ByteArray,
        val mimeType: String,
    )

    data class ZipStreamReport(
        val processedCount: Int,
        val skippedUnsupported: Int,
        val skippedOversized: Int,
        val totalDecompressedBytes: Long = 0L,
        val abortedByLimit: Boolean = false,
        val hitLimitNote: String? = null,
    )

    data class RawExtraction(
        val text: String,
        val pageCount: Int,
        val usedOcr: Boolean,
        val ocrConfidence: Double?,
        val note: String,
        val failed: Boolean = false,
        val processedPages: Int = pageCount,
    )

    fun ensurePdfBoxInitialized(context: Context) {
        if (pdfBoxReady.compareAndSet(false, true)) {
            runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
        }
    }

    /**
     * Permanently stores an uploaded original paper inside app-private local storage.
     * Returns Result so callers handle disk-write failures explicitly instead of silently
     * inserting orphaned database records with blank file paths.
     */
    fun saveDocumentLocallyResult(
        context: Context,
        examType: String,
        sha256Hash: String,
        filename: String,
        bytes: ByteArray,
    ): Result<String> = runCatching {
        val dir = File(context.filesDir, "paper_library/${examType.replace(Regex("[^A-Za-z0-9_]"), "_")}")
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create local library directory.")
        }
        val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val target = File(dir, "${sha256Hash.take(12)}_$safeName")
        if (!target.exists()) {
            val tmp = File(dir, ".tmp_${sha256Hash.take(12)}_$safeName")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        require(target.exists() && target.length() > 0L) { "Stored file verification failed." }
        target.absolutePath
    }

    fun saveDocumentLocally(
        context: Context,
        examType: String,
        sha256Hash: String,
        filename: String,
        bytes: ByteArray,
    ): String = saveDocumentLocallyResult(context, examType, sha256Hash, filename, bytes).getOrDefault("")

    /**
     * Streams ZIP entries one-by-one without holding all decompressed files in memory.
     * Security guarantees:
     * - Counts ALL decompressed bytes on EVERY entry (including unsupported, hidden, and
     *   oversized entries) against [maxTotalDecompressedBytes].
     * - Never invokes `closeEntry()` after hitting the global limit (prevents ZipInputStream
     *   from silently draining gigabytes of deflated data).
     */
    suspend fun processZipStream(
        inputStream: InputStream,
        maxTotalDecompressedBytes: Long = MAX_TOTAL_ZIP_DECOMPRESSED_BYTES,
        maxEntryBytes: Int = MAX_FILE_BYTES,
        maxTotalEntries: Int = MAX_ZIP_TOTAL_ENTRIES,
        maxAcceptedEntries: Int = MAX_ZIP_ENTRIES,
        onEntry: suspend (UnpackedEntry) -> Unit,
    ): ZipStreamReport {
        var accepted = 0
        var totalEntriesSeen = 0
        var skippedUnsupported = 0
        var skippedOversized = 0
        var totalDecompressed = 0L
        var abortedByLimit = false
        var limitNote: String? = null
        val buf = ByteArray(8192)

        ZipInputStream(inputStream).use { zis ->
            while (true) {
                if (totalEntriesSeen >= maxTotalEntries) {
                    abortedByLimit = true
                    limitNote = "ZIP entry limit reached ($maxTotalEntries total entries scanned)."
                    break
                }
                if (accepted >= maxAcceptedEntries) {
                    abortedByLimit = true
                    limitNote = "ZIP paper limit reached ($maxAcceptedEntries supported papers imported)."
                    break
                }
                val entry = zis.nextEntry ?: break
                totalEntriesSeen++

                if (entry.isDirectory) {
                    // Directories carry zero payload bytes; advance cleanly.
                    val drained = drainRemainingEntryBounded(zis, maxTotalDecompressedBytes - totalDecompressed, buf)
                    if (drained < 0L) {
                        abortedByLimit = true
                        limitNote = "ZIP decompressed safety limit reached while scanning directory entry; archive aborted."
                        break
                    }
                    totalDecompressed += drained
                    continue
                }

                val cleanName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                val ext = cleanName.substringAfterLast('.', "").lowercase()
                val isSupported = !cleanName.startsWith("__MACOSX") && !cleanName.startsWith(".") && ext in SUPPORTED_EXTS

                if (!isSupported) {
                    // Drain unsupported entry strictly within remaining global byte budget (NO unbounded closeEntry!).
                    val drained = drainRemainingEntryBounded(zis, maxTotalDecompressedBytes - totalDecompressed, buf)
                    if (drained < 0L) {
                        abortedByLimit = true
                        totalDecompressed = maxTotalDecompressedBytes + 1L
                        limitNote = "ZIP decompressed safety limit reached on unsupported entry '$cleanName'; archive aborted immediately."
                        break
                    }
                    totalDecompressed += drained
                    skippedUnsupported++
                    continue
                }

                val out = ByteArrayOutputStream()
                var entryTotal = 0L
                var exceededEntry = false
                var read: Int
                while (zis.read(buf).also { read = it } != -1) {
                    entryTotal += read
                    totalDecompressed += read
                    if (totalDecompressed > maxTotalDecompressedBytes) {
                        abortedByLimit = true
                        limitNote = "ZIP decompressed safety limit reached; archive aborted immediately."
                        break
                    }
                    if (entryTotal > maxEntryBytes) {
                        exceededEntry = true
                        skippedOversized++
                        break
                    }
                    out.write(buf, 0, read)
                }

                if (abortedByLimit) {
                    // Do NOT call closeEntry() — close() directly via `use` skips draining.
                    break
                }

                if (exceededEntry) {
                    // Drain remainder of oversized entry strictly within remaining global budget.
                    val drained = drainRemainingEntryBounded(zis, maxTotalDecompressedBytes - totalDecompressed, buf)
                    if (drained < 0L) {
                        abortedByLimit = true
                        totalDecompressed = maxTotalDecompressedBytes + 1L
                        limitNote = "ZIP decompressed safety limit reached on oversized entry '$cleanName'; archive aborted immediately."
                        break
                    }
                    totalDecompressed += drained
                    continue
                }

                if (entryTotal > 0L) {
                    onEntry(
                        UnpackedEntry(
                            filename = cleanName,
                            bytes = out.toByteArray(),
                            mimeType = guessMimeForExtension(ext),
                        )
                    )
                    accepted++
                }
            }
        }

        return ZipStreamReport(
            processedCount = accepted,
            skippedUnsupported = skippedUnsupported,
            skippedOversized = skippedOversized,
            totalDecompressedBytes = totalDecompressed,
            abortedByLimit = abortedByLimit,
            hitLimitNote = limitNote,
        )
    }

    /**
     * Reads and discards the remaining bytes of the current [ZipInputStream] entry while
     * counting every decompressed byte. Returns the number of drained bytes, or `-1L`
     * immediately if [remainingBudget] would be exceeded (never calls `closeEntry()`).
     */
    internal fun drainRemainingEntryBounded(
        zis: ZipInputStream,
        remainingBudget: Long,
        buf: ByteArray = ByteArray(8192),
    ): Long {
        if (remainingBudget < 0L) return -1L
        var drained = 0L
        var read: Int
        while (zis.read(buf).also { read = it } != -1) {
            drained += read
            if (drained > remainingBudget) {
                return -1L
            }
        }
        return drained
    }

    /**
     * Safely unpacks a ZIP archive into memory (used for small archives and unit tests).
     * Shares the exact same bounded-drain ZIP-bomb protection as [processZipStream].
     */
    fun extractZipEntries(
        zipBytes: ByteArray,
        maxTotalDecompressedBytes: Long = MAX_TOTAL_ZIP_DECOMPRESSED_BYTES,
        maxEntryBytes: Int = MAX_FILE_BYTES,
    ): List<UnpackedEntry> {
        val entries = mutableListOf<UnpackedEntry>()
        var totalEntriesSeen = 0
        var totalDecompressed = 0L
        val buf = ByteArray(8192)
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (totalEntriesSeen < MAX_ZIP_TOTAL_ENTRIES && entries.size < MAX_ZIP_ENTRIES) {
                val entry = zis.nextEntry ?: break
                totalEntriesSeen++
                val cleanName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                val ext = cleanName.substringAfterLast('.', "").lowercase()
                val supported = !entry.isDirectory && !cleanName.startsWith("__MACOSX") && !cleanName.startsWith(".") && ext in SUPPORTED_EXTS
                if (!supported) {
                    val drained = drainRemainingEntryBounded(zis, maxTotalDecompressedBytes - totalDecompressed, buf)
                    if (drained < 0L) break
                    totalDecompressed += drained
                    continue
                }
                val out = ByteArrayOutputStream()
                var entryTotal = 0L
                var exceededEntry = false
                var exceededGlobal = false
                var read: Int
                while (zis.read(buf).also { read = it } != -1) {
                    entryTotal += read
                    totalDecompressed += read
                    if (totalDecompressed > maxTotalDecompressedBytes) {
                        exceededGlobal = true
                        break
                    }
                    if (entryTotal > maxEntryBytes) {
                        exceededEntry = true
                        break
                    }
                    out.write(buf, 0, read)
                }
                if (exceededGlobal) break
                if (exceededEntry) {
                    val drained = drainRemainingEntryBounded(zis, maxTotalDecompressedBytes - totalDecompressed, buf)
                    if (drained < 0L) break
                    totalDecompressed += drained
                    continue
                }
                if (entryTotal in 1..maxEntryBytes) {
                    entries.add(
                        UnpackedEntry(
                            filename = cleanName,
                            bytes = out.toByteArray(),
                            mimeType = guessMimeForExtension(ext),
                        )
                    )
                }
            }
        }
        return entries
    }

    private fun guessMimeForExtension(ext: String): String = when (ext) {
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "md" -> "text/markdown"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        else -> "text/plain"
    }

    /**
     * Pass 1 (context-aware): Extracts raw text locally using:
     * - Apache PDFBox (`PDDocument` + `PDFTextStripper`) for digital PDFs
     * - Automatic fallback to offline ML Kit OCR (`OfflineOcrEngine`) for scanned/image PDFs
     * - Direct offline ML Kit OCR for JPG/JPEG/PNG uploads
     * - Native XML parsing for DOCX
     * - Direct UTF-8 decode for TXT/CSV/JSON
     */
    suspend fun extractRawText(
        context: Context?,
        filename: String,
        bytes: ByteArray,
        mimeType: String?,
    ): RawExtraction {
        if (bytes.isEmpty()) {
            return RawExtraction("", 0, false, null, "Empty or unreadable file.", failed = true)
        }
        if (bytes.size > MAX_FILE_BYTES) {
            return RawExtraction(
                "",
                0,
                false,
                null,
                "File exceeds 20 MB local safety limit. Split the file by subject or year.",
                failed = true,
            )
        }

        val lowerName = filename.lowercase()
        val isImage = (mimeType?.startsWith("image/") == true) ||
            lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".png")
        val isPdf = (mimeType == "application/pdf") || lowerName.endsWith(".pdf")
        val isDocx = lowerName.endsWith(".docx") || mimeType?.contains("wordprocessingml") == true
        val isJson = lowerName.endsWith(".json") || mimeType?.contains("json") == true
        val isCsv = lowerName.endsWith(".csv") || mimeType?.contains("csv") == true

        return when {
            isImage -> {
                if (context == null) {
                    RawExtraction("", 1, false, null, "Image saved. OCR requires Android runtime context.")
                } else {
                    val ocr = OfflineOcrEngine.ocrImageBytes(bytes)
                    RawExtraction(
                        text = ocr.text,
                        pageCount = ocr.totalPages.coerceAtLeast(1),
                        usedOcr = true,
                        ocrConfidence = ocr.estimatedConfidence,
                        note = ocr.note,
                    )
                }
            }
            isDocx -> {
                val txt = extractTextFromDocxBytes(bytes)
                val estPages = (txt.length / 2200).coerceAtLeast(1)
                RawExtraction(
                    text = txt,
                    pageCount = estPages,
                    usedOcr = false,
                    ocrConfidence = null,
                    note = if (txt.isBlank()) "DOCX contained no readable XML text (possibly scanned images)."
                    else "Extracted ${txt.length} characters from DOCX locally.",
                )
            }
            isPdf -> {
                if (context != null) ensurePdfBoxInitialized(context)
                val (pdfText, pdfPages, pdfError) = extractTextWithPdfBox(bytes)
                val meaningfulChars = pdfText.count { it.isLetterOrDigit() }
                val charsPerPage = if (pdfPages > 0) meaningfulChars.toDouble() / pdfPages else 0.0
                val replacementCount = pdfText.count { it == '\uFFFD' }
                val isGarbled = pdfText.isNotEmpty() && replacementCount.toDouble() / pdfText.length > 0.08
                val needsOcr = meaningfulChars < 40 || charsPerPage < 30.0 || isGarbled

                if (!needsOcr) {
                    val procPages = minOf(pdfPages, MAX_PDF_TEXT_PAGES).coerceAtLeast(1)
                    val truncNote = if (pdfPages > MAX_PDF_TEXT_PAGES) {
                        " Text extraction capped at first $MAX_PDF_TEXT_PAGES of $pdfPages pages (partial coverage)."
                    } else ""
                    RawExtraction(
                        text = pdfText,
                        pageCount = pdfPages.coerceAtLeast(1),
                        usedOcr = false,
                        ocrConfidence = null,
                        note = "Extracted ${pdfText.length} chars from $procPages/$pdfPages PDF page(s) via local PDFBox parser.$truncNote Inspect equations before verifying.",
                        processedPages = procPages,
                    )
                } else if (context != null) {
                    val ocr = OfflineOcrEngine.ocrPdfBytes(context, bytes)
                    if (ocr.succeeded && ocr.text.length > pdfText.length) {
                        RawExtraction(
                            text = ocr.text,
                            pageCount = ocr.totalPages.coerceAtLeast(pdfPages).coerceAtLeast(1),
                            usedOcr = true,
                            ocrConfidence = ocr.estimatedConfidence,
                            note = "PDF text layer was sparse/scanned; ${ocr.note}",
                            processedPages = ocr.pagesProcessed.coerceAtLeast(1),
                        )
                    } else {
                        val combined = if (pdfText.isNotBlank()) pdfText else ocr.text
                        RawExtraction(
                            text = combined,
                            pageCount = maxOf(pdfPages, ocr.totalPages).coerceAtLeast(1),
                            usedOcr = true,
                            ocrConfidence = ocr.estimatedConfidence,
                            note = if (pdfError != null) "PDF parse warning ($pdfError). ${ocr.note}" else ocr.note,
                            processedPages = ocr.pagesProcessed.coerceAtLeast(0),
                        )
                    }
                } else {
                    RawExtraction(
                        text = pdfText,
                        pageCount = pdfPages.coerceAtLeast(1),
                        usedOcr = false,
                        ocrConfidence = null,
                        note = if (pdfError != null) "PDFBox failed ($pdfError). Scanned/unreadable PDF requires verification."
                        else "Scanned PDF detected (< 40 readable chars). Manual transcription or on-device OCR required.",
                        processedPages = if (pdfText.isBlank()) 0 else minOf(pdfPages, MAX_PDF_TEXT_PAGES),
                    )
                }
            }
            isJson -> RawExtraction(bytes.toString(Charsets.UTF_8), 1, false, null, "Parsed structured JSON question records locally.")
            isCsv -> RawExtraction(bytes.toString(Charsets.UTF_8), 1, false, null, "Parsed CSV question records locally.")
            else -> RawExtraction(bytes.toString(Charsets.UTF_8), 1, false, null, "Parsed TXT document locally with automatic question splitting.")
        }
    }

    /**
     * Pass 1 Metadata Peek: Determines the document's **actual** examType, board, year, session,
     * shift, paperSet, streamGroup, and subjectScope BEFORE loading any syllabus or checking
     * exam-specific duplicates. Prevents mixed-exam bulk-import cross-contamination.
     */
    fun detectMetadataOnly(
        filename: String,
        rawText: String,
        defaultExamType: String,
    ): PreDetectedMetadata {
        val metaBlob = filename + " " + rawText.take(1200)
        val lower = metaBlob.lowercase()

        val year = Regex("""(?<![0-9])(201[0-9]|202[0-9])(?![0-9])""").find(metaBlob)?.value?.toIntOrNull()
        val detectedExam: String? = detectExplicitExamType(lower)
        val isExamUncertain = detectedExam == null
        val resolvedExam = detectedExam ?: defaultExamType

        val session = when {
            Regex("""paper[\s_\-]*2(?![0-9])""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) -> "Paper 2"
            Regex("""paper[\s_\-]*1(?![0-9])""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) -> "Paper 1"
            Regex("""session[\s_\-]*2(?![0-9])|april|apr[\s_\-]*20""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) -> "Session 2"
            Regex("""session[\s_\-]*1(?![0-9])|january|jan[\s_\-]*20""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) -> "Session 1"
            Regex("""march|annual|final|board""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) &&
                ExamTypes.isBoardSubjective(resolvedExam) -> "Annual Exam"
            else -> null
        }

        val shift = when {
            Regex("""shift[\s_\-]*2(?![0-9])|evening|forenoon""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) ->
                if (lower.contains("forenoon")) "Shift 1 (Morning)" else "Shift 2 (Evening)"
            Regex("""shift[\s_\-]*1(?![0-9])|morning|afternoon""", RegexOption.IGNORE_CASE).containsMatchIn(metaBlob) ->
                if (lower.contains("afternoon")) "Shift 2 (Evening)" else "Shift 1 (Morning)"
            else -> null
        }

        val paperSet = Regex("""set[\s_\-]*([A-D])(?![A-Za-z])""", RegexOption.IGNORE_CASE)
            .find(metaBlob)?.groupValues?.getOrNull(1)?.uppercase()?.let { "Set $it" } ?: "Set A"

        val paperNumber = if (lower.contains("paper 2") || lower.contains("paper_2") || lower.contains("p2")) {
            "Paper 2"
        } else {
            "Paper 1"
        }

        val streamGroup = when {
            lower.contains("bipc") || lower.contains("botany") || lower.contains("zoology") -> JeeSyllabusCatalog.StreamGroups.BIPC
            lower.contains("cec") || lower.contains("civics") -> JeeSyllabusCatalog.StreamGroups.CEC
            lower.contains("mec") -> JeeSyllabusCatalog.StreamGroups.MEC
            resolvedExam == ExamTypes.CBSE_10 -> JeeSyllabusCatalog.StreamGroups.GENERAL
            else -> JeeSyllabusCatalog.StreamGroups.MPC
        }

        val subjectScope = when {
            lower.contains("mathematics") && !lower.contains("physics") && !lower.contains("chemistry") -> "Mathematics"
            lower.contains("physics") && !lower.contains("chemistry") && !lower.contains("math") -> "Physics"
            lower.contains("chemistry") && !lower.contains("physics") && !lower.contains("math") -> "Chemistry"
            lower.contains("social studies") || lower.contains("social science") -> "Social Studies"
            lower.contains("science") && resolvedExam == ExamTypes.CBSE_10 -> "Science"
            lower.contains("english") && resolvedExam == ExamTypes.CBSE_10 -> "English"
            (lower.contains("physics") && lower.contains("chemistry") && (lower.contains("mathematics") || lower.contains("math"))) -> "All"
            else -> "Unknown"
        }

        return PreDetectedMetadata(
            examType = resolvedExam,
            isExamUncertain = isExamUncertain,
            board = ExamTypes.defaultBoard(resolvedExam),
            year = year,
            isYearUncertain = year == null,
            session = session,
            shift = shift,
            paperNumber = paperNumber,
            paperSet = paperSet,
            streamGroup = streamGroup,
            subjectScope = subjectScope,
        )
    }

    /**
     * Pass 2: Classifies extracted text strictly against the RESOLVED examination's syllabus,
     * allowed subjects, and duplicate pool.
     */
    fun parseExtractedText(
        filename: String,
        sha256Hash: String,
        fileSizeBytes: Long,
        mimeType: String?,
        extraction: RawExtraction,
        meta: PreDetectedMetadata,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>,
        existingPapers: List<UploadedPaperEntity>,
        existingQuestions: List<QuestionEntity>,
        defaultMarksPerQuestion: Int = 4,
    ): ParseDocumentResult {
        val duplicatePaper = existingPapers.firstOrNull { it.fileHash == sha256Hash }
        if (extraction.failed) {
            return ParseDocumentResult(
                filename = filename,
                sha256Hash = sha256Hash,
                fileSizeBytes = fileSizeBytes,
                isFileDuplicate = duplicatePaper != null,
                duplicateOfPaperLabel = duplicatePaper?.let { "${it.year} ${it.session} ${it.shift}" }.orEmpty(),
                detectedYear = meta.year,
                detectedSession = meta.session,
                detectedShift = meta.shift,
                detectedExamType = meta.examType,
                isExamUncertain = meta.isExamUncertain,
                isYearUncertain = meta.isYearUncertain,
                usedOcr = extraction.usedOcr,
                ocrConfidence = extraction.ocrConfidence,
                detectedPaperNumber = meta.paperNumber,
                detectedSet = meta.paperSet,
                detectedStreamGroup = meta.streamGroup,
                pageCount = extraction.pageCount,
                extractionNote = extraction.note,
                failed = true,
                drafts = emptyList(),
            )
        }

        val lowerName = filename.lowercase()
        val isJson = lowerName.endsWith(".json") || mimeType?.contains("json") == true
        val isCsv = lowerName.endsWith(".csv") || mimeType?.contains("csv") == true
        val isMd = lowerName.endsWith(".md") || mimeType?.contains("markdown") == true
        val isPdf = lowerName.endsWith(".pdf") || mimeType == "application/pdf"
        val baseConf = when {
            extraction.usedOcr -> (extraction.ocrConfidence ?: 0.65).coerceIn(0.40, 0.85)
            isPdf -> 0.84
            else -> 0.92
        }

        val parsedOut = when {
            isJson -> parseJsonQuestions(extraction.text, syllabus, allowedSubjects, existingQuestions, meta.examType, defaultMarksPerQuestion)
            isCsv -> parseCsvQuestions(extraction.text, syllabus, allowedSubjects, existingQuestions, meta.examType, defaultMarksPerQuestion)
            isMd -> parseMarkdownQuestions(extraction.text, syllabus, allowedSubjects, existingQuestions, meta.examType, baseConf, defaultMarksPerQuestion)
            else -> parseTextQuestionsWithStats(extraction.text, syllabus, allowedSubjects, existingQuestions, meta.examType, baseConf, defaultMarksPerQuestion)
        }
        val drafts = parsedOut.drafts
        val truncatedCount = parsedOut.truncatedCount
        val ocrMathWarnings = if (extraction.usedOcr) {
            drafts.count { OCR_MATH_WARNING_REGEX.containsMatchIn(it.questionText) }
        } else 0
        val abstainedCount = drafts.count { it.topicId.isBlank() }

        val noteBuilder = StringBuilder(extraction.note)
        if (truncatedCount > 0) {
            noteBuilder.append(" [TRUNCATED: $truncatedCount question(s) exceeded $MAX_QUESTIONS_PER_DOC safety cap — split document or confirm partial coverage.]")
        }
        if (parsedOut.longTextTrimmedCount > 0) {
            noteBuilder.append(" [${parsedOut.longTextTrimmedCount} very long question(s) trimmed to $MAX_QUESTION_TEXT_CHARS chars.]")
        }
        if (extraction.processedPages < extraction.pageCount) {
            noteBuilder.append(" [PARTIAL PAGES: only ${extraction.processedPages}/${extraction.pageCount} page(s) processed.]")
        }
        if (ocrMathWarnings > 0) {
            noteBuilder.append(" [$ocrMathWarnings OCR question(s) contain math symbols/scripts — review carefully before verifying.]")
        }
        if (abstainedCount > 0) {
            noteBuilder.append(" [$abstainedCount question(s) need manual topic review (classifier abstained).]")
        }
        if (meta.isExamUncertain) {
            noteBuilder.append(" [Exam type not explicit in document — confirm exam assignment before verifying.]")
        }
        if (meta.isYearUncertain) {
            noteBuilder.append(" [Exam year not detected — confirm year before verifying.]")
        }

        return ParseDocumentResult(
            filename = filename,
            sha256Hash = sha256Hash,
            fileSizeBytes = fileSizeBytes,
            isFileDuplicate = duplicatePaper != null,
            duplicateOfPaperLabel = duplicatePaper?.let { "${it.year} ${it.session} ${it.shift} (${it.filename})" }.orEmpty(),
            detectedYear = meta.year,
            detectedSession = meta.session,
            detectedShift = meta.shift,
            detectedExamType = meta.examType,
            isExamUncertain = meta.isExamUncertain,
            isYearUncertain = meta.isYearUncertain,
            usedOcr = extraction.usedOcr,
            ocrConfidence = extraction.ocrConfidence,
            detectedPaperNumber = meta.paperNumber,
            detectedSet = meta.paperSet,
            detectedStreamGroup = meta.streamGroup,
            pageCount = extraction.pageCount,
            missingQuestionCount = detectMissingQuestionCount(drafts),
            duplicateQuestionCount = drafts.count { it.isDuplicateSuspect },
            extractionNote = noteBuilder.toString().trim(),
            failed = false,
            drafts = drafts,
            processedPages = extraction.processedPages,
            truncatedQuestionCount = truncatedCount,
            ocrMathWarningCount = ocrMathWarnings,
        )
    }

    /**
     * Convenience synchronous wrapper for JVM unit tests and pasted text without OCR.
     */
    fun parseDocument(
        filename: String,
        bytes: ByteArray,
        mimeType: String?,
        defaultExamType: String,
        syllabus: List<SyllabusTopicEntity>,
        existingPapers: List<UploadedPaperEntity>,
        existingQuestions: List<QuestionEntity>,
        allowedSubjects: List<String>? = null,
        defaultMarksPerQuestion: Int = 4,
    ): ParseDocumentResult {
        val hash = sha256(bytes)
        if (bytes.isEmpty() || bytes.size > MAX_FILE_BYTES) {
            return parseExtractedText(
                filename = filename,
                sha256Hash = hash,
                fileSizeBytes = bytes.size.toLong(),
                mimeType = mimeType,
                extraction = RawExtraction("", 0, false, null, if (bytes.isEmpty()) "Empty file." else "File exceeds 20 MB limit.", failed = true),
                meta = detectMetadataOnly(filename, "", defaultExamType),
                syllabus = syllabus,
                allowedSubjects = allowedSubjects ?: syllabus.map { it.subject }.distinct(),
                existingPapers = existingPapers,
                existingQuestions = existingQuestions,
                defaultMarksPerQuestion = defaultMarksPerQuestion,
            )
        }
        val lower = filename.lowercase()
        val extraction = when {
            lower.endsWith(".docx") -> {
                val txt = extractTextFromDocxBytes(bytes)
                RawExtraction(txt, (txt.length / 2200).coerceAtLeast(1), false, null, "Extracted ${txt.length} chars from DOCX.")
            }
            lower.endsWith(".pdf") || mimeType == "application/pdf" -> {
                val (txt, pages, err) = extractTextWithPdfBox(bytes)
                RawExtraction(
                    text = txt,
                    pageCount = pages.coerceAtLeast(1),
                    usedOcr = false,
                    ocrConfidence = null,
                    note = if (err != null) "PDFBox warning: $err" else "Extracted ${txt.length} chars from $pages PDF page(s) via PDFBox.",
                )
            }
            else -> RawExtraction(bytes.toString(Charsets.UTF_8), 1, false, null, "Parsed text locally.")
        }
        val meta = detectMetadataOnly(filename, extraction.text, defaultExamType)
        val subjects = allowedSubjects ?: syllabus.map { it.subject }.distinct()
        return parseExtractedText(
            filename = filename,
            sha256Hash = hash,
            fileSizeBytes = bytes.size.toLong(),
            mimeType = mimeType,
            extraction = extraction,
            meta = meta,
            syllabus = syllabus,
            allowedSubjects = subjects,
            existingPapers = existingPapers,
            existingQuestions = existingQuestions,
            defaultMarksPerQuestion = defaultMarksPerQuestion,
        )
    }

    private fun detectExplicitExamType(lower: String): String? = when {
        Regex("""\bap[\s_\-]*eapcet\b|\bap[\s_\-]*eamcet\b""").containsMatchIn(lower) -> ExamTypes.AP_EAPCET
        Regex("""\b(tg|ts|telangana)[\s_\-]*(eapcet|eamcet)\b""").containsMatchIn(lower) -> ExamTypes.TG_EAPCET
        Regex("""\bap[\s_\-]*inter\b""").containsMatchIn(lower) && (lower.contains("2nd") || lower.contains("second") || lower.contains("ii") || lower.contains("inter_2") || lower.contains("inter 2") || lower.contains("2a") || lower.contains("2b")) -> ExamTypes.AP_INTER_2
        Regex("""\bap[\s_\-]*inter\b|\bbieap\b""").containsMatchIn(lower) -> ExamTypes.AP_INTER_1
        Regex("""\b(tg|ts|telangana)[\s_\-]*inter\b""").containsMatchIn(lower) && (lower.contains("2nd") || lower.contains("second") || lower.contains("ii") || lower.contains("inter_2") || lower.contains("inter 2") || lower.contains("2a") || lower.contains("2b")) -> ExamTypes.TG_INTER_2
        Regex("""\b(tg|ts|telangana)[\s_\-]*inter\b|\btgbie\b|\btsbie\b""").containsMatchIn(lower) -> ExamTypes.TG_INTER_1
        Regex("""\bcbse\b""").containsMatchIn(lower) && Regex("""(class|std|grade)?[\s_\-]*10(th)?\b|secondary\s+school""").containsMatchIn(lower) -> ExamTypes.CBSE_10
        Regex("""\bcbse\b""").containsMatchIn(lower) -> ExamTypes.CBSE_12
        Regex("""jee[\s_\-]*(adv|advanced)""").containsMatchIn(lower) -> ExamTypes.JEE_ADVANCED
        Regex("""jee[\s_\-]*main|\bnta[\s_\-]*jee\b""").containsMatchIn(lower) -> ExamTypes.JEE_MAIN
        else -> null
    }

    private fun extractTextWithPdfBox(bytes: ByteArray): Triple<String, Int, String?> {
        return try {
            PDDocument.load(ByteArrayInputStream(bytes)).use { doc ->
                val pageCount = doc.numberOfPages.coerceAtLeast(1)
                if (doc.isEncrypted) {
                    return Triple("", pageCount, "PDF is password-protected.")
                }
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                }
                val sb = StringBuilder()
                val limit = pageCount.coerceAtMost(MAX_PDF_TEXT_PAGES)
                for (p in 1..limit) {
                    stripper.startPage = p
                    stripper.endPage = p
                    val pageText = stripper.getText(doc).orEmpty().trim()
                    if (pageText.isNotBlank()) {
                        sb.append("--- Page ").append(p).append(" ---\n")
                        sb.append(pageText).append("\n\n")
                    }
                }
                val warn = if (pageCount > MAX_PDF_TEXT_PAGES) {
                    "PDF truncated to first $MAX_PDF_TEXT_PAGES of $pageCount pages."
                } else null
                Triple(sb.toString().trim(), pageCount, warn)
            }
        } catch (e: Throwable) {
            Triple("", 1, e.message ?: "PDF parsing error")
        }
    }

    private fun detectMissingQuestionCount(drafts: List<ExtractedQuestionDraft>): Int {
        val nums = drafts.map { it.questionNumber }.filter { it > 0 }.distinct().sorted()
        if (nums.size < 2) return 0
        val maxNum = nums.last().coerceAtMost(180)
        return (maxNum - nums.size).coerceAtLeast(0)
    }

    private fun extractTextFromDocxBytes(bytes: ByteArray): String {
        return runCatching {
            var docXml: ByteArray? = null
            var remainingBudget = MAX_TOTAL_ZIP_DECOMPRESSED_BYTES
            val buf = ByteArray(8192)
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.name == "word/document.xml") {
                        val out = ByteArrayOutputStream()
                        var total = 0
                        var read: Int
                        while (zis.read(buf).also { read = it } != -1) {
                            total += read
                            remainingBudget -= read
                            if (total > MAX_DOCX_XML_BYTES || remainingBudget < 0L) {
                                return ""
                            }
                            out.write(buf, 0, read)
                        }
                        docXml = out.toByteArray()
                        break
                    } else {
                        val drained = drainRemainingEntryBounded(zis, remainingBudget, buf)
                        if (drained < 0L) return ""
                        remainingBudget -= drained
                    }
                }
            }
            val xmlBytes = docXml ?: return ""
            val sb = StringBuilder()
            val parser = Xml.newPullParser()
            parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
            var event = parser.eventType
            var insideText = false
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name
                        if (name == "t") insideText = true
                        if (name == "p" || name == "br") sb.append('\n')
                    }
                    XmlPullParser.TEXT -> if (insideText) sb.append(parser.text)
                    XmlPullParser.END_TAG -> if (parser.name == "t") insideText = false
                }
                event = parser.next()
            }
            sb.toString().trim()
        }.getOrDefault("")
    }

    private data class ParsedDraftBatch(
        val drafts: List<ExtractedQuestionDraft>,
        val truncatedCount: Int = 0,
        val longTextTrimmedCount: Int = 0,
    )

    private fun parseCsvQuestions(
        csvText: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>,
        existingQuestions: List<QuestionEntity>,
        examType: String,
        defaultMarks: Int,
    ): ParsedDraftBatch {
        val lines = csvText.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.size < 2) {
            return parseTextQuestionsWithStats(csvText, syllabus, allowedSubjects, existingQuestions, examType, 0.85, defaultMarks)
        }
        val headerCols = splitCsvLine(lines.first()).map { it.trim().lowercase() }
        val hasNamedHeader = headerCols.any {
            it.contains("question") || it.contains("text") || it.contains("subject") || it.contains("answer")
        }
        val numIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("number") || it == "qno" || it == "q" || it == "id" }.takeIf { it >= 0 } ?: 0 else 0
        val textIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("text") || it == "question" || it == "prompt" || it == "stem" }.takeIf { it >= 0 } ?: 1 else 1
        val subjIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("subject") }.takeIf { it >= 0 } ?: 2 else 2
        val chapIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("chapter") || it.contains("topic") }.takeIf { it >= 0 } ?: -1 else 3
        val optIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("option") || it.contains("choice") }.takeIf { it >= 0 } ?: -1 else -1
        val ansIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("answer") || it == "ans" || it == "key" }.takeIf { it >= 0 } ?: 4 else 4
        val diffIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("diff") }.takeIf { it >= 0 } ?: -1 else 5
        val marksIdx = if (hasNamedHeader) headerCols.indexOfFirst { it.contains("mark") }.takeIf { it >= 0 } ?: -1 else 6

        val dataLines = if (hasNamedHeader) lines.drop(1) else lines.drop(1)
        val truncated = (dataLines.size - MAX_QUESTIONS_PER_DOC).coerceAtLeast(0)
        val out = mutableListOf<ExtractedQuestionDraft>()
        val seenTexts = mutableListOf<String>()
        val dupIndex = LocalSemanticClassifier.buildDuplicateIndex(existingQuestions)
        var longTrimmed = 0

        dataLines.take(MAX_QUESTIONS_PER_DOC).forEachIndexed { idx, line ->
            val cols = splitCsvLine(line)
            if (cols.size < 2) return@forEachIndexed
            val rawQText = cols.getOrNull(textIdx).orEmpty().ifBlank { cols.getOrNull(1).orEmpty() }.ifBlank { cols[0] }
            if (rawQText.length < 6) return@forEachIndexed
            val qText = QuestionTextNormalizer.normalizeMathAndChemistry(
                if (rawQText.length > MAX_QUESTION_TEXT_CHARS) {
                    longTrimmed++
                    rawQText.take(MAX_QUESTION_TEXT_CHARS)
                } else rawQText
            )
            val parsedOpts = if (optIdx >= 0) {
                cols.getOrNull(optIdx).orEmpty().split('|', ';').map { it.trim() }.filter { it.isNotBlank() }
            } else emptyList()
            val match = LocalSemanticClassifier.classify(qText, syllabus, allowedSubjects)
            val qType = LocalSemanticClassifier.detectQuestionType(qText, parsedOpts.size, examType)
            val dupHit = dupIndex.findBestMatch(qText)
            val intraDup = if (dupHit == null) LocalSemanticClassifier.findIntraDocumentDuplicate(qText, seenTexts) else null
            seenTexts.add(qText)

            val resolvedTopicId = if (match.isAbstained || match.primaryTopic == null) "" else match.primaryTopic.id
            val resolvedChapter = (if (chapIdx >= 0) cols.getOrNull(chapIdx) else null)?.takeIf { it.isNotBlank() }
                ?: if (match.isAbstained || match.primaryTopic == null) "Unassigned" else match.primaryTopic.chapterName
            val resolvedTopicName = if (match.isAbstained || match.primaryTopic == null) "Needs Review" else match.primaryTopic.topicName
            val ansText = cols.getOrNull(ansIdx).orEmpty().trim()
            val quality = QuestionTextNormalizer.assessExtractionQuality(
                rawText = qText,
                questionType = qType,
                optionsCount = parsedOpts.size,
                correctAnswer = ansText,
                mappingAbstained = resolvedTopicId.isBlank(),
                baseExtractionConf = 0.94,
            )

            out.add(
                ExtractedQuestionDraft(
                    questionNumber = cols.getOrNull(numIdx)?.toIntOrNull() ?: (idx + 1),
                    subject = cols.getOrNull(subjIdx)?.takeIf { it.isNotBlank() } ?: match.primaryTopic?.subject ?: match.guessedSubject,
                    chapterName = resolvedChapter,
                    topicId = resolvedTopicId,
                    topicName = resolvedTopicName,
                    secondaryTopicId = if (match.isAbstained) null else match.secondaryTopic?.id,
                    isMultiConcept = !match.isAbstained && match.isMultiConcept,
                    questionText = quality.normalizedText,
                    questionType = qType,
                    archetype = classifyArchetype(quality.normalizedText, qType, quality.hasDiagramRef),
                    options = parsedOpts,
                    correctAnswer = ansText,
                    difficulty = (if (diffIdx >= 0) cols.getOrNull(diffIdx) else null)?.takeIf { it.isNotBlank() } ?: classifyDifficulty(quality.normalizedText, examType, qType),
                    marks = (if (marksIdx >= 0) cols.getOrNull(marksIdx)?.toIntOrNull() else null) ?: LocalSemanticClassifier.defaultMarksForQuestion(examType, qType, defaultMarks),
                    extractionConfidence = quality.qualityScore,
                    mappingConfidence = match.confidence,
                    pageNumber = 1,
                    hasDiagramRef = quality.hasDiagramRef,
                    isDuplicateSuspect = dupHit != null || intraDup != null,
                    duplicateNote = when {
                        dupHit != null -> "Near-duplicate (${(dupHit.similarity * 100).toInt()}%) of ${dupHit.question.sourceReference}"
                        intraDup != null -> "Duplicate within same file (${(intraDup.second * 100).toInt()}% match to item #${intraDup.first + 1})"
                        else -> ""
                    },
                    parseFlags = quality.flags,
                )
            )
        }
        return ParsedDraftBatch(out, truncated, longTrimmed)
    }

    private fun splitCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(sb.toString().trim())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        result.add(sb.toString().trim())
        return result
    }

    fun parseTextQuestions(
        rawText: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String> = syllabus.map { it.subject }.distinct(),
        existingQuestions: List<QuestionEntity>,
        examType: String,
        baseExtractionConf: Double = 0.88,
        defaultMarks: Int = 4,
    ): List<ExtractedQuestionDraft> = parseTextQuestionsWithStats(
        rawText, syllabus, allowedSubjects, existingQuestions, examType, baseExtractionConf, defaultMarks
    ).drafts

    private fun parseTextQuestionsWithStats(
        rawText: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String> = syllabus.map { it.subject }.distinct(),
        existingQuestions: List<QuestionEntity>,
        examType: String,
        baseExtractionConf: Double = 0.88,
        defaultMarks: Int = 4,
    ): ParsedDraftBatch {
        if (rawText.isBlank()) return ParsedDraftBatch(emptyList())
        val normalized = rawText.replace("\r\n", "\n").replace("\r", "\n")

        // Preserve page numbers from "--- Page N ---" markers inserted by PDFBox / OfflineOcrEngine
        val pageMarkerRegex = Regex("""---\s*Page\s+(\d+)\s*---""")
        val splitter = Regex("""(?m)(?=^\s*(?:Q\.?\s*\d+[\.\):]|Question\s+\d+[\.\):]?|\d{1,3}[\.\)]\s+[A-Za-z(]))""")
        val chunks = normalized.split(splitter).map { it.trim() }.filter { it.length >= 14 }
        val totalChunks = if (chunks.isEmpty()) 1 else chunks.size
        val truncatedCount = (totalChunks - MAX_QUESTIONS_PER_DOC).coerceAtLeast(0)
        val blocks = if (chunks.isEmpty()) listOf(normalized.trim()) else chunks.take(MAX_QUESTIONS_PER_DOC)

        var currentPage = 1
        var longTrimmed = 0
        val drafts = mutableListOf<ExtractedQuestionDraft>()
        val seenTexts = mutableListOf<String>()
        val dupIndex = LocalSemanticClassifier.buildDuplicateIndex(existingQuestions)

        blocks.forEachIndexed { idx, rawBlock ->
            val markers = pageMarkerRegex.findAll(rawBlock).toList()
            val blockPage = markers.firstOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull() ?: currentPage
            markers.lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { currentPage = it }

            val block = pageMarkerRegex.replace(rawBlock, "").trim()
            if (block.length < 14) return@forEachIndexed

            val qNumMatch = Regex("""^\s*(?:Q\.?\s*|Question\s+)?(\d{1,3})[\.\):\s]""").find(block)
            val qNum = qNumMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: (drafts.size + 1)
            val cleaned = block.replace(Regex("""\s+"""), " ").trim()
            val safeText = if (cleaned.length > MAX_QUESTION_TEXT_CHARS) {
                longTrimmed++
                cleaned.take(MAX_QUESTION_TEXT_CHARS)
            } else cleaned

            val optRegex = Regex("""(?:\(([A-Da-d])\)|([A-Da-d])\))\s*([^()]{1,160})""")
            val optMatches = optRegex.findAll(cleaned).toList()
            val options = if (optMatches.size >= 2) {
                optMatches.take(4).map { m ->
                    val label = (m.groupValues[1].ifBlank { m.groupValues[2] }).uppercase()
                    "$label) ${m.groupValues[3].trim()}"
                }
            } else emptyList()

            val ansMatch = Regex("""(?:Ans(?:wer)?\s*[:=\-]\s*)([A-D](?:\s*,\s*[A-D])*|-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE).find(cleaned)
            val answer = ansMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()

            val qType = LocalSemanticClassifier.detectQuestionType(cleaned, options.size, examType)
            val match = LocalSemanticClassifier.classify(cleaned, syllabus, allowedSubjects)
            val isAbstained = match.isAbstained || match.primaryTopic == null
            val quality = QuestionTextNormalizer.assessExtractionQuality(
                rawText = safeText,
                questionType = qType,
                optionsCount = options.size,
                correctAnswer = answer,
                mappingAbstained = isAbstained,
                baseExtractionConf = baseExtractionConf,
            )
            val archetype = classifyArchetype(quality.normalizedText, qType, quality.hasDiagramRef)
            val difficulty = classifyDifficulty(quality.normalizedText, examType, qType)
            val dupHit = dupIndex.findBestMatch(quality.normalizedText)
            val intraDup = if (dupHit == null) LocalSemanticClassifier.findIntraDocumentDuplicate(quality.normalizedText, seenTexts) else null
            seenTexts.add(quality.normalizedText)

            drafts.add(
                ExtractedQuestionDraft(
                    questionNumber = qNum,
                    subject = match.primaryTopic?.subject ?: match.guessedSubject,
                    chapterName = if (isAbstained) "Unassigned" else match.primaryTopic!!.chapterName,
                    topicId = if (isAbstained) "" else match.primaryTopic!!.id,
                    topicName = if (isAbstained) "Needs Review" else match.primaryTopic!!.topicName,
                    secondaryTopicId = if (isAbstained) null else match.secondaryTopic?.id,
                    isMultiConcept = !isAbstained && match.isMultiConcept,
                    questionText = quality.normalizedText,
                    questionType = qType,
                    archetype = archetype,
                    options = options.map { QuestionTextNormalizer.normalizeMathAndChemistry(it) },
                    correctAnswer = answer,
                    difficulty = difficulty,
                    marks = LocalSemanticClassifier.defaultMarksForQuestion(examType, qType, defaultMarks),
                    extractionConfidence = quality.qualityScore,
                    mappingConfidence = match.confidence,
                    pageNumber = blockPage,
                    hasDiagramRef = quality.hasDiagramRef,
                    isDuplicateSuspect = dupHit != null || intraDup != null,
                    duplicateNote = when {
                        dupHit != null -> "Similar (${(dupHit.similarity * 100).toInt()}%) to ${dupHit.question.sourceReference.ifBlank { "Q${dupHit.question.questionNumber}" }}"
                        intraDup != null -> "Duplicate within same file (${(intraDup.second * 100).toInt()}% match to item #${intraDup.first + 1})"
                        else -> ""
                    },
                    parseFlags = quality.flags,
                )
            )
        }
        return ParsedDraftBatch(drafts, truncatedCount, longTrimmed)
    }

    private fun parseJsonQuestions(
        jsonText: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>,
        existingQuestions: List<QuestionEntity>,
        examType: String,
        defaultMarks: Int,
    ): ParsedDraftBatch {
        return try {
            val arr = JSONArray(jsonText.trim())
            val truncated = (arr.length() - MAX_QUESTIONS_PER_DOC).coerceAtLeast(0)
            val out = mutableListOf<ExtractedQuestionDraft>()
            val seenTexts = mutableListOf<String>()
            val dupIndex = LocalSemanticClassifier.buildDuplicateIndex(existingQuestions)
            var longTrimmed = 0

            for (i in 0 until minOf(arr.length(), MAX_QUESTIONS_PER_DOC)) {
                val obj = arr.getJSONObject(i)
                val rawText = obj.optString("questionText", obj.optString("text", "")).trim()
                if (rawText.isBlank()) continue
                val text = if (rawText.length > MAX_QUESTION_TEXT_CHARS) {
                    longTrimmed++
                    rawText.take(MAX_QUESTION_TEXT_CHARS)
                } else rawText
                val match = LocalSemanticClassifier.classify(text, syllabus, allowedSubjects)
                val qType = obj.optString("questionType", LocalSemanticClassifier.detectQuestionType(text, 0, examType))
                val dupHit = dupIndex.findBestMatch(text)
                val intraDup = if (dupHit == null) LocalSemanticClassifier.findIntraDocumentDuplicate(text, seenTexts) else null
                seenTexts.add(text)
                val parsedOptions = parseJsonOptions(obj.opt("options"))

                val explicitTopicId = obj.optString("topicId", "").trim()
                val isAbstained = explicitTopicId.isEmpty() && (match.isAbstained || match.primaryTopic == null)
                val ansText = obj.optString("correctAnswer", "").trim()
                val quality = QuestionTextNormalizer.assessExtractionQuality(
                    rawText = text,
                    questionType = qType,
                    optionsCount = parsedOptions.size,
                    correctAnswer = ansText,
                    mappingAbstained = isAbstained,
                    baseExtractionConf = 0.96,
                )
                val hasDiagram = obj.optBoolean("hasDiagramRef", false) || quality.hasDiagramRef

                out.add(
                    ExtractedQuestionDraft(
                        questionNumber = obj.optInt("questionNumber", i + 1),
                        subject = obj.optString("subject", match.primaryTopic?.subject ?: match.guessedSubject),
                        chapterName = obj.optString("chapterName", if (isAbstained) "Unassigned" else match.primaryTopic?.chapterName ?: "Unassigned"),
                        topicId = explicitTopicId.ifEmpty { if (isAbstained) "" else match.primaryTopic?.id.orEmpty() },
                        topicName = if (isAbstained) "Needs Review" else match.primaryTopic?.topicName ?: obj.optString("topicName", "Needs Review"),
                        secondaryTopicId = if (isAbstained) null else match.secondaryTopic?.id,
                        isMultiConcept = !isAbstained && match.isMultiConcept,
                        questionText = quality.normalizedText,
                        questionType = qType,
                        archetype = obj.optString("archetype", classifyArchetype(quality.normalizedText, qType, hasDiagram)),
                        options = parsedOptions.map { QuestionTextNormalizer.normalizeMathAndChemistry(it) },
                        correctAnswer = ansText,
                        difficulty = obj.optString("difficulty", classifyDifficulty(quality.normalizedText, examType, qType)),
                        marks = obj.optInt("marks", LocalSemanticClassifier.defaultMarksForQuestion(examType, qType, defaultMarks)),
                        extractionConfidence = quality.qualityScore,
                        mappingConfidence = match.confidence,
                        pageNumber = obj.optInt("pageNumber", 1),
                        hasDiagramRef = hasDiagram,
                        isDuplicateSuspect = dupHit != null || intraDup != null,
                        duplicateNote = when {
                            dupHit != null -> "Near-duplicate (${(dupHit.similarity * 100).toInt()}%) of ${dupHit.question.sourceReference}"
                            intraDup != null -> "Duplicate within same file (${(intraDup.second * 100).toInt()}% match to item #${intraDup.first + 1})"
                            else -> ""
                        },
                        parseFlags = quality.flags,
                    )
                )
            }
            ParsedDraftBatch(out, truncated, longTrimmed)
        } catch (_: Exception) {
            parseTextQuestionsWithStats(jsonText, syllabus, allowedSubjects, existingQuestions, examType, 0.70, defaultMarks)
        }
    }

    /**
     * Parses structured Markdown PYQ banks supporting `# Subject`, `## Chapter`, `### Q1. ...`,
     * bulleted options `- A) ...`, and `**Answer:** B` / `Ans: 42` lines.
     */
    private fun parseMarkdownQuestions(
        mdText: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>,
        existingQuestions: List<QuestionEntity>,
        examType: String,
        baseConf: Double,
        defaultMarks: Int,
    ): ParsedDraftBatch {
        val cleaned = mdText
            .replace("\r\n", "\n")
            .lines()
            .filterNot { line ->
                val t = line.trim()
                (t.startsWith("#") && !Regex("""^#+\s*(?:\*\*)?(?:Q(?:uestion)?\s*\.?\s*\d+|\d+[\.\)])""", RegexOption.IGNORE_CASE).containsMatchIn(t)) ||
                    Regex("""^[-*_]{3,}$""").matches(t)
            }
            .joinToString("\n")
            .replace(Regex("""(?m)^#+\s*"""), "")
            .replace(Regex("""\*\*(.*?)\*\*"""), "$1")
            .replace(Regex("""(?m)^[-*]\s+(?=[A-Da-d][\.\)])"""), "")
        return parseTextQuestionsWithStats(
            cleaned, syllabus, allowedSubjects, existingQuestions, examType, baseConf, defaultMarks
        )
    }

    private fun parseJsonOptions(raw: Any?): List<String> = when (raw) {
        is JSONArray -> List(raw.length()) { idx -> raw.optString(idx, "").trim() }.filter { it.isNotBlank() }
        is JSONObject -> raw.keys().asSequence().toList().sorted().mapNotNull { key ->
            val v = raw.optString(key, "").trim()
            if (v.isBlank()) null else "$key) $v"
        }
        is String -> raw.split("|").map { it.trim() }.filter { it.isNotBlank() }
        else -> emptyList()
    }

    /**
     * Parses a user-supplied answer key in JSON, CSV, or plain-text formats into a map of
     * questionNumber -> answer string for linking against an already-uploaded paper.
     */
    fun parseAnswerKeyMap(rawText: String): Map<Int, String> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val result = linkedMapOf<Int, String>()

        // JSON array or object
        if (trimmed.startsWith("[")) {
            runCatching {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val qNum = obj.optInt("questionNumber", obj.optInt("q", -1))
                    val ans = obj.optString("correctAnswer", obj.optString("answer", "")).trim()
                    if (qNum > 0 && ans.isNotBlank()) result[qNum] = ans
                }
            }
            if (result.isNotEmpty()) return result
        } else if (trimmed.startsWith("{")) {
            runCatching {
                val obj = JSONObject(trimmed)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val qNum = k.filter(Char::isDigit).toIntOrNull() ?: continue
                    val ans = obj.optString(k, "").trim()
                    if (qNum > 0 && ans.isNotBlank()) result[qNum] = ans
                }
            }
            if (result.isNotEmpty()) return result
        }

        // Plain-text / CSV lines: "Q1: A", "1. (C)", "1, B", "1) 42", "1 - A,C"
        val linePattern = Regex("""^\s*(?:Q\.?\s*)?(\d{1,3})\s*[:.,)\-\t]\s*\(?([A-Za-z0-9.,+\-/\s]{1,18})\)?\s*$""", RegexOption.IGNORE_CASE)
        trimmed.lines().forEach { line ->
            val m = linePattern.matchEntire(line) ?: return@forEach
            val qNum = m.groupValues[1].toIntOrNull() ?: return@forEach
            val ans = m.groupValues[2].trim()
            if (qNum > 0 && ans.isNotBlank()) result[qNum] = ans
        }
        return result
    }

    fun classifyTopic(text: String, syllabus: List<SyllabusTopicEntity>): Pair<SyllabusTopicEntity?, Double> {
        val result = LocalSemanticClassifier.classify(text, syllabus)
        return result.primaryTopic to result.confidence
    }

    private fun classifyArchetype(text: String, qType: String, hasDiagram: Boolean): String {
        val l = text.lowercase()
        return when {
            hasDiagram -> "Graph-based problem"
            qType == "Match-the-Following" -> "Matrix / matching"
            qType.startsWith("LAQ") || qType.startsWith("LA ") -> "Long derivation / essay"
            qType.startsWith("SAQ") || qType.startsWith("SA ") -> "Short descriptive"
            qType.startsWith("VSAQ") -> "Direct definition / fact"
            qType.startsWith("Case-Based") -> "Case-study analysis"
            l.contains("statement i") && l.contains("statement ii") -> "Multiple statement analysis"
            l.contains("assertion") && l.contains("reason") -> "Assertion & reasoning"
            qType == "Numerical" -> "Multi-step numerical"
            l.contains("find the value") || l.contains("calculate") -> "Direct formula application"
            else -> "Conceptual MCQ"
        }
    }

    private fun classifyDifficulty(text: String, examType: String, qType: String): String {
        val isAdv = examType == ExamTypes.JEE_ADVANCED
        val wordCount = text.split(Regex("""\s+""")).size
        return when {
            isAdv && (qType.contains("Multiple") || wordCount > 45) -> "Difficult"
            isAdv -> "Moderate"
            qType.contains("8M") || qType.contains("5M") -> "Difficult"
            qType == "Numerical" && wordCount > 35 -> "Difficult"
            wordCount > 28 -> "Moderate"
            else -> "Easy"
        }
    }

    fun jaccardSimilarity(a: String, b: String): Double = LocalSemanticClassifier.semanticSimilarity(a, b)

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
