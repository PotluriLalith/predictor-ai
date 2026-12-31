package com.example.ml

import com.example.data.db.ExamCategoryEntity
import com.example.data.db.ExamTypes
import com.example.data.db.GeneratedPaperEntity
import com.example.data.db.GeneratedQuestionEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.TopicPredictionEntity
import com.example.data.db.UploadedPaperEntity
import org.json.JSONArray
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Exam-specific retrieval-augmented practice paper generator.
 *
 * Uses each examination's independent blueprint, subjects, section-grouped structure
 * (e.g., Sec A MCQs followed by Sec B Numericals rather than alternating formats), marking scheme,
 * and negative marking rules. Only `isVerified && !isUnreadable && !isDuplicate` historical
 * questions are cited as references.
 */
object PaperGenerator {

    fun disclaimerFor(examType: String): String =
        "TEMPLATE-GENERATED PRACTICE PAPER — NOT AN OFFICIAL ${ExamTypes.displayName(examType).uppercase()} QUESTION PAPER. Topics without verified templates appear as Revision Prompts with no auto-key."

    // Kept for backward compatibility
    const val DISCLAIMER = "TEMPLATE-GENERATED PRACTICE PAPER — NOT AN OFFICIAL EXAM QUESTION PAPER."

    fun generatePaper(
        examType: String,
        targetYear: Int,
        targetSession: String,
        subjectScope: String, // "All" or any exam subject
        difficultyPreference: String, // "Balanced", "Moderate", "Challenging"
        questionCount: Int,
        syllabusVersion: String,
        topicPredictions: List<TopicPredictionEntity>,
        historicalQuestions: List<QuestionEntity>,
        category: ExamCategoryEntity? = null,
        seed: Long = System.currentTimeMillis(),
    ): Pair<GeneratedPaperEntity, List<GeneratedQuestionEntity>> {
        val rng = Random(seed)
        val examSubjects = category?.subjectList()
            ?: topicPredictions.map { it.subject }.distinct().ifEmpty { Subjects.ALL }

        val activePreds = topicPredictions
            .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
            .filter { subjectScope == "All" || it.subject == subjectScope }
            .sortedByDescending { it.appearanceProbability }

        val verifiedHistory = historicalQuestions.filter {
            it.isVerified && !it.isUnreadable && !it.isDuplicate
        }

        // Observed numerical fraction per subject from verified history
        val observedNumericalRatioBySubject: Map<String, Double> = verifiedHistory
            .groupBy { it.subject }
            .mapNotNull { (subj, qs) ->
                if (qs.size >= 10) {
                    subj to (qs.count { it.questionType.contains("Numerical", ignoreCase = true) }.toDouble() / qs.size.toDouble())
                } else null
            }.toMap()
        val observedNumericalRatio: Double? = if (verifiedHistory.size >= 15) {
            verifiedHistory.count { it.questionType.contains("Numerical", ignoreCase = true) }
                .toDouble() / verifiedHistory.size.toDouble()
        } else null

        val targetSubjects = if (subjectScope == "All") examSubjects else listOf(subjectScope)
        val selectedTopics = mutableListOf<TopicPredictionEntity>()
        val usedTopicCounts = mutableMapOf<String, Int>()

        // EAPCET Engineering uses 50% Math / 25% Physics / 25% Chemistry allocation when All subjects chosen
        val isEapcet = examType == ExamTypes.AP_EAPCET || examType == ExamTypes.TG_EAPCET
        if (isEapcet && subjectScope == "All" && targetSubjects.contains(Subjects.MATHEMATICS)) {
            val mathTarget = (questionCount * 0.50).roundToInt().coerceAtLeast(1)
            val otherCount = ((questionCount - mathTarget) / maxOf(1, targetSubjects.size - 1)).coerceAtLeast(1)
            targetSubjects.forEach { subj ->
                val quota = if (subj == Subjects.MATHEMATICS) mathTarget else otherCount
                val pool = activePreds.filter { it.subject == subj }
                selectedTopics.addAll(selectTopicsConstrained(pool, quota, usedTopicCounts))
            }
        } else {
            val basePerSubject = questionCount / targetSubjects.size.coerceAtLeast(1)
            val remainder = questionCount % targetSubjects.size.coerceAtLeast(1)
            targetSubjects.forEachIndexed { idx, subj ->
                val quota = (basePerSubject + if (idx < remainder) 1 else 0).coerceAtLeast(0)
                if (quota <= 0) return@forEachIndexed
                val pool = activePreds.filter { it.subject == subj }
                selectedTopics.addAll(selectTopicsConstrained(pool, quota, usedTopicCounts))
            }
        }
        if (selectedTopics.size < questionCount && activePreds.isNotEmpty()) {
            selectedTopics.addAll(
                selectTopicsConstrained(activePreds, questionCount - selectedTopics.size, usedTopicCounts)
            )
        }
        val finalTopicsRaw = selectedTopics.take(questionCount)
        val subjectOrder = targetSubjects.withIndex().associate { it.value to it.index }
        val finalTopics = if (examType == ExamTypes.JEE_MAIN) {
            // Keep subjects strictly contiguous so per-subject slotSpecs align 1:1 with finalTopics indices even after backfill.
            finalTopicsRaw.sortedBy { subjectOrder[it.subject] ?: Int.MAX_VALUE }
        } else {
            finalTopicsRaw
        }

        val blueprintLabel = when (examType) {
            ExamTypes.JEE_MAIN -> "JEE Main Blueprint • Sec A MCQ (+4/−1), Sec B Numerical (+4/−1)"
            ExamTypes.JEE_ADVANCED -> "JEE Advanced Blueprint • Sec A Single (+3/−1), Sec B Multi (+4/−2), Sec C Numerical (+3/0)"
            ExamTypes.AP_EAPCET -> "AP EAPCET Blueprint • 100% MCQ (+1 / 0, No Negative Marking)"
            ExamTypes.TG_EAPCET -> "TG EAPCET Blueprint • 100% MCQ (+1 / 0, No Negative Marking)"
            ExamTypes.AP_INTER_1, ExamTypes.AP_INTER_2 -> "BIEAP Inter Board • Sec A VSAQ (2M), Sec B SAQ (4M), Sec C LAQ (8M)"
            ExamTypes.TG_INTER_1, ExamTypes.TG_INTER_2 -> "TGBIE Inter Board • Sec A VSAQ (2M), Sec B SAQ (4M), Sec C LAQ (8M)"
            ExamTypes.CBSE_10 -> "CBSE Class 10 Board • Sec A MCQ (1M), B VSA (2M), C SA (3M), D Case (4M), E LA (5M)"
            ExamTypes.CBSE_12 -> "CBSE Class 12 Board • Sec A MCQ (1M), B VSA (2M), C SA (3M), D Case (4M), E LA (5M)"
            else -> category?.paperPatternLabel ?: "${ExamTypes.displayName(examType)} Custom Blueprint"
        }

        val paper = GeneratedPaperEntity(
            examType = examType,
            targetYear = targetYear,
            targetSession = targetSession,
            subjectScope = subjectScope,
            difficultyPreference = difficultyPreference,
            questionCount = finalTopics.size,
            blueprintLabel = blueprintLabel,
            syllabusVersion = syllabusVersion,
            disclaimer = disclaimerFor(examType),
        )

        val defaultMarks = category?.defaultMarksPerQuestion ?: 4
        val defaultNeg = category?.negativeMarksPerWrong ?: 0

        val slotSpecs = if (examType == ExamTypes.JEE_MAIN && finalTopics.isNotEmpty()) {
            // finalTopics is already sorted contiguously by subjectOrder above, so flatMap aligns 1:1 with finalTopics indices.
            val groupedOrder = LinkedHashMap<String, MutableList<TopicPredictionEntity>>()
            for (tp in finalTopics) {
                groupedOrder.getOrPut(tp.subject) { mutableListOf() }.add(tp)
            }
            groupedOrder.entries.flatMap { (subj, topicsInSubj) ->
                buildSectionGroupedSlots(
                    examType = examType,
                    totalCount = topicsInSubj.size,
                    defaultMarks = defaultMarks,
                    defaultNeg = defaultNeg,
                    observedNumericalRatio = observedNumericalRatioBySubject[subj] ?: observedNumericalRatio,
                )
            }
        } else {
            buildSectionGroupedSlots(
                examType = examType,
                totalCount = finalTopics.size,
                defaultMarks = defaultMarks,
                defaultNeg = defaultNeg,
                observedNumericalRatio = observedNumericalRatio,
            )
        }

        val generatedQuestions = finalTopics.mapIndexed { idx, pred ->
            val qNum = idx + 1
            val (qType, marks, negMarks) = slotSpecs.getOrElse(idx) {
                Triple("MCQ", defaultMarks.coerceAtLeast(1), defaultNeg.coerceAtLeast(0))
            }
            val isAdv = examType == ExamTypes.JEE_ADVANCED

            val diff = when (difficultyPreference) {
                "Challenging" -> if (idx % 3 == 0) "Moderate" else "Difficult"
                "Moderate" -> if (idx % 4 == 0) "Easy" else "Moderate"
                else -> pred.dominantDifficulty.ifBlank { if (isAdv) "Difficult" else "Moderate" }
            }

            // ONLY verified, readable, non-duplicate historical questions may be cited!
            val refQuestions = verifiedHistory
                .filter { it.topicId == pred.topicId }
                .take(3)
            val refCitations = if (refQuestions.isNotEmpty()) {
                refQuestions.joinToString(" • ") { it.sourceReference.ifBlank { "Q${it.questionNumber}" } }
            } else {
                "Syllabus prior (${pred.chapterName})"
            }

            val problem = buildProblemForFormat(
                pred = pred,
                qType = qType,
                examType = examType,
                isAdv = isAdv,
                rng = rng,
                variantIdx = qNum,
            )

            GeneratedQuestionEntity(
                paperId = 0L,
                questionNumber = qNum,
                subject = pred.subject,
                chapterName = pred.chapterName,
                topicId = pred.topicId,
                topicName = pred.topicName,
                questionType = problem.effectiveQuestionType,
                archetype = if (problem.effectiveQuestionType.startsWith("Revision Prompt")) {
                    "Self-Check Prompt"
                } else if (ExamTypes.isBoardSubjective(examType) && !qType.equals("MCQ", true)) {
                    qType
                } else {
                    pred.dominantArchetype
                },
                difficulty = diff,
                marks = marks,
                negativeMarks = negMarks,
                questionText = problem.stem,
                optionsJson = if (problem.options.isEmpty()) "" else JSONArray(problem.options).toString(),
                correctAnswer = problem.answer,
                solution = problem.solution,
                supportingProbability = pred.appearanceProbability,
                confidenceLabel = pred.confidenceLabel,
                historicalEvidence = "Appeared in ${pred.sampleOccurrences} Qs (${(pred.historicalRate * 100).roundToInt()}% historical, ${pred.trendLabel}).",
                sourcePaperRefs = refCitations,
                originLabel = problem.originLabel,
            )
        }

        val validation = validateBlueprintTotals(examType, generatedQuestions, category)
        val finalPaper = if (!validation.isValid) {
            paper.copy(disclaimer = "${paper.disclaimer} ${validation.note}")
        } else {
            paper
        }
        return finalPaper to generatedQuestions
    }

