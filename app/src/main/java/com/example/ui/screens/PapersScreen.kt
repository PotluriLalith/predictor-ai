package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.ExamTypes
import com.example.data.db.PostExamEvaluationEntity
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.ml.BulkProcessingReport
import com.example.ml.ExtractedQuestionDraft
import com.example.ui.MainUiState
import com.example.ui.components.ExamCategorySelector
import com.example.ui.components.HonestyBanner
import com.example.ui.components.JeeCard
import com.example.ui.components.StatusPill
import com.example.ui.components.SubjectBadge
import com.example.ui.theme.LocalJeeColors
import kotlin.math.roundToInt

@Composable
fun PapersScreen(
    state: MainUiState,
    onSelectExam: (String) -> Unit,
    onCreateCustomExam: (name: String, board: String, marksPerQ: Int, negativeMarks: Int, streamGroup: String, subjectsCsv: String) -> Unit,
    onPickBulkDocuments: () -> Unit,
    onPickBulkImages: () -> Unit,
    onCancelImport: () -> Unit,
    onImportPastedText: (String, String) -> Unit,
    onUpdateDraft: (Int, ExtractedQuestionDraft) -> Unit,
    onRemoveDraft: (Int) -> Unit,
    onAddManualDraft: () -> Unit,
    onDismissPending: () -> Unit,
    onCommitPending: (examType: String, year: Int, session: String, shift: String, code: String, postExamEval: Boolean) -> Unit,
    onDismissBulkReport: () -> Unit,
    onOpenPaperForVerification: (Long) -> Unit,
    onClosePaperVerification: () -> Unit,
    onSavePaperMetadata: (UploadedPaperEntity) -> Unit,
    onReassignExam: (UploadedPaperEntity, String) -> Unit,
    onVerifyAndTrustPaper: (UploadedPaperEntity, Boolean) -> Unit,
    onTogglePaperSelected: (paperId: Long, selected: Boolean) -> Unit,
    onUpdateQuestion: (QuestionEntity) -> Unit,
    onAddQuestionToPaper: (paper: UploadedPaperEntity, subject: String, chapter: String, text: String, answer: String, difficulty: String) -> Unit,
    onDeleteQuestionFromPaper: (QuestionEntity) -> Unit,
    onLinkAnswerKey: (UploadedPaperEntity, String) -> Unit = { _, _ -> },
    onVerifyAllMappedQuestions: (Long) -> Unit = {},
    onAddSyllabusTopic: (examType: String, subject: String, chapter: String, topic: String, subtopic: String, keywords: String) -> Unit = { _, _, _, _, _, _ -> },
    onDeleteSyllabusTopic: (examType: String, topicId: String) -> Unit = { _, _ -> },
    onPromoteEvaluation: (PostExamEvaluationEntity) -> Unit,
    onDeletePaper: (UploadedPaperEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    // If a paper is currently open in the verification editor, show that focused editor
    val activeVerifyingPaper = state.verifyingPaper
    if (activeVerifyingPaper != null) {
        PaperVerificationEditor(
            paper = activeVerifyingPaper,
            questions = state.verifyingPaperQuestions,
            examCategories = state.examCategories,
            onBack = onClosePaperVerification,
            onSaveMetadata = onSavePaperMetadata,
            onReassignExam = onReassignExam,
            onVerifyAndTrust = onVerifyAndTrustPaper,
            onUpdateQuestion = onUpdateQuestion,
            onAddQuestion = onAddQuestionToPaper,
            onDeleteQuestion = onDeleteQuestionFromPaper,
            onLinkAnswerKey = onLinkAnswerKey,
            onVerifyAllMapped = onVerifyAllMappedQuestions,
            modifier = modifier,
        )
        return
    }

    val snap = state.currentSnapshot
    val ext = LocalJeeColors.current
    var showPasteBox by remember { mutableStateOf(false) }
    var showSyllabusEditor by remember { mutableStateOf(false) }
    var sylSubject by remember(state.activeExamType) {
        mutableStateOf(state.activeCategory?.subjectList()?.firstOrNull() ?: Subjects.PHYSICS)
    }
    var sylChapter by remember { mutableStateOf("") }
    var sylTopic by remember { mutableStateOf("") }
    var sylKeywords by remember { mutableStateOf("") }
    var pasteTitle by remember { mutableStateOf("JEE_Paper_2026_S1.txt") }
    var pasteText by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("ALL") }

    var metaYear by remember(state.pendingParseResult) {
        mutableStateOf((state.pendingParseResult?.detectedYear ?: 2026).toString())
    }
    var metaSession by remember(state.pendingParseResult) {
        mutableStateOf(state.pendingParseResult?.detectedSession ?: if (state.activeExamType == ExamTypes.JEE_ADVANCED) "Paper 1" else "Session 1")
    }
    var metaShift by remember(state.pendingParseResult) {
        mutableStateOf(state.pendingParseResult?.detectedShift ?: "Shift 1 (Morning)")
    }
    var metaCode by remember(state.pendingParseResult) {
        mutableStateOf(state.pendingParseResult?.filename?.substringBeforeLast(".")?.take(16) ?: "OFFICIAL-2026")
    }
    var isPostExamEval by remember { mutableStateOf(false) }

    val filteredPapers = remember(snap.papers, statusFilter) {
        if (statusFilter == "ALL") snap.papers
        else snap.papers.filter { it.verificationStatus == statusFilter }
    }

    val verifiedCount = snap.papers.count { it.verificationStatus == VerificationStatuses.VERIFIED }
    val pendingCount = snap.papers.count {
        it.verificationStatus == VerificationStatuses.NEEDS_VERIFICATION ||
            it.verificationStatus == VerificationStatuses.PROCESSED
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text("My Question Paper Library", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "100% local, permanent device storage. $verifiedCount verified • $pendingCount awaiting review.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            ExamCategorySelector(
                categories = state.examCategories,
                activeExamType = state.activeExamType,
                onSelect = onSelectExam,
                onCreateCustom = onCreateCustomExam,
            )
        }

        // Bulk Import Actions Card
        item {
            JeeCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Bulk Import Papers", style = MaterialTheme.typography.titleMedium)
                        StatusPill("ZIP Supported", MaterialTheme.colorScheme.primary)
                    }
                    Text(
                        "Select multiple PDFs, DOCX, TXT, CSV, JSON, ZIP archives, or scanned JPG/PNG images at once. Zero storage permissions required.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onPickBulkDocuments,
                            modifier = Modifier.weight(1.2f).height(48.dp).testTag("upload_pdf_button"),
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Papers / ZIP", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onPickBulkImages,
                            modifier = Modifier.weight(0.9f).height(48.dp).testTag("upload_image_button"),
                        ) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scans", maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showPasteBox = !showPasteBox },
                            modifier = Modifier.weight(1.2f).height(48.dp),
                        ) {
                            Text(if (showPasteBox) "Hide Paste" else "Paste Text", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showSyllabusEditor = !showSyllabusEditor },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("edit_syllabus_button"),
                        ) {
                            Text(if (showSyllabusEditor) "Hide Syllabus" else "Edit Syllabus", maxLines = 1)
                        }
                    }

                    if (showSyllabusEditor) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Syllabus Topics for ${ExamTypes.shortName(state.activeExamType)} (${snap.syllabus.size} topics)",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            OutlinedTextField(
                                value = sylSubject,
                                onValueChange = { sylSubject = it },
                                label = { Text("Subject") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = sylChapter,
                                    onValueChange = { sylChapter = it },
                                    label = { Text("Chapter") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = sylTopic,
                                    onValueChange = { sylTopic = it },
                                    label = { Text("Topic") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            OutlinedTextField(
                                value = sylKeywords,
                                onValueChange = { sylKeywords = it },
                                label = { Text("Keywords (comma-separated)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    if (sylChapter.isNotBlank() && sylTopic.isNotBlank()) {
                                        onAddSyllabusTopic(
                                            state.activeExamType,
                                            sylSubject,
                                            sylChapter,
                                            sylTopic,
                                            sylTopic,
                                            sylKeywords,
                                        )
                                        sylChapter = ""
                                        sylTopic = ""
                                        sylKeywords = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("add_syllabus_topic_button"),
                            ) {
                                Text("Add Chapter / Topic")
                            }
                            val customTopics = snap.syllabus.filter { it.id.startsWith("CUST_") }
                            customTopics.forEach { t ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${t.subject} • ${t.chapterName}: ${t.topicName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { onDeleteSyllabusTopic(state.activeExamType, t.id) }) {
                                        Text("Remove")
                                    }
                                }
                            }
                        }
                    }

                    if (showPasteBox) {
                        OutlinedTextField(
                            value = pasteTitle,
                            onValueChange = { pasteTitle = it },
                            label = { Text("Paper Name / Code") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = pasteText,
                            onValueChange = { pasteText = it },
                            label = { Text("Paste numbered questions (Q1. ... A) ... B) ...)") },
                            modifier = Modifier.fillMaxWidth().height(130.dp),
                            placeholder = { Text("Q1. Two capacitors of 4 uF are in series... A) 2 uF B) 4 uF Ans: A") },
                        )
                        Button(
                            onClick = {
                                onImportPastedText(pasteTitle, pasteText)
                                showPasteBox = false
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Text("Extract & Classify Locally")
                        }
                    }
                }
            }
        }

        // Active Bulk Import Progress Card
        if (state.isImporting) {
            item {
                JeeCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Importing ${state.importProgressCurrent}/${state.importProgressTotal.coerceAtLeast(1)}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            TextButton(
                                onClick = onCancelImport,
                                modifier = Modifier.testTag("cancel_import_inline_button"),
                            ) {
                                Text("Cancel")
                            }
                        }
                        LinearProgressIndicator(
                            progress = {
                                if (state.importProgressTotal > 0) {
                                    (state.importProgressCurrent.toFloat() / state.importProgressTotal).coerceIn(0f, 1f)
                                } else 0f
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = state.importProgressStage.ifBlank { state.busyMessage },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Bulk Processing Report Card
        state.lastBulkReport?.let { report ->
            item {
                BulkProcessingReportCard(
                    report = report,
                    onDismiss = onDismissBulkReport,
                )
            }
        }

        // Pending Verification Editor (for pasted text imports)
        state.pendingParseResult?.let { parse ->
            item {
                JeeCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Verify Extraction: ${parse.filename}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            TextButton(onClick = onDismissPending) { Text("Cancel") }
                        }
                        if (parse.isFileDuplicate) {
                            HonestyBanner(
                                text = "Duplicate SHA-256 hash detected! Matches existing record: ${parse.duplicateOfPaperLabel}.",
                                isWarning = true,
                            )
                        }
                        Text(parse.extractionNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = metaYear,
                                onValueChange = { metaYear = it.filter(Char::isDigit).take(4) },
                                label = { Text("Year") },
                                singleLine = true,
                                modifier = Modifier.weight(0.7f),
                            )
                            OutlinedTextField(
                                value = metaSession,
                                onValueChange = { metaSession = it },
                                label = { Text("Session / Paper") },
                                singleLine = true,
                                modifier = Modifier.weight(1.3f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = metaShift,
                                onValueChange = { metaShift = it },
                                label = { Text("Shift") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = metaCode,
                                onValueChange = { metaCode = it },
                                label = { Text("Paper Code") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = isPostExamEval,
                                onCheckedChange = { isPostExamEval = it },
                            )
                            Column {
                                Text("Evaluate against last prediction first", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                Text("Keeps paper out of training until you review prediction accuracy.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onAddManualDraft, modifier = Modifier.weight(1f).height(48.dp)) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add Q")
                            }
                            Button(
                                onClick = {
                                    onCommitPending(
                                        parse.detectedExamType ?: state.activeExamType,
                                        metaYear.toIntOrNull() ?: 2026,
                                        metaSession,
                                        metaShift,
                                        metaCode,
                                        isPostExamEval,
                                    )
                                },
                                modifier = Modifier.weight(1.4f).height(48.dp),
                            ) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save Verified")
                            }
                        }
                    }
                }
            }

            itemsIndexed(state.pendingDrafts) { idx, draft ->
                DraftQuestionCard(
                    draft = draft,
                    onUpdate = { onUpdateDraft(idx, it) },
                    onRemove = { onRemoveDraft(idx) },
                )
            }
        }

        // Post-Exam Evaluations History
        if (snap.postExamEvaluations.isNotEmpty()) {
            item {
                Text("Post-Exam Prediction Evaluations", style = MaterialTheme.typography.titleMedium)
            }
            items(snap.postExamEvaluations, key = { "eval_${it.id}" }) { ev ->
                JeeCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${ev.year} ${ev.session} • ${ev.shift}", style = MaterialTheme.typography.titleSmall)
                            StatusPill(
                                text = "Recall ${(ev.topicRecall * 100).roundToInt()}%",
                                color = if (ev.topicRecall >= 0.6) ext.confVeryHigh else ext.confMedium,
                            )
                        }
                        Text(ev.summaryText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "Hits: ${ev.matchedTopicHits} | Missed: ${ev.missedTopicCount} | Ch MAE: ${"%.2f".format(ev.chapterWeightageMae)} | Diff Match: ${(ev.difficultyMatchRate * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        if (!ev.promotedToTraining) {
                            FilledTonalButton(
                                onClick = { onPromoteEvaluation(ev) },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) {
                                Text("Promote to Training & Re-Evaluate Models")
                            }
                        } else {
                            StatusPill("Promoted to Training", ext.confVeryHigh)
                        }
                    }
                }
            }
        }

        // Verification Status Filter Pills
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Stored ${state.activeCategory?.displayName ?: ExamTypes.shortName(snap.examType)} Papers (${filteredPapers.size}/${snap.papers.size})",
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        "ALL" to "All",
                        VerificationStatuses.VERIFIED to "Verified",
                        VerificationStatuses.NEEDS_VERIFICATION to "Needs Verify",
                        VerificationStatuses.PROCESSED to "Processed",
                        VerificationStatuses.FAILED to "Failed",
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = statusFilter == key,
                            onClick = { statusFilter = key },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
            }
        }

        if (filteredPapers.isEmpty()) {
            item {
                JeeCard {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.FolderZip, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("No papers match this filter yet.", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Upload single or bulk papers (PDF, DOCX, TXT, CSV, JSON, ZIP, or scanned images) above to build this isolated exam library.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        items(filteredPapers, key = { it.id }) { paper ->
            LibraryPaperCard(
                paper = paper,
                onToggleSelected = { selected -> onTogglePaperSelected(paper.id, selected) },
                onVerify = { onOpenPaperForVerification(paper.id) },
                onDelete = { onDeletePaper(paper) },
            )
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun BulkProcessingReportCard(
    report: BulkProcessingReport,
    onDismiss: () -> Unit,
) {
    val ext = LocalJeeColors.current
    var expanded by remember { mutableStateOf(false) }

    JeeCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Upload Processing Report", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Uploaded: ${report.totalUploaded}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text("Processed: ${report.successfullyProcessed}", style = MaterialTheme.typography.labelSmall, color = ext.confHigh)
                Text("Needs verify: ${report.needsVerification}", style = MaterialTheme.typography.labelSmall, color = ext.confMedium)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Extracted Qs: ${report.totalExtractedQuestions}", style = MaterialTheme.typography.labelSmall)
                Text("Missing Qs: ${report.missingQuestions}", style = MaterialTheme.typography.labelSmall)
                Text("Dup papers: ${report.duplicatePapers}", style = MaterialTheme.typography.labelSmall)
            }
            if (report.failed > 0 || report.duplicateQuestions > 0) {
                Text(
                    "Failed files: ${report.failed} • Suspected duplicate Qs: ${report.duplicateQuestions}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (report.details.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (expanded) "Hide file-by-file log" else "View file-by-file log (${report.details.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = "Toggle log details",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        HorizontalDivider(color = ext.borderSubtle)
                        report.details.take(30).forEach { line ->
                            Text("• $line", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryPaperCard(
    paper: UploadedPaperEntity,
    onToggleSelected: (Boolean) -> Unit,
    onVerify: () -> Unit,
    onDelete: () -> Unit,
) {
    val ext = LocalJeeColors.current
    val vColor = when (paper.verificationStatus) {
        VerificationStatuses.VERIFIED -> ext.confVeryHigh
        VerificationStatuses.PROCESSED -> MaterialTheme.colorScheme.primary
        VerificationStatuses.NEEDS_VERIFICATION -> ext.confMedium
        VerificationStatuses.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    JeeCard {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = paper.selectedForPrediction,
                    onCheckedChange = onToggleSelected,
                    modifier = Modifier.testTag("select_paper_${paper.id}"),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(VerificationStatuses.displayLabel(paper.verificationStatus), vColor)
                        StatusPill(
                            text = when (paper.sourceType) {
                                SourceTypes.POST_EXAM_EVAL -> "Post-Exam"
                                SourceTypes.CURATED_REFERENCE -> "Legacy Archive"
                                else -> "User Upload"
                            },
                            color = when (paper.sourceType) {
                                SourceTypes.POST_EXAM_EVAL -> ext.confMedium
                                SourceTypes.CURATED_REFERENCE -> MaterialTheme.colorScheme.error
                                else -> ext.confHigh
                            },
                        )
                        if (paper.notes.contains("uncertain", ignoreCase = true)) {
                            StatusPill("Check Exam/Year", MaterialTheme.colorScheme.tertiary)
                        }
                    }
                    Text(
                        "${paper.year} • ${paper.session} • ${paper.shift}",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${paper.paperCode} • ${paper.totalQuestions} Qs • Miss ${paper.missingQuestionCount} • Dup ${paper.duplicateQuestionCount} • SHA ${paper.fileHash.take(8)}…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onVerify,
                    modifier = Modifier.height(48.dp).testTag("verify_paper_${paper.id}"),
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (paper.verificationStatus == VerificationStatuses.VERIFIED) "Review / Edit" else "Verify Now", maxLines = 1)
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = "Delete paper ${paper.paperCode}",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun DraftQuestionCard(
    draft: ExtractedQuestionDraft,
    onUpdate: (ExtractedQuestionDraft) -> Unit,
    onRemove: () -> Unit,
) {
    val ext = LocalJeeColors.current
    JeeCard {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Q${draft.questionNumber}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    SubjectBadge(draft.subject)
                    StatusPill("Ext ${(draft.extractionConfidence * 100).roundToInt()}%", ext.confHigh)
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Remove draft question", tint = MaterialTheme.colorScheme.error)
                }
            }
            if (draft.isDuplicateSuspect) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Near-duplicate suspect: ${draft.duplicateNote}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            OutlinedTextField(
                value = draft.questionText,
                onValueChange = { onUpdate(draft.copy(questionText = it)) },
                label = { Text("Extracted Question Text") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.chapterName,
                    onValueChange = { onUpdate(draft.copy(chapterName = it)) },
                    label = { Text("Chapter") },
                    singleLine = true,
                    modifier = Modifier.weight(1.2f),
                )
                OutlinedTextField(
                    value = draft.correctAnswer,
                    onValueChange = { onUpdate(draft.copy(correctAnswer = it)) },
                    label = { Text("Answer") },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f),
                )
            }
            Text(
                "Topic: ${draft.topicName} • Archetype: ${draft.archetype} • ${draft.difficulty} • Map ${(draft.mappingConfidence * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
