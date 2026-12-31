package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.db.ExamCategoryEntity
import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.ml.QuestionTextNormalizer
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.theme.LocalJeeColors
import kotlin.math.roundToInt

/**
 * Full-screen in-app editor for inspecting and verifying extracted questions
 * and paper metadata before trusting a paper in the prediction dataset.
 */
@Composable
fun PaperVerificationEditor(
    paper: UploadedPaperEntity,
    questions: List<QuestionEntity>,
    examCategories: List<ExamCategoryEntity>,
    onBack: () -> Unit,
    onSaveMetadata: (UploadedPaperEntity) -> Unit,
    onReassignExam: (UploadedPaperEntity, String) -> Unit,
    onVerifyAndTrust: (UploadedPaperEntity, Boolean) -> Unit,
    onUpdateQuestion: (QuestionEntity) -> Unit,
    onAddQuestion: (paper: UploadedPaperEntity, subject: String, chapter: String, text: String, answer: String, difficulty: String) -> Unit,
    onDeleteQuestion: (QuestionEntity) -> Unit,
    onLinkAnswerKey: (UploadedPaperEntity, String) -> Unit = { _, _ -> },
    onVerifyAllMapped: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val ext = LocalJeeColors.current

    val activeCat = remember(examCategories, paper.examType) {
        examCategories.firstOrNull { it.id == paper.examType }
    }
    val availableSubjects = remember(activeCat) {
        activeCat?.subjectList()?.ifEmpty { Subjects.ALL } ?: Subjects.ALL
    }

    var pendingReassignExamId by remember { mutableStateOf<String?>(null) }

    var board by remember(paper.id) { mutableStateOf(paper.board) }
    var year by remember(paper.id) { mutableStateOf(paper.year.toString()) }
    var academicYear by remember(paper.id) { mutableStateOf(paper.academicYear) }
    var session by remember(paper.id) { mutableStateOf(paper.session) }
    var shift by remember(paper.id) { mutableStateOf(paper.shift) }
    var paperNumber by remember(paper.id) { mutableStateOf(paper.paperNumber) }
    var paperSet by remember(paper.id) { mutableStateOf(paper.paperSet) }
    var syllabusVersion by remember(paper.id) { mutableStateOf(paper.syllabusVersion) }
    var subjectScope by remember(paper.id) { mutableStateOf(paper.subjectScope.ifBlank { "Unknown" }) }
    var expectedQuestionCount by remember(paper.id) { mutableStateOf(if (paper.expectedQuestionCount > 0) paper.expectedQuestionCount.toString() else "") }
    var missingPagesCsv by remember(paper.id) { mutableStateOf(paper.missingPagesCsv) }
    var coveredSubjectsCsv by remember(paper.id) { mutableStateOf(paper.coveredSubjectsCsv) }
    var coveredSectionsCsv by remember(paper.id) { mutableStateOf(paper.coveredSectionsCsv) }
    var coveredQuestionRangesCsv by remember(paper.id) { mutableStateOf(paper.coveredQuestionRangesCsv) }
    var unknownQuestionRangesCsv by remember(paper.id) { mutableStateOf(paper.unknownQuestionRangesCsv) }
    var confirmedTopicIdsCsv by remember(paper.id) { mutableStateOf(paper.confirmedTopicIdsCsv) }
    var coverageConfirmedBy by remember(paper.id) { mutableStateOf(paper.coverageConfirmedBy) }
    var coverageConfirmedScopeNote by remember(paper.id) { mutableStateOf(paper.coverageConfirmedScopeNote) }

    var showAddForm by remember { mutableStateOf(false) }
    var showAnswerKeyForm by remember { mutableStateOf(false) }
    var reviewFlaggedOnly by remember { mutableStateOf(false) }
    var answerKeyText by remember { mutableStateOf("") }
    var newSubject by remember(paper.id) { mutableStateOf(availableSubjects.firstOrNull() ?: Subjects.PHYSICS) }
    var newChapter by remember { mutableStateOf("") }
    var newText by remember { mutableStateOf("") }
    var newAnswer by remember { mutableStateOf("") }
    var newDifficulty by remember { mutableStateOf("Moderate") }

    fun currentMetadata(): UploadedPaperEntity = paper.copy(
        board = board.trim(),
        year = year.toIntOrNull() ?: paper.year,
        academicYear = academicYear.trim(),
        session = session.trim(),
        shift = shift.trim(),
        paperNumber = paperNumber.trim(),
        paperSet = paperSet.trim(),
        syllabusVersion = syllabusVersion.trim(),
        subjectScope = subjectScope.trim().ifBlank { "Unknown" },
        expectedQuestionCount = expectedQuestionCount.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        missingPagesCsv = missingPagesCsv.trim(),
        coveredSubjectsCsv = coveredSubjectsCsv.trim(),
        coveredSectionsCsv = coveredSectionsCsv.trim(),
        coveredQuestionRangesCsv = coveredQuestionRangesCsv.trim(),
        unknownQuestionRangesCsv = unknownQuestionRangesCsv.trim(),
        confirmedTopicIdsCsv = confirmedTopicIdsCsv.trim(),
        coverageConfirmedBy = coverageConfirmedBy.trim(),
        coverageConfirmedScopeNote = coverageConfirmedScopeNote.trim(),
    )

    val completenessIssues = remember(paper, questions) {
        buildList {
            if (paper.pageCount > 1 && paper.processedPages in 0 until paper.pageCount) {
                add("Only ${paper.processedPages}/${paper.pageCount} page(s) processed.")
            }
            if (paper.truncatedQuestionCount > 0) {
                add("${paper.truncatedQuestionCount} question(s) exceeded extraction cap and were truncated.")
            }
            if (paper.missingQuestionCount > 0) {
                add("${paper.missingQuestionCount} question number gap(s) detected.")
            }
            val unassigned = questions.count { !it.isUnreadable && !it.isDuplicate && it.topicId.isBlank() }
            if (unassigned > 0) {
                add("$unassigned question(s) unassigned (classifier abstained — assign topics manually).")
            }
            if (paper.missingPagesCsv.isNotBlank()) {
                add("Missing pages: ${paper.missingPagesCsv} (partial — never counted as absent).")
            }
            if (paper.unknownQuestionRangesCsv.isNotBlank()) {
                add("Unknown question ranges: ${paper.unknownQuestionRangesCsv} (partial — never counted as absent).")
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("verify_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to library")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Verify Paper: ${paper.paperCode}", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                Text(
                    "${VerificationStatuses.displayLabel(paper.verificationStatus)} • ${questions.size} extracted Qs • Missing ${paper.missingQuestionCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (completenessIssues.isNotEmpty() && !paper.partialCoverageConfirmed) {
                item {
                    HonestyBanner(
                        text = "Completeness check: ${completenessIssues.joinToString(" ")} Resolve these or tap 'Confirm Partial Coverage' to include intentionally.",
                        isWarning = true,
                    )
                }
            } else if (paper.verificationStatus != VerificationStatuses.VERIFIED) {
                item {
                    HonestyBanner(
                        text = "Review extracted questions & metadata below. Only Verified papers enter the trusted prediction dataset by default.",
                        isWarning = true,
                    )
                }
            }

            // Metadata Card
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Paper Metadata & Reference", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "File: ${paper.filename} • SHA ${paper.fileHash.take(12)}…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (examCategories.isNotEmpty()) {
                            Text(
                                "Assigned Examination (tap to move & re-classify)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                examCategories.forEach { cat ->
                                    FilterChip(
                                        selected = cat.id == paper.examType,
                                        onClick = {
                                            if (cat.id != paper.examType) {
                                                pendingReassignExamId = cat.id
                                            }
                                        },
                                        label = { Text(cat.displayName, maxLines = 1) },
                                        modifier = Modifier.testTag("reassign_exam_${cat.id.lowercase()}"),
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = year,
                                onValueChange = { year = it.filter(Char::isDigit).take(4) },
                                label = { Text("Year") },
                                singleLine = true,
                                modifier = Modifier.weight(0.7f),
                            )
                            OutlinedTextField(
                                value = academicYear,
                                onValueChange = { academicYear = it },
                                label = { Text("Academic Yr") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = board,
                                onValueChange = { board = it },
                                label = { Text("Board") },
                                singleLine = true,
                                modifier = Modifier.weight(1.3f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = session,
                                onValueChange = { session = it },
                                label = { Text("Session") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = shift,
                                onValueChange = { shift = it },
                                label = { Text("Shift") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = paperNumber,
                                onValueChange = { paperNumber = it },
                                label = { Text("Paper #") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = paperSet,
                                onValueChange = { paperSet = it },
                                label = { Text("Set") },
                                singleLine = true,
                                modifier = Modifier.weight(0.8f),
                            )
                            OutlinedTextField(
                                value = syllabusVersion,
                                onValueChange = { syllabusVersion = it },
                                label = { Text("Syllabus") },
                                singleLine = true,
                                modifier = Modifier.weight(1.2f),
                            )
                        }
                        Text(
                            "Subject Scope (Unknown NEVER counts as absent for any subject)",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (subjectScope.equals("Unknown", true)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            (listOf("All", "Unknown") + availableSubjects).distinct().forEach { sc ->
                                FilterChip(
                                    selected = subjectScope.equals(sc, ignoreCase = true),
                                    onClick = { subjectScope = sc },
                                    label = { Text(sc, maxLines = 1) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = expectedQuestionCount,
                            onValueChange = { expectedQuestionCount = it.filter(Char::isDigit).take(4) },
                            label = { Text("Expected Total Questions (detects missing trailing Qs)") },
                            placeholder = { Text("e.g. 75 for JEE Main, 160 for EAPCET") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Coverage Tracking (requires subject + section + range before negative evidence)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = missingPagesCsv,
                                onValueChange = { missingPagesCsv = it },
                                label = { Text("Missing Pages") },
                                placeholder = { Text("e.g. 4,5") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = unknownQuestionRangesCsv,
                                onValueChange = { unknownQuestionRangesCsv = it },
                                label = { Text("Unknown Q Ranges") },
                                placeholder = { Text("e.g. 51-90") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedTextField(
                            value = coveredSubjectsCsv,
                            onValueChange = { coveredSubjectsCsv = it },
                            label = { Text("Cleanly Covered Subjects (optional CSV)") },
                            placeholder = { Text("e.g. Physics,Chemistry") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = coveredSectionsCsv,
                                onValueChange = { coveredSectionsCsv = it },
                                label = { Text("Covered Sections") },
                                placeholder = { Text("e.g. Sec A,Sec B") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = coveredQuestionRangesCsv,
                                onValueChange = { coveredQuestionRangesCsv = it },
                                label = { Text("Covered Q Ranges") },
                                placeholder = { Text("e.g. 1-50") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedTextField(
                            value = confirmedTopicIdsCsv,
                            onValueChange = { confirmedTopicIdsCsv = it },
                            label = { Text("Confirmed Topic IDs — checked for BOTH presence & absence") },
                            placeholder = { Text("e.g. phy_elec_cap,chem_kin_1st") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = coverageConfirmedBy,
                                onValueChange = { coverageConfirmedBy = it },
                                label = { Text("Confirmed By") },
                                placeholder = { Text("e.g. User") },
                                singleLine = true,
                                modifier = Modifier.weight(0.75f),
                            )
                            OutlinedTextField(
                                value = coverageConfirmedScopeNote,
                                onValueChange = { coverageConfirmedScopeNote = it },
                                label = { Text("Coverage Audit Note") },
                                placeholder = { Text("Scope verified") },
                                singleLine = true,
                                modifier = Modifier.weight(1.25f),
                            )
                        }
                        if (paper.coverageConfirmedAt > 0L) {
                            val dateStr = remember(paper.coverageConfirmedAt) {
                                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                                    .format(java.util.Date(paper.coverageConfirmedAt))
                            }
                            Text(
                                "Coverage last confirmed: $dateStr${if (paper.coverageConfirmedBy.isNotBlank()) " by ${paper.coverageConfirmedBy}" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val expQ = expectedQuestionCount.toIntOrNull() ?: 0
                        val hasBlockingIssues = !paper.partialCoverageConfirmed && (
                            subjectScope.equals("Unknown", true) ||
                                (expQ > 0 && paper.totalQuestions < expQ) ||
                                (paper.pageCount > 1 && paper.processedPages in 0 until paper.pageCount) ||
                                paper.truncatedQuestionCount > 0 ||
                                paper.missingQuestionCount > 0 ||
                                missingPagesCsv.isNotBlank() ||
                                unknownQuestionRangesCsv.isNotBlank()
                            )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onSaveMetadata(currentMetadata()) },
                                modifier = Modifier.weight(1f).height(48.dp).testTag("save_paper_metadata_button"),
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save Meta", maxLines = 1)
                            }
                            Button(
                                onClick = { onVerifyAndTrust(currentMetadata(), hasBlockingIssues) },
                                modifier = Modifier.weight(1.4f).height(48.dp).testTag("verify_trust_paper_button"),
                            ) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (hasBlockingIssues) "Confirm Partial & Verify" else "Verify & Trust",
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // Add Question & Link Answer Key Section
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showAddForm = !showAddForm
                            if (showAddForm) showAnswerKeyForm = false
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("toggle_add_question_button"),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (showAddForm) "Hide Add" else "Add Q", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            showAnswerKeyForm = !showAnswerKeyForm
                            if (showAnswerKeyForm) showAddForm = false
                        },
                        modifier = Modifier.weight(1.2f).height(48.dp).testTag("toggle_answer_key_button"),
                    ) {
                        Text(if (showAnswerKeyForm) "Hide Key" else "Link Answer Key", maxLines = 1)
                    }
                }
            }

            if (showAnswerKeyForm) {
                item {
                    JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Link Official Answer Key", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Paste CSV ('1, A'), text ('Q1: B', '2. 42'), or JSON ([{\"questionNumber\":1,\"correctAnswer\":\"A\"}]). Matches by question number.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = answerKeyText,
                                onValueChange = { answerKeyText = it },
                                label = { Text("Answer Key Entries") },
                                modifier = Modifier.fillMaxWidth().height(110.dp).testTag("answer_key_input"),
                            )
                            Button(
                                onClick = {
                                    if (answerKeyText.isNotBlank()) {
                                        onLinkAnswerKey(paper, answerKeyText)
                                        answerKeyText = ""
                                        showAnswerKeyForm = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("apply_answer_key_button"),
                            ) {
                                Text("Match & Apply Answers")
                            }
                        }
                    }
                }
            }

            if (showAddForm) {
                item {
                    JeeCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("New Question", style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                availableSubjects.forEach { subj ->
                                    FilterChip(
                                        selected = newSubject == subj,
                                        onClick = { newSubject = subj },
                                        label = { Text(subj, maxLines = 1) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = newChapter,
                                onValueChange = { newChapter = it },
                                label = { Text("Chapter (auto-detected if blank)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = newText,
                                onValueChange = { newText = it },
                                label = { Text("Question Text") },
                                modifier = Modifier.fillMaxWidth().height(100.dp),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = newAnswer,
                                    onValueChange = { newAnswer = it },
                                    label = { Text("Answer") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = newDifficulty,
                                    onValueChange = { newDifficulty = it },
                                    label = { Text("Difficulty") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Button(
                                onClick = {
                                    if (newText.isNotBlank()) {
                                        onAddQuestion(paper, newSubject, newChapter, newText, newAnswer, newDifficulty)
                                        newChapter = ""
                                        newText = ""
                                        newAnswer = ""
                                        showAddForm = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) {
                                Text("Add Question to Paper")
                            }
                        }
                    }
                }
            }

            item {
                val mappedUnverified = questions.count { !it.isVerified && !it.isUnreadable && !it.isDuplicate && it.topicId.isNotBlank() }
                val flaggedCount = remember(questions) {
                    questions.count { com.example.ml.QuestionTextNormalizer.isQuestionFlagged(it) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Extracted Questions (${questions.size})", style = MaterialTheme.typography.titleMedium)
                        if (mappedUnverified > 0) {
                            OutlinedButton(
                                onClick = { onVerifyAllMapped(paper.id) },
                                modifier = Modifier.height(48.dp).testTag("verify_all_mapped_button"),
                            ) {
                                Text("Verify Mapped ($mappedUnverified)", maxLines = 1)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !reviewFlaggedOnly,
                            onClick = { reviewFlaggedOnly = false },
                            label = { Text("All (${questions.size})") },
                            modifier = Modifier.testTag("filter_all_questions"),
                        )
                        FilterChip(
                            selected = reviewFlaggedOnly,
                            onClick = { reviewFlaggedOnly = true },
                            label = { Text("Review Flagged Only ($flaggedCount)") },
                            modifier = Modifier.testTag("filter_flagged_questions"),
                        )
                    }
                }
            }

            val visibleQuestions = if (reviewFlaggedOnly) {
                questions.filter { com.example.ml.QuestionTextNormalizer.isQuestionFlagged(it) }
            } else {
                questions
            }

            if (visibleQuestions.isEmpty()) {
                item {
                    JeeCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                if (reviewFlaggedOnly) "Zero flagged questions — all extracted items passed quality checks!" else "No questions extracted automatically.",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                if (reviewFlaggedOnly) "Tap 'All' to inspect every question or verify the paper above."
                                else "Scanned image PDFs or photos without embedded text need manual entry or text OCR review above.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            items(visibleQuestions, key = { it.id }) { q ->
                EditableQuestionCard(
                    question = q,
                    onUpdate = onUpdateQuestion,
                    onDelete = { onDeleteQuestion(q) },
                )
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    pendingReassignExamId?.let { targetExamId ->
        val targetName = examCategories.firstOrNull { it.id == targetExamId }?.displayName ?: ExamTypes.displayName(targetExamId)
        AlertDialog(
            onDismissRequest = { pendingReassignExamId = null },
            title = { Text("Reassign Paper to $targetName?") },
            text = {
                Text(
                    "All ${questions.size} extracted questions will be moved to $targetName and re-classified strictly using $targetName's syllabus and subject list. You should review and verify them again after moving."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingReassignExamId = null
                        onReassignExam(paper, targetExamId)
                    },
                    modifier = Modifier.testTag("confirm_reassign_exam_button"),
                ) {
                    Text("Move & Re-Classify")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingReassignExamId = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun EditableQuestionCard(
    question: QuestionEntity,
    onUpdate: (QuestionEntity) -> Unit,
    onDelete: () -> Unit,
) {
    val ext = LocalJeeColors.current
    var qText by remember(question.id, question.questionText) { mutableStateOf(question.questionText) }
    var chapter by remember(question.id, question.chapterName) { mutableStateOf(question.chapterName) }
    var answer by remember(question.id, question.correctAnswer) { mutableStateOf(question.correctAnswer) }
    var difficulty by remember(question.id, question.difficulty) { mutableStateOf(question.difficulty) }

    JeeCard {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Q${question.questionNumber}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    SubjectBadge(question.subject)
                    StatusPill(
                        "Ext ${(question.extractionConfidence * 100).roundToInt()}%",
                        if (question.extractionConfidence >= 0.72) ext.confHigh else ext.confMedium,
                    )
                    StatusPill(
                        "Uncal. ${(question.mappingConfidence * 100).roundToInt()}%",
                        if (question.isVerified) ext.confVeryHigh else ext.confMedium,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete question ${question.questionNumber}", tint = MaterialTheme.colorScheme.error)
                }
            }

            val qualityFlags = remember(
                question.id,
                question.questionText,
                question.optionsJson,
                question.correctAnswer,
                question.isDuplicate,
                question.isUnreadable,
                question.hasDiagramRef,
                question.topicId,
                question.extractionConfidence,
                question.isVerified,
            ) {
                QuestionTextNormalizer.flagsForQuestion(question).filter { it != "Unverified" }
            }
            if (qualityFlags.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        qualityFlags.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }

            OutlinedTextField(
                value = qText,
                onValueChange = { qText = it },
                label = { Text("Question Text") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = chapter,
                    onValueChange = { chapter = it },
                    label = { Text("Chapter") },
                    singleLine = true,
                    modifier = Modifier.weight(1.2f),
                )
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    label = { Text("Answer") },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = difficulty,
                    onValueChange = { difficulty = it },
                    label = { Text("Difficulty") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        onUpdate(
                            question.copy(
                                questionText = qText.trim(),
                                chapterName = chapter.trim(),
                                correctAnswer = answer.trim(),
                                difficulty = difficulty.trim().ifBlank { "Moderate" },
                                isVerified = true,
                            )
                        )
                    },
                    modifier = Modifier.height(48.dp),
                ) {
                    Text("Save Q")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = question.isUnreadable,
                        onCheckedChange = { onUpdate(question.copy(isUnreadable = it)) },
                    )
                    Text("Unreadable", style = MaterialTheme.typography.labelSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = question.isDuplicate,
                        onCheckedChange = { onUpdate(question.copy(isDuplicate = it)) },
                    )
                    Text("Duplicate", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