    data class GenerationProgress(
        val completedSlots: Int,
        val totalSlots: Int,
        val currentSubject: String,
        val isCancelled: Boolean = false,
    )

    /**
     * Generates an evidence-backed practice paper and, when [useGemmaMode] is true AND a
     * compatible Gemma `.litertlm` model is staged on a 6 GB+ RAM device, invokes the real
     * on-device LiteRT-LM runtime via [LocalLlmManager] to create grounded numerical/phrasing
     * variations for blueprint slots. Supports live progress reporting and cooperative cancellation
     * (remaining slots keep their Grounded Blueprint stems safely).
     */
    suspend fun generatePaperWithLocalGemma(
        context: android.content.Context?,
        useGemmaMode: Boolean,
        examType: String,
        targetYear: Int,
        targetSession: String,
        subjectScope: String,
        difficultyPreference: String,
        questionCount: Int,
        syllabusVersion: String,
        topicPredictions: List<TopicPredictionEntity>,
        historicalQuestions: List<QuestionEntity>,
        category: ExamCategoryEntity? = null,
        maxGemmaSlots: Int = questionCount,
        cancelFlag: java.util.concurrent.atomic.AtomicBoolean? = null,
        onProgress: (GenerationProgress) -> Unit = {},
    ): Triple<GeneratedPaperEntity, List<GeneratedQuestionEntity>, Int> {
        val (paper, rawQuestions) = generatePaper(
            examType = examType,
            targetYear = targetYear,
            targetSession = targetSession,
            subjectScope = subjectScope,
            difficultyPreference = difficultyPreference,
            questionCount = questionCount,
            syllabusVersion = syllabusVersion,
            topicPredictions = topicPredictions,
            historicalQuestions = historicalQuestions,
            category = category,
        )
        val total = rawQuestions.size
        if (!useGemmaMode || context == null) {
            onProgress(GenerationProgress(total, total, subjectScope, isCancelled = false))
            return Triple(paper, rawQuestions, 0)
        }
        val status = LocalLlmManager.inspectStatus(context)
        if (!status.runtimeAvailable) {
            onProgress(GenerationProgress(total, total, subjectScope, isCancelled = false))
            return Triple(paper, rawQuestions, 0)
        }

        val predByTopicId = topicPredictions.associateBy { it.topicId }
        var appliedVariations = 0
        var wasCancelled = false
        val variedQuestions = rawQuestions.mapIndexed { idx, q ->
            if (cancelFlag?.get() == true) {
                wasCancelled = true
                onProgress(GenerationProgress(idx, total, q.subject, isCancelled = true))
                return@mapIndexed q
            }
            if (idx >= maxGemmaSlots) {
                onProgress(GenerationProgress(idx + 1, total, q.subject, isCancelled = false))
                return@mapIndexed q
            }
            onProgress(GenerationProgress(idx, total, q.subject, isCancelled = false))
            val isMcq = q.questionType.equals("MCQ", ignoreCase = true) ||
                q.questionType.contains("Single", ignoreCase = true)
            val isNum = q.questionType.contains("Numerical", ignoreCase = true)
            if (!isMcq && !isNum) {
                onProgress(GenerationProgress(idx + 1, total, q.subject, isCancelled = false))
                return@mapIndexed q
            }
            val pred = predByTopicId[q.topicId]
            val prompt = buildString {
                appendLine("Create a fresh, mathematically consistent ${ExamTypes.displayName(examType)} practice variation.")
                appendLine("Blueprint slot: Subject=${q.subject}, Chapter=${q.chapterName}, Topic=${q.topicName}, Type=${q.questionType}, Difficulty=${q.difficulty}, Marking=+${q.marks}/-${q.negativeMarks}.")
                if (pred != null) {
                    appendLine("Historical archetype: ${pred.dominantArchetype} (${(pred.appearanceProbability * 100).roundToInt()}% predicted appearance).")
                }
                appendLine("Return ONLY valid JSON with no markdown or extra text using this exact schema:")
                if (isMcq) {
                    appendLine("""{"stem":"...","options":["A) ...","B) ...","C) ...","D) ..."],"answer":"A","solution":"..."}""")
                } else {
                    appendLine("""{"stem":"...","options":[],"answer":"42","solution":"..."}""")
                }
                appendLine("Original question: ${q.questionText}")
                if (q.optionsJson.isNotBlank()) appendLine("Original options: ${q.optionsJson}")
                appendLine("Original answer: ${q.correctAnswer}")
            }
            val rawReply = LocalLlmManager.generateGroundedResponse(
                context = context,
                prompt = prompt,
                systemInstruction = "You are an offline STEM question editor. Return ONLY a single valid JSON object with mathematically matching stem, options, answer, and solution.",
                temperature = 0.35,
            )
            if (cancelFlag?.get() == true) {
                wasCancelled = true
            }
            val validated = if (!wasCancelled && !rawReply.isNullOrBlank()) {
                parseAndValidateGemmaSlotJson(rawReply, q)
            } else null
            val outQ = if (validated != null) {
                appliedVariations++
                validated
            } else {
                q
            }
            onProgress(GenerationProgress(idx + 1, total, q.subject, isCancelled = wasCancelled))
            outQ
        }
        val finalPaper = when {
            appliedVariations > 0 && wasCancelled -> paper.copy(blueprintLabel = "${paper.blueprintLabel} • $appliedVariations Gemma variation(s), rest Grounded Blueprint")
            appliedVariations > 0 -> paper.copy(blueprintLabel = "${paper.blueprintLabel} • $appliedVariations Gemma variation(s)")
            else -> paper
        }
        return Triple(finalPaper, variedQuestions, appliedVariations)
    }

