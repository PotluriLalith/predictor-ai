package com.example.ml

import com.example.data.db.BacktestMetricEntity
import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.ExamTypes
import com.example.data.db.MockAttemptAnswerEntity
import com.example.data.db.MockAttemptEntity
import com.example.data.db.PredictionRunEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.TopicPredictionEntity
import com.example.data.db.UploadedPaperEntity
import kotlin.math.roundToInt

/**
 * Strictly local, zero-API-key database-grounded study assistant (SQLite RAG Fallback engine).
 *
 * Supports dynamic exam subjects (MPC, BiPC, CEC, MEC, CBSE Class 10 Science/Social/English, Custom).
 * Every probability, count, trend, pattern, and citation is queried directly from local SQLite
 * prediction & backtest records — never fabricated.
 */
object LocalStudyAssistant {

    fun answer(
        query: String,
        activeExamType: String,
        examSubjects: List<String> = Subjects.ALL,
        predictionRun: PredictionRunEntity?,
        topicPredictions: List<TopicPredictionEntity>,
        chapterPredictions: List<ChapterPredictionEntity>,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        backtestMetrics: List<BacktestMetricEntity>,
        otherExamTopicPredictions: List<TopicPredictionEntity>,
        engineBadge: String = "SQLite RAG Fallback",
        mockAttempts: List<MockAttemptEntity> = emptyList(),
        mockAnswers: List<MockAttemptAnswerEntity> = emptyList(),
    ): AssistantMessage {
        val q = query.lowercase().trim()
        val examLabel = ExamTypes.displayName(activeExamType)
        val subjects = examSubjects.ifEmpty {
            syllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
        }
        val citations = mutableListOf(engineBadge)

        if (papers.isEmpty() && (q.contains("predict") || q.contains("top") || q.contains("plan") || q.contains("weightage") || q.contains("pattern"))) {
            return AssistantMessage(
                id = System.nanoTime().toString(),
                isUser = false,
                text = "Your $examLabel question paper library is currently empty. This app does not use synthetic pre-seeded questions. Upload & verify authentic previous papers in My Question Paper Library first so every ranking and citation comes from real evidence.",
                citations = listOf(engineBadge, "0 local papers"),
            )
        }

        // 0. Weak chapters & CBT Mock Test feedback loop (predicted probability × low mock accuracy)
        if (q.contains("weak") || q.contains("mock") || q.contains("mistake") || q.contains("negative") || q.contains("test result")) {
            val weakChapters = if (mockAnswers.isNotEmpty()) {
                MockExamEngine.rankWeakChapters(mockAnswers, chapterPredictions, topicPredictions).take(6)
            } else emptyList()
            val latest = mockAttempts.maxByOrNull { it.completedAt }
            val text = buildString {
                appendLine("CBT Mock Weak-Chapter Diagnostics ($examLabel)")
                if (latest == null || weakChapters.isEmpty()) {
                    appendLine("No completed CBT mock tests recorded yet for $examLabel.")
                    append("Generate a practice paper in Expected Paper, tap \"Start CBT Test\", and complete it to unlock high-yield weak-chapter rankings (predicted probability × mock accuracy).")
                } else {
                    appendLine("Latest attempt: ${latest.paperTitle} — ${latest.totalScore}/${latest.maxScore} (${latest.accuracyPct.roundToInt()}% accuracy, P:${latest.physicsScore} C:${latest.chemistryScore} M:${latest.mathsScore})")
                    appendLine("Attempts analyzed: ${mockAttempts.size} (${mockAnswers.size} question responses)")
                    appendLine()
                    appendLine("Top Revision Priorities (high predicted probability × misses/negatives):")
                    weakChapters.forEachIndexed { idx, wk ->
                        appendLine("${idx + 1}. ${wk.chapterName} (${wk.subject}) — ${wk.accuracyPct.roundToInt()}% acc | ${wk.reason}")
                    }
                    appendLine()
                    append("Action: Drill these chapters first before your next 3-hour CBT mock to reduce negative marking fastest.")
                }
            }
            citations.add("${mockAttempts.size} local mock attempt(s)")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 1. 7-day revision plan (works for any exam's configured subjects)
        if (q.contains("plan") || q.contains("7-day") || q.contains("7 day") || q.contains("schedule")) {
            val active = topicPredictions.filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
            val text = buildString {
                appendLine("7-Day Evidence-Based Revision Plan ($examLabel)")
                appendLine("Prioritizes highest validated probabilities across ${subjects.joinToString(", ")}:")
                appendLine()
                val daysPerSubj = maxOf(1, 6 / subjects.size.coerceAtLeast(1))
                var dayCursor = 1
                subjects.forEach { subj ->
                    val topSubj = active.filter { it.subject == subj }.take(4)
                    val endDay = (dayCursor + daysPerSubj - 1).coerceAtMost(6)
                    val dayTag = if (dayCursor == endDay) "Day $dayCursor" else "Day $dayCursor–$endDay"
                    val summary = topSubj.joinToString(", ") {
                        "${it.topicName} (${(it.appearanceProbability * 100).roundToInt()}%)"
                    }.ifBlank { "Upload & analyze more $subj papers" }
                    appendLine("• $dayTag ($subj): $summary")
                    dayCursor = (endDay + 1).coerceAtMost(6)
                }
                appendLine("• Day 7: Generate one expected practice paper & revise missed/low-confidence chapters.")
            }
            citations.add("${papers.size} local papers • ${predictionRun?.selectedModel ?: "Local Model"}")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 2. Compare JEE Main vs Advanced
        if (q.contains("compare") && (q.contains("main") || q.contains("advanced"))) {
            val curTop = topicPredictions.filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }.take(3)
            val otherTop = otherExamTopicPredictions.filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }.take(3)
            val otherLabel = if (activeExamType == ExamTypes.JEE_MAIN) "JEE Advanced" else "JEE Main"
            val text = buildString {
                appendLine("Independent Exam Pipeline Comparison")
                appendLine("Both datasets, syllabi, and models remain strictly isolated:")
                appendLine()
                appendLine("$examLabel — Top 3 Topics:")
                if (curTop.isEmpty()) appendLine("  • No verified predictions yet.")
                curTop.forEach { appendLine("  • ${it.topicName} (${it.subject}) — ${(it.appearanceProbability * 100).roundToInt()}%, ${it.dominantArchetype}") }
                appendLine()
                appendLine("$otherLabel — Top 3 Topics:")
                if (otherTop.isEmpty()) appendLine("  • No verified predictions yet.")
                otherTop.forEach { appendLine("  • ${it.topicName} (${it.subject}) — ${(it.appearanceProbability * 100).roundToInt()}%, ${it.dominantArchetype}") }
                appendLine()
                append("Key difference: JEE Main covers multi-shift breadth (MCQ + Numerical); JEE Advanced emphasizes multi-concept synthesis, multiple-correct, and deeper derivations.")
            }
            citations.add("Isolated models: $examLabel vs $otherLabel")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 3. Repeating question patterns / archetypes
        if (q.contains("pattern") || q.contains("archetype") || q.contains("repeat")) {
            val usable = questions.filter { !it.isUnreadable && !it.isDuplicate }
            val byArch = usable.groupingBy { it.archetype }.eachCount().entries.sortedByDescending { it.value }.take(6)
            val byType = usable.groupingBy { it.questionType }.eachCount().entries.sortedByDescending { it.value }.take(5)
            val multiCount = usable.count { it.isMultiConcept }
            val text = buildString {
                appendLine("Repeating Question Patterns ($examLabel)")
                appendLine("Measured from ${usable.size} verified local questions across ${papers.size} paper(s):")
                appendLine()
                if (byArch.isEmpty()) {
                    appendLine("No question patterns recorded yet. Upload & verify papers to analyze formats.")
                } else {
                    appendLine("Most frequent archetypes:")
                    byArch.forEach { (arch, cnt) ->
                        val pct = (cnt * 100.0 / usable.size).roundToInt()
                        appendLine("  • $arch: $cnt Qs ($pct%)")
                    }
                    appendLine()
                    appendLine("Question formats:")
                    byType.forEach { (t, cnt) ->
                        appendLine("  • $t: $cnt Qs")
                    }
                    if (multiCount > 0) {
                        appendLine()
                        append("Multi-concept questions detected: $multiCount (${(multiCount * 100.0 / usable.size).roundToInt()}%).")
                    }
                }
            }
            citations.add("${usable.size} verified questions")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 4. How chapter weightage is estimated
        if (q.contains("weightage") || q.contains("how") && (q.contains("estimat") || q.contains("calculat") || q.contains("rank"))) {
            val topCh = chapterPredictions.filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }.take(5)
            val text = buildString {
                appendLine("How Chapter Weightage Is Estimated ($examLabel)")
                appendLine("1. Each active topic's appearance probability is predicted via chronological validation (${predictionRun?.selectedModel ?: "Bayesian Beta-Binomial"}).")
                appendLine("2. Expected questions/paper = P(appearance) × average questions when the topic appears.")
                appendLine("3. Expected chapter marks = sum of active topic expected counts × average historical marks per question for that chapter.")
                appendLine("4. Discontinued syllabus chapters are excluded automatically.")
                if (topCh.isNotEmpty()) {
                    appendLine()
                    appendLine("Current top estimated chapters:")
                    topCh.forEach {
                        appendLine("  • ${it.chapterName}: ${it.expectedRangeLabel} Qs (~${it.expectedMarksRange} marks, ${it.totalOccurrences} historical Qs)")
                    }
                }
            }
            citations.add("Methodology • ${predictionRun?.modelVersion ?: PredictionEngine.MODEL_VERSION}")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 5. Discontinued / Syllabus changes
        if (q.contains("removed") || q.contains("discontinued") || q.contains("deleted") || q.contains("syllabus")) {
            val disc = syllabus.filter { it.syllabusStatus == SyllabusStatuses.DISCONTINUED }
            val red = syllabus.filter { it.syllabusStatus == SyllabusStatuses.REDUCED }
            val text = buildString {
                appendLine("Syllabus Intelligence — $examLabel")
                if (disc.isEmpty()) {
                    appendLine("No discontinued topics flagged in the active $examLabel syllabus.")
                } else {
                    appendLine("Excluded from current predictions (${disc.size} discontinued topics):")
                    disc.forEach {
                        appendLine("  • ${it.chapterName}: ${it.topicName} (dropped ${it.discontinuedYear ?: "2024"}+)")
                    }
                }
                if (red.isNotEmpty()) {
                    appendLine()
                    appendLine("Reduced-scope chapters (${red.size}):")
                    red.forEach { appendLine("  • ${it.chapterName} — ${it.mappingNote}") }
                }
            }
            citations.add("Syllabus: ${predictionRun?.syllabusVersion ?: "Active profile"}")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 6. Accuracy / Backtest honesty report
        if (q.contains("accura") || q.contains("brier") || q.contains("backtest") || q.contains("reliable") || q.contains("f1")) {
            val selectedName = predictionRun?.selectedModel ?: ModelNames.BAYESIAN_BETA
            val allSubjRows = backtestMetrics.filter { it.subject == "All" && it.heldOutYear > 0 }
            val byModel = allSubjRows.groupBy { it.modelName }
            val text = buildString {
                appendLine("Honest Backtesting Performance ($examLabel)")
                if (byModel.isEmpty()) {
                    append("No backtest metrics available yet. Need verified papers across at least 2 distinct exam years (3+ papers) to run chronological validation.")
                } else {
                    appendLine("Out-of-sample chronological results (duplicate-leakage filtered):")
                    byModel.entries.sortedBy { it.value.map { r -> r.brierScore }.average() }.take(5).forEach { (model, rows) ->
                        val avgBrier = rows.map { it.brierScore }.average()
                        val avgF1 = rows.map { it.f1Score }.average()
                        val avgTop10 = rows.map { it.top10Recall }.average()
                        appendLine("  • $model: Brier ${"%.3f".format(avgBrier)} | F1 ${"%.2f".format(avgF1)} | Top-10 ${(avgTop10 * 100).roundToInt()}%")
                    }
                    appendLine()
                    append("Selected model: $selectedName. No model can guarantee exact future questions; probabilities rank revision priority only.")
                }
            }
            citations.add("Chronological Backtest • ${papers.size} papers")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 7. Rising / declining / gap return trends
        if (q.contains("increasing") || q.contains("rising") || q.contains("trend") || q.contains("gap") || q.contains("returning")) {
            val rising = topicPredictions.filter { it.trendLabel == "Rising" }.take(5)
            val gap = topicPredictions.filter { it.trendLabel == "Gap return" }.take(4)
            val declining = topicPredictions.filter { it.trendLabel == "Declining" }.take(4)
            val text = buildString {
                appendLine("Topic Recurrence & Trend Changes ($examLabel)")
                appendLine()
                appendLine("Rising Topics:")
                if (rising.isEmpty()) appendLine("  • None exceeding rising slope threshold yet.")
                rising.forEach { appendLine("  • ${it.topicName} (${it.subject}): slope +${"%.2f".format(it.trendSlope)}/yr, ${(it.appearanceProbability * 100).roundToInt()}%") }
                appendLine()
                appendLine("Returning After Gap:")
                if (gap.isEmpty()) appendLine("  • No recurring gap topics detected.")
                gap.forEach { appendLine("  • ${it.topicName}: last seen ${it.recurrenceGapYears} yr ago") }
                appendLine()
                appendLine("Declining Topics:")
                if (declining.isEmpty()) appendLine("  • No strong declining trends detected.")
                declining.forEach { appendLine("  • ${it.topicName}: slope ${"%.2f".format(it.trendSlope)}/yr") }
            }
            citations.add("${papers.size} papers • ${papers.map { it.year }.distinct().size} year(s)")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 8. Specific topic/chapter explanation + supporting historical papers
        val matchedChapter = chapterPredictions.firstOrNull { ch ->
            ch.chapterName.length >= 4 && q.contains(ch.chapterName.lowercase())
        }
        val matchedTopic = topicPredictions.firstOrNull { tp ->
            val firstWord = tp.topicName.lowercase().split(Regex("""[\s&,]+""")).firstOrNull { it.length >= 4 }
            (firstWord != null && q.contains(firstWord)) || q.contains(tp.chapterName.lowercase())
        }
        if (matchedTopic != null || matchedChapter != null) {
            val tp = matchedTopic
            val ch = matchedChapter ?: tp?.let { t -> chapterPredictions.firstOrNull { it.chapterName == t.chapterName } }
            val relatedQs = questions.filter { rq ->
                !rq.isUnreadable && (
                    (tp != null && (rq.topicId == tp.topicId || rq.secondaryTopicId == tp.topicId)) ||
                        (ch != null && rq.chapterName == ch.chapterName)
                    )
            }.take(5)

            val text = buildString {
                if (tp != null) {
                    appendLine("${tp.chapterName} → ${tp.topicName}")
                    appendLine("Predicted Appearance (per paper): ${(tp.appearanceProbability * 100).roundToInt()}% (90% CI: ${(tp.lowerCi * 100).roundToInt()}%–${(tp.upperCi * 100).roundToInt()}%)")
                    appendLine("Expected Questions: ${tp.expectedRangeLabel} | Confidence: ${tp.confidenceLabel} | Trend: ${tp.trendLabel}")
                    appendLine("Why ranked here: ${tp.explanation}")
                    if (tp.paperRefsCsv.isNotBlank()) {
                        appendLine("Supporting papers: ${tp.paperRefsCsv}")
                    }
                } else if (ch != null) {
                    appendLine("Chapter: ${ch.chapterName} (${ch.subject})")
                    appendLine("Expected: ${ch.expectedRangeLabel} Qs (~${ch.expectedMarksRange} marks) | Trend: ${ch.trendLabel} | Confidence: ${ch.confidenceLabel}")
                    appendLine("Historical occurrences: ${ch.totalOccurrences} Qs across ${ch.samplePapers} paper(s). Years: ${ch.appearedYearsCsv.ifBlank { "—" }}")
                }
                if (relatedQs.isNotEmpty()) {
                    appendLine()
                    appendLine("Historical Evidence (${relatedQs.size} shown):")
                    relatedQs.forEach { rq ->
                        appendLine("  • ${rq.sourceReference}: ${rq.questionText.take(105)}")
                        citations.add(rq.sourceReference)
                    }
                }
            }
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations.distinct())
        }

        // 9. Dynamic subject filter (works for any exam stream!)
        val subjectFilter = subjects.firstOrNull { subj ->
            val key = subj.lowercase()
            q.contains(key) || (key.length >= 4 && q.contains(key.take(4)))
        }

        if (subjectFilter != null || q.contains("top") || q.contains("predict") || q.contains("important") || q.contains("chapter")) {
            val filteredTopics = topicPredictions
                .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
                .filter { subjectFilter == null || it.subject == subjectFilter }
                .take(7)
            val filteredChapters = chapterPredictions
                .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
                .filter { subjectFilter == null || it.subject == subjectFilter }
                .take(5)

            val text = buildString {
                appendLine("Top Evidence-Based Priorities (${subjectFilter ?: "All Subjects"} • $examLabel)")
                appendLine("Model: ${predictionRun?.selectedModel ?: "Local Bayesian/Ensemble"} • Papers: ${papers.size}")
                appendLine()
                if (filteredTopics.isEmpty()) {
                    appendLine("No predictions available yet for this selection.")
                } else {
                    appendLine("Top Topics (per-paper appearance probability):")
                    filteredTopics.forEachIndexed { idx, tp ->
                        appendLine("${idx + 1}. ${tp.topicName} [${tp.chapterName}] — ${(tp.appearanceProbability * 100).roundToInt()}% | Range ${tp.expectedRangeLabel} | ${tp.confidenceLabel}")
                    }
                }
                if (filteredChapters.isNotEmpty()) {
                    appendLine()
                    appendLine("Leading Chapters (expected count):")
                    filteredChapters.forEach { ch ->
                        appendLine("  • ${ch.chapterName}: ${ch.expectedRangeLabel} Qs (~${ch.expectedMarksRange}M, ${ch.trendLabel}, ${ch.totalOccurrences} historical Qs)")
                    }
                }
                appendLine()
                append("Reminder: Lower-ranked active chapters can still appear; treat rankings as revision priority guides.")
            }
            citations.add("${predictionRun?.syllabusVersion ?: "Active syllabus"}")
            return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = text.trim(), citations = citations)
        }

        // 10. Semantic retrieval across local question records
        val matchedQs = questions
            .filter { !it.isUnreadable }
            .map { rq -> rq to LocalSemanticClassifier.semanticSimilarity(query, "${rq.questionText} ${rq.chapterName} ${rq.subject}") }
            .filter { it.second >= 0.14 }
            .sortedByDescending { it.second }
            .take(4)

        val fallbackText = if (matchedQs.isNotEmpty()) {
            buildString {
                appendLine("Found ${matchedQs.size} matching historical question(s) in local $examLabel database:")
                matchedQs.forEach { (rq, score) ->
                    appendLine("• [${rq.sourceReference}] (${rq.chapterName} • ${rq.difficulty}, ${(score * 100).roundToInt()}% match): ${rq.questionText.take(120)}")
                    citations.add(rq.sourceReference)
                }
            }
        } else {
            buildString {
                appendLine("Offline Study Assistant — $examLabel (${papers.size} papers, ${questions.size} questions)")
                appendLine("Try asking:")
                appendLine("• Top ${subjects.first()} topics for $examLabel")
                appendLine("• How is chapter weightage estimated?")
                appendLine("• Show repeating question patterns")
                appendLine("• Which topics were removed from syllabus?")
                appendLine("• Show honest backtest accuracy")
                append("• Create a 7-day revision plan")
            }
        }
        return AssistantMessage(id = System.nanoTime().toString(), isUser = false, text = fallbackText.trim(), citations = citations.distinct())
    }

    /**
     * Produces the deterministic SQLite RAG response first and, when a Gemma `.litertlm`
     * model is ready on a 6 GB+ RAM device, passes the exact SQLite RAG retrieval context
     * to LiteRT-LM via [LocalLlmManager] to synthesize a concise, grounded explanation.
     * Always falls back cleanly to the deterministic SQLite RAG reply when unavailable.
     */
    suspend fun answerWithLocalGemma(
        context: android.content.Context?,
        query: String,
        activeExamType: String,
        examSubjects: List<String> = Subjects.ALL,
        predictionRun: PredictionRunEntity?,
        topicPredictions: List<TopicPredictionEntity>,
        chapterPredictions: List<ChapterPredictionEntity>,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        backtestMetrics: List<BacktestMetricEntity>,
        otherExamTopicPredictions: List<TopicPredictionEntity>,
        engineBadge: String = "SQLite RAG Fallback",
        ragBaseAnswer: AssistantMessage? = null,
        mockAttempts: List<MockAttemptEntity> = emptyList(),
        mockAnswers: List<MockAttemptAnswerEntity> = emptyList(),
    ): AssistantMessage {
        val ragReply = ragBaseAnswer ?: answer(
            query = query,
            activeExamType = activeExamType,
            examSubjects = examSubjects,
            predictionRun = predictionRun,
            topicPredictions = topicPredictions,
            chapterPredictions = chapterPredictions,
            syllabus = syllabus,
            papers = papers,
            questions = questions,
            backtestMetrics = backtestMetrics,
            otherExamTopicPredictions = otherExamTopicPredictions,
            engineBadge = engineBadge,
            mockAttempts = mockAttempts,
            mockAnswers = mockAnswers,
        )
        if (context == null) return ragReply
        val status = LocalLlmManager.inspectStatus(context)
        if (!status.runtimeAvailable) return ragReply

        val weakSummary = if (mockAnswers.isNotEmpty()) {
            val ranked = MockExamEngine.rankWeakChapters(mockAnswers, chapterPredictions, topicPredictions).take(5)
            ranked.joinToString("\n") { "- ${it.chapterName} (${it.subject}): ${it.accuracyPct.roundToInt()}% acc, ${it.reason}" }
        } else ""

        val prompt = LocalLlmManager.buildGroundedContextPrompt(
            query = query,
            examLabel = ExamTypes.displayName(activeExamType),
            run = predictionRun,
            topChapters = chapterPredictions,
            topTopics = topicPredictions,
            ragSummary = ragReply.text,
            weakChaptersSummary = weakSummary,
        )
        val gemmaText = LocalLlmManager.generateGroundedResponse(context, prompt)
            ?: return ragReply
        return AssistantMessage(
            id = "g-${System.nanoTime()}",
            isUser = false,
            text = gemmaText,
            citations = (listOf("On-Device Gemma (LiteRT-LM)") + ragReply.citations).distinct(),
        )
    }
}
