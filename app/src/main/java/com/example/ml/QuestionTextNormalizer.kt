package com.example.ml

import com.example.data.db.QuestionEntity

/**
 * Math & Chemistry OCR normalization, expanded diagram-cue detection, and unified 0–100%
 * parse-confidence scoring for noisy real-world JEE question papers.
 */
object QuestionTextNormalizer {

    data class ParseQualityReport(
        val normalizedText: String,
        val hasDiagramRef: Boolean,
        val hasBrokenMath: Boolean,
        val hasMissingOptions: Boolean,
        val hasAmbiguousAnswer: Boolean,
        val qualityScore: Double, // 0.0..1.0 (displayed as 0–100% parse confidence)
        val flags: List<String>,
    )

    private val DIAGRAM_REGEX = Regex(
        """\b(shown\s+in\s+(?:the\s+)?fig(?:ure)?\.?|fig(?:ure)?\.?\s*\d*|diagram\s+(?:below|shown|given)|circuit\s+(?:below|shown|given)|given\s+graph|graph\s+(?:below|shown)|compound\s+[XYZ]|structure\s+(?:below|shown|given)|table\s+below|p[-–]?v\s+diagram|ray\s+diagram|plot\s+(?:below|shown)|following\s+figure|adjacent\s+figure)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val BROKEN_MATH_REGEX = Regex(
        """(\ufffd|\?{2,}|[_^]{2,}|(?:/\s*/)|(?:=\s*=)|(?:\b\d+\s*[|lI]\s*\d+\b)|[□■▪◊])"""
    )

    private val SUBSCRIPT_DIGITS = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
    )
    private val SUPERSCRIPT_DIGITS = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
    )

    /**
     * Normalizes noisy PDF/OCR math, physics, and chemistry tokens without altering valid problem text.
     */
    fun normalizeMathAndChemistry(raw: String): String {
        if (raw.isBlank()) return ""
        var s = raw
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace('\u00A0', ' ')
            .replace('\u2013', '-')
            .replace('\u2014', '-')
            .replace('\u2212', '-')

        // Reaction arrows & relational symbols
        s = s.replace(Regex("""\s*<[-=]+>\s*"""), " ⇌ ")
        s = s.replace(Regex("""\s*[-=]+>\s*"""), " → ")
        s = s.replace(Regex("""(?<!<)<=(?!=)"""), " ≤ ")
        s = s.replace(Regex(""">=(?!=)"""), " ≥ ")
        s = s.replace(Regex("""\+/-|±"""), " ± ")
        s = s.replace(Regex("""!=\s*"""), " ≠ ")

        // Common LaTeX / plain Greek OCR spellings (word-bounded so prose stays intact)
        s = s.replace(Regex("""\\alpha\b"""), "α")
        s = s.replace(Regex("""\\beta\b"""), "β")
        s = s.replace(Regex("""\\gamma\b"""), "γ")
        s = s.replace(Regex("""\\theta\b"""), "θ")
        s = s.replace(Regex("""\\lambda\b"""), "λ")
        s = s.replace(Regex("""\\mu\b"""), "μ")
        s = s.replace(Regex("""\\omega\b"""), "ω")
        s = s.replace(Regex("""\\pi\b"""), "π")
        s = s.replace(Regex("""\\Delta\b"""), "Δ")
        s = s.replace(Regex("""\\int\b"""), "∫")
        s = s.replace(Regex("""\\sqrt\b"""), "√")
        s = s.replace(Regex("""\\infty\b"""), "∞")
        s = s.replace(Regex("""\\Omega\b"""), "Ω")
        s = s.replace(Regex("""\\epsilon\b"""), "ε")

        // Fix OCR letter-digit confusions strictly inside numeric / scientific tokens
        // Require explicit scientific unit (not bare \b) so chemical formulas like "H2O" are preserved!
        // e.g. "2O V" -> "20 V", "l0 m/s" -> "10 m/s", "5O Ω" -> "50 Ω"
        s = s.replace(Regex("""(?<=\d)[Oo](?=\s*(?:m|cm|mm|km|kg|g|s|V|A|Ω|ohm|W|J|Hz|K|mol|uF|µF|N|Pa|T|eV|°|%)(?:\b|(?=\s|[.,;)])))"""), "0")
        s = s.replace(Regex("""(?<!\p{L})[lI](?=\d+(?:\.\d+)?\s*(?:m|cm|mm|kg|s|V|A|Ω|W|J|Hz|K|mol|uF|µF|N|T|eV)(?:\b|(?=\s|[.,;)])))"""), "1")
        // e.g. "1O^-3" -> "10^-3"
        s = s.replace(Regex("""(?<=\d)O(?=\^)"""), "0")
        // Broken fraction spacing: "1 / 2" -> "1/2"
        s = s.replace(Regex("""(?<=\d)\s*/\s*(?=\d)"""), "/")

        // Normalize common units & degree symbol
        s = s.replace(Regex("""\bdeg(?:rees?)?\b"""), "°")
        s = s.replace(Regex("""(?<=\d)\s*oC\b"""), "°C")
        s = s.replace(Regex("""(?<=\d)\s*uF\b"""), "µF")
        s = s.replace(Regex("""(?<=\d)\s*uC\b"""), "µC")
        s = s.replace(Regex("""(?<=\d)\s*um\b"""), "µm")

        // Convert simple caret exponents e.g. x^2, m/s^2, 10^-3 when single-digit
        s = s.replace(Regex("""\^(-?\d)""")) { m ->
            val exp = m.groupValues[1]
            buildString {
                if (exp.startsWith("-")) append('⁻')
                val digit = exp.removePrefix("-").first()
                append(SUPERSCRIPT_DIGITS[digit] ?: digit)
            }
        }

        // Convert simple chemical formula subscripts e.g. H2O, CO2, H2SO4, KMnO4, Na2SO4
        // Run up to 2 passes without leading \b so chained formulas like H2SO4 -> H₂SO₄ convert completely.
        val chemSubRegex = Regex("""(?<![a-z])([A-Z][a-z]?)(\d)(?=[A-Z\s.,;)\-+→⇌]|$)""")
        val unitLetters = setOf("Q", "A", "B", "C", "D", "P", "V", "T", "E", "F", "M", "L", "R", "S", "X", "Y", "Z")
        repeat(2) {
            s = chemSubRegex.replace(s) { m ->
                val el = m.groupValues[1]
                val d = m.groupValues[2].first()
                val prevChar = if (m.range.first > 0) s[m.range.first - 1] else ' '
                val isStandaloneLabel = (prevChar.isWhitespace() || prevChar == '(') && el in unitLetters && d in '1'..'9' &&
                    (m.range.last + 1 >= s.length || !s[m.range.last + 1].isLetter())
                if (isStandaloneLabel) {
                    m.value
                } else {
                    "$el${SUBSCRIPT_DIGITS[d] ?: d}"
                }
            }
        }

        // Collapse excessive spaces while preserving intentional single spaces
        return s.replace(Regex("""[ \t]+"""), " ").trim()
    }

    fun detectDiagramDependency(text: String): Boolean = DIAGRAM_REGEX.containsMatchIn(text)

    fun hasBrokenMathArtifacts(text: String): Boolean = BROKEN_MATH_REGEX.containsMatchIn(text)

    /**
     * Evaluates extraction quality (0–100%) and returns concrete verification flags.
     */
    fun assessExtractionQuality(
        rawText: String,
        questionType: String,
        optionsCount: Int,
        correctAnswer: String,
        mappingAbstained: Boolean,
        baseExtractionConf: Double,
    ): ParseQualityReport {
        val norm = normalizeMathAndChemistry(rawText)
        val hasDiagram = detectDiagramDependency(norm)
        val hasBroken = hasBrokenMathArtifacts(norm)
        val isObjectiveMcq = questionType.contains("MCQ", ignoreCase = true) ||
            questionType.contains("Single", ignoreCase = true) ||
            questionType.contains("Multi", ignoreCase = true)
        val hasMissingOpts = isObjectiveMcq && optionsCount in 1..3 || (isObjectiveMcq && optionsCount == 0 && !norm.contains("Numerical", ignoreCase = true))
        val hasAmbigAns = correctAnswer.isNotBlank() &&
            !Regex("""^[A-D](?:\s*,\s*[A-D])*$|^-?\d+(?:\.\d+)?$""", RegexOption.IGNORE_CASE).matches(correctAnswer.trim())

        val flags = mutableListOf<String>()
        var score = baseExtractionConf
        if (hasDiagram) {
            score -= 0.14
            flags.add("Diagram/figure required")
        }
        if (hasBroken) {
            score -= 0.18
            flags.add("Broken math/OCR symbols")
        }
        if (hasMissingOpts) {
            score -= 0.15
            flags.add("Missing MCQ options ($optionsCount/4)")
        }
        if (hasAmbigAns) {
            score -= 0.12
            flags.add("Ambiguous answer key")
        }
        if (mappingAbstained) {
            score -= 0.16
            flags.add("Unclassified chapter/topic")
        }
        if (norm.length < 30) {
            score -= 0.15
            flags.add("Short/truncated stem")
        }

        return ParseQualityReport(
            normalizedText = norm,
            hasDiagramRef = hasDiagram,
            hasBrokenMath = hasBroken,
            hasMissingOptions = hasMissingOpts,
            hasAmbiguousAnswer = hasAmbigAns,
            qualityScore = score.coerceIn(0.10, 0.99),
            flags = flags,
        )
    }

    /**
     * Evaluates a persisted [QuestionEntity] for the "Review Flagged Only" filter in
     * [com.example.ui.screens.PaperVerificationEditor].
     */
    fun flagsForQuestion(q: QuestionEntity): List<String> = buildList {
        if (q.isUnreadable) add("Marked unreadable")
        if (q.isDuplicate) add("Duplicate suspect")
        if (q.topicId.isBlank()) add("Unclassified topic")
        if (q.hasDiagramRef || detectDiagramDependency(q.questionText)) add("Requires diagram")
        if (hasBrokenMathArtifacts(q.questionText)) add("Broken math/OCR")
        val isMcq = q.questionType.contains("MCQ", ignoreCase = true) ||
            q.questionType.contains("Single", ignoreCase = true)
        if (isMcq) {
            val optCount = runCatching {
                if (q.optionsJson.isBlank()) 0 else org.json.JSONArray(q.optionsJson).length()
            }.getOrDefault(0)
            if (optCount < 4) add("Missing options ($optCount/4)")
        }
        if (q.correctAnswer.isNotBlank() &&
            !Regex("""^[A-D](?:\s*,\s*[A-D])*$|^-?\d+(?:\.\d+)?$""", RegexOption.IGNORE_CASE).matches(q.correctAnswer.trim())
        ) {
            add("Ambiguous answer")
        }
        if (q.extractionConfidence < 0.72) add("Low parse conf (${(q.extractionConfidence * 100).toInt()}%)")
        if (!q.isVerified) add("Unverified")
    }

    fun isQuestionFlagged(q: QuestionEntity): Boolean = flagsForQuestion(q).isNotEmpty()
}