    private val TRUNCATED_STEM_TAIL = Regex("""(=|\+|-|\*|/|\(|,|;|:|\band|\bor|\bthe|\bof|\bto|\bwith|\bif|\bwhere|\bfor|\bis|\bare|\bfind)$""", RegexOption.IGNORE_CASE)
    private val NUMERIC_TOKEN_REGEX = Regex("""-?\d+(?:,\d{3})*(?:\.\d+)?""")

    /**
     * Strictly parses and validates a single Gemma JSON slot variation so a rewritten stem can
     * NEVER silently retain a stale/mismatched answer key, options list, or solution.
     * Enforces deterministic math-safety sanity checks:
     * - Rejects truncated stems ending mid-clause or with a dangling operator.
     * - Rejects identical/blank normalized MCQ options.
     * - Requires numerical solutions to mention a number matching the stated final answer.
     * Stores the original grounded slot in [GeneratedQuestionEntity.originalSlotJson] and flags
     * `isAiVariation = true` so users can inspect or revert with one tap.
     */
    internal fun parseAndValidateGemmaSlotJson(
        rawReply: String,
        base: GeneratedQuestionEntity,
    ): GeneratedQuestionEntity? {
        val cleaned = rawReply.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace < 0 || lastBrace <= firstBrace) return null
        val jsonSlice = cleaned.substring(firstBrace, lastBrace + 1)
        val obj = try {
            org.json.JSONObject(jsonSlice)
        } catch (_: Exception) {
            return null
        }

        val stem = obj.optString("stem", "").trim()
        val answer = obj.optString("answer", "").trim()
        val solution = obj.optString("solution", "").trim()
        if (stem.length < 25 || stem == base.questionText || solution.length < 8) return null
        if (stem.contains("```") || stem.contains("\"options\"")) return null
        if (stem.endsWith("...") || stem.endsWith("…") || TRUNCATED_STEM_TAIL.containsMatchIn(stem)) return null

        val isMcq = base.questionType.equals("MCQ", ignoreCase = true) ||
            base.questionType.contains("Single", ignoreCase = true)
        val isNum = base.questionType.contains("Numerical", ignoreCase = true)

        val snapshotJson = org.json.JSONObject().apply {
            put("questionText", base.questionText)
            put("optionsJson", base.optionsJson)
            put("correctAnswer", base.correctAnswer)
            put("solution", base.solution)
            put("originLabel", base.originLabel)
        }.toString()

