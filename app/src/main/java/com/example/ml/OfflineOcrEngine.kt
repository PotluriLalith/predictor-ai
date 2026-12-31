package com.example.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * Fully bundled, zero-API-key, on-device OCR engine backed by ML Kit Latin Text Recognition
 * and Android's native PdfRenderer for scanned PDFs.
 *
 * Optimizations & honesty guarantees:
 * - Reuses a single TextRecognizer instance across all pages of a PDF
 * - Detects two-column exam layouts and orders left column top-to-bottom before right column
 * - Downsamples large camera images via inSampleSize & caps rendered PDF dimensions at 1800px
 * - Recycles every page/image bitmap promptly after recognition
 * - Reports unreadable/low-confidence outcomes honestly without fabricating text
 * - Latin script only (non-Latin/Telugu OCR is not bundled).
 */
object OfflineOcrEngine {

    const val DEFAULT_MAX_PDF_OCR_PAGES = 50
    private const val MAX_IMAGE_DIM_PX = 1800

    data class OcrResult(
        val text: String,
        val pagesProcessed: Int,
        val totalPages: Int,
        val estimatedConfidence: Double,
        val note: String,
        val succeeded: Boolean,
    )

    suspend fun ocrImageBytes(bytes: ByteArray): OcrResult {
        if (bytes.isEmpty()) {
            return OcrResult("", 0, 0, 0.0, "Image file is empty.", succeeded = false)
        }
        val bitmap = decodeSampledBitmap(bytes, MAX_IMAGE_DIM_PX)
            ?: return OcrResult(
                text = "",
                pagesProcessed = 0,
                totalPages = 1,
                estimatedConfidence = 0.0,
                note = "Could not decode image format locally. Save as JPG/PNG and retry.",
                succeeded = false,
            )

        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val recognized = recognizeBitmap(recognizer, bitmap)
            val cleaned = formatRecognizedText(recognized, bitmap.width)
            val charCount = cleaned.count { it.isLetterOrDigit() }
            if (charCount < 15) {
                OcrResult(
                    text = cleaned,
                    pagesProcessed = 1,
                    totalPages = 1,
                    estimatedConfidence = 0.25,
                    note = "Offline OCR ran but found very little readable text ($charCount chars). Check image sharpness/lighting or transcribe manually.",
                    succeeded = false,
                )
            } else {
                val conf = estimateOcrConfidence(cleaned, recognized)
                OcrResult(
                    text = cleaned,
                    pagesProcessed = 1,
                    totalPages = 1,
                    estimatedConfidence = conf,
                    note = "Offline ML Kit OCR extracted ${cleaned.length} chars (heuristic quality est. ${(conf * 100).roundToInt()}%, uncalibrated). Review math symbols & equations before verifying.",
                    succeeded = true,
                )
            }
        } catch (e: Exception) {
            OcrResult(
                text = "",
                pagesProcessed = 0,
                totalPages = 1,
                estimatedConfidence = 0.0,
                note = "Offline OCR failed: ${e.message ?: "unexpected error"}. Verify image manually.",
                succeeded = false,
            )
        } finally {
            runCatching { recognizer.close() }
            bitmap.recycle()
        }
    }

    suspend fun ocrPdfBytes(
        context: Context,
        bytes: ByteArray,
        maxPages: Int = DEFAULT_MAX_PDF_OCR_PAGES,
    ): OcrResult {
        val tempPdf = File.createTempFile("ocr_scan_", ".pdf", context.cacheDir)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            tempPdf.writeBytes(bytes)
            ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val totalPages = renderer.pageCount
                    if (totalPages <= 0) {
                        return OcrResult("", 0, 0, 0.0, "PDF has 0 renderable pages.", succeeded = false)
                    }
                    val pagesToRun = totalPages.coerceAtMost(maxPages)
                    val sb = StringBuilder()
                    var confSum = 0.0
                    var readablePages = 0

                    for (pageIndex in 0 until pagesToRun) {
                        renderer.openPage(pageIndex).use { page ->
                            val (w, h) = computeSafeDimensions(page.width, page.height, MAX_IMAGE_DIM_PX)
                            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                val canvas = Canvas(bitmap)
                                canvas.drawColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                val recognized = recognizeBitmap(recognizer, bitmap)
                                val pageText = formatRecognizedText(recognized, w)
                                if (pageText.count { it.isLetterOrDigit() } >= 10) {
                                    sb.append("--- Page ").append(pageIndex + 1).append(" ---\n")
                                    sb.append(pageText).append("\n\n")
                                    confSum += estimateOcrConfidence(pageText, recognized)
                                    readablePages++
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }

                    val fullText = sb.toString().trim()
                    val avgConf = if (readablePages > 0) confSum / readablePages else 0.0
                    val truncNote = if (totalPages > pagesToRun) {
                        " (OCR capped at first $pagesToRun of $totalPages pages for low-memory safety; partial coverage flag set.)"
                    } else ""

                    if (readablePages == 0 || fullText.length < 25) {
                        OcrResult(
                            text = fullText,
                            pagesProcessed = pagesToRun,
                            totalPages = totalPages,
                            estimatedConfidence = 0.20,
                            note = "Scanned PDF OCR completed on $pagesToRun page(s) but found minimal readable text.$truncNote Manual review required.",
                            succeeded = false,
                        )
                    } else {
                        OcrResult(
                            text = fullText,
                            pagesProcessed = pagesToRun,
                            totalPages = totalPages,
                            estimatedConfidence = avgConf,
                            note = "Offline ML Kit OCR extracted ${fullText.length} chars across $readablePages/$totalPages page(s) (heuristic quality est. ${(avgConf * 100).roundToInt()}%, uncalibrated).$truncNote Review equations before verifying.",
                            succeeded = true,
                        )
                    }
                }
            }
        } catch (e: Exception) {
            OcrResult(
                text = "",
                pagesProcessed = 0,
                totalPages = 0,
                estimatedConfidence = 0.0,
                note = "Scanned PDF OCR could not render document (${e.message ?: "unsupported PDF"}). Save as clear text/PDF or transcribe manually.",
                succeeded = false,
            )
        } finally {
            runCatching { recognizer.close() }
            runCatching { tempPdf.delete() }
        }
    }

    private suspend fun recognizeBitmap(recognizer: TextRecognizer, bitmap: Bitmap): Text {
        val image = InputImage.fromBitmap(bitmap, 0)
        return suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener { exc ->
                    if (cont.isActive) cont.resumeWithException(exc)
                }
        }
    }

    /**
     * Column-aware reading order:
     * When ≥ 30% of text blocks lie strictly left of the page midpoint and ≥ 30% strictly right
     * (typical JEE / EAPCET two-column question papers), reads the left column top-to-bottom
     * followed by the right column top-to-bottom. Full-width header blocks remain at the top.
     */
    private fun formatRecognizedText(result: Text, pageWidth: Int): String {
        val blocks = result.textBlocks
        if (blocks.isEmpty()) return result.text.trim()

        val midpoint = pageWidth / 2
        val validBlocks = blocks.filter { it.boundingBox != null }
        val strictLeft = validBlocks.filter { (it.boundingBox?.right ?: 0) < (midpoint + pageWidth * 0.04) }
        val strictRight = validBlocks.filter { (it.boundingBox?.left ?: 0) > (midpoint - pageWidth * 0.04) }

        val isTwoColumn = validBlocks.size >= 4 &&
            strictLeft.size >= (validBlocks.size * 0.30) &&
            strictRight.size >= (validBlocks.size * 0.30)

        if (isTwoColumn) {
            val leftSet = strictLeft.toSet()
            val rightSet = strictRight.toSet()
            val spanBlocks = blocks.filter { it !in leftSet && it !in rightSet }
                .sortedBy { it.boundingBox?.top ?: 0 }
            val topHeaders = spanBlocks.filter { (it.boundingBox?.top ?: 0) < (validBlocks.minOfOrNull { b -> b.boundingBox?.top ?: 0 } ?: 0) + 120 }
            val restSpan = spanBlocks - topHeaders.toSet()
            val ordered = topHeaders +
                strictLeft.sortedBy { it.boundingBox?.top ?: 0 } +
                strictRight.sortedBy { it.boundingBox?.top ?: 0 } +
                restSpan
            return ordered.joinToString("\n") { it.text.trim() }.trim()
        }

        val ordered = blocks.sortedWith(
            compareBy<Text.TextBlock> { (it.boundingBox?.top ?: 0) / 40 }
                .thenBy { it.boundingBox?.left ?: 0 }
        )
        return ordered.joinToString("\n") { it.text.trim() }.trim()
    }

    private fun estimateOcrConfidence(text: String, result: Text): Double {
        if (text.isBlank()) return 0.0
        val printable = text.count { it.isLetterOrDigit() || it.isWhitespace() || it in ".,;:?!()[]{}+-=*/^_%" }
        val ratio = printable.toDouble() / text.length.toDouble()
        val lineCount = result.textBlocks.sumOf { it.lines.size }.coerceAtLeast(1)
        val avgLineLen = text.length.toDouble() / lineCount
        val structureBonus = if (avgLineLen >= 18.0) 0.06 else 0.0
        return (0.45 + 0.35 * ratio + structureBonus).coerceIn(0.30, 0.88)
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun computeSafeDimensions(srcW: Int, srcH: Int, maxDim: Int): Pair<Int, Int> {
        val safeW = srcW.coerceAtLeast(1)
        val safeH = srcH.coerceAtLeast(1)
        val maxSide = maxOf(safeW, safeH).toFloat()
        val scale = minOf(2.0f, maxDim.toFloat() / maxSide)
        return ((safeW * scale).roundToInt().coerceIn(1, maxDim)) to
            ((safeH * scale).roundToInt().coerceIn(1, maxDim))
    }

    /**
     * Saves a compact JPEG thumbnail (max 480px) of a PDF page or image for diagram-dependent
     * question inspection inside app-private `filesDir/diagram_thumbs/`.
     */
    fun savePageThumbnail(
        context: Context,
        sourceBytes: ByteArray,
        paperHashPrefix: String,
        pageNumber: Int,
        isPdf: Boolean,
    ): String? = runCatching {
        val dir = File(context.filesDir, "diagram_thumbs").apply { if (!exists()) mkdirs() }
        val outFile = File(dir, "${paperHashPrefix.take(12)}_p$pageNumber.jpg")
        if (outFile.exists() && outFile.length() > 0L) return@runCatching outFile.absolutePath

        val thumb: Bitmap? = if (isPdf) {
            val tmp = File.createTempFile("thumb_src_", ".pdf", context.cacheDir)
            try {
                tmp.writeBytes(sourceBytes)
                ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val idx = (pageNumber - 1).coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                        if (renderer.pageCount <= 0) return@use null
                        renderer.openPage(idx).use { page ->
                            val (w, h) = computeSafeDimensions(page.width, page.height, 480)
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            } finally {
                runCatching { tmp.delete() }
            }
        } else {
            decodeSampledBitmap(sourceBytes, 480)
        }

        thumb?.let { bmp ->
            try {
                outFile.outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
                }
                outFile.absolutePath
            } finally {
                bmp.recycle()
            }
        }
    }.getOrNull()
}
