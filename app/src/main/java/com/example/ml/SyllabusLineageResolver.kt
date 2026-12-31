package com.example.ml

import com.example.data.db.QuestionEntity
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity

/**
 * Pure syllabus-eligibility, temporal-cutoff, rename-lineage, and coverage-completeness resolver.
 *
 * Ensures incomplete papers, unverified/unreadable questions, future papers, and discontinued
 * syllabus topics can never leak or manufacture false-negative absence evidence.
 */
object SyllabusLineageResolver {

    enum class SubjectScopeState { CONFIRMED_SINGLE, CONFIRMED_ALL, UNKNOWN }

    /**
     * Strict temporal syllabus eligibility check:
     * 1. Target year MUST be on or after `effectiveFromYear`.
     * 2. If `discontinuedYear` is set, target year MUST be strictly before `discontinuedYear`.
     * 3. Discontinued topics without an explicit `discontinuedYear` are inactive.
     */
    fun isTopicActiveForYear(topic: SyllabusTopicEntity, targetYear: Int): Boolean {
        if (targetYear < topic.effectiveFromYear) return false
        if (topic.discontinuedYear != null && targetYear >= topic.discontinuedYear) return false
        if (topic.syllabusStatus == SyllabusStatuses.DISCONTINUED && topic.discontinuedYear == null) return false
        return true
    }

    fun classifySubjectScope(paper: UploadedPaperEntity): SubjectScopeState {
        val scope = paper.subjectScope.trim()
        return when {
            scope.isEmpty() || scope.equals("Unknown", true) || scope.equals("Uncertain", true) ->
                SubjectScopeState.UNKNOWN
            scope.equals("All", true) || scope.equals("All Subjects", true) ->
                SubjectScopeState.CONFIRMED_ALL
            else -> SubjectScopeState.CONFIRMED_SINGLE
        }
    }

    fun paperCoversSubject(paper: UploadedPaperEntity, subject: String): Boolean {
        return when (classifySubjectScope(paper)) {
            SubjectScopeState.UNKNOWN -> false
            SubjectScopeState.CONFIRMED_ALL -> true
            SubjectScopeState.CONFIRMED_SINGLE -> {
                val scoped = paper.subjectScope.trim()
                    .split(",", ";", "/", "&")
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                val target = subject.trim().lowercase()
                scoped.any { it == target || it.contains(target) || target.contains(it) }
            }
        }
    }

    /**
     * Hard chronological cutoff preventing target-year / target-session / future papers
     * from leaking into training.
     */
    fun isPaperStrictlyBeforeTarget(
        paper: UploadedPaperEntity,
        targetYear: Int,
        targetSession: String = "",
    ): Boolean {
        if (paper.year < targetYear) return true
        if (paper.year > targetYear) return false
        val tClean = targetSession.trim()
        if (tClean.isEmpty() || tClean.equals("All", true) || tClean.contains("&")) return false
        val tKey = BacktestEngine.parseChronologicalSessionKey(tClean)
        val pKey = BacktestEngine.parseChronologicalSessionKey(paper.session)
        if (tKey.first == 0 && tKey.second == 0) return false
        if (pKey.first == 0 && pKey.second == 0) return false
        return pKey.first < tKey.first || (pKey.first == tKey.first && pKey.second < tKey.second)
    }

    internal fun parseQuestionRanges(csv: String): List<IntRange> {
        if (csv.isBlank()) return emptyList()
        return csv.split(",", ";").mapNotNull { token ->
            val clean = token.trim()
            if (clean.isEmpty()) return@mapNotNull null
            val parts = clean.split("-", "–", "—").map { it.trim() }
            when (parts.size) {
                1 -> parts[0].toIntOrNull()?.takeIf { it > 0 }?.let { it..it }
                2 -> {
                    val a = parts[0].toIntOrNull()
                    val b = parts[1].toIntOrNull()
                    if (a != null && b != null && a > 0 && b >= a) a..b else null
                }
                else -> null
            }
        }
    }

    internal fun coveredRangesValidForPaper(paper: UploadedPaperEntity): Boolean {
        val ranges = parseQuestionRanges(paper.coveredQuestionRangesCsv)
        if (ranges.isEmpty()) return false
        if (paper.expectedQuestionCount <= 0) return true
        val covered = BooleanArray(paper.expectedQuestionCount + 1)
        for (r in ranges) {
            val lo = r.first.coerceAtLeast(1)
            val hi = r.last.coerceAtMost(paper.expectedQuestionCount)
            for (q in lo..hi) covered[q] = true
        }
        return (1..paper.expectedQuestionCount).all { covered[it] }
    }

    fun resolveLineageTopicId(
        rawTopicId: String,
        syllabusById: Map<String, SyllabusTopicEntity>,
        renamedToByOldId: Map<String, SyllabusTopicEntity>,
        paperYear: Int? = null,
        forecastTargetYear: Int? = null,
    ): String {
        var current = rawTopicId.trim()
        if (current.isEmpty()) return current
        val ceilingYear = forecastTargetYear ?: paperYear
        val visited = mutableSetOf(current)
        while (true) {
            val next = renamedToByOldId[current] ?: break
            if (next.id in visited) break
            if (ceilingYear != null && next.effectiveFromYear > ceilingYear) break
            visited.add(next.id)
            current = next.id
        }
        return current
    }

