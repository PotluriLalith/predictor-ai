package com.example.ui.coordinators

import com.example.data.db.ExamTypes
import com.example.data.db.JeeDao
import com.example.data.db.PostExamEvaluationEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.prefs.UserPreferences
import com.example.ml.DocumentParser
import com.example.ml.LocalSemanticClassifier
import com.example.ml.PredictionEngine
import com.example.ui.MainUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Coordinates paper verification workflows, question-level editing, answer-key linking,
 * post-exam evaluation logging/promotion, and custom syllabus topic management.
 */
class PaperVerificationCoordinator(
    private val dao: JeeDao,
    private val userPrefs: UserPreferences,
    private val uiState: MutableStateFlow<MainUiState>,
    private val scope: CoroutineScope,
    private val onRefreshSnapshot: suspend (examType: String, forceRecompute: Boolean) -> Unit,
    private val onInvalidatePredictions: suspend (examType: String) -> Unit,
    private val onCheckCompleteness: (paper: UploadedPaperEntity, paperQuestions: List<QuestionEntity>) -> List<String>,
) {
    private fun showMessage(msg: String) = uiState.update { it.copy(snackbarMessage = msg) }

    fun openPaperForVerification(paperId: Long) {
        scope.launch {
            val qs = withContext(Dispatchers.IO) { dao.getQuestionsForPaper(paperId) }
            uiState.update { it.copy(verifyingPaperId = paperId, verifyingPaperQuestions = qs) }
        }
    }

    fun closePaperVerification() = uiState.update { it.copy(verifyingPaperId = null, verifyingPaperQuestions = emptyList()) }

    fun updatePaperMetadata(updated: UploadedPaperEntity) {
        scope.launch {
            withContext(Dispatchers.IO) {
                val existing = dao.getPaperById(updated.id)
                val coverageChanged = existing != null && (
                    existing.coveredSubjectsCsv != updated.coveredSubjectsCsv || existing.coveredSectionsCsv != updated.coveredSectionsCsv ||
                        existing.coveredQuestionRangesCsv != updated.coveredQuestionRangesCsv || existing.confirmedTopicIdsCsv != updated.confirmedTopicIdsCsv ||
                        existing.missingPagesCsv != updated.missingPagesCsv || existing.unknownQuestionRangesCsv != updated.unknownQuestionRangesCsv ||
                        existing.coverageConfirmedScopeNote != updated.coverageConfirmedScopeNote
                    )
                val stamped = if (coverageChanged) updated.copy(coverageConfirmedBy = updated.coverageConfirmedBy.ifBlank { "User" }, coverageConfirmedAt = System.currentTimeMillis()) else updated
                dao.updatePaper(stamped)
                onInvalidatePredictions(stamped.examType)
                onRefreshSnapshot(stamped.examType, false)
            }
            showMessage("Paper metadata saved. Predictions marked stale until recomputed.")
        }
    }

    fun reassignPaperExam(paper: UploadedPaperEntity, newExamType: String) {
        if (paper.examType == newExamType) return
        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Re-classifying ${paper.paperCode} into ${ExamTypes.shortName(newExamType)}...") }
            withContext(Dispatchers.IO) {
                val oldExam = paper.examType
                val newCat = dao.getExamCategories().firstOrNull { it.id == newExamType }
                val newSyllabus = dao.getSyllabus(newExamType)
                val newSubjects = newCat?.subjectList() ?: newSyllabus.map { it.subject }.distinct().ifEmpty { Subjects.ALL }
                dao.updatePaper(
                    paper.copy(
                        examType = newExamType, board = newCat?.board ?: ExamTypes.defaultBoard(newExamType),
                        syllabusVersion = newCat?.syllabusVersion ?: "Official", groupName = newCat?.streamGroup ?: paper.groupName,
                        verificationStatus = VerificationStatuses.NEEDS_VERIFICATION, selectedForPrediction = false,
                        notes = "${paper.notes} [Reassigned from ${ExamTypes.shortName(oldExam)} to ${ExamTypes.shortName(newExamType)} — re-verify required]".trim(),
                    )
                )
                dao.getQuestionsForPaper(paper.id).forEach { q ->
                    val match = LocalSemanticClassifier.classify(q.questionText, newSyllabus, newSubjects)
                    val qType = LocalSemanticClassifier.detectQuestionType(q.questionText, 0, newExamType)
                    val primary = match.primaryTopic
                    val isAbstained = match.isAbstained || primary == null
                    dao.updateQuestion(
                        q.copy(
                            examType = newExamType, subject = primary?.subject ?: match.guessedSubject,
                            chapterName = if (isAbstained) "Unassigned" else primary.chapterName,
                            topicId = if (isAbstained) "" else primary.id,
                            secondaryTopicId = if (isAbstained) null else match.secondaryTopic?.id,
                            isMultiConcept = !isAbstained && match.isMultiConcept, questionType = qType,
                            marks = LocalSemanticClassifier.defaultMarksForQuestion(newExamType, qType, newCat?.defaultMarksPerQuestion ?: 4),
                            mappingConfidence = match.confidence, isVerified = false,
                        )
                    )
                }
                onInvalidatePredictions(oldExam)
                onInvalidatePredictions(newExamType)
                onRefreshSnapshot(oldExam, false)
                onRefreshSnapshot(newExamType, false)
                uiState.update { it.copy(verifyingPaperId = null, verifyingPaperQuestions = emptyList()) }
            }
            uiState.update { it.copy(isBusy = false, busyMessage = "", snackbarMessage = "Moved ${paper.paperCode} to ${ExamTypes.shortName(newExamType)} & re-classified questions.") }
        }
    }

    fun verifyAllMappedQuestionsInPaper(paperId: Long) {
        scope.launch {
            val count = withContext(Dispatchers.IO) {
                var updated = 0
                dao.getQuestionsForPaper(paperId).forEach { q ->
                    if (!q.isUnreadable && !q.isDuplicate && q.topicId.isNotBlank() && !q.isVerified) {
                        dao.updateQuestion(q.copy(isVerified = true))
                        updated++
                    }
                }
                uiState.update { it.copy(verifyingPaperQuestions = dao.getQuestionsForPaper(paperId)) }
                updated
            }
            showMessage("Manually verified $count mapped question(s). Review any remaining unverified items.")
        }
    }

    fun verifyPaperAndTrustForPredictions(paper: UploadedPaperEntity, confirmPartialCoverage: Boolean = false) {
        scope.launch {
            val outcomeMsg = withContext(Dispatchers.IO) {
                val paperQs = dao.getQuestionsForPaper(paper.id)
                val issues = onCheckCompleteness(paper, paperQs)
                val blockingIssues = issues.filter { !it.contains("unreadable") }
                if (blockingIssues.isNotEmpty() && !confirmPartialCoverage) return@withContext "BLOCKED:${blockingIssues.first()}"
                val verifiedCount = paperQs.count { it.isVerified && !it.isUnreadable && !it.isDuplicate }
                val unverifiedCount = paperQs.count { !it.isVerified && !it.isUnreadable && !it.isDuplicate }
                if (verifiedCount == 0) {
                    return@withContext "BLOCKED:Manually verify at least 1 readable, mapped question (or tap 'Verify All Mapped Qs') before verifying this paper."
                }
                val hasUnresolvedQs = PredictionEngine.hasUnresolvedQuestions(paperQs)
                val isPartial = confirmPartialCoverage || paper.partialCoverageConfirmed || PredictionEngine.isPaperStructurallyIncomplete(paper) || hasUnresolvedQs
                dao.updatePaper(
                    paper.copy(
                        verificationStatus = VerificationStatuses.VERIFIED, totalQuestions = paperQs.size,
                        partialCoverageConfirmed = isPartial,
                        coverageConfirmedBy = if (isPartial) paper.coverageConfirmedBy.ifBlank { "User" } else paper.coverageConfirmedBy,
                        coverageConfirmedAt = if (isPartial && paper.coverageConfirmedAt <= 0L) System.currentTimeMillis() else paper.coverageConfirmedAt,
                        completenessNote = issues.joinToString(" "), selectedForPrediction = true,
                    )
                )
                onRefreshSnapshot(paper.examType, true)
                val partialNote = when {
                    hasUnresolvedQs -> " Unresolved/unverified Qs present: marked positive-only (never counted as absent)."
                    isPartial -> " Partial paper: positive-only evidence (never counted as absent)."
                    else -> ""
                }
                val skipNote = if (unverifiedCount > 0) " ($unverifiedCount unverified Qs excluded from counts.)" else ""
                "OK:${paper.paperCode} verified ($verifiedCount user-verified Qs)!$partialNote$skipNote"
            }
            if (outcomeMsg.startsWith("BLOCKED:")) showMessage("Cannot verify yet: ${outcomeMsg.removePrefix("BLOCKED:")}")
            else {
                uiState.update { it.copy(verifyingPaperId = null, verifyingPaperQuestions = emptyList()) }
                showMessage(outcomeMsg.removePrefix("OK:"))
            }
        }
    }

    fun togglePaperSelected(paperId: Long, selected: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) {
                dao.setPaperSelectedForPrediction(paperId, selected)
                val prefs = userPrefs.state.first()
                onInvalidatePredictions(prefs.activeExamType)
                onRefreshSnapshot(prefs.activeExamType, false)
            }
        }
    }

    fun updateQuestionRecord(question: QuestionEntity) {
        scope.launch {
            withContext(Dispatchers.IO) {
                dao.updateQuestion(question)
                onInvalidatePredictions(question.examType)
                uiState.update { it.copy(verifyingPaperQuestions = dao.getQuestionsForPaper(question.paperId)) }
            }
        }
    }

    fun addQuestionToPaper(paper: UploadedPaperEntity, subject: String, chapter: String, text: String, answer: String, difficulty: String) {
        if (text.isBlank()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                val syllabus = dao.getSyllabus(paper.examType)
                val allowed = dao.getExamCategories().firstOrNull { it.id == paper.examType }?.subjectList()
                val match = LocalSemanticClassifier.classify(text, syllabus, allowed)
                val primary = match.primaryTopic
                val isAbstained = match.isAbstained || primary == null
                val nextNum = (dao.getQuestionsForPaper(paper.id).maxOfOrNull { it.questionNumber } ?: 0) + 1
                dao.insertQuestion(
                    QuestionEntity(
                        paperId = paper.id, examType = paper.examType, subject = subject, questionNumber = nextNum,
                        questionText = text.trim(), questionType = "MCQ", archetype = "Conceptual MCQ",
                        correctAnswer = answer.trim(), difficulty = difficulty,
                        marks = dao.getExamCategories().firstOrNull { it.id == paper.examType }?.defaultMarksPerQuestion ?: 4,
                        chapterName = chapter.ifBlank { if (isAbstained) "Unassigned" else primary.chapterName },
                        topicId = if (isAbstained) "" else primary.id,
                        extractionConfidence = 1.0, mappingConfidence = match.confidence, isVerified = true,
                        sourceReference = "${paper.paperCode} • Q$nextNum",
                    )
                )
                val qs = dao.getQuestionsForPaper(paper.id)
                dao.updatePaper(paper.copy(totalQuestions = qs.size))
                onInvalidatePredictions(paper.examType)
                onRefreshSnapshot(paper.examType, false)
                uiState.update { it.copy(verifyingPaperQuestions = qs) }
            }
            showMessage("Question added to ${paper.paperCode}. Predictions marked stale.")
        }
    }

    fun deleteQuestionFromPaper(q: QuestionEntity) {
        scope.launch {
            withContext(Dispatchers.IO) {
                dao.deleteQuestion(q.id)
                val qs = dao.getQuestionsForPaper(q.paperId)
                dao.getPaperById(q.paperId)?.let { dao.updatePaper(it.copy(totalQuestions = qs.size)) }
                onInvalidatePredictions(q.examType)
                onRefreshSnapshot(q.examType, false)
                uiState.update { it.copy(verifyingPaperQuestions = qs) }
            }
        }
    }

    suspend fun evaluatePaperAgainstLatestPrediction(
        paperId: Long, examType: String, year: Int, session: String, shift: String, actualQuestions: List<QuestionEntity>,
    ): String {
        val latestRun = dao.getLatestPredictionRun(examType) ?: return "Saved paper (no prior prediction run to compare)."
        val topicPreds = dao.getTopicPredictions(latestRun.id)
        val chapterPreds = dao.getChapterPredictions(latestRun.id)
        val highPredTopics = topicPreds.filter { it.appearanceProbability >= 0.45 && it.syllabusStatus != SyllabusStatuses.DISCONTINUED }.map { it.topicId }.toSet()
        val actualTopicIds = actualQuestions.map { it.topicId }.toSet()
        val hits = actualTopicIds.intersect(highPredTopics)
        val missed = actualTopicIds.subtract(highPredTopics)
        val topicRecall = if (actualTopicIds.isNotEmpty()) hits.size.toDouble() / actualTopicIds.size else 0.0
        val actualByChapter = actualQuestions.groupingBy { it.chapterName }.eachCount()
        val predByChapter = chapterPreds.associate { it.chapterName to it.expectedQuestionsPerPaper }
        val chMae = if (actualByChapter.isNotEmpty()) actualByChapter.entries.sumOf { (ch, act) -> abs(act.toDouble() - (predByChapter[ch] ?: 0.0)) } / actualByChapter.size else 0.0
        val diffMatch = actualQuestions.count { q -> topicPreds.firstOrNull { it.topicId == q.topicId }?.dominantDifficulty == q.difficulty }.toDouble() / max(1, actualQuestions.size)
        val archMatch = actualQuestions.count { q -> topicPreds.firstOrNull { it.topicId == q.topicId }?.dominantArchetype == q.archetype }.toDouble() / max(1, actualQuestions.size)
        val topicNameById = topicPreds.associate { it.topicId to it.topicName }
        dao.insertPostExamEvaluation(
            PostExamEvaluationEntity(
                paperId = paperId, predictionRunId = latestRun.id, examType = examType, year = year, session = session, shift = shift,
                totalActualQuestions = actualQuestions.size, matchedTopicHits = hits.size, missedTopicCount = missed.size,
                topicRecall = topicRecall, chapterWeightageMae = chMae, difficultyMatchRate = diffMatch, archetypeMatchRate = archMatch,
                missedTopicsCsv = missed.mapNotNull { topicNameById[it] ?: it }.joinToString(", "),
                hitTopicsCsv = hits.mapNotNull { topicNameById[it] }.joinToString(", "),
                summaryText = "Evaluated against ${latestRun.selectedModel}: ${(topicRecall * 100).roundToInt()}% of actual topics were predicted ≥45%.",
            )
        )
        return "Post-exam evaluation logged (${(topicRecall * 100).roundToInt()}% recall)."
    }

    fun promoteEvaluatedPaper(eval: PostExamEvaluationEntity) {
        scope.launch {
            withContext(Dispatchers.IO) {
                val paper = dao.getPaperById(eval.paperId) ?: return@withContext
                dao.updatePaper(paper.copy(sourceType = SourceTypes.USER_OFFICIAL_UPLOAD, verificationStatus = VerificationStatuses.VERIFIED, selectedForPrediction = true))
                dao.updatePostExamEvaluation(eval.copy(promotedToTraining = true))
                onRefreshSnapshot(eval.examType, true)
            }
            showMessage("Paper promoted to trusted dataset & models re-evaluated!")
        }
    }

    fun linkAnswerKeyToPaper(paper: UploadedPaperEntity, rawKeyText: String) {
        val parsedKeys = DocumentParser.parseAnswerKeyMap(rawKeyText)
        if (parsedKeys.isEmpty()) return showMessage("No valid answer-key entries found (try '1: A', '1, C', or JSON).")
        scope.launch {
            val matched = withContext(Dispatchers.IO) {
                var count = 0
                dao.getQuestionsForPaper(paper.id).forEach { q ->
                    val ans = parsedKeys[q.questionNumber]
                    if (!ans.isNullOrBlank()) {
                        dao.updateQuestion(q.copy(correctAnswer = ans))
                        count++
                    }
                }
                uiState.update { it.copy(verifyingPaperQuestions = dao.getQuestionsForPaper(paper.id)) }
                count
            }
            showMessage("Linked $matched/${parsedKeys.size} answer(s) to ${paper.paperCode}.")
        }
    }

    fun addCustomSyllabusTopic(examType: String, subject: String, chapterName: String, topicName: String, subtopicName: String, keywords: String) {
        if (chapterName.isBlank() || topicName.isBlank()) return showMessage("Enter both chapter and topic name.")
        scope.launch {
            withContext(Dispatchers.IO) {
                dao.insertSyllabusTopic(
                    SyllabusTopicEntity(
                        id = "CUST_${examType.take(6)}_${System.currentTimeMillis()}", examType = examType,
                        subject = subject.ifBlank { Subjects.PHYSICS }, unitName = chapterName.trim(),
                        chapterName = chapterName.trim(), topicName = topicName.trim(),
                        subtopicName = subtopicName.trim().ifBlank { topicName.trim() },
                        syllabusVersion = dao.getExamCategories().firstOrNull { it.id == examType }?.syllabusVersion ?: "Custom",
                        syllabusStatus = SyllabusStatuses.ACTIVE, effectiveFromYear = 2024,
                        keywordsCsv = keywords.trim().ifBlank { "${chapterName.trim()},${topicName.trim()}" },
                    )
                )
                onInvalidatePredictions(examType)
                onRefreshSnapshot(examType, false)
            }
            showMessage("Added syllabus topic '$topicName'. Predictions marked stale.")
        }
    }

    fun deleteSyllabusTopic(examType: String, topicId: String) {
        scope.launch {
            withContext(Dispatchers.IO) {
                dao.deleteSyllabusTopic(topicId)
                onInvalidatePredictions(examType)
                onRefreshSnapshot(examType, false)
            }
            showMessage("Removed syllabus topic. Predictions marked stale.")
        }
    }

    fun deletePaper(paper: UploadedPaperEntity) {
        scope.launch {
            withContext(Dispatchers.IO) {
                if (paper.localFilePath.isNotBlank()) runCatching { File(paper.localFilePath).takeIf { it.exists() }?.delete() }
                dao.deletePaper(paper.id)
                onInvalidatePredictions(paper.examType)
                onRefreshSnapshot(paper.examType, true)
            }
            showMessage("Removed paper, deleted local file, and updated predictions.")
        }
    }
}
