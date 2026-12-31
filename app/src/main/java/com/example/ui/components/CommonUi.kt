package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.ExamCategoryEntity
import com.example.data.db.ExamTypes
import com.example.data.seed.JeeSyllabusCatalog
import com.example.ml.CalibrationBin
import com.example.ml.ModelAggregateMetric
import com.example.ml.YearTrendPoint
import com.example.ui.theme.LocalJeeColors
import com.example.ui.theme.colorForConfidence
import com.example.ui.theme.colorForSubject
import kotlin.math.roundToInt

@Composable
fun ExamSegmentedSwitcher(
    activeExamType: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(ExamTypes.JEE_MAIN to "JEE Main", ExamTypes.JEE_ADVANCED to "JEE Advanced")
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (type, label) ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                onClick = { onSelect(type) },
                selected = activeExamType == type,
                modifier = Modifier.testTag(if (type == ExamTypes.JEE_MAIN) "exam_tab_main" else "exam_tab_advanced"),
            ) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ExamCategorySelector(
    categories: List<ExamCategoryEntity>,
    activeExamType: String,
    onSelect: (String) -> Unit,
    onCreateCustom: ((name: String, board: String, marksPerQ: Int, negativeMarks: Int, streamGroup: String, subjectsCsv: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    val displayList = remember(categories) {
        if (categories.isNotEmpty()) categories
        else ExamTypes.BUILT_IN_IDS.map {
            ExamCategoryEntity(id = it, displayName = ExamTypes.displayName(it), board = ExamTypes.defaultBoard(it))
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        displayList.forEach { cat ->
            FilterChip(
                selected = activeExamType == cat.id,
                onClick = { onSelect(cat.id) },
                label = {
                    Text(
                        text = cat.displayName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier.testTag("exam_chip_${cat.id.lowercase()}"),
            )
        }
        if (onCreateCustom != null) {
            FilterChip(
                selected = false,
                onClick = { showCreateDialog = true },
                leadingIcon = {
                    Icon(Icons.Outlined.Add, contentDescription = "Create custom exam", modifier = Modifier.size(16.dp))
                },
                label = { Text("Custom", maxLines = 1) },
                modifier = Modifier.testTag("create_custom_exam_chip"),
            )
        }
    }

    if (showCreateDialog && onCreateCustom != null) {
        CreateCustomExamDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, board, marks, neg, stream, subjects ->
                showCreateDialog = false
                onCreateCustom(name, board, marks, neg, stream, subjects)
            },
        )
    }
}

@Composable
fun CreateCustomExamDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, board: String, marksPerQ: Int, negativeMarks: Int, streamGroup: String, subjectsCsv: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var board by remember { mutableStateOf("") }
    var marks by remember { mutableStateOf("4") }
    var negative by remember { mutableStateOf("1") }
    var streamGroup by remember { mutableStateOf(JeeSyllabusCatalog.StreamGroups.MPC) }
    var subjectsCsv by remember { mutableStateOf(JeeSyllabusCatalog.StreamGroups.defaultSubjects(JeeSyllabusCatalog.StreamGroups.MPC)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Custom Examination") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Creates a strictly separated local library so papers never mix with other exams.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Exam Name (e.g., BITSAT, NEET, KCET)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("custom_exam_name_input"),
                )
                OutlinedTextField(
                    value = board,
                    onValueChange = { board = it },
                    label = { Text("Board / Authority") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Stream / Group",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JeeSyllabusCatalog.StreamGroups.ALL.forEach { stream ->
                        FilterChip(
                            selected = streamGroup == stream,
                            onClick = {
                                streamGroup = stream
                                subjectsCsv = JeeSyllabusCatalog.StreamGroups.defaultSubjects(stream)
                            },
                            label = { Text(stream, maxLines = 1) },
                            modifier = Modifier.testTag("custom_stream_${stream.lowercase()}"),
                        )
                    }
                }
                OutlinedTextField(
                    value = subjectsCsv,
                    onValueChange = { subjectsCsv = it },
                    label = { Text("Subjects (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("custom_exam_subjects_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = marks,
                        onValueChange = { marks = it.filter(Char::isDigit).take(2) },
                        label = { Text("Marks / Q") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = negative,
                        onValueChange = { negative = it.filter(Char::isDigit).take(2) },
                        label = { Text("Neg Marks") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.trim().length >= 2) {
                        onCreate(
                            name.trim(),
                            board.trim().ifBlank { "Custom" },
                            marks.toIntOrNull()?.coerceAtLeast(1) ?: 4,
                            negative.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                            streamGroup,
                            subjectsCsv.trim().ifBlank { JeeSyllabusCatalog.StreamGroups.defaultSubjects(streamGroup) },
                        )
                    }
                },
                modifier = Modifier.testTag("confirm_custom_exam_button"),
            ) {
                Text("Create Library")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun JeeCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    val ext = LocalJeeColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, ext.borderSubtle),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        content()
    }
}

@Composable
fun ConfidenceBadge(
    label: String,
    modifier: Modifier = Modifier,
) {
    val ext = LocalJeeColors.current
    val tint = ext.colorForConfidence(label)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = tint.copy(alpha = 0.13f),
    ) {
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun SubjectBadge(
    subject: String,
    modifier: Modifier = Modifier,
) {
    val ext = LocalJeeColors.current
    val tint = ext.colorForSubject(subject)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = tint.copy(alpha = 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(tint)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = subject,
                color = tint,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun HonestyBanner(
    text: String,
    isWarning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ext = LocalJeeColors.current
    val bg = if (isWarning) ext.warningContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    val fg = if (isWarning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = if (isWarning) Icons.Outlined.Info else Icons.Outlined.Shield,
                contentDescription = "Data transparency notice",
                tint = fg,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun ProbabilityBarWithCi(
    probability: Double,
    lowerCi: Double,
    upperCi: Double,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
    ) {
        val h = size.height
        val w = size.width
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(h / 2f, h / 2f),
        )
        // Main probability fill
        val fillW = (w * probability.toFloat().coerceIn(0f, 1f))
        if (fillW > 2f) {
            drawRoundRect(
                color = color,
                topLeft = Offset.Zero,
                size = Size(fillW, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
        }
        // 90% credible interval bracket
        val xLo = (w * lowerCi.toFloat().coerceIn(0f, 1f))
        val xHi = (w * upperCi.toFloat().coerceIn(0f, 1f))
        if (xHi > xLo) {
            drawLine(
                color = Color(0xFF0F172A).copy(alpha = 0.45f),
                start = Offset(xLo, h / 2f),
                end = Offset(xHi, h / 2f),
                strokeWidth = 3f,
                cap = StrokeCap.Round,
            )
            drawCircle(color = Color.White, radius = 3.2f, center = Offset(fillW.coerceIn(3f, w - 3f), h / 2f))
        }
    }
}

@Composable
fun DifficultyStackedBar(
    easyShare: Double,
    moderateShare: Double,
    difficultShare: Double,
    modifier: Modifier = Modifier,
) {
    val ext = LocalJeeColors.current
    val e = easyShare.toFloat().coerceAtLeast(0.01f)
    val m = moderateShare.toFloat().coerceAtLeast(0.01f)
    val d = difficultShare.toFloat().coerceAtLeast(0.01f)
    val total = e + m + d

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
        ) {
            Box(Modifier.weight(e / total).height(12.dp).background(ext.confHigh))
            Box(Modifier.weight(m / total).height(12.dp).background(ext.confMedium))
            Box(Modifier.weight(d / total).height(12.dp).background(ext.confLow))
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Easy ${(easyShare * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = ext.confHigh)
            Text("Mod ${(moderateShare * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = ext.confMedium)
            Text("Hard ${(difficultShare * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = ext.confLow)
        }
    }
}

/**
 * Custom Canvas Reliability Calibration Curve comparing predicted probability vs observed frequency.
 */
@Composable
fun CalibrationCurveChart(
    bins: List<CalibrationBin>,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val secondary = MaterialTheme.colorScheme.secondary

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val padL = 28f
            val padB = 24f
            val chartW = size.width - padL - 12f
            val chartH = size.height - padB - 12f

            // Grid lines
            for (i in 0..4) {
                val frac = i / 4f
                val y = 12f + chartH * (1f - frac)
                drawLine(surfaceVariant, Offset(padL, y), Offset(padL + chartW, y), strokeWidth = 1.5f)
            }
            // Perfect calibration diagonal
            drawLine(
                color = outline,
                start = Offset(padL, 12f + chartH),
                end = Offset(padL + chartW, 12f),
                strokeWidth = 2.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            )

            if (bins.isNotEmpty()) {
                val sorted = bins.sortedBy { it.meanPredicted }
                val path = Path()
                sorted.forEachIndexed { idx, bin ->
                    val x = padL + (bin.meanPredicted.toFloat().coerceIn(0f, 1f) * chartW)
                    val y = 12f + chartH * (1f - bin.observedFrequency.toFloat().coerceIn(0f, 1f))
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = primary, style = Stroke(width = 4.5f, cap = StrokeCap.Round))
                sorted.forEach { bin ->
                    val x = padL + (bin.meanPredicted.toFloat().coerceIn(0f, 1f) * chartW)
                    val y = 12f + chartH * (1f - bin.observedFrequency.toFloat().coerceIn(0f, 1f))
                    drawCircle(color = secondary, radius = 8f, center = Offset(x, y))
                    drawCircle(color = Color.White, radius = 3.5f, center = Offset(x, y))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0% pred", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Dashed = Ideal calibration", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("100% pred", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Horizontal comparison bars for Brier Score (lower is better) across Baselines vs ML models.
 */
@Composable
fun ModelBrierComparisonChart(
    metrics: List<ModelAggregateMetric>,
    selectedModel: String,
    modifier: Modifier = Modifier,
) {
    val maxBrier = (metrics.maxOfOrNull { it.brierScore } ?: 0.30).coerceAtLeast(0.25)
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val outline = MaterialTheme.colorScheme.outline

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        metrics.forEach { m ->
            val barColor = when {
                m.modelName == selectedModel -> secondary
                m.isBaseline -> outline
                else -> primary
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = buildString {
                            append(m.modelName)
                            if (m.modelName == selectedModel) append(" ★")
                            else if (m.isBaseline) append(" (Baseline)")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (m.modelName == selectedModel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Brier ${"%.3f".format(m.brierScore)}  •  F1 ${"%.2f".format(m.f1Score)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                val frac = (m.brierScore / maxBrier).toFloat().coerceIn(0.05f, 1f)
                val track = MaterialTheme.colorScheme.surfaceVariant
                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                    drawRoundRect(track, size = size, cornerRadius = CornerRadius(4.dp.toPx()))
                    drawRoundRect(barColor, size = Size(size.width * frac, size.height), cornerRadius = CornerRadius(4.dp.toPx()))
                }
            }
        }
        Text(
            text = "Lower Brier score indicates better-calibrated probabilistic forecasts.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Multi-year difficulty & numerical trend line chart.
 */
@Composable
fun YearTrendLineChart(
    points: List<YearTrendPoint>,
    modifier: Modifier = Modifier,
) {
    val ext = LocalJeeColors.current
    val primary = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant

    if (points.size < 2) {
        Text(
            text = "Need at least 2 historical years to render trends.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
                .padding(vertical = 6.dp)
        ) {
            val w = size.width
            val h = size.height
            for (i in 0..3) {
                val y = h * i / 3f
                drawLine(surfaceVariant, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
            }
            val stepX = w / (points.size - 1).coerceAtLeast(1)

            fun drawSeries(values: List<Double>, color: Color) {
                val path = Path()
                values.forEachIndexed { idx, v ->
                    val x = idx * stepX
                    val y = h * (1f - (v.toFloat() / 100f).coerceIn(0f, 1f))
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color = color, style = Stroke(width = 4f, cap = StrokeCap.Round))
                values.forEachIndexed { idx, v ->
                    val x = idx * stepX
                    val y = h * (1f - (v.toFloat() / 100f).coerceIn(0f, 1f))
                    drawCircle(color, radius = 6f, center = Offset(x, y))
                }
            }

            drawSeries(points.map { it.difficultPct }, ext.confLow)
            drawSeries(points.map { it.numericalPct }, primary)
            drawSeries(points.map { it.easyPct }, ext.confHigh)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().year.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("● Easy", style = MaterialTheme.typography.labelSmall, color = ext.confHigh)
                Text("● Hard", style = MaterialTheme.typography.labelSmall, color = ext.confLow)
                Text("● Numerical", style = MaterialTheme.typography.labelSmall, color = primary)
            }
            Text(points.last().year.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