    internal fun buildRenameForwardMap(syllabus: List<SyllabusTopicEntity>): Map<String, SyllabusTopicEntity> {
        val map = mutableMapOf<String, SyllabusTopicEntity>()
        for (t in syllabus) {
            val oldId = t.renamedFromId.trim()
            if (oldId.isNotEmpty() && oldId != t.id) {
                map.putIfAbsent(oldId, t)
            }
        }
        return map
    }

    fun isPaperStructurallyIncomplete(paper: UploadedPaperEntity): Boolean {
        if (classifySubjectScope(paper) == SubjectScopeState.UNKNOWN) return true
        if (paper.partialCoverageConfirmed) return true
        if (paper.pageCount > 1 && paper.processedPages in 0 until paper.pageCount) return true
        if (paper.truncatedQuestionCount > 0) return true
        if (paper.missingQuestionCount > 0) return true
        if (paper.missingPagesCsv.isNotBlank()) return true
        if (paper.unknownQuestionRangesCsv.isNotBlank()) return true
        if (paper.expectedQuestionCount > 0 && paper.totalQuestions < paper.expectedQuestionCount) return true
        return false
    }

    private fun csvSet(csv: String): Set<String> =
        csv.split(",", ";").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun isPaperEligibleForTopic(paper: UploadedPaperEntity, topic: SyllabusTopicEntity): Boolean {
        return paperCoversSubject(paper, topic.subject) && isTopicActiveForYear(topic, paper.year)
    }

    private fun hasExpectedQuestionCompleteness(paper: UploadedPaperEntity): Boolean {
        return !(paper.expectedQuestionCount > 0 && paper.totalQuestions < paper.expectedQuestionCount)
    }

    fun hasUnresolvedQuestions(paperQuestions: List<QuestionEntity>): Boolean {
        return paperQuestions.any { q ->
            q.isUnreadable || (!q.isDuplicate && !q.isVerified) || (!q.isDuplicate && q.topicId.isBlank())
        }
    }

    fun isPaperCompleteWithQuestions(
        paper: UploadedPaperEntity,
        paperQuestions: List<QuestionEntity>,
    ): Boolean {
        return !isPaperStructurallyIncomplete(paper) && !hasUnresolvedQuestions(paperQuestions)
    }

    fun isPaperEligibleForAbsence(
        paper: UploadedPaperEntity,
        topic: SyllabusTopicEntity,
        paperQuestions: List<QuestionEntity>? = null,
    ): Boolean {
        if (!isPaperEligibleForTopic(paper, topic)) return false
        val unresolved = paperQuestions != null && hasUnresolvedQuestions(paperQuestions)
        if (!isPaperStructurallyIncomplete(paper) && !unresolved) return true
        val confirmedIds = csvSet(paper.confirmedTopicIdsCsv)
        if (topic.id in confirmedIds) return true
        if (unresolved) return false
        val coveredSubjects = csvSet(paper.coveredSubjectsCsv).map { it.lowercase() }.toSet()
        val hasSectionConfirmation = csvSet(paper.coveredSectionsCsv).isNotEmpty()
        val hasValidRangeConfirmation = coveredRangesValidForPaper(paper)
        val subjectMatchesScope = topic.subject.trim().lowercase() in coveredSubjects &&
            paperCoversSubject(paper, topic.subject)
        return subjectMatchesScope &&
            hasSectionConfirmation &&
            hasValidRangeConfirmation &&
            paper.missingPagesCsv.isBlank() &&
            paper.unknownQuestionRangesCsv.isBlank() &&
            paper.truncatedQuestionCount == 0 &&
            paper.missingQuestionCount == 0 &&
            hasExpectedQuestionCompleteness(paper) &&
            !(paper.pageCount > 1 && paper.processedPages in 0 until paper.pageCount)
    }

    fun isPaperEligibleForChapter(
        paper: UploadedPaperEntity,
        subject: String,
        chapterTopics: List<SyllabusTopicEntity>,
    ): Boolean {
        return paperCoversSubject(paper, subject) && chapterTopics.any { isTopicActiveForYear(it, paper.year) }
    }

    fun isPaperEligibleForChapterAbsence(
        paper: UploadedPaperEntity,
        subject: String,
        chapterTopics: List<SyllabusTopicEntity>,
        paperQuestions: List<QuestionEntity>? = null,
    ): Boolean {
        if (!isPaperEligibleForChapter(paper, subject, chapterTopics)) return false
        val unresolved = paperQuestions != null && hasUnresolvedQuestions(paperQuestions)
        if (!isPaperStructurallyIncomplete(paper) && !unresolved) return true
        val activeIds = chapterTopics.filter { isTopicActiveForYear(it, paper.year) }.map { it.id }.toSet()
        val confirmedIds = csvSet(paper.confirmedTopicIdsCsv)
        if (activeIds.isNotEmpty() && activeIds.all { it in confirmedIds }) return true
        if (unresolved) return false
        val coveredSubjects = csvSet(paper.coveredSubjectsCsv).map { it.lowercase() }.toSet()
        return subject.trim().lowercase() in coveredSubjects &&
            paperCoversSubject(paper, subject) &&
            csvSet(paper.coveredSectionsCsv).isNotEmpty() &&
            coveredRangesValidForPaper(paper) &&
            paper.missingPagesCsv.isBlank() &&
            paper.unknownQuestionRangesCsv.isBlank() &&
            paper.truncatedQuestionCount == 0 &&
            paper.missingQuestionCount == 0 &&
            hasExpectedQuestionCompleteness(paper) &&
            !(paper.pageCount > 1 && paper.processedPages in 0 until paper.pageCount)
    }
}
