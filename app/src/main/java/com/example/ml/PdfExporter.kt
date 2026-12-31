package com.example.ml

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.PredictionRunEntity
import com.example.data.db.TopicPredictionEntity
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * Native Android PdfDocument exporter — zero third-party PDF libraries needed.
 * Exports both:
 *  1. Expected Practice Papers (Questions + separate Answer Key & Solutions)
 *  2. Comprehensive JEE Intelligence Prediction Reports
 */
object PdfExporter {

    private const val PAGE_W = 595 // A4 pt
    private const val PAGE_H = 842
    private const val MARGIN = 40f
    private const val CONTENT_W = PAGE_W - 2 * MARGIN

    fun exportPracticePaper(
        context: Context,
        outputUri: Uri,
        paper: GeneratedPaperEntity,
        questions: List<GeneratedQuestionEntity>,
    ): Result<String> = runCatching {
        val doc = PdfDocument()
        try {
            val pTitle = Paint().apply { color = Color.rgb(30, 58, 138); textSize = 18f; isFakeBoldText = true; isAntiAlias = true }
            val pWarn = Paint().apply { color = Color.rgb(180, 83, 9); textSize = 10f; isFakeBoldText = true; isAntiAlias = true }
            val pHead = Paint().apply { color = Color.rgb(15, 23, 42); textSize = 13f; isFakeBoldText = true; isAntiAlias = true }
            val pBody = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10.5f; isAntiAlias = true }
            val pMeta = Paint().apply { color = Color.rgb(71, 85, 105); textSize = 9f; isAntiAlias = true }
            val pLine = Paint().apply { color = Color.rgb(203, 213, 225); strokeWidth = 1f }

            var pageNo = 1
            var page = try {
                doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
            } catch (_: IllegalStateException) {
                return@runCatching exportPracticePaperViaPdfBox(context, outputUri, paper, questions)
            }
            var c: Canvas = page.canvas
            var y = MARGIN + 10f

            fun newPage() {
                doc.finishPage(page)
                pageNo++
                page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
                c = page.canvas
                y = MARGIN + 10f
                c.drawText("${ExamTypes.displayName(paper.examType)} Practice Paper • Page $pageNo", MARGIN, y, pMeta)
                y += 20f
            }

            fun ensureSpace(needed: Float) {
                if (y + needed > PAGE_H - MARGIN) newPage()
            }

            c.drawText("EXAM PREDICTOR — ${ExamTypes.displayName(paper.examType)}", MARGIN, y, pTitle)
            y += 18f
            c.drawText(paper.disclaimer, MARGIN, y, pWarn)
            y += 16f
            c.drawText("Target: ${paper.targetYear} ${paper.targetSession} | Scope: ${paper.subjectScope} | Syllabus: ${paper.syllabusVersion}", MARGIN, y, pMeta)
            y += 14f
            c.drawLine(MARGIN, y, PAGE_W - MARGIN, y, pLine)
            y += 20f

            // Section 1: Questions
            c.drawText("PART I — PRACTICE QUESTIONS", MARGIN, y, pHead)
            y += 18f

            for (q in questions) {
                val wrapped = wrapText("Q${q.questionNumber}. ${q.questionText}", pBody, CONTENT_W)
                ensureSpace(wrapped.size * 14f + 46f)
                c.drawText("[${q.subject} • ${q.chapterName} • ${q.questionType} • +${q.marks}/−${q.negativeMarks}]", MARGIN, y, pMeta)
                y += 13f
                for (line in wrapped) {
                    c.drawText(line, MARGIN, y, pBody)
                    y += 14f
                }
                if (q.optionsJson.isNotBlank()) {
                    val optLines = parseOptionsQuietly(q.optionsJson)
                    for (ol in optLines) {
                        ensureSpace(14f)
                        c.drawText("   $ol", MARGIN, y, pBody)
                        y += 13f
                    }
                }
                c.drawText("Evidence: ${(q.supportingProbability * 100).roundToInt()}% prob (${q.confidenceLabel}) • Refs: ${q.sourcePaperRefs.take(65)}", MARGIN, y, pMeta)
                y += 18f
            }

            // Section 2: Separate Answer Key & Solutions
            newPage()
            c.drawText("PART II — ANSWER KEY & SOLUTIONS", MARGIN, y, pTitle)
            y += 18f
            c.drawLine(MARGIN, y, PAGE_W - MARGIN, y, pLine)
            y += 18f

            for (q in questions) {
                val solLines = wrapText("Solution: ${q.solution.replace('\n', ' ')}", pBody, CONTENT_W - 10f)
                ensureSpace(solLines.size * 13f + 30f)
                c.drawText("Q${q.questionNumber} (${q.subject} — ${q.topicName}) • Answer: ${q.correctAnswer}", MARGIN, y, pHead.apply { textSize = 11f })
                y += 14f
                for (line in solLines) {
                    c.drawText(line, MARGIN + 8f, y, pBody)
                    y += 13f
                }
                y += 10f
            }

            // Section 3: Blueprint Probability Report
            newPage()
            c.drawText("PART III — BLUEPRINT PROBABILITY REPORT", MARGIN, y, pTitle)
            y += 18f
            c.drawLine(MARGIN, y, PAGE_W - MARGIN, y, pLine)
            y += 18f
            val totalMarks = questions.sumOf { it.marks }
            c.drawText("Total Questions: ${questions.size} | Total Marks: $totalMarks | Mode: ${paper.blueprintLabel}", MARGIN, y, pBody)
            y += 18f

            c.drawText("SUBJECT & FORMAT BREAKDOWN", MARGIN, y, pHead.apply { textSize = 11.5f })
            y += 15f
            questions.groupBy { it.subject }.forEach { (subj, sqs) ->
                ensureSpace(15f)
                val mcq = sqs.count { it.questionType.contains("MCQ", true) || it.questionType.contains("Single", true) }
                val num = sqs.count { it.questionType.contains("Numerical", true) }
                val marks = sqs.sumOf { it.marks }
                c.drawText("• $subj: ${sqs.size} Qs ($mcq MCQ, $num Numerical) • $marks Marks", MARGIN, y, pBody)
                y += 14f
            }
            y += 10f

            c.drawText("DIFFICULTY DISTRIBUTION", MARGIN, y, pHead.apply { textSize = 11.5f })
            y += 15f
            questions.groupingBy { it.difficulty }.eachCount().entries.sortedByDescending { it.value }.forEach { (diff, cnt) ->
                ensureSpace(15f)
                val pct = (cnt * 100.0 / questions.size.coerceAtLeast(1)).roundToInt()
                c.drawText("• $diff: $cnt Qs ($pct%)", MARGIN, y, pBody)
                y += 14f
            }
            y += 10f

            c.drawText("TOP SUPPORTED CHAPTERS (AVG PROBABILITY)", MARGIN, y, pHead.apply { textSize = 11.5f })
            y += 15f
            questions.groupBy { it.subject to it.chapterName }
                .entries.sortedByDescending { it.value.map { q -> q.supportingProbability }.average() }
                .take(15)
                .forEach { (key, cqs) ->
                    ensureSpace(14f)
                    val avgP = (cqs.map { it.supportingProbability }.average() * 100).roundToInt()
                    c.drawText("• ${key.first.take(4).uppercase()} | ${key.second}: ${cqs.size} Q(s) • Avg Prob $avgP%", MARGIN, y, pBody)
                    y += 13f
                }

            doc.finishPage(page)
            context.contentResolver.openOutputStream(outputUri)?.use { out: OutputStream ->
                doc.writeTo(out)
            } ?: error("Could not open output stream for PDF export.")
            "Exported ${questions.size}-question PDF with Answer Key & Blueprint Report ($pageNo pages)."
        } finally {
            runCatching { doc.close() }
        }
    }

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInit(context: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    private val UNICODE_MATH_FALLBACKS: Map<Char, String> = mapOf(
        '₀' to "0", '₁' to "1", '₂' to "2", '₃' to "3", '₄' to "4",
        '₅' to "5", '₆' to "6", '₇' to "7", '₈' to "8", '₉' to "9",
        '⁰' to "^0", '¹' to "^1", '²' to "^2", '³' to "^3", '⁴' to "^4",
        '⁵' to "^5", '⁶' to "^6", '⁷' to "^7", '⁸' to "^8", '⁹' to "^9",
        '⁺' to "+", '⁻' to "-", '⁼' to "=", '⁽' to "(", '⁾' to ")",
        'ⁿ' to "^n", 'ⁱ' to "^i",
        'α' to "alpha", 'β' to "beta", 'γ' to "gamma", 'δ' to "delta", 'Δ' to "Delta",
        'ε' to "eps", 'θ' to "theta", 'λ' to "lambda", 'μ' to "mu", 'ν' to "nu",
        'π' to "pi", 'ρ' to "rho", 'σ' to "sigma", 'Σ' to "Sigma", 'τ' to "tau",
        'φ' to "phi", 'ω' to "omega", 'Ω' to "Ohm",
        '→' to "->", '←' to "<-", '⇌' to "<=>", '⇒' to "=>", '⇔' to "<=>",
        '≤' to "<=", '≥' to ">=", '≠' to "!=", '≈' to "~=", '≡' to "===",
        '±' to "+/-", '×' to "x", '÷' to "/", '·' to ".", '°' to " deg",
        '∞' to "inf", '∫' to "int", '∂' to "d", '√' to "sqrt", '∝' to " prop ",
        '∈' to " in ", '∉' to " notin ", '∪' to " U ", '∩' to " n ", '∅' to "empty",
        '—' to "-", '–' to "-", '−' to "-", '•' to "*", '…' to "...",
        '‘' to "'", '’' to "'", '“' to "\"", '”' to "\"", '\u00A0' to " ",
    )

    internal fun sanitizeForPdfFont(
        text: String,
        font: com.tom_roush.pdfbox.pdmodel.font.PDFont?,
        supportCache: MutableMap<Char, Boolean> = mutableMapOf(),
    ): String {
        val sb = StringBuilder(text.length)
        for (rawCh in text) {
            val ch = when (rawCh) {
                '\n', '\r', '\t' -> ' '
                else -> rawCh
            }
            if (ch.code < 32) continue
            if (ch.code in 32..126) {
                sb.append(ch)
                continue
            }
            val canEncode = if (font != null) {
                supportCache.getOrPut(ch) {
                    try {
                        font.encode(ch.toString())
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
            } else {
                false
            }
            if (canEncode) {
                sb.append(ch)
            } else {
                val mapped = UNICODE_MATH_FALLBACKS[ch]
                if (mapped != null) {
                    sb.append(mapped)
                } else {
                    sb.append(' ')
                }
            }
        }
        return sb.toString()
    }

    private fun loadUnicodeInterFont(
        context: Context,
        pdDoc: com.tom_roush.pdfbox.pdmodel.PDDocument,
    ): com.tom_roush.pdfbox.pdmodel.font.PDFont {
        return runCatching {
            context.resources.openRawResource(com.example.R.font.inter).use { fontStream ->
                com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(pdDoc, fontStream, true)
            }
        }.getOrElse {
            com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA
        }
    }

    internal fun exportPracticePaperViaPdfBox(
        context: Context,
        outputUri: Uri,
        paper: GeneratedPaperEntity,
        questions: List<GeneratedQuestionEntity>,
    ): String {
        ensurePdfBoxInit(context)
        val pdDoc = com.tom_roush.pdfbox.pdmodel.PDDocument()
        var cs: com.tom_roush.pdfbox.pdmodel.PDPageContentStream? = null
        return try {
            val unicodeFont = loadUnicodeInterFont(context, pdDoc)
            val useFakeBold = unicodeFont is com.tom_roush.pdfbox.pdmodel.font.PDType0Font
            val boldFont = if (useFakeBold) unicodeFont else com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA_BOLD
            val glyphCache = mutableMapOf<Char, Boolean>()
            val boldGlyphCache = if (boldFont === unicodeFont) glyphCache else mutableMapOf()
            val pageSize = com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4
            var pageNo = 1
            var page = com.tom_roush.pdfbox.pdmodel.PDPage(pageSize)
            pdDoc.addPage(page)
            cs = com.tom_roush.pdfbox.pdmodel.PDPageContentStream(pdDoc, page)
            var y = pageSize.height - MARGIN

            fun clean(s: String, useBold: Boolean = false): String =
                sanitizeForPdfFont(
                    s,
                    if (useBold) boldFont else unicodeFont,
                    if (useBold) boldGlyphCache else glyphCache,
                )

            fun drawLine(text: String, useBold: Boolean, size: Float) {
                val safe = clean(text, useBold)
                val stream = cs ?: return
                stream.beginText()
                stream.setFont(if (useBold) boldFont else unicodeFont, size)
                if (useBold && useFakeBold) {
                    stream.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL_STROKE)
                    stream.setLineWidth(0.25f)
                } else {
                    stream.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL)
                }
                stream.newLineAtOffset(MARGIN, y)
                stream.showText(safe)
                stream.endText()
                y -= size + 3.5f
            }

            fun newPage() {
                cs?.close()
                pageNo++
                page = com.tom_roush.pdfbox.pdmodel.PDPage(pageSize)
                pdDoc.addPage(page)
                cs = com.tom_roush.pdfbox.pdmodel.PDPageContentStream(pdDoc, page)
                y = pageSize.height - MARGIN
                drawLine("${ExamTypes.displayName(paper.examType)} Practice Paper - Page $pageNo", false, 8.5f)
                y -= 6f
            }

            fun ensureSpace(needed: Float) {
                if (y - needed < MARGIN) newPage()
            }

            fun wrapSimple(text: String, maxChars: Int): List<String> {
                val words = clean(text).split(" ").filter { it.isNotEmpty() }
                val out = mutableListOf<String>()
                var cur = ""
                for (w in words) {
                    val cand = if (cur.isEmpty()) w else "$cur $w"
                    if (cand.length <= maxChars) cur = cand else {
                        if (cur.isNotEmpty()) out.add(cur)
                        cur = w.take(maxChars)
                    }
                }
                if (cur.isNotEmpty()) out.add(cur)
                return out
            }

            drawLine("EXAM PREDICTOR — ${ExamTypes.displayName(paper.examType)}", true, 15f)
            drawLine(paper.disclaimer, true, 9f)
            drawLine("Target: ${paper.targetYear} ${paper.targetSession} | Scope: ${paper.subjectScope} | Syllabus: ${paper.syllabusVersion}", false, 8.5f)
            y -= 8f
            drawLine("PART I — PRACTICE QUESTIONS", true, 12f)
            y -= 4f

            for (q in questions) {
                val lines = wrapSimple("Q${q.questionNumber}. ${q.questionText}", 86)
                ensureSpace(lines.size * 13f + 42f)
                drawLine("[${q.subject} • ${q.chapterName} • ${q.questionType} • +${q.marks}/−${q.negativeMarks}]", false, 8.5f)
                lines.forEach { drawLine(it, false, 9.5f) }
                if (q.optionsJson.isNotBlank()) {
                    parseOptionsQuietly(q.optionsJson).forEach { ol ->
                        val optLines = wrapSimple("   $ol", 86)
                        optLines.forEach { line ->
                            ensureSpace(13f)
                            drawLine("   $line", false, 9f)
                        }
                    }
                }
                drawLine("Evidence: ${(q.supportingProbability * 100).roundToInt()}% (${q.confidenceLabel})", false, 8f)
                y -= 5f
            }

            newPage()
            drawLine("PART II — ANSWER KEY & SOLUTIONS", true, 13f)
            y -= 4f
            for (q in questions) {
                val solLines = wrapSimple("Solution: ${q.solution}", 88)
                ensureSpace(solLines.size * 12f + 24f)
                drawLine("Q${q.questionNumber} (${q.subject} — ${q.topicName}) | Answer: ${q.correctAnswer}", true, 9.5f)
                solLines.forEach { drawLine("  $it", false, 8.5f) }
                y -= 4f
            }

            newPage()
            drawLine("PART III — BLUEPRINT PROBABILITY REPORT", true, 13f)
            drawLine("Total Questions: ${questions.size} | Total Marks: ${questions.sumOf { it.marks }} | Mode: ${paper.blueprintLabel}", false, 9.5f)
            cs?.close()
            cs = null

            context.contentResolver.openOutputStream(outputUri)?.use { out: OutputStream ->
                pdDoc.save(out)
            } ?: error("Could not open output stream for PDF export.")
            "Exported ${questions.size}-question PDF with Answer Key & Blueprint Report ($pageNo pages)."
        } finally {
            runCatching { cs?.close() }
            runCatching { pdDoc.close() }
        }
    }

    fun exportIntelligenceReport(
        context: Context,
        outputUri: Uri,
        run: PredictionRunEntity,
        chapterPredictions: List<ChapterPredictionEntity>,
        topicPredictions: List<TopicPredictionEntity>,
    ): Result<String> = runCatching {
        val doc = PdfDocument()
        try {
            val pTitle = Paint().apply { color = Color.rgb(30, 58, 138); textSize = 18f; isFakeBoldText = true; isAntiAlias = true }
            val pHead = Paint().apply { color = Color.rgb(15, 23, 42); textSize = 13f; isFakeBoldText = true; isAntiAlias = true }
            val pBody = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10f; isAntiAlias = true }
            val pMeta = Paint().apply { color = Color.rgb(71, 85, 105); textSize = 9f; isAntiAlias = true }

            var pageNo = 1
            var page = try {
                doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
            } catch (_: IllegalStateException) {
                return@runCatching exportIntelligenceReportViaPdfBox(
                    context,
                    outputUri,
                    run,
                    chapterPredictions,
                    topicPredictions,
                )
            }
            var c: Canvas = page.canvas
            var y = MARGIN + 10f

            fun ensureSpace(needed: Float) {
                if (y + needed > PAGE_H - MARGIN) {
                    doc.finishPage(page)
                    pageNo++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
                    c = page.canvas
                    y = MARGIN + 10f
                }
            }

            c.drawText("PREDICTION REPORT — ${ExamTypes.displayName(run.examType)}", MARGIN, y, pTitle)
            y += 18f
            c.drawText("Target: ${run.targetYear} ${run.targetSession} | Syllabus: ${run.syllabusVersion}", MARGIN, y, pMeta)
            y += 13f
            c.drawText("Model: ${run.selectedModel} (${run.modelVersion}) | Papers Used: ${run.paperCountUsed} | Years: ${run.yearRangeLabel}", MARGIN, y, pMeta)
            y += 18f

            c.drawText("CHAPTER-WISE EXPECTED DISTRIBUTION (TOP 15)", MARGIN, y, pHead)
            y += 16f
            for (ch in chapterPredictions.take(15)) {
                ensureSpace(16f)
                c.drawText(
                    "${ch.subject.take(4).uppercase()} | ${ch.chapterName.take(30).padEnd(31)} | Range: ${ch.expectedRangeLabel.padEnd(5)} | Prob: ${(ch.appearanceProbability * 100).roundToInt()}% | ${ch.confidenceLabel}",
                    MARGIN,
                    y,
                    pBody,
                )
                y += 14f
            }

            y += 14f
            ensureSpace(30f)
            c.drawText("TOP PREDICTED TOPICS & EVIDENCE", MARGIN, y, pHead)
            y += 16f
            for (tp in topicPredictions.filter { it.syllabusStatus != "DISCONTINUED" }.take(20)) {
                val expLines = wrapText("  ${tp.explanation}", pMeta, CONTENT_W - 10f)
                ensureSpace(16f + expLines.size * 12f)
                c.drawText(
                    "${tp.subject.take(4).uppercase()} • ${tp.topicName} (${tp.chapterName}) — ${(tp.appearanceProbability * 100).roundToInt()}% [CI ${(tp.lowerCi * 100).roundToInt()}–${(tp.upperCi * 100).roundToInt()}%] • ${tp.confidenceLabel}",
                    MARGIN,
                    y,
                    pBody,
                )
                y += 12f
                for (l in expLines) {
                    c.drawText(l, MARGIN, y, pMeta)
                    y += 11f
                }
                y += 4f
            }

            doc.finishPage(page)
            context.contentResolver.openOutputStream(outputUri)?.use { out -> doc.writeTo(out) }
                ?: error("Could not open output stream for report PDF.")
            "Exported Intelligence Report PDF ($pageNo pages)."
        } finally {
            runCatching { doc.close() }
        }
    }

    internal fun exportIntelligenceReportViaPdfBox(
        context: Context,
        outputUri: Uri,
        run: PredictionRunEntity,
        chapterPredictions: List<ChapterPredictionEntity>,
        topicPredictions: List<TopicPredictionEntity>,
    ): String {
        ensurePdfBoxInit(context)
        val pdDoc = com.tom_roush.pdfbox.pdmodel.PDDocument()
        var cs: com.tom_roush.pdfbox.pdmodel.PDPageContentStream? = null
        return try {
            val font = loadUnicodeInterFont(context, pdDoc)
            val useFakeBold = font is com.tom_roush.pdfbox.pdmodel.font.PDType0Font
            val bold = if (useFakeBold) font else com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA_BOLD
            val cache = mutableMapOf<Char, Boolean>()
            val pageSize = com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4
            var pageNo = 1
            var page = com.tom_roush.pdfbox.pdmodel.PDPage(pageSize)
            pdDoc.addPage(page)
            cs = com.tom_roush.pdfbox.pdmodel.PDPageContentStream(pdDoc, page)
            var y = pageSize.height - MARGIN

            fun drawLine(text: String, useBold: Boolean, size: Float) {
                val safe = sanitizeForPdfFont(text, if (useBold) bold else font, cache)
                val stream = cs ?: return
                stream.beginText()
                stream.setFont(if (useBold) bold else font, size)
                if (useBold && useFakeBold) {
                    stream.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL_STROKE)
                    stream.setLineWidth(0.25f)
                } else {
                    stream.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL)
                }
                stream.newLineAtOffset(MARGIN, y)
                stream.showText(safe)
                stream.endText()
                y -= size + 3.5f
            }

            fun ensureSpace(needed: Float) {
                if (y - needed < MARGIN) {
                    cs?.close()
                    pageNo++
                    page = com.tom_roush.pdfbox.pdmodel.PDPage(pageSize)
                    pdDoc.addPage(page)
                    cs = com.tom_roush.pdfbox.pdmodel.PDPageContentStream(pdDoc, page)
                    y = pageSize.height - MARGIN
                }
            }

            drawLine("PREDICTION REPORT — ${ExamTypes.displayName(run.examType)}", true, 15f)
            drawLine("Target: ${run.targetYear} ${run.targetSession} | Syllabus: ${run.syllabusVersion}", false, 8.5f)
            drawLine("Model: ${run.selectedModel} (${run.modelVersion}) | Papers Used: ${run.paperCountUsed} | Years: ${run.yearRangeLabel}", false, 8.5f)
            y -= 8f
            drawLine("CHAPTER-WISE EXPECTED DISTRIBUTION (TOP 15)", true, 11.5f)
            for (ch in chapterPredictions.take(15)) {
                ensureSpace(14f)
                drawLine("${ch.subject.take(4).uppercase()} | ${ch.chapterName.take(30)} | Range: ${ch.expectedRangeLabel} | Prob: ${(ch.appearanceProbability * 100).roundToInt()}% | ${ch.confidenceLabel}", false, 8.5f)
            }
            y -= 8f
            ensureSpace(24f)
            drawLine("TOP PREDICTED TOPICS & EVIDENCE", true, 11.5f)
            for (tp in topicPredictions.filter { it.syllabusStatus != "DISCONTINUED" }.take(20)) {
                ensureSpace(24f)
                drawLine("${tp.subject.take(4).uppercase()} • ${tp.topicName} (${tp.chapterName}) — ${(tp.appearanceProbability * 100).roundToInt()}% • ${tp.confidenceLabel}", false, 8.5f)
                drawLine("  ${tp.explanation.take(105)}", false, 7.5f)
            }
            cs?.close()
            cs = null
            context.contentResolver.openOutputStream(outputUri)?.use { out -> pdDoc.save(out) }
                ?: error("Could not open output stream for report PDF.")
            "Exported Intelligence Report PDF ($pageNo pages)."
        } finally {
            runCatching { cs?.close() }
            runCatching { pdDoc.close() }
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var current = ""
        for (w in words) {
            val candidate = if (current.isEmpty()) w else "$current $w"
            if (paint.measureText(candidate) <= maxWidth) {
                current = candidate
            } else {
                if (current.isNotEmpty()) lines.add(current)
                current = w
            }
        }
        if (current.isNotEmpty()) lines.add(current)
        return lines
    }

    private fun parseOptionsQuietly(json: String): List<String> = try {
        val arr = org.json.JSONArray(json)
        List(arr.length()) { arr.getString(it) }
    } catch (_: Exception) {
        emptyList()
    }
}