        return when {
            isMcq -> {
                val optsArr = obj.optJSONArray("options") ?: return null
                if (optsArr.length() != 4) return null
                val opts = List(4) { i -> optsArr.optString(i, "").trim() }
                if (opts.any { it.isBlank() }) return null
                val normalizedBodies = opts.map { opt ->
                    opt.replace(Regex("""^[A-Da-d][\)\.\:\-]\s*"""), "")
                        .lowercase()
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                }
                if (normalizedBodies.any { it.isBlank() } || normalizedBodies.distinct().size != 4) return null
                val normalizedKey = answer.uppercase().take(1)
                if (normalizedKey !in setOf("A", "B", "C", "D") || answer.length > 2) return null
                base.copy(
                    questionText = stem,
                    optionsJson = JSONArray(opts).toString(),
                    correctAnswer = normalizedKey,
                    solution = solution,
                    originLabel = "Local Gemma Variation · Verify Math",
                    isAiVariation = true,
                    originalSlotJson = base.originalSlotJson.ifBlank { snapshotJson },
                )
            }
            isNum -> {
                val parsedVal = answer.replace(",", "").toDoubleOrNull() ?: return null
                if (!parsedVal.isFinite()) return null
                val solutionNums = NUMERIC_TOKEN_REGEX.findAll(solution)
                    .mapNotNull { it.value.replace(",", "").toDoubleOrNull() }
                    .filter { it.isFinite() }
                    .toList()
                val tolerance = maxOf(0.05, kotlin.math.abs(parsedVal) * 0.02)
                val solutionMatchesAnswer = solutionNums.any { kotlin.math.abs(it - parsedVal) <= tolerance }
                if (!solutionMatchesAnswer) return null
                base.copy(
                    questionText = stem,
                    optionsJson = "",
                    correctAnswer = answer,
                    solution = solution,
                    originLabel = "Local Gemma Variation · Verify Math",
                    isAiVariation = true,
                    originalSlotJson = base.originalSlotJson.ifBlank { snapshotJson },
                )
            }
            else -> null
        }
    }

    /**
     * Reverts a Gemma-varied question back to its exact original grounded PYQ / blueprint slot.
     */
    fun revertGemmaVariation(q: GeneratedQuestionEntity): GeneratedQuestionEntity {
        if (!q.isAiVariation || q.originalSlotJson.isBlank()) return q
        return try {
            val obj = org.json.JSONObject(q.originalSlotJson)
            q.copy(
                questionText = obj.optString("questionText", q.questionText),
                optionsJson = obj.optString("optionsJson", q.optionsJson),
                correctAnswer = obj.optString("correctAnswer", q.correctAnswer),
                solution = obj.optString("solution", q.solution),
                originLabel = obj.optString("originLabel", "Grounded Blueprint Template"),
                isAiVariation = false,
                originalSlotJson = "",
            )
        } catch (_: Exception) {
            q
        }
    }

    data class ExamBlueprint(
        val examType: String,
        val academicYear: String,
        val examYear: Int = 2025,
        val session: String = "All",
        val paperNumber: String = "All",
        val subject: String = "All",
        val totalQuestions: Int,
        val totalMarks: Int,
        val subjectCounts: Map<String, Int>,
        val sectionSummary: String,
        val sourceNote: String,
        val verifiedDate: String,
        val expectedShiftsPerSession: Int = 1,
        val expectedSessionsPerYear: Int = 1,
        val expectedSessionIds: List<String> = listOf("Session 1"),
        val expectedShiftIdsBySession: Map<String, List<String>> = emptyMap(),
        val requiredSubjects: List<String> = emptyList(),
        val isVerifiedOfficialPattern: Boolean = true,
    )

    data class YearStructureCheck(
        val isComplete: Boolean,
        val missingSessions: List<String>,
        val missingShifts: List<String>,
        val missingSubjects: List<String>,
        val blueprintFound: Boolean,
        val note: String,
    )

    data class BlueprintValidation(
        val isValid: Boolean,
        val expectedQuestions: Int,
        val actualQuestions: Int,
        val expectedMarks: Int,
        val totalMarks: Int,
        val subjectMismatches: List<String>,
        val blueprintSource: String,
        val note: String,
    )

    private fun shiftIds(count: Int): List<String> = (1..count).map { "Shift $it" }

    /**
     * Year-, session-, paper-, and subject-specific official examination blueprint registry.
     * Returns `null` when an official pattern for [year] has NOT been verified in this build
     * so callers NEVER silently reuse an outdated examination structure.
     */
    fun blueprintFor(
        examType: String,
        year: Int,
        session: String = "",
        subject: String = "All",
        paperNumber: String = "",
    ): ExamBlueprint? {
        val acad = "${year - 1}-${(year % 100).toString().padStart(2, '0')}"
        val cleanSubj = subject.trim().ifEmpty { "All" }
        val isAllSubj = cleanSubj.equals("All", true) || cleanSubj.equals("All Subjects", true) || cleanSubj.equals("Unknown", true)
        return when (examType) {
            ExamTypes.JEE_MAIN -> when {
                year in 2019..2020 -> {
                    val shifts = if (year == 2019) 8 else 6
                    val sessions = listOf("Session 1", "Session 2")
                    ExamBlueprint(
                        examType = examType, academicYear = acad, examYear = year,
                        totalQuestions = 75, totalMarks = 300,
                        subjectCounts = mapOf(Subjects.PHYSICS to 25, Subjects.CHEMISTRY to 25, Subjects.MATHEMATICS to 25),
                        sectionSummary = "Per subject: 20 MCQ (+4/-1), 5 Numerical (+4/0) — pre-2021 pattern",
                        sourceNote = "NTA JEE (Main) $year Official Pattern",
                        verifiedDate = "2025-01-15",
                        expectedShiftsPerSession = shifts, expectedSessionsPerYear = 2,
                        expectedSessionIds = sessions,
                        expectedShiftIdsBySession = sessions.associateWith { shiftIds(shifts) },
                        requiredSubjects = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS),
                    )
                }
                year == 2021 -> {
                    val sessions = listOf("Session 1", "Session 2", "Session 3", "Session 4")
                    ExamBlueprint(
                        examType = examType, academicYear = acad, examYear = year,
                        totalQuestions = 90, totalMarks = 300,
                        subjectCounts = mapOf(Subjects.PHYSICS to 30, Subjects.CHEMISTRY to 30, Subjects.MATHEMATICS to 30),
                        sectionSummary = "Per subject: Sec A 20 MCQ (+4/-1), Sec B 10 Numerical attempt 5 (+4/0) — 4 sessions",
                        sourceNote = "NTA JEE (Main) 2021 Official Bulletin",
                        verifiedDate = "2025-01-15",
                        expectedShiftsPerSession = 6, expectedSessionsPerYear = 4,
                        expectedSessionIds = sessions,
                        expectedShiftIdsBySession = sessions.associateWith { shiftIds(6) },
                        requiredSubjects = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS),
                    )
                }
                year in 2022..2024 -> {
                    val shifts = if (year == 2022) 12 else 10
                    val sessions = listOf("Session 1", "Session 2")
                    ExamBlueprint(
                        examType = examType, academicYear = acad, examYear = year,
                        totalQuestions = 90, totalMarks = 300,
                        subjectCounts = mapOf(Subjects.PHYSICS to 30, Subjects.CHEMISTRY to 30, Subjects.MATHEMATICS to 30),
                        sectionSummary = "Per subject: Sec A 20 MCQ (+4/-1), Sec B 10 Numerical attempt 5 (+4/0)",
                        sourceNote = "NTA JEE (Main) $year Official Bulletin",
                        verifiedDate = "2025-01-15",
                        expectedShiftsPerSession = shifts, expectedSessionsPerYear = 2,
                        expectedSessionIds = sessions,
                        expectedShiftIdsBySession = sessions.associateWith { shiftIds(shifts) },
                        requiredSubjects = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS),
                    )
                }
                year in 2025..2027 -> {
                    val sessions = listOf("Session 1", "Session 2")
                    ExamBlueprint(
                        examType = examType, academicYear = acad, examYear = year,
                        totalQuestions = 75, totalMarks = 300,
                        subjectCounts = mapOf(Subjects.PHYSICS to 25, Subjects.CHEMISTRY to 25, Subjects.MATHEMATICS to 25),
                        sectionSummary = "Per subject: Sec A 20 MCQ (+4/-1), Sec B 5 mandatory Numerical (+4/-1; zero optional questions)",
                        sourceNote = "NTA JEE (Main) $year Information Bulletin (mandatory 75-Q pattern)",
                        verifiedDate = "2026-01-15",
                        expectedShiftsPerSession = 10, expectedSessionsPerYear = 2,
                        expectedSessionIds = sessions,
                        expectedShiftIdsBySession = sessions.associateWith { shiftIds(10) },
                        requiredSubjects = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS),
                    )
                }
                else -> null
            }
            ExamTypes.JEE_ADVANCED -> when {
                year in 2020..2025 -> {
                    val papers = listOf("Paper 1", "Paper 2")
                    val pNum = paperNumber.ifBlank { session.ifBlank { "All" } }
                    ExamBlueprint(
                        examType = examType, academicYear = acad, examYear = year,
                        session = pNum, paperNumber = pNum,
                        totalQuestions = 54, totalMarks = 180,
                        subjectCounts = mapOf(Subjects.PHYSICS to 18, Subjects.CHEMISTRY to 18, Subjects.MATHEMATICS to 18),
                        sectionSummary = "Per paper reference: Single (+3/-1), Multi (+4/-2), Numerical (+3/0); verify yearly IIT scheme",
                        sourceNote = "IIT JEE (Advanced) $year Official Paper Reference",
                        verifiedDate = "2025-01-15",
                        expectedShiftsPerSession = 1, expectedSessionsPerYear = 2,
                        expectedSessionIds = papers,
                        expectedShiftIdsBySession = papers.associateWith { listOf("Shift 1") },
                        requiredSubjects = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS),
                    )
                }
                else -> null // JEE Advanced changes pattern yearly; 2026+ unverified until official release
            }
            ExamTypes.AP_EAPCET, ExamTypes.TG_EAPCET -> if (year in 2021..2026) {
                val src = if (examType == ExamTypes.AP_EAPCET) "APSCHE AP EAPCET" else "TGCHE TG EAPCET"
                ExamBlueprint(
                    examType = examType, academicYear = acad, examYear = year,
                    totalQuestions = 160, totalMarks = 160,
                    subjectCounts = mapOf(Subjects.MATHEMATICS to 80, Subjects.PHYSICS to 40, Subjects.CHEMISTRY to 40),
                    sectionSummary = "160 Objective MCQs (+1/0, no negative marking)",
                    sourceNote = "$src $year Engineering Pattern",
                    verifiedDate = "2025-01-15",
                    expectedShiftsPerSession = 6, expectedSessionsPerYear = 1,
                    expectedSessionIds = listOf("Session 1"),
                    expectedShiftIdsBySession = mapOf("Session 1" to shiftIds(6)),
                    requiredSubjects = listOf(Subjects.PHYSICS, Subjects.CHEMISTRY, Subjects.MATHEMATICS),
                )
            } else null
            ExamTypes.AP_INTER_1, ExamTypes.AP_INTER_2, ExamTypes.TG_INTER_1, ExamTypes.TG_INTER_2 -> if (year in 2020..2026) {
                val board = if (examType.startsWith("AP")) "BIEAP" else "TGBIE"
                val subjCounts = mapOf(
                    Subjects.PHYSICS to 21,
                    Subjects.CHEMISTRY to 21,
                    Subjects.MATHEMATICS to 24,
                    "Botany" to 21,
                    "Zoology" to 21,
                )
                val qCount = if (!isAllSubj) subjCounts[cleanSubj] ?: 21 else 21
                val marks = if (cleanSubj.equals(Subjects.MATHEMATICS, true)) 75 else 60
                ExamBlueprint(
                    examType = examType, academicYear = acad, examYear = year,
                    subject = cleanSubj,
                    totalQuestions = qCount, totalMarks = marks,
                    subjectCounts = subjCounts,
                    sectionSummary = if (marks == 75) "Sec A 10 VSAQ (2M), Sec B 7 SAQ (4M), Sec C 7 LAQ (7M)" else "Sec A 10 VSAQ (2M), Sec B 6 SAQ (4M), Sec C 2 LAQ (8M)",
                    sourceNote = "$board IPE $year Model Blueprint",
                    verifiedDate = "2025-01-15",
                    expectedShiftsPerSession = 1, expectedSessionsPerYear = 1,
                    expectedSessionIds = listOf("Annual Exam"),
                    expectedShiftIdsBySession = mapOf("Annual Exam" to listOf("Shift 1")),
                    requiredSubjects = if (isAllSubj) emptyList() else listOf(cleanSubj),
                )
            } else null
            ExamTypes.CBSE_10 -> if (year in 2023..2026) {
                val subjCounts = mapOf("Science" to 39, Subjects.MATHEMATICS to 38)
                val qCount = if (!isAllSubj) subjCounts[cleanSubj] ?: 39 else 39
                ExamBlueprint(
                    examType = examType, academicYear = acad, examYear = year,
                    subject = cleanSubj,
                    totalQuestions = qCount, totalMarks = 80,
                    subjectCounts = subjCounts,
                    sectionSummary = "Sec A MCQ (1M), B VSA (2M), C SA (3M), D LA (5M), E Case-Based (4M)",
                    sourceNote = "CBSE Class X $year Official Sample Paper Blueprint",
                    verifiedDate = "2025-01-15",
                    expectedShiftsPerSession = 1, expectedSessionsPerYear = 1,
                    expectedSessionIds = listOf("Annual Exam"),
                    expectedShiftIdsBySession = mapOf("Annual Exam" to listOf("Shift 1")),
                    requiredSubjects = if (isAllSubj) emptyList() else listOf(cleanSubj),
                )
            } else null
            ExamTypes.CBSE_12 -> if (year in 2023..2026) {
                val subjCounts = mapOf(
                    Subjects.PHYSICS to 33,
                    Subjects.CHEMISTRY to 33,
                    Subjects.MATHEMATICS to 38,
                    "Biology" to 33,
                )
                val qCount = if (!isAllSubj) subjCounts[cleanSubj] ?: 33 else 33
                val marks = if (cleanSubj.equals(Subjects.MATHEMATICS, true)) 80 else 70
                ExamBlueprint(
                    examType = examType, academicYear = acad, examYear = year,
                    subject = cleanSubj,
                    totalQuestions = qCount, totalMarks = marks,
                    subjectCounts = subjCounts,
                    sectionSummary = "Sec A MCQ (1M), B VSA (2M), C SA (3M), D Case-Based (4M), E LA (5M)",
                    sourceNote = "CBSE Class XII $year Board Blueprint",
                    verifiedDate = "2025-01-15",
                    expectedShiftsPerSession = 1, expectedSessionsPerYear = 1,
                    expectedSessionIds = listOf("Annual Exam"),
                    expectedShiftIdsBySession = mapOf("Annual Exam" to listOf("Shift 1")),
                    requiredSubjects = if (isAllSubj) emptyList() else listOf(cleanSubj),
                )
            } else null
            else -> null
        }
    }

    /** Convenience overload returning the 2025 verified reference blueprint for backward compatibility. */
    fun blueprintFor(examType: String): ExamBlueprint? = blueprintFor(examType, year = 2025)

    private fun canonToken(raw: String): String =
        raw.trim().lowercase().replace(Regex("""\s+"""), " ")

    /**
     * Verifies EXACT expected session IDs, shift IDs within each session, required subjects,
     * and question-count completeness for a given [year] — never relies on raw paper count alone!
     */
    fun verifyCompleteYearStructure(
        examType: String,
        year: Int,
        completePapers: List<UploadedPaperEntity>,
        requiredSubjectsOverride: List<String> = emptyList(),
        sessionOnly: String? = null,
    ): YearStructureCheck {
        val bp = blueprintFor(examType, year = year)
            ?: return YearStructureCheck(
                isComplete = false,
                missingSessions = emptyList(),
                missingShifts = emptyList(),
                missingSubjects = emptyList(),
                blueprintFound = false,
                note = "No verified official blueprint configured for $examType $year.",
            )
        val expectedSessions = if (!sessionOnly.isNullOrBlank()) {
            val match = bp.expectedSessionIds.firstOrNull { canonToken(it) == canonToken(sessionOnly) }
            if (match != null) listOf(match) else emptyList()
        } else {
            bp.expectedSessionIds
        }
        if (expectedSessions.isEmpty()) {
            return YearStructureCheck(
                isComplete = false,
                missingSessions = listOf(sessionOnly.orEmpty()),
                missingShifts = emptyList(),
                missingSubjects = emptyList(),
                blueprintFound = true,
                note = "Session '$sessionOnly' not recognized in $examType $year blueprint.",
            )
        }
        val reqSubjects = requiredSubjectsOverride.ifEmpty { bp.requiredSubjects }
        val papersBySession = completePapers.groupBy { canonToken(it.session) }
        val missingSessions = mutableListOf<String>()
        val missingShifts = mutableListOf<String>()
        val missingSubjects = mutableListOf<String>()

        for (sess in expectedSessions) {
            val sKey = canonToken(sess)
            val sPapers = papersBySession[sKey].orEmpty()
            if (sPapers.isEmpty()) {
                missingSessions.add(sess)
                continue
            }
            val expectedShifts = bp.expectedShiftIdsBySession[sess].orEmpty()
            val presentShifts = sPapers.map { canonToken(it.shift) }.toSet()
            for (sh in expectedShifts) {
                val shKey = canonToken(sh)
                if (shKey !in presentShifts) {
                    missingShifts.add("$sess/$sh")
                } else {
                    val shiftPapers = sPapers.filter { canonToken(it.shift) == shKey }
                    val coversAll = shiftPapers.any { it.subjectScope.equals("All", true) || it.subjectScope.equals("All Subjects", true) }
                    if (!coversAll && reqSubjects.isNotEmpty()) {
                        for (subj in reqSubjects) {
                            val ok = shiftPapers.any { p ->
                                p.subjectScope.equals(subj, true) ||
                                    p.coveredSubjectsCsv.split(",", ";").any { it.trim().equals(subj, true) }
                            }
                            if (!ok) missingSubjects.add("$sess/$sh:$subj")
                        }
                    }
                }
            }
        }
        val complete = missingSessions.isEmpty() && missingShifts.isEmpty() && missingSubjects.isEmpty()
        val note = if (complete) {
            "Verified exact $examType $year structure (${expectedSessions.joinToString(", ")})."
        } else {
            buildString {
                append("Incomplete $examType $year structure: ")
                if (missingSessions.isNotEmpty()) append("missing session(s) ${missingSessions.joinToString(", ")}; ")
                if (missingShifts.isNotEmpty()) append("${missingShifts.size} missing shift(s); ")
                if (missingSubjects.isNotEmpty()) append("${missingSubjects.size} missing subject slice(s).")
            }.trim()
        }
        return YearStructureCheck(complete, missingSessions, missingShifts, missingSubjects, true, note)
    }

    /**
     * Validates generated question count, total marks, and subject-wise counts against the
     * year-specific official exam blueprint so abbreviated practice sets are clearly flagged.
     */
    fun validateBlueprintTotals(
        examType: String,
        generatedQuestions: List<GeneratedQuestionEntity>,
        category: ExamCategoryEntity? = null,
        year: Int = 2025,
    ): BlueprintValidation {
        val actualCount = generatedQuestions.size
        val totalMarks = generatedQuestions.sumOf { it.marks }
        val bp = blueprintFor(examType, year = year)
        if (bp == null) {
            val expectedCount = category?.defaultQuestionCount?.takeIf { it > 0 } ?: 0
            val expectedMarks = if (expectedCount > 0 && (category?.defaultMarksPerQuestion ?: 0) > 0) {
                expectedCount * category!!.defaultMarksPerQuestion
            } else 0
            val valid = expectedCount > 0 && actualCount == expectedCount && (expectedMarks == 0 || totalMarks == expectedMarks)
            val note = if (expectedCount == 0) {
                "Official $examType $year blueprint unverified — totals ($actualCount Qs / $totalMarks marks) not validated against a verified pattern."
            } else if (valid) {
                "Matches custom blueprint ($actualCount Qs, $totalMarks marks)."
            } else {
                "Abbreviated custom practice set: $actualCount Qs / $totalMarks marks (configured: $expectedCount Qs" +
                    (if (expectedMarks > 0) " / $expectedMarks marks" else "") + ")."
            }
            return BlueprintValidation(valid, expectedCount, actualCount, expectedMarks, totalMarks, emptyList(), "Unverified/Custom ($year)", note)
        }

        val countOk = actualCount == bp.totalQuestions
        val marksOk = totalMarks == bp.totalMarks
        val subjectMismatches = if (bp.subject == "All") {
            bp.subjectCounts.mapNotNull { (subj, exp) ->
                val act = generatedQuestions.count { it.subject.equals(subj, ignoreCase = true) }
                if (act != exp) "$subj: $act/$exp" else null
            }
        } else emptyList()
        val isValid = countOk && marksOk && subjectMismatches.isEmpty()
        val note = if (isValid) {
            "Matches ${bp.academicYear} $examType blueprint (${bp.totalQuestions} Qs, ${bp.totalMarks} marks; ref ${bp.verifiedDate})."
        } else {
            buildString {
                append("Abbreviated practice blueprint: $actualCount Qs / $totalMarks marks ")
                append("(official ${bp.academicYear} reference: ${bp.totalQuestions} Qs / ${bp.totalMarks} marks")
                if (subjectMismatches.isNotEmpty() && actualCount == bp.totalQuestions) {
                    append("; subject drift ${subjectMismatches.joinToString(", ")}")
                }
                append(").")
            }
        }
        return BlueprintValidation(
            isValid = isValid,
            expectedQuestions = bp.totalQuestions,
            actualQuestions = actualCount,
            expectedMarks = bp.totalMarks,
            totalMarks = totalMarks,
            subjectMismatches = subjectMismatches,
            blueprintSource = "${bp.sourceNote} (${bp.academicYear}, ${bp.verifiedDate})",
            note = note,
        )
    }

    /**
     * Selects up to [quota] topics prioritizing distinct chapters and zero repetition before
     * reusing any already-selected topic, while still respecting probability ranking.
     */
    internal fun selectTopicsConstrained(
        pool: List<TopicPredictionEntity>,
        quota: Int,
        usedTopicCounts: MutableMap<String, Int>,
    ): List<TopicPredictionEntity> {
        if (pool.isEmpty() || quota <= 0) return emptyList()
        val chosen = mutableListOf<TopicPredictionEntity>()
        val usedChaptersThisPass = mutableMapOf<String, Int>()
        val sortedPool = pool.sortedByDescending { it.appearanceProbability }

        repeat(quota) {
            val pick = sortedPool.minByOrNull { cand ->
                val topicUses = usedTopicCounts[cand.topicId] ?: 0
                val chapUses = usedChaptersThisPass[cand.chapterName] ?: 0
                // Primary: avoid repeating topics. Secondary: spread across chapters.
                // Tertiary: prefer higher predicted probability.
                topicUses * 100.0 + chapUses * 1.5 - cand.appearanceProbability
            } ?: return@repeat
            chosen.add(pick)
            usedTopicCounts[pick.topicId] = (usedTopicCounts[pick.topicId] ?: 0) + 1
            usedChaptersThisPass[pick.chapterName] = (usedChaptersThisPass[pick.chapterName] ?: 0) + 1
        }
        return chosen
    }

    /**
     * Produces contiguous section-grouped slots matching official examination blueprints
     * (e.g., JEE Main Section A all MCQs followed by Section B all Numericals).
     */
    internal fun buildSectionGroupedSlots(
        examType: String,
        totalCount: Int,
        defaultMarks: Int,
        defaultNeg: Int,
        observedNumericalRatio: Double? = null,
    ): List<Triple<String, Int, Int>> {
        if (totalCount <= 0) return emptyList()
        val slots = mutableListOf<Triple<String, Int, Int>>()
        when (examType) {
            ExamTypes.JEE_MAIN -> {
                val defaultNumRatio = 0.20 // Official 20 MCQ + 5 Numerical per subject
                val numRatio = observedNumericalRatio?.coerceIn(0.10, 0.40) ?: defaultNumRatio
                val numCount = (totalCount * numRatio).roundToInt().coerceIn(0, totalCount)
                val mcqCount = totalCount - numCount
                repeat(mcqCount) { slots.add(Triple("MCQ", 4, 1)) }
                repeat(numCount) { slots.add(Triple("Numerical", 4, 1)) }
            }
            ExamTypes.JEE_ADVANCED -> {
                val singleCount = (totalCount * 0.34).roundToInt().coerceAtLeast(1).coerceAtMost(totalCount)
                val multiCount = ((totalCount - singleCount) * 0.50).roundToInt().coerceIn(0, totalCount - singleCount)
                val numCount = (totalCount - singleCount - multiCount).coerceAtLeast(0)
                repeat(singleCount) { slots.add(Triple("Single-Correct MCQ", 3, 1)) }
                repeat(multiCount) { slots.add(Triple("Multiple-Correct MCQ", 4, 2)) }
                repeat(numCount) { slots.add(Triple("Numerical", 3, 0)) }
            }
            ExamTypes.AP_EAPCET, ExamTypes.TG_EAPCET -> {
                repeat(totalCount) { slots.add(Triple("MCQ", 1, 0)) }
            }
            ExamTypes.AP_INTER_1, ExamTypes.AP_INTER_2,
            ExamTypes.TG_INTER_1, ExamTypes.TG_INTER_2 -> {
                val vsaq = (totalCount * 0.45).roundToInt().coerceAtLeast(1).coerceAtMost(totalCount)
                val saq = ((totalCount - vsaq) * 0.65).roundToInt().coerceIn(0, totalCount - vsaq)
                val laq = (totalCount - vsaq - saq).coerceAtLeast(0)
                repeat(vsaq) { slots.add(Triple("VSAQ (2M)", 2, 0)) }
                repeat(saq) { slots.add(Triple("SAQ (4M)", 4, 0)) }
                repeat(laq) { slots.add(Triple("LAQ (8M)", 8, 0)) }
            }
            ExamTypes.CBSE_10, ExamTypes.CBSE_12 -> {
                val mcq = (totalCount * 0.30).roundToInt().coerceAtLeast(1).coerceAtMost(totalCount)
                val vsa = (totalCount * 0.20).roundToInt().coerceIn(0, totalCount - mcq)
                val sa = (totalCount * 0.20).roundToInt().coerceIn(0, totalCount - mcq - vsa)
                val caseB = (totalCount * 0.15).roundToInt().coerceIn(0, totalCount - mcq - vsa - sa)
                val la = (totalCount - mcq - vsa - sa - caseB).coerceAtLeast(0)
                repeat(mcq) { slots.add(Triple("MCQ", 1, 0)) }
                repeat(vsa) { slots.add(Triple("VSA (2M)", 2, 0)) }
                repeat(sa) { slots.add(Triple("SA (3M)", 3, 0)) }
                repeat(caseB) { slots.add(Triple("Case-Based (4M)", 4, 0)) }
                repeat(la) { slots.add(Triple("LA (5M)", 5, 0)) }
            }
            else -> {
                repeat(totalCount) {
                    slots.add(Triple("MCQ", defaultMarks.coerceAtLeast(1), defaultNeg.coerceAtLeast(0)))
                }
            }
        }
        return slots
    }

    private data class ProblemSpec(
        val stem: String,
        val options: List<String>,
        val answer: String,
        val solution: String,
        val effectiveQuestionType: String,
        val originLabel: String,
    )

    private fun buildProblemForFormat(
        pred: TopicPredictionEntity,
        qType: String,
        examType: String,
        isAdv: Boolean,
        rng: Random,
        variantIdx: Int,
    ): ProblemSpec {
        // Descriptive board formats (Inter VSAQ/SAQ/LAQ, CBSE VSA/SA/LA/Case-Based)
        if (ExamTypes.isBoardSubjective(examType) && qType != "MCQ") {
            val rubricOrigin = "Board Marking Rubric Template"
            return when {
                qType.contains("VSA") -> ProblemSpec(
                    stem = "[${pred.subject} • ${qType}] State the key law/definition and SI unit (or core condition) associated with ${pred.topicName} in ${pred.chapterName}.",
                    options = emptyList(),
                    answer = "Rubric self-check: textbook statement + governing formula/unit.",
                    solution = "Board marking key (2M): 1M for accurate definition/statement; 1M for formula, condition, or illustrative example from ${pred.subtopicName}.",
                    effectiveQuestionType = qType,
                    originLabel = rubricOrigin,
                )
                qType.contains("Case-Based") -> ProblemSpec(
                    stem = "[${pred.subject} • Case-Based (4M)] A student conducts an analytical study applying ${pred.topicName} (${pred.chapterName}). (i) Identify the governing principle. (ii) State one assumption made. (iii) Predict the qualitative effect when the primary controlling variable is doubled.",
                    options = emptyList(),
                    answer = "Rubric self-check: (i) Principle, (ii) Assumption, (iii) Scaling relation.",
                    solution = "Board marking key (4M): 1M for part (i), 1M for part (ii), 2M for quantitative/qualitative justification in part (iii). Cite: ${pred.evidenceStrength}.",
                    effectiveQuestionType = qType,
                    originLabel = rubricOrigin,
                )
                qType.contains("LAQ") || qType.contains("LA (") -> ProblemSpec(
                    stem = "[${pred.subject} • ${qType}] Derive/explain in full detail the standard formulation and applications of ${pred.topicName} (${pred.subtopicName}). Include a neat labeled schematic and solve a supporting boundary case.",
                    options = emptyList(),
                    answer = "Rubric self-check: derivation, diagram, final expression, boundary check.",
                    solution = "Board marking key: Allocate marks across (1) labeled diagram/setup, (2) step-by-step derivation, (3) final equation/conclusion, and (4) limiting case / solved application.",
                    effectiveQuestionType = qType,
                    originLabel = rubricOrigin,
                )
                else -> ProblemSpec(
                    stem = "[${pred.subject} • ${qType}] Explain the mechanism or prove the standard result for ${pred.topicName} (${pred.chapterName}), highlighting one common examination pitfall.",
                    options = emptyList(),
                    answer = "Rubric self-check: short derivation or 3–4 structured reasoning points.",
                    solution = "Board marking key: State core principle (1M), intermediate steps/reasoning (2M), and final result/units (remaining marks).",
                    effectiveQuestionType = qType,
                    originLabel = rubricOrigin,
                )
            }
        }

        // Multi-correct objective formats must NEVER emit a fake single-answer "A" key.
        if (qType.contains("Multiple-Correct", ignoreCase = true)) {
            return ProblemSpec(
                stem = "[${pred.subject} • Multi-Correct Revision Prompt] Study ${pred.topicName} (${pred.chapterName} — ${pred.subtopicName}). Identify ALL independent statements, boundary conditions, and exception cases that hold simultaneously, then solve 1–2 authentic multi-correct questions from your uploaded JEE Advanced papers.",
                options = emptyList(),
                answer = "",
                solution = "Multi-correct questions require checking every option independently (+4/−2 marking with partial credit where applicable). No single-option auto-key is fabricated because verified multi-correct parametric templates are not bundled. Historical evidence: ${pred.evidenceStrength}.",
                effectiveQuestionType = "Revision Prompt (Multi-Correct — No Auto-Key)",
                originLabel = "Revision Prompt — Multi-Correct (No Auto-Key)",
            )
        }

        val candidate = buildParametricObjectiveProblem(pred, qType, isAdv, rng, variantIdx)
        return verifyTemplateIntegrity(candidate, pred)
    }

    /**
     * Automated self-check guaranteeing no objective problem is emitted with a missing or
     * inconsistent answer key. Failed/unsupported items degrade honestly to Revision Prompts.
     */
    private fun verifyTemplateIntegrity(spec: ProblemSpec, pred: TopicPredictionEntity): ProblemSpec {
        if (spec.effectiveQuestionType.startsWith("Revision Prompt")) return spec
        val ok = if (spec.options.isEmpty()) {
            val v = spec.answer.trim().toDoubleOrNull()
            v != null && v.isFinite()
        } else {
            spec.answer.isNotBlank() && spec.options.any { it.startsWith("${spec.answer})") }
        }
        return if (ok) spec else buildHonestRevisionPrompt(pred, 0)
    }

    private fun buildHonestRevisionPrompt(pred: TopicPredictionEntity, variantIdx: Int): ProblemSpec {
        val label = if (variantIdx > 0) " #$variantIdx" else ""
        return ProblemSpec(
            stem = "[${pred.subject} • Revision Prompt$label] Review ${pred.topicName} (${pred.chapterName} — ${pred.subtopicName}). Summarize the core formula/theorem, check limiting cases, and solve 2 authentic questions from your uploaded past papers covering this topic.",
            options = emptyList(),
            answer = "",
            solution = "No validated parametric template is available for this topic yet, so no auto-generated answer key is fabricated. Historical evidence: ${pred.evidenceStrength}.",
            effectiveQuestionType = "Revision Prompt (No Auto-Key)",
            originLabel = "Revision Prompt — No Auto-Key",
        )
    }

    private fun buildParametricObjectiveProblem(
        pred: TopicPredictionEntity,
        qType: String,
        isAdv: Boolean,
        rng: Random,
        variantIdx: Int,
    ): ProblemSpec {
        val t = pred.topicName.lowercase()
        val ch = pred.chapterName.lowercase()
        val k = rng.nextInt(2, 9)
        val m = rng.nextInt(2, 6)

        return when {
            ch.contains("electrostatics") || t.contains("capacitor") -> {
                val c1 = 2 * k
                val v = 10 * m
                val ansVal = (0.5 * (c1 / 2.0) * v * v).roundToInt()
                makeProblem(
                    stem = "Two identical capacitors each of capacitance $c1 μF are connected in series across a $v V DC supply. Calculate the total electrostatic energy stored in the combination (in μJ).",
                    correctValue = ansVal.toString(),
                    numeric = qType == "Numerical",
                    unit = " μJ",
                    wrongDeltas = listOf(ansVal / 2, ansVal * 2, ansVal + 50),
                    solution = "1. Equivalent capacitance in series: C_eq = C/2 = ${c1 / 2} μF.\n2. Total energy U = (1/2) C_eq V² = 0.5 × ${c1 / 2} × $v² = $ansVal μJ.",
                )
            }
            ch.contains("current") -> {
                val r1 = 2 * k
                val r2 = 3 * k
                val emf = 5 * (r1 + r2)
                val current = emf / (r1 + r2)
                val power = current * current * r1
                makeProblem(
                    stem = "A cell of EMF $emf V (negligible internal resistance) drives current through two resistors R₁ = $r1 Ω and R₂ = $r2 Ω connected in series. Find the power dissipated across R₁ (in W).",
                    correctValue = power.toString(),
                    numeric = qType == "Numerical",
                    unit = " W",
                    wrongDeltas = listOf(current * current * r2, power + 25, maxOf(1, power / 2)),
                    solution = "1. Total resistance R = R₁ + R₂ = ${r1 + r2} Ω.\n2. Circuit current I = E / R = $current A.\n3. Power in R₁: P₁ = I² R₁ = ${current}² × $r1 = $power W.",
                )
            }
            ch.contains("modern") || t.contains("photoelectric") -> {
                val phi = m
                val hNu = phi + k
                makeProblem(
                    stem = "Monochromatic radiation of photon energy $hNu eV falls on a metal surface with work function $phi eV. Determine the stopping potential required to halt the most energetic photoelectrons (in V).",
                    correctValue = k.toString(),
                    numeric = qType == "Numerical",
                    unit = " V",
                    wrongDeltas = listOf(k + 1, hNu + phi, maxOf(1, k - 1)),
                    solution = "By Einstein's photoelectric equation: eV₀ = hν − φ = $hNu − $phi = $k eV ⇒ V₀ = $k V.",
                )
            }
            ch.contains("kinetics") || t.contains("first-order") || t.contains("first order") -> {
                val tHalf = 5 * m
                val ratio = 1 shl (k % 3 + 2)
                val nHalves = when (ratio) {
                    4 -> 2
                    8 -> 3
                    else -> 4
                }
                val totalTime = nHalves * tHalf
                makeProblem(
                    stem = "A first-order decomposition reaction has a half-life of $tHalf min. How many minutes are required for the reactant concentration to drop to 1/$ratio of its initial value?",
                    correctValue = totalTime.toString(),
                    numeric = qType == "Numerical",
                    unit = " min",
                    wrongDeltas = listOf(totalTime + tHalf, maxOf(5, totalTime - tHalf), tHalf * ratio / 2),
                    solution = "For first-order decay, [A] = [A]₀ / 2ⁿ. Here 2ⁿ = $ratio ⇒ n = $nHalves half-lives.\nTime t = $nHalves × $tHalf = $totalTime min.",
                )
            }
            ch.contains("coordination") -> {
                val n = listOf(2, 3, 4, 5)[k % 4]
                val mu = kotlin.math.sqrt((n * (n + 2)).toDouble())
                val muStr = "%.2f".format(mu)
                makeProblem(
                    stem = "An octahedral coordination complex has $n unpaired electrons in its central metal d-orbitals. Calculate its spin-only magnetic moment (in BM, rounded to 2 decimals).",
                    correctValue = muStr,
                    numeric = qType == "Numerical",
                    unit = " BM",
                    wrongDeltas = emptyList(),
                    customOptions = listOf(
                        "A) $muStr BM",
                        "B) ${"%.2f".format(n.toDouble())} BM",
                        "C) ${"%.2f".format(mu + 1.0)} BM",
                        "D) ${"%.2f".format((mu - 0.85).coerceAtLeast(0.5))} BM",
                    ),
                    solution = "Spin-only formula: μ = √(n(n + 2)) BM = √($n × ${n + 2}) ≈ $muStr BM.",
                )
            }
            ch.contains("electrochem") -> {
                val e0 = 1.10
                val ratioPow = k % 3 + 1
                val eCell = e0 - (0.059 / 2.0) * ratioPow
                val eStr = "%.3f".format(eCell)
                makeProblem(
                    stem = "For a galvanic cell with E°_cell = 1.10 V involving n = 2 electrons at 298 K, if Q = 10^$ratioPow, calculate E_cell using Nernst equation (2.303RT/F = 0.059 V).",
                    correctValue = eStr,
                    numeric = qType == "Numerical",
                    unit = " V",
                    wrongDeltas = emptyList(),
                    customOptions = listOf(
                        "A) $eStr V",
                        "B) ${"%.3f".format(e0 + (0.059 / 2.0) * ratioPow)} V",
                        "C) ${"%.3f".format(e0 - 0.059 * ratioPow)} V",
                        "D) ${"%.3f".format(e0)} V",
                    ),
                    solution = "E_cell = E° − (0.059/n) log Q = 1.10 − (0.059/2) × $ratioPow = $eStr V.",
                )
            }
            ch.contains("definite") || t.contains("integral") -> {
                val a = k
                val ans = a * a
                makeProblem(
                    stem = "Evaluate the definite integral I = ∫₀^${a * 2} [x / (x + (${a * 2} − x))] dx, and multiply the result by $a.",
                    correctValue = ans.toString(),
                    numeric = qType == "Numerical",
                    unit = "",
                    wrongDeltas = listOf(maxOf(1, ans / 2), ans * 2, ans + a),
                    solution = "By King's property ∫₀^(2a) f(x)dx = ∫₀^(2a) f(2a−x)dx ⇒ 2I₀ = 2a ⇒ I₀ = a. Multiplying by a gives $ans.",
                )
            }
            ch.contains("matrices") || ch.contains("determinant") -> {
                val detA = m
                val order = 3
                val ans = detA * detA
                makeProblem(
                    stem = "If A is a $order × $order square matrix with det(A) = $detA, find the value of det(adj(A)).",
                    correctValue = ans.toString(),
                    numeric = qType == "Numerical",
                    unit = "",
                    wrongDeltas = listOf(detA * detA * detA, detA * order, detA + order),
                    solution = "For an n × n matrix, det(adj(A)) = [det(A)]^(n−1). Here n = 3 ⇒ $detA² = $ans.",
                )
            }
            ch.contains("probability") -> {
                val p = 6 - (k % 3)
                val ans = 10 - p
                makeProblem(
                    stem = "Two independent events have probabilities P(A) = $p/10 and P(B) = 0.5. If P(A ∩ B) = ${p * 5}/100, compute 10 × [1 − P(A)].",
                    correctValue = ans.toString(),
                    numeric = qType == "Numerical",
                    unit = "",
                    wrongDeltas = listOf(p, ans + 2, maxOf(1, ans - 2)),
                    solution = "P(A') = 1 − P(A) = $ans/10. Multiplying by 10 gives $ans.",
                )
            }
            else -> buildHonestRevisionPrompt(pred, variantIdx)
        }
    }

    private fun makeProblem(
        stem: String,
        correctValue: String,
        numeric: Boolean,
        unit: String,
        wrongDeltas: List<Int>,
        solution: String,
        customOptions: List<String>? = null,
    ): ProblemSpec {
        if (numeric) {
            return ProblemSpec(
                stem = stem,
                options = emptyList(),
                answer = correctValue,
                solution = solution,
                effectiveQuestionType = "Numerical",
                originLabel = "Validated Math Template",
            )
        }
        val opts = customOptions ?: run {
            val vals = (listOf(correctValue.toIntOrNull() ?: 10) + wrongDeltas)
                .distinct()
                .take(4)
                .toMutableList()
            while (vals.size < 4) vals.add((vals.lastOrNull() ?: 5) + 7)
            vals.mapIndexed { idx, v -> "${('A' + idx)}) $v$unit" }
        }
        return ProblemSpec(
            stem = stem,
            options = opts,
            answer = "A",
            solution = solution,
            effectiveQuestionType = "MCQ",
            originLabel = "Validated Math Template",
        )
    }
}
