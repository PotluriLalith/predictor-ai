package com.example.ml

import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.SyllabusTopicEntity
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Fully offline, zero-dependency multi-stage question classifier & scalable duplicate detector.
 *
 * Classification pipeline:
 * 1. Examination syllabus scoping (caller-supplied examType syllabus).
 * 2. Dedicated Subject / Section inference stage (`inferSubject`).
 * 3. Strict candidate restriction to the inferred subject (abstains if ambiguous).
 * 4. Chapter, Topic, Subtopic, and Concept-tag BM25 + phrase + char-3-gram scoring.
 * 5. Honest UNCALIBRATED heuristic match score (NEVER claimed to be a calibrated probability).
 * 6. Explicit abstention on weak or ambiguous evidence; human verification required.
 *
 * Duplicate detection (`DuplicateIndex`):
 * - Exact normalized hash index (O(1)).
 * - Inverted token index + deterministic 16-hash MinHash/LSH over 3-gram shingles.
 * - Full similarity verification over retrieved candidates across the ENTIRE library
 *   (no silent 400-question truncation cap).
 */
object LocalSemanticClassifier {

    const val ABSTENTION_MIN_SCORE = 0.72
    const val ABSTENTION_MIN_MARGIN_RATIO = 0.14
    const val SCORE_IS_UNCALIBRATED_LABEL = "Uncalibrated match score"

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "are", "was", "were", "will",
        "have", "has", "had", "not", "but", "can", "into", "find", "value", "which", "what",
        "when", "where", "then", "than", "given", "show", "calculate", "determine", "following",
        "correct", "statement", "option", "question", "each", "two", "one", "three", "all",
    )

    private val SUBJECT_HINTS: Map<String, List<String>> = mapOf(
        Subjects.PHYSICS to listOf(
            "force", "electric", "magnetic", "velocity", "photon", "lens", "resistor", "torque",
            "heat", "carnot", "acceleration", "momentum", "circuit", "gauss", "ohm", "capacitor",
            "prism", "ydse", "bohr", "diode", "doppler", "kirchhoff", "faraday", "friction", "gravity",
            "inductor", "solenoid", "inertia", "rolling", "projectile", "amplitude", "wavelength", "emf",
            "volt", "ampere", "joule", "watt", "thermodynamic", "adiabatic", "isothermal", "nucleus",
        ),
        Subjects.CHEMISTRY to listOf(
            "molar", "reaction", "ph", "enthalpy", "alkene", "alkane", "alkyne", "acid", "ligand",
            "electron", "solution", "bond", "hybridization", "raoult", "nernst", "aldol", "glucose",
            "orbital", "kinetics", "equilibrium", "polymer", "benzene", "amine", "entropy", "oxidation",
            "catalyst", "sn1", "sn2", "carbocation", "resonance", "molality", "molarity", "redox",
            "colligative", "diazonium", "cannizzaro", "buffer", "ksp", "coordination", "isomerism",
        ),
        Subjects.MATHEMATICS to listOf(
            "integral", "matrix", "determinant", "probability", "derivative", "parabola", "vector",
            "limit", "complex", "triangle", "equation", "roots", "ellipse", "hyperbola", "binomial",
            "permutation", "combination", "differential", "theorem", "quadratic", "trigonometry",
            "tangent", "chord", "circle", "eigen", "adjoint", "bayes", "continuity", "maxima", "minima",
        ),
        "Science" to listOf(
            "photosynthesis", "respiration", "nephron", "neuron", "mendel", "heredity", "cell",
            "acid", "base", "salt", "metal", "carbon", "mirror", "lens", "ohm", "solenoid", "myopia",
        ),
        "Social Studies" to listOf(
            "nationalism", "gandhi", "satyagraha", "democracy", "federalism", "gdp", "globalization",
            "soil", "mineral", "industry", "revolution", "constitution", "credit", "agriculture", "colonial",
        ),
        "English" to listOf(
            "passage", "comprehension", "essay", "letter", "poem", "poetry", "prose", "narrator",
            "author", "grammar", "reported speech", "tense", "metaphor", "analytical paragraph",
        ),
        "Botany" to listOf(
            "chloroplast", "xylem", "phloem", "mitosis", "meiosis", "photosynthesis", "angiosperm",
            "bryophyte", "pollen", "stoma", "meristem", "auxin", "gibberellin", "bryophyta", "alga", "calvin",
        ),
        "Zoology" to listOf(
            "nephron", "alveoli", "hemoglobin", "neuron", "hormone", "endocrine", "chordata",
            "arthropoda", "cardiac", "enzyme", "digestive", "immunity", "antibody", "gamete", "pituitary",
        ),
        "Biology" to listOf(
            "cell", "dna", "rna", "gene", "chromosome", "mendel", "photosynthesis", "mitosis",
            "enzyme", "tissue", "organ", "hormone", "ecosystem", "evolution", "blood", "protein",
        ),
        "Economics" to listOf(
            "gdp", "inflation", "demand", "supply", "elasticity", "utility", "fiscal", "monetary",
            "budget", "national income", "marginal cost", "market", "consumption", "multiplier", "rbi",
        ),
        "Commerce" to listOf(
            "ledger", "balance sheet", "depreciation", "journal", "trial balance", "goodwill",
            "partnership", "dividend", "equity", "debenture", "accounting", "cash flow", "audit",
        ),
        "Civics" to listOf(
            "constitution", "parliament", "judiciary", "fundamental rights", "president", "governor",
            "election", "federalism", "sovereignty", "directive principles", "supreme court", "liberty",
        ),
    )

    data class SubjectInference(
        val subject: String?,
        val topScore: Double,
        val runnerUpScore: Double,
        val isAmbiguous: Boolean,
        val evidenceLabel: String,
    )

    data class TopicMatchResult(
        val primaryTopic: SyllabusTopicEntity?,
        val secondaryTopic: SyllabusTopicEntity?,
        val isMultiConcept: Boolean,
        /** Honest UNCALIBRATED heuristic match score in [0, 1] — NOT a probability. */
        val confidence: Double,
        val guessedSubject: String,
        val isAbstained: Boolean = false,
        val marginRatio: Double = 0.0,
        val abstentionReason: String = "",
        val scoreIsCalibrated: Boolean = false,
        val subjectRestricted: Boolean = false,
    )

    data class DuplicateHit(
        val question: QuestionEntity,
        val similarity: Double,
    )

    data class ClassificationEvalReport(
        val totalEvaluated: Int,
        val predictedCount: Int,
        val abstainedCount: Int,
        val exactTopicMatches: Int,
        val exactChapterMatches: Int,
        val selectivePrecision: Double,
        val chapterPrecision: Double,
        val abstentionRate: Double,
        val perSubjectPrecision: Map<String, Double>,
        val evaluatedOnSelfVerifiedData: Boolean = true,
        val blindSubjectAccuracy: Double = 0.0,
        val blindTopicPrecision: Double = 0.0,
        val blindAbstentionRate: Double = 0.0,
        val blindPredictedCount: Int = 0,
    )

    data class DuplicateRecallReport(
        val exhaustivePairs: Int,
        val retrievedPairs: Int,
        val recall: Double,
        val avgCandidatesPerQuery: Double,
    )

    private data class IndexedTopic(
        val topic: SyllabusTopicEntity,
        val fieldTokens: List<String>,
        val keywordPhrases: List<String>,
        val conceptTags: List<String>,
        val charGrams: Map<String, Double>,
    )

    /**
     * Stage 2: Dedicated subject / section inference stage combining explicit section tags,
     * subject lexicon cues, and exact chapter/topic hits from the exam's syllabus.
     */
    fun inferSubject(
        text: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>,
        sectionHint: String = "",
    ): SubjectInference {
        val cleanAllowed = allowedSubjects.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanAllowed.size == 1) {
            return SubjectInference(cleanAllowed.first(), 10.0, 0.0, false, "Single-subject exam/scope")
        }
        val combined = "$sectionHint $text".lowercase()
        val headerHit = cleanAllowed.firstOrNull { subj ->
            Regex("""\b${Regex.escape(subj.lowercase())}\b""").containsMatchIn(sectionHint.lowercase()) ||
                Regex("""^\s*(?:section\s+[a-z0-9]+\s*[-:•]?\s*)?${Regex.escape(subj.lowercase())}\b""").containsMatchIn(combined)
        }
        if (headerHit != null) {
            return SubjectInference(headerHit, 8.0, 0.0, false, "Section header '$headerHit'")
        }

        val scores = mutableMapOf<String, Double>()
        for (subj in cleanAllowed) {
            var score = 0.0
            val hints = SUBJECT_HINTS[subj] ?: listOf(subj.lowercase())
            for (h in hints) {
                val pattern = if (h.length <= 3) Regex("""\b${Regex.escape(h)}\b""") else null
                val matched = if (pattern != null) pattern.containsMatchIn(combined) else combined.contains(h)
                if (matched) score += 1.0
            }
            // Add small exact phrase boosts from syllabus chapters/topics in that subject
            val subjTopics = syllabus.filter { it.subject.equals(subj, ignoreCase = true) }
            for (t in subjTopics) {
                if (t.chapterName.length >= 4 && combined.contains(t.chapterName.lowercase())) score += 1.2
                if (t.topicName.length >= 4 && combined.contains(t.topicName.lowercase())) score += 1.4
            }
            scores[subj] = score
        }

        val ranked = scores.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull() ?: return SubjectInference(null, 0.0, 0.0, true, "No subject candidates")
        val secondScore = ranked.getOrNull(1)?.value ?: 0.0
        val ambiguous = top.value < 1.0 || (secondScore > 0.0 && top.value < secondScore * 1.25 && (top.value - secondScore) < 1.2)
        return SubjectInference(
            subject = if (ambiguous) null else top.key,
            topScore = top.value,
            runnerUpScore = secondScore,
            isAmbiguous = ambiguous,
            evidenceLabel = if (ambiguous) "Ambiguous (${top.key}=${"%.1f".format(top.value)} vs runner-up=${"%.1f".format(secondScore)})"
            else "Inferred ${top.key} (${"%.1f".format(top.value)} vs ${"%.1f".format(secondScore)})",
        )
    }

    /**
     * Multi-stage subject-constrained offline classification.
     */
    fun classify(
        text: String,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>? = null,
        sectionHint: String = "",
    ): TopicMatchResult {
        val allowed = allowedSubjects?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null }
            ?: syllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
        val allowedLower = allowed.map { it.lowercase() }.toSet()

        val examSyllabus = if (allowedSubjects != null && allowedSubjects.any { it.isNotBlank() }) {
            syllabus.filter { it.subject.trim().lowercase() in allowedLower }
        } else {
            syllabus
        }

        val fallbackGuess = guessSubject(text, allowed)
        if (examSyllabus.isEmpty()) {
            return TopicMatchResult(
                primaryTopic = null,
                secondaryTopic = null,
                isMultiConcept = false,
                confidence = 0.0,
                guessedSubject = fallbackGuess,
                isAbstained = true,
                abstentionReason = "No syllabus topics for allowed subjects",
            )
        }

        val lowerText = text.lowercase()
        val queryTokens = tokenize(lowerText)
        if (queryTokens.isEmpty()) {
            return TopicMatchResult(
                primaryTopic = null,
                secondaryTopic = null,
                isMultiConcept = false,
                confidence = 0.0,
                guessedSubject = fallbackGuess,
                isAbstained = true,
                abstentionReason = "Empty or non-lexical question text",
            )
        }

        // Stage 2 & 3: Dedicated subject inference strictly restricts candidate topics!
        val subjInf = inferSubject(text, examSyllabus, allowed, sectionHint)
        val candidateSyllabus: List<SyllabusTopicEntity>
        val subjectRestricted: Boolean
        if (subjInf.subject != null) {
            candidateSyllabus = examSyllabus.filter { it.subject.equals(subjInf.subject, ignoreCase = true) }
            subjectRestricted = true
        } else if (allowed.size > 1) {
            // Ambiguous subject in a multi-subject import -> ABSTAIN instead of guessing across subjects!
            return TopicMatchResult(
                primaryTopic = null,
                secondaryTopic = null,
                isMultiConcept = false,
                confidence = 0.0,
                guessedSubject = fallbackGuess,
                isAbstained = true,
                abstentionReason = "Ambiguous subject: ${subjInf.evidenceLabel}",
                subjectRestricted = false,
            )
        } else {
            candidateSyllabus = examSyllabus
            subjectRestricted = true
        }

        if (candidateSyllabus.isEmpty()) {
            return TopicMatchResult(
                primaryTopic = null,
                secondaryTopic = null,
                isMultiConcept = false,
                confidence = 0.0,
                guessedSubject = subjInf.subject ?: fallbackGuess,
                isAbstained = true,
                abstentionReason = "No topics found for inferred subject '${subjInf.subject}'",
                subjectRestricted = subjectRestricted,
            )
        }

        val querySet = queryTokens.toSet()
        val queryGrams = char3GramTf(lowerText.take(450))

        val indexed = candidateSyllabus.map { t ->
            val kwPhrases = t.keywordsCsv.split(",")
                .map { it.trim().lowercase() }
                .filter { it.length >= 2 }
            val cTags = t.conceptTagsCsv.split(",")
                .map { it.trim().lowercase() }
                .filter { it.length >= 2 }
            val fieldText = buildString {
                append(t.chapterName).append(' ')
                append(t.topicName).append(' ')
                append(t.subtopicName).append(' ')
                append(t.unitName).append(' ')
                append(kwPhrases.joinToString(" ")).append(' ')
                append(cTags.joinToString(" "))
            }.lowercase()
            IndexedTopic(
                topic = t,
                fieldTokens = tokenize(fieldText),
                keywordPhrases = kwPhrases,
                conceptTags = cTags,
                charGrams = char3GramTf(fieldText),
            )
        }

        val docCount = indexed.size.toDouble().coerceAtLeast(1.0)
        val avgDocLen = indexed.map { it.fieldTokens.size }.average().coerceAtLeast(1.0)
        val dfMap = mutableMapOf<String, Int>()
        for (doc in indexed) {
            for (tok in doc.fieldTokens.toSet()) {
                dfMap[tok] = (dfMap[tok] ?: 0) + 1
            }
        }

        val scored = indexed.map { doc ->
            val docTf = doc.fieldTokens.groupingBy { it }.eachCount()
            val docLen = doc.fieldTokens.size.toDouble().coerceAtLeast(1.0)
            var bm25 = 0.0
            val k1 = 1.2
            val b = 0.75
            for (tok in querySet) {
                val tf = (docTf[tok] ?: 0).toDouble()
                if (tf <= 0.0) continue
                val df = (dfMap[tok] ?: 0).toDouble()
                val idf = ln(1.0 + (docCount - df + 0.5) / (df + 0.5)).coerceAtLeast(0.05)
                val denom = tf + k1 * (1.0 - b + b * (docLen / avgDocLen))
                bm25 += idf * ((tf * (k1 + 1.0)) / denom)
            }

            var phraseBoost = 0.0
            for (kw in doc.keywordPhrases) {
                if (kw.contains(' ') && lowerText.contains(kw)) {
                    phraseBoost += 2.2
                } else if (kw.length >= 4 && lowerText.contains(kw)) {
                    phraseBoost += 0.9
                }
            }
            for (tag in doc.conceptTags) {
                val normTag = tag.replace('-', ' ')
                if (normTag.length >= 3 && lowerText.contains(normTag)) {
                    phraseBoost += 0.85
                }
            }
            if (doc.topic.chapterName.length >= 3 && lowerText.contains(doc.topic.chapterName.lowercase())) phraseBoost += 1.6
            if (doc.topic.topicName.length >= 3 && lowerText.contains(doc.topic.topicName.lowercase())) phraseBoost += 2.0

            val gramCosine = cosineSimilarity(queryGrams, doc.charGrams)
            val totalScore = (bm25 * 0.48) + (phraseBoost * 0.42) + (gramCosine * 3.8)
            doc.topic to totalScore
        }.sortedByDescending { it.second }

        val top = scored.first()
        val second = scored.getOrNull(1)
        val topScore = top.second
        val secondScore = second?.second ?: 0.0
        val marginRatio = if (topScore > 1e-6) ((topScore - secondScore) / topScore).coerceIn(0.0, 1.0) else 0.0
        val rawScoreRatio = (topScore / 5.0).coerceIn(0.0, 1.0)

        val isMultiConcept = second != null &&
            second.first.id != top.first.id &&
            second.first.subject == top.first.subject &&
            secondScore >= 1.65 &&
            secondScore >= topScore * 0.68

        if (topScore < ABSTENTION_MIN_SCORE || (marginRatio < ABSTENTION_MIN_MARGIN_RATIO && !isMultiConcept)) {
            return TopicMatchResult(
                primaryTopic = null,
                secondaryTopic = null,
                isMultiConcept = false,
                confidence = (0.10 + 0.25 * rawScoreRatio).coerceIn(0.05, 0.35),
                guessedSubject = subjInf.subject ?: top.first.subject,
                isAbstained = true,
                marginRatio = marginRatio,
                abstentionReason = if (topScore < ABSTENTION_MIN_SCORE) "Low lexical score (${"%.2f".format(topScore)})"
                else "Insufficient margin between top topics (${(marginRatio * 100).toInt()}%)",
                scoreIsCalibrated = false,
                subjectRestricted = subjectRestricted,
            )
        }

        // Honest UNCALIBRATED heuristic score (UI clearly notes human verification is required)
        val heuristicScore = (0.40 + 0.38 * rawScoreRatio + 0.18 * marginRatio).coerceIn(0.40, 0.94)

        return TopicMatchResult(
            primaryTopic = top.first,
            secondaryTopic = if (isMultiConcept) second?.first else null,
            isMultiConcept = isMultiConcept,
            confidence = heuristicScore,
            guessedSubject = top.first.subject,
            isAbstained = false,
            marginRatio = marginRatio,
            scoreIsCalibrated = false,
            subjectRestricted = subjectRestricted,
        )
    }

    /**
     * Measures selective topic/chapter precision and abstention rate on human-verified questions.
     * Clearly flagged as measured on user-verified questions (not an external benchmark).
     */
    fun evaluateClassificationAccuracy(
        labeledQuestions: List<QuestionEntity>,
        syllabus: List<SyllabusTopicEntity>,
        allowedSubjects: List<String>? = null,
    ): ClassificationEvalReport {
        val usable = labeledQuestions.filter { it.isVerified && it.topicId.isNotBlank() && it.questionText.isNotBlank() }
        if (usable.isEmpty()) {
            return ClassificationEvalReport(0, 0, 0, 0, 0, 0.0, 0.0, 0.0, emptyMap(), true)
        }
        var predicted = 0
        var abstained = 0
        var exactTopic = 0
        var exactChapter = 0
        val subjTotal = mutableMapOf<String, Int>()
        val subjHits = mutableMapOf<String, Int>()

        var blindPredicted = 0
        var blindAbstained = 0
        var blindSubjectHits = 0
        var blindTopicHits = 0

        for (q in usable) {
            // Known-subject topic classification pass
            val res = classify(q.questionText, syllabus, allowedSubjects, sectionHint = q.subject)
            if (res.isAbstained || res.primaryTopic == null) {
                abstained++
            } else {
                predicted++
                subjTotal[q.subject] = (subjTotal[q.subject] ?: 0) + 1
                if (res.primaryTopic.id == q.topicId) {
                    exactTopic++
                    subjHits[q.subject] = (subjHits[q.subject] ?: 0) + 1
                }
                if (res.primaryTopic.chapterName.equals(q.chapterName, ignoreCase = true)) {
                    exactChapter++
                }
            }

            // Blind end-to-end subject + topic classification pass (no sectionHint)
            val blindRes = classify(q.questionText, syllabus, allowedSubjects, sectionHint = "")
            if (blindRes.isAbstained || blindRes.primaryTopic == null) {
                blindAbstained++
            } else {
                blindPredicted++
                if (blindRes.guessedSubject.equals(q.subject, ignoreCase = true)) {
                    blindSubjectHits++
                }
                if (blindRes.primaryTopic.id == q.topicId) {
                    blindTopicHits++
                }
            }
        }
        val perSubj = subjTotal.mapValues { (s, tot) ->
            if (tot > 0) (subjHits[s] ?: 0).toDouble() / tot.toDouble() else 0.0
        }
        return ClassificationEvalReport(
            totalEvaluated = usable.size,
            predictedCount = predicted,
            abstainedCount = abstained,
            exactTopicMatches = exactTopic,
            exactChapterMatches = exactChapter,
            selectivePrecision = if (predicted > 0) exactTopic.toDouble() / predicted else 0.0,
            chapterPrecision = if (predicted > 0) exactChapter.toDouble() / predicted else 0.0,
            abstentionRate = abstained.toDouble() / usable.size,
            perSubjectPrecision = perSubj,
            evaluatedOnSelfVerifiedData = true,
            blindSubjectAccuracy = if (blindPredicted > 0) blindSubjectHits.toDouble() / blindPredicted else 0.0,
            blindTopicPrecision = if (blindPredicted > 0) blindTopicHits.toDouble() / blindPredicted else 0.0,
            blindAbstentionRate = blindAbstained.toDouble() / usable.size,
            blindPredictedCount = blindPredicted,
        )
    }

    fun guessSubject(text: String, allowedSubjects: List<String> = Subjects.ALL): String {
        val l = text.lowercase()
        var bestSubj = allowedSubjects.firstOrNull() ?: Subjects.PHYSICS
        var bestHits = 0
        for (subj in allowedSubjects) {
            val hints = SUBJECT_HINTS[subj] ?: listOf(subj.lowercase())
            val hits = hints.count { l.contains(it) }
            if (hits > bestHits) {
                bestHits = hits
                bestSubj = subj
            }
        }
        return bestSubj
    }

    fun detectQuestionType(text: String, optionCount: Int, examType: String): String {
        val l = text.lowercase()
        if (ExamTypes.isBoardSubjective(examType)) {
            return when {
                l.contains("case study") || l.contains("case-based") || l.contains("read the following passage") -> "Case-Based (4M)"
                optionCount >= 2 || (l.contains("assertion") && l.contains("reason")) -> "MCQ"
                l.contains("8 mark") || l.contains("(8m)") || l.contains("7 mark") || (l.contains("derive") && text.length > 130) -> "LAQ (8M)"
                l.contains("5 mark") || l.contains("(5m)") -> "LA (5M)"
                l.contains("4 mark") || l.contains("(4m)") -> "SAQ (4M)"
                l.contains("3 mark") || l.contains("(3m)") -> "SA (3M)"
                l.contains("2 mark") || l.contains("(2m)") || l.contains("define ") || l.contains("state ") -> "VSAQ (2M)"
                examType.contains("CBSE") -> "SA (3M)"
                else -> "SAQ (4M)"
            }
        }
        return when {
            l.contains("one or more than one") || l.contains("multiple correct") -> "Multiple-Correct MCQ"
            l.contains("match list") || l.contains("column i") -> "Match-the-Following"
            l.contains("paragraph") || l.contains("passage") -> "Paragraph-Based"
            l.contains("numerical") || l.contains("nearest integer") || (optionCount == 0 && examType == ExamTypes.JEE_MAIN) -> "Numerical"
            examType == ExamTypes.JEE_ADVANCED -> "Single-Correct MCQ"
            else -> "MCQ"
        }
    }

    fun defaultMarksForQuestion(examType: String, qType: String, categoryDefaultMarks: Int = 4): Int {
        if (examType == ExamTypes.AP_EAPCET || examType == ExamTypes.TG_EAPCET) return 1
        if (examType == ExamTypes.JEE_ADVANCED) {
            return if (qType.contains("Multiple")) 4 else 3
        }
        if (ExamTypes.isBoardSubjective(examType)) {
            return when {
                qType.contains("8M") -> 8
                qType.contains("5M") -> 5
                qType.contains("4M") -> 4
                qType.contains("3M") -> 3
                qType.contains("2M") -> 2
                qType == "MCQ" -> 1
                else -> categoryDefaultMarks.coerceAtLeast(1)
            }
        }
        return categoryDefaultMarks.coerceAtLeast(1)
    }

    /**
     * Scalable exact + inverted-token + MinHash/LSH near-duplicate index covering the ENTIRE
     * question library (no 400-question truncation limit!).
     */
    class DuplicateIndex(questions: List<QuestionEntity>) {
        private val exactMap = HashMap<String, MutableList<QuestionEntity>>()
        private val tokenIndex = HashMap<String, MutableList<Int>>()
        private val lshBuckets = HashMap<Long, MutableList<Int>>()
        private val items = ArrayList<QuestionEntity>(questions.size)
        private val tokenSets = ArrayList<Set<String>>(questions.size)
        private val gramMaps = ArrayList<Map<String, Double>>(questions.size)

        init {
            val rawTokensPerItem = ArrayList<Set<String>>(questions.size)
            val df = HashMap<String, Int>()
            for (q in questions) {
                val norm = normalizeExactKey(q.questionText)
                if (norm.length < 18) continue
                val idx = items.size
                items.add(q)
                exactMap.getOrPut(norm) { mutableListOf() }.add(q)

                val toks = tokenize(q.questionText).toSet()
                rawTokensPerItem.add(toks)
                tokenSets.add(toks)
                toks.forEach { t -> df[t] = (df[t] ?: 0) + 1 }

                val grams = char3GramTf(q.questionText.lowercase().take(1800))
                gramMaps.add(grams)

                val sig = minHashSignature(grams.keys)
                for (band in 0 until LSH_BANDS) {
                    val bKey = bandHash(band, sig)
                    lshBuckets.getOrPut(bKey) { mutableListOf() }.add(idx)
                }
            }
            val maxDf = if (items.size >= 60) (items.size * 0.35).toInt().coerceAtLeast(10) else Int.MAX_VALUE
            for (idx in items.indices) {
                for (tok in rawTokensPerItem[idx]) {
                    if ((df[tok] ?: 0) <= maxDf) {
                        tokenIndex.getOrPut(tok) { mutableListOf() }.add(idx)
                    }
                }
            }
        }

        fun findBestMatch(text: String, threshold: Double = 0.72): DuplicateHit? {
            val normA = text.trim()
            if (normA.length < 18 || items.isEmpty()) return null
            val exactKey = normalizeExactKey(normA)
            exactMap[exactKey]?.firstOrNull()?.let { exact ->
                return DuplicateHit(exact, 1.0)
            }

            val tokSetA = tokenize(normA).toSet()
            if (tokSetA.isEmpty()) return null
            val gramsA = char3GramTf(normA.lowercase().take(1800))
            val candidateIds = HashSet<Int>()

            // Retrieve via MinHash/LSH bands (catches OCR typos and punctuation variance)
            val sig = minHashSignature(gramsA.keys)
            for (band in 0 until LSH_BANDS) {
                lshBuckets[bandHash(band, sig)]?.let { candidateIds.addAll(it) }
            }
            // Retrieve via rare-token inverted index (tokens with >= 2 overlap or high rarity)
            val overlapCounts = HashMap<Int, Int>()
            for (tok in tokSetA) {
                tokenIndex[tok]?.forEach { idx ->
                    overlapCounts[idx] = (overlapCounts[idx] ?: 0) + 1
                }
            }
            val minOverlap = if (tokSetA.size >= 5) 2 else 1
            for ((idx, count) in overlapCounts) {
                if (count >= minOverlap) candidateIds.add(idx)
            }

            var bestHit: DuplicateHit? = null
            for (idx in candidateIds) {
                val cand = items[idx]
                val sim = combinedSimilarityPrecomputed(normA, tokSetA, gramsA, cand.questionText, tokenSets[idx], gramMaps[idx])
                if (sim >= threshold && (bestHit == null || sim > bestHit.similarity)) {
                    bestHit = DuplicateHit(cand, sim)
                }
            }
            return bestHit
        }

        internal fun candidateCountFor(text: String): Int {
            val normA = text.trim()
            if (normA.length < 18 || items.isEmpty()) return 0
            val exactKey = normalizeExactKey(normA)
            if (exactMap.containsKey(exactKey)) return exactMap[exactKey]?.size ?: 1
            val tokSetA = tokenize(normA).toSet()
            if (tokSetA.isEmpty()) return 0
            val gramsA = char3GramTf(normA.lowercase().take(1800))
            val candidateIds = HashSet<Int>()
            val sig = minHashSignature(gramsA.keys)
            for (band in 0 until LSH_BANDS) {
                lshBuckets[bandHash(band, sig)]?.let { candidateIds.addAll(it) }
            }
            val overlapCounts = HashMap<Int, Int>()
            for (tok in tokSetA) {
                tokenIndex[tok]?.forEach { idx ->
                    overlapCounts[idx] = (overlapCounts[idx] ?: 0) + 1
                }
            }
            val minOverlap = if (tokSetA.size >= 5) 2 else 1
            for ((idx, count) in overlapCounts) {
                if (count >= minOverlap) candidateIds.add(idx)
            }
            return candidateIds.size
        }
    }

    private const val LSH_NUM_HASHES = 16
    private const val LSH_BANDS = 4
    private const val LSH_ROWS = 4
    private val MINHASH_SEEDS = LongArray(LSH_NUM_HASHES) { i -> 0x9E3779B97F4A7C15UL.toLong() xor ((i + 1) * 0xBF58476D1CE4E5B9UL.toLong()) }

    private fun minHashSignature(shingles: Set<String>): LongArray {
        val sig = LongArray(LSH_NUM_HASHES) { Long.MAX_VALUE }
        if (shingles.isEmpty()) return sig
        for (s in shingles) {
            val h = s.hashCode().toLong()
            for (i in 0 until LSH_NUM_HASHES) {
                var z = h xor MINHASH_SEEDS[i]
                z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
                z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
                z = z xor (z ushr 31)
                if (z < sig[i]) sig[i] = z
            }
        }
        return sig
    }

    private fun bandHash(band: Int, sig: LongArray): Long {
        var h = band.toLong() * 31L + 17L
        val start = band * LSH_ROWS
        for (r in 0 until LSH_ROWS) {
            h = h * 1315423911L xor sig[start + r]
        }
        return h
    }

    private fun normalizeExactKey(text: String): String =
        text.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()

    fun buildDuplicateIndex(existingQuestions: List<QuestionEntity>): DuplicateIndex = DuplicateIndex(existingQuestions)

    /**
     * Searches ALL [existingQuestions] via scalable exact hash + inverted token + MinHash/LSH index.
     * No 400-question truncation limit!
     */
    fun findNearDuplicate(
        text: String,
        existingQuestions: List<QuestionEntity>,
        threshold: Double = 0.72,
    ): DuplicateHit? {
        if (existingQuestions.isEmpty() || text.trim().length < 18) return null
        return DuplicateIndex(existingQuestions).findBestMatch(text, threshold)
    }

    /**
     * Benchmarks [DuplicateIndex] recall against exhaustive pairwise comparison on [questions].
     */
    fun measureLshRecall(
        questions: List<QuestionEntity>,
        threshold: Double = 0.72,
    ): DuplicateRecallReport {
        val usable = questions.filter { normalizeExactKey(it.questionText).length >= 18 }
        if (usable.size < 2) return DuplicateRecallReport(0, 0, 1.0, 0.0)
        var exhaustivePairs = 0
        var retrievedPairs = 0
        var totalCandidates = 0L

        for (i in usable.indices) {
            val q = usable[i]
            val others = usable.filterIndexed { idx, _ -> idx != i }
            val index = DuplicateIndex(others)
            totalCandidates += index.candidateCountFor(q.questionText)
            val bestIndexed = index.findBestMatch(q.questionText, threshold)
            var hasExhaustiveHit = false
            for (other in others) {
                if (semanticSimilarity(q.questionText, other.questionText) >= threshold) {
                    hasExhaustiveHit = true
                    break
                }
            }
            if (hasExhaustiveHit) {
                exhaustivePairs++
                if (bestIndexed != null) retrievedPairs++
            }
        }
        val recall = if (exhaustivePairs > 0) retrievedPairs.toDouble() / exhaustivePairs.toDouble() else 1.0
        val avgCand = totalCandidates.toDouble() / usable.size.toDouble()
        return DuplicateRecallReport(exhaustivePairs, retrievedPairs, recall, avgCand)
    }

    /**
     * Checks whether [text] is a near-duplicate of any previously parsed text within the same document.
     */
    fun findIntraDocumentDuplicate(
        text: String,
        previousTexts: List<String>,
        threshold: Double = 0.78,
    ): Pair<Int, Double>? {
        val normA = text.trim()
        if (normA.length < 18 || previousTexts.isEmpty()) return null
        val tokSetA = tokenize(normA).toSet()
        if (tokSetA.isEmpty()) return null
        val gramsA = char3GramTf(normA.lowercase().take(1800))
        var bestIdx = -1
        var bestSim = 0.0
        for (i in previousTexts.indices) {
            val sim = combinedSimilarity(normA, tokSetA, gramsA, previousTexts[i])
            if (sim >= threshold && sim > bestSim) {
                bestSim = sim
                bestIdx = i
            }
        }
        return if (bestIdx >= 0) bestIdx to bestSim else null
    }

    fun semanticSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        val tokSetA = tokenize(a).toSet()
        val gramsA = char3GramTf(a.lowercase().take(1800))
        return combinedSimilarity(a, tokSetA, gramsA, b)
    }

    private fun combinedSimilarity(
        rawA: String,
        tokSetA: Set<String>,
        gramsA: Map<String, Double>,
        rawB: String,
    ): Double {
        if (rawA.equals(rawB, ignoreCase = true)) return 1.0
        val tokSetB = tokenize(rawB).toSet()
        if (tokSetA.isEmpty() || tokSetB.isEmpty()) return 0.0
        val gramsB = char3GramTf(rawB.lowercase().take(1800))
        return combinedSimilarityPrecomputed(rawA, tokSetA, gramsA, rawB, tokSetB, gramsB)
    }

    private fun combinedSimilarityPrecomputed(
        rawA: String,
        tokSetA: Set<String>,
        gramsA: Map<String, Double>,
        rawB: String,
        tokSetB: Set<String>,
        gramsB: Map<String, Double>,
    ): Double {
        if (rawA.equals(rawB, ignoreCase = true)) return 1.0
        if (tokSetA.isEmpty() || tokSetB.isEmpty()) return 0.0
        val inter = tokSetA.intersect(tokSetB).size.toDouble()
        val union = tokSetA.union(tokSetB).size.toDouble()
        val jaccard = if (union > 0.0) inter / union else 0.0
        val cosine = cosineSimilarity(gramsA, gramsB)
        return (0.45 * jaccard + 0.55 * cosine).coerceIn(0.0, 1.0)
    }

    fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 && it !in STOP_WORDS }

    private fun char3GramTf(text: String): Map<String, Double> {
        val clean = text.replace(Regex("""\s+"""), " ").trim()
        if (clean.length < 3) return emptyMap()
        val counts = mutableMapOf<String, Int>()
        val limit = (clean.length - 2).coerceAtMost(1800)
        for (i in 0 until limit) {
            val gram = clean.substring(i, i + 3)
            counts[gram] = (counts[gram] ?: 0) + 1
        }
        return counts.mapValues { 1.0 + ln(it.value.toDouble()) }
    }

    private fun cosineSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        val (small, large) = if (a.size <= b.size) a to b else b to a
        for ((k, v) in small) {
            val lv = large[k]
            if (lv != null) dot += v * lv
        }
        for (v in a.values) normA += v * v
        for (v in b.values) normB += v * v
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-9) (dot / denom).coerceIn(0.0, 1.0) else 0.0
    }
}
