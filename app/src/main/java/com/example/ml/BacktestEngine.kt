package com.example.ml

import com.example.data.db.BacktestMetricEntity
import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.Subjects
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

data class BacktestOutput(
    val evaluationMode: String,
    val heldOutYears: List<Int>,
    val testPaperCount: Int,
    val testShiftCount: Int,
    val excludedDuplicates: Int = 0,
    val partialPapersExcludedFromAbsence: Int = 0,
    val metrics: List<BacktestMetricEntity>,
    val aggregateByModel: List<ModelAggregateMetric>,
    val selectedModel: String,
    val ensembleBeatBaseline: Boolean,
    val learnedWeights: Map<String, Double>,
    val calibrationBins: List<CalibrationBin>,
    val calibrationBinsJson: String,
    val baselineComparisonNote: String,
    val limitationsNote: String,
    val ensembleResidualQ90: Double? = null,
    val residualCalibrationNote: String = "Insufficient calibration folds.",
    val empiricalCoverage90: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val coverageWilsonLow: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val coverageWilsonHigh: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val coverageSampleCount: Int = 0,
    val coverageCiMethod: String = "Year-block bootstrap (95%)",
    val exactDuplicateRecurrenceCount: Int = 0,
    val nearDuplicateRecurrenceCount: Int = 0,
    val brierCiLow: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val brierCiHigh: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val recall10CiLow: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val recall10CiHigh: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val metricCiNote: String = "Bootstrap CI unavailable (need ≥ 2 held-out years).",
    val logisticTrainedFolds: Int = 0,
    val independentEvalYears: Int = 0,
    val metricAggregationMode: String = "MACRO_YEAR",
    val microBrierScore: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val macroBrierScore: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val outerCoverageTarget: String = "Individual-paper binary outcome",
    val commonComparisonFallbackUsed: Boolean = false,
    val excludedIncompleteTestPapers: Int = 0,
    val partialTestPositiveOnlyCount: Int = 0,
    val genuineExactRepeatCount: Int = 0,
    val empiricalRhoEstimate: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val jsSimilarity: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val cosineSimilarity: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val top15Recall: Double = BacktestEngine.CI_NOT_APPLICABLE,
    val baselineLiftPct: Double = 0.0,
    val confidenceTier: String = "Low",
)

object BacktestEngine {

    private const val DECISION_THRESHOLD = 0.48
    private const val EXACT_COPY_THRESHOLD = 0.995
    private const val NEAR_RECURRENCE_THRESHOLD = 0.72
    private const val COMPLEXITY_BRIER_MARGIN = 0.0005

    /** Sentinel value indicating a point-only or unavailable metric does not emit a 90% CI. */
    const val CI_NOT_APPLICABLE = -1.0

    private val CANDIDATE_MODELS = listOf(
        ModelNames.BASELINE_SUBJECT_PRIOR,
        ModelNames.BASELINE_FREQ,
        ModelNames.BASELINE_RECENT,
        ModelNames.RECENCY_DECAY,
        ModelNames.BAYESIAN_BETA,
        ModelNames.LOGISTIC_ML,
    )

    private val BASELINE_MODELS = setOf(
        ModelNames.BASELINE_SUBJECT_PRIOR,
        ModelNames.BASELINE_RANDOM,
        ModelNames.BASELINE_FREQ,
        ModelNames.BASELINE_RECENT,
    )

    internal data class InnerFoldResult(
        val weights: Map<String, Double>,
        val selectedModel: String,
        val residualQ90: Double?,
        val residualCalibrationNote: String,
        val bestBaselineModel: String,
        val innerBrierByModel: Map<String, Double>,
        val innerSampleCount: Int,
        val logisticTrainedInnerFolds: Int,
        val commonFallbackUsed: Boolean = false,
    )

    /**
     * Runs strictly leak-free nested chronological backtesting:
     * - Outer fold holds out unseen future year(s) / session(s) / shift(s).
     * - Incomplete papers NEVER contribute negative/absence labels unless coverage is confirmed.
     * - Duplicate leakage check uses scalable [LocalSemanticClassifier.DuplicateIndex] over ALL
     *   training questions (no 350/400-question truncation limit).
     * - Ensemble residual quantile (`residualQ90`) uses leave-one-validation-year-out CROSS-FITTING
     *   with finite-sample split-conformal quantile ceil((n+1)*0.90) so weights never see their own
     *   calibration year's outcomes.
     * - Empirical 90% interval coverage is measured on untouched outer test years and reported
     *   with binomial Wilson 95% confidence bounds.
     */
    fun runBacktest(
        examType: String,
        syllabus: List<SyllabusTopicEntity>,
        papers: List<UploadedPaperEntity>,
        questions: List<QuestionEntity>,
        evaluationMode: String = "LEAVE_ONE_YEAR_OUT",
        disabledModels: Set<String> = emptySet(),
    ): BacktestOutput {
        val sortedYears = papers.map { it.year }.distinct().sorted()
        val examLabel = ExamTypes.displayName(examType)

        if (sortedYears.size < 2 || papers.size < 3) {
            return BacktestOutput(
                evaluationMode = evaluationMode,
                heldOutYears = emptyList(),
                testPaperCount = 0,
                testShiftCount = 0,
                metrics = emptyList(),
                aggregateByModel = emptyList(),
                selectedModel = ModelNames.BAYESIAN_BETA,
                ensembleBeatBaseline = false,
                learnedWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
                calibrationBins = emptyList(),
                calibrationBinsJson = "[]",
                baselineComparisonNote = "Insufficient data (need ≥ 2 distinct exam years and ≥ 3 verified papers) for chronological backtesting.",
                limitationsNote = "Abstaining from reporting accuracy metrics on $examLabel until enough authentic historical papers are verified.",
                metricCiNote = "Bootstrap CI unavailable (need ≥ 2 distinct exam years).",
                independentEvalYears = 0,
            )
        }

        val activeSubjects = (syllabus.map { it.subject } + questions.map { it.subject })
            .distinct().ifEmpty { Subjects.ALL }

        val enabledMlModels = listOf(
            ModelNames.RECENCY_DECAY,
            ModelNames.BAYESIAN_BETA,
            ModelNames.LOGISTIC_ML,
        ).filter { it !in disabledModels }.ifEmpty { listOf(ModelNames.BAYESIAN_BETA) }

        data class EvalPoint(
            val year: Int,
            val paperId: Long,
            val subject: String,
            val chapterName: String,
            val topicId: String,
            val actualPresent: Double,
            val actualCount: Double,
            val expectedPerPaperByModel: Map<String, Double>,
            val probsByModel: Map<String, Double>,
            val bayesCiLow: Double,
            val bayesCiHigh: Double,
            val logisticCiLow: Double?,
            val logisticCiHigh: Double?,
            val ensCiLow: Double,
            val ensCiHigh: Double,
        )

        data class FoldIntervalOutcome(
            val year: Int,
            val observedRate: Double,
            val bayesCiLow: Double,
            val bayesCiHigh: Double,
            val logisticCiLow: Double?,
            val logisticCiHigh: Double?,
            val ensCiLow: Double,
            val ensCiHigh: Double,
        )

        val allPoints = mutableListOf<EvalPoint>()
        val foldTopicOutcomes = mutableListOf<FoldIntervalOutcome>()
        val heldOutYears = mutableListOf<Int>()
        val foldSelectedModels = mutableListOf<String>()
        var totalTestPapers = 0
        var totalExcludedDuplicates = 0
        var totalGenuineExactRepeats = 0
        var totalNearRecurrenceKept = 0
        var partialPapersExcluded = 0
        var excludedIncompleteTestPapers = 0
        var partialTestPositiveOnlyCount = 0
        var logisticTrainedFolds = 0
        val testShiftsSeen = mutableSetOf<String>()

        val paperById = papers.associateBy { it.id }
        val allQuestionsByPaper = questions.groupBy { it.paperId }
        val syllabusById = syllabus.associateBy { it.id }
        val renameForwardMap = syllabus
            .filter { it.renamedFromId.isNotBlank() && it.renamedFromId != it.id }
            .associateBy { it.renamedFromId.trim() }

        val usableQuestions = questions.filter { it.isVerified && !it.isUnreadable && !it.isDuplicate }
        val startYearIdx = if (evaluationMode == "LEAVE_ONE_YEAR_OUT") 1 else 0

        for (yIdx in startYearIdx until sortedYears.size) {
            val testYear = sortedYears[yIdx]
            val testPapersAll = papers.filter { it.year == testYear }
            if (testPapersAll.isEmpty()) continue

            val (trainPapers, evalPapers) = when (evaluationMode) {
                "UNSEEN_SESSION" -> {
                    val sessionsInYear = testPapersAll
                        .map { it.session }
                        .distinct()
                        .sortedWith(compareBy({ parseChronologicalSessionKey(it).first }, { parseChronologicalSessionKey(it).second }, { it }))
                    if (sessionsInYear.size < 2) continue
                    val heldOutSession = sessionsInYear.last()
                    val evalSet = testPapersAll.filter { it.session == heldOutSession }
                    val evalIds = evalSet.map { it.id }.toSet()
                    val trainSet = papers.filter { it.id !in evalIds && it.year <= testYear }
                    trainSet to evalSet
                }
                "UNSEEN_SHIFT" -> {
                    // Group ALL paper records belonging to the same (year, session, shift) so
                    // sibling subject/set/paper records from that shift NEVER leak into training!
                    val groupedShifts = testPapersAll.groupBy {
                        Triple(it.year, parseChronologicalSessionKey(it.session), it.shift.trim().lowercase())
                    }
                    if (groupedShifts.size < 2) continue
                    val orderedShiftKeys = groupedShifts.keys.sortedWith(
                        compareBy<Triple<Int, Pair<Int, Int>, String>>(
                            { it.second.first },
                            { it.second.second },
                            { parseChronologicalShiftKey(it.third).first },
                            { parseChronologicalShiftKey(it.third).second },
                            { parseChronologicalShiftKey(it.third).third },
                            { it.third },
                        )
                    )
                    val heldOutKey = orderedShiftKeys.last()
                    val evalSet = groupedShifts[heldOutKey].orEmpty()
                    val evalIds = evalSet.map { it.id }.toSet()
                    val evalShiftOrder = orderedShiftKeys.indexOf(heldOutKey)
                    val earlierShiftIds = orderedShiftKeys.take(evalShiftOrder)
                        .flatMap { k -> groupedShifts[k].orEmpty().map { it.id } }
                        .toSet()
                    val trainSet = papers.filter {
                        it.year < testYear || (it.year == testYear && it.id in earlierShiftIds && it.id !in evalIds)
                    }
                    trainSet to evalSet
                }
                else -> papers.filter { it.year < testYear } to testPapersAll
            }

            if (trainPapers.isEmpty() || evalPapers.isEmpty()) continue

            val trainPaperIds = trainPapers.map { it.id }.toSet()
            val trainQuestions = usableQuestions.filter { it.paperId in trainPaperIds }
            val trainDupIndex = LocalSemanticClassifier.buildDuplicateIndex(trainQuestions)

            val innerResult = evaluateInnerFolds(
                syllabus = syllabus,
                trainPapers = trainPapers,
                trainQuestions = trainQuestions,
                activeSubjects = activeSubjects,
                enabledMlModels = enabledMlModels,
            )
            val foldWeights = innerResult.weights
            val foldSelectedModel = innerResult.selectedModel
            val foldEnsResidualQ90 = innerResult.residualQ90
            foldSelectedModels.add(foldSelectedModel)

            val completeEvalPapers = evalPapers.filter { tp ->
                val rawQs = allQuestionsByPaper[tp.id].orEmpty()
                if (PredictionEngine.isPaperCompleteWithQuestions(tp, rawQs)) {
                    true
                } else {
                    excludedIncompleteTestPapers++
                    partialPapersExcluded++
                    partialTestPositiveOnlyCount += rawQs.count { it.isVerified && !it.isUnreadable && !it.isDuplicate }
                    false
                }
            }
            if (completeEvalPapers.isEmpty()) continue

            heldOutYears.add(testYear)
            totalTestPapers += completeEvalPapers.size
            completeEvalPapers.forEach {
                testShiftsSeen.add("${it.year}-${it.session}-${it.shift}")
            }

            val activeSyllabus = syllabus.filter { PredictionEngine.isTopicActiveForYear(it, testYear) }
            val activeSyllabusById = activeSyllabus.associateBy { it.id }
            val features = PredictionEngine.computeTopicFeatures(
                syllabus = activeSyllabus,
                papers = trainPapers,
                questions = trainQuestions,
                forecastTargetYear = testYear,
            )
            val logisticModel = PredictionEngine.trainLogisticRegression(activeSyllabus, trainPapers, trainQuestions)
            if (logisticModel.isTrained) logisticTrainedFolds++

            val subjectMeans = activeSubjects.associateWith { subj ->
                val sf = features.filter { it.subject == subj && it.absenceEligiblePapers > 0 }
                if (sf.isNotEmpty()) sf.map { it.yearWeightedRate }.average().coerceIn(0.0, 1.0) else 0.25
            }

            for (tp in completeEvalPapers) {
                // Issue 12: Differentiate copied source uploads (same checksum OR same exam shift)
                // from genuine repeated questions appearing in DISTINCT official examinations!
                val rawTpQuestions = usableQuestions.filter { it.paperId == tp.id }
                val tpQuestions = rawTpQuestions.filter { eq ->
                    val hit = trainDupIndex.findBestMatch(eq.questionText, NEAR_RECURRENCE_THRESHOLD)
                    when {
                        hit != null && hit.similarity >= EXACT_COPY_THRESHOLD -> {
                            val matchedPaper = paperById[hit.question.paperId]
                            val isCopiedSource = matchedPaper != null && (
                                (tp.fileHash.isNotBlank() && tp.fileHash == matchedPaper.fileHash) ||
                                    (tp.year == matchedPaper.year &&
                                        tp.session.equals(matchedPaper.session, true) &&
                                        tp.shift.equals(matchedPaper.shift, true))
                                )
                            if (isCopiedSource) {
                                totalExcludedDuplicates++
                                false
                            } else {
                                // Legitimate exact repeated official exam question across distinct papers!
                                totalGenuineExactRepeats++
                                true
                            }
                        }
                        hit != null -> {
                            totalNearRecurrenceKept++
                            true
                        }
                        else -> true
                    }
                }

                // Issue 6: Apply forecast-year-aware lineage mapping to actual backtest labels
                // (never leaking renames introduced after testYear!).
                val actualPresentSet = mutableSetOf<String>()
                val actualAllocatedByTopic = mutableMapOf<String, Double>()
                for (q in tpQuestions) {
                    val pri = PredictionEngine.resolveLineageTopicId(q.topicId, syllabusById, renameForwardMap, tp.year, testYear)
                    val sec = q.secondaryTopicId
                        ?.let { PredictionEngine.resolveLineageTopicId(it, syllabusById, renameForwardMap, tp.year, testYear) }
                        ?.takeIf { it.isNotEmpty() && it != pri }
                    if (pri.isNotEmpty() && sec != null) {
                        actualPresentSet.add(pri)
                        actualPresentSet.add(sec)
                        actualAllocatedByTopic[pri] = (actualAllocatedByTopic[pri] ?: 0.0) + 0.5
                        actualAllocatedByTopic[sec] = (actualAllocatedByTopic[sec] ?: 0.0) + 0.5
                    } else if (pri.isNotEmpty()) {
                        actualPresentSet.add(pri)
                        actualAllocatedByTopic[pri] = (actualAllocatedByTopic[pri] ?: 0.0) + 1.0
                    } else if (sec != null) {
                        actualPresentSet.add(sec)
                        actualAllocatedByTopic[sec] = (actualAllocatedByTopic[sec] ?: 0.0) + 1.0
                    }
                }

                val tpRawQs = allQuestionsByPaper[tp.id].orEmpty()
                for (f in features) {
                    if (f.absenceEligiblePapers <= 0) continue
                    val topicObj = activeSyllabusById[f.topicId] ?: continue
                    val isPresent = f.topicId in actualPresentSet
                    if (!PredictionEngine.isPaperEligibleForTopic(tp, topicObj)) continue
                    if (!isPresent && !PredictionEngine.isPaperEligibleForAbsence(tp, topicObj, tpRawQs)) continue

                    val subjMean = subjectMeans[f.subject] ?: 0.25
                    val probs = mutableMapOf<String, Double>()
                    val expCounts = mutableMapOf<String, Double>()
                    val avgWhen = if (f.avgQuestionsWhenPresent > 0.0) f.avgQuestionsWhenPresent else 1.0

                    for (m in CANDIDATE_MODELS) {
                        val p = PredictionEngine.predictProbabilityOrNull(m, f, subjMean, logisticModel)
                        if (p != null) {
                            probs[m] = p
                            expCounts[m] = p * avgWhen
                        }
                    }

                    val availableWeights = foldWeights.filterKeys { it in probs }
                    val wSum = availableWeights.values.sum()
                    val ensProb = if (wSum > 1e-9) {
                        availableWeights.entries.sumOf { (m, w) -> (probs[m] ?: subjMean) * (w / wSum) }
                            .coerceIn(0.0, 1.0)
                    } else {
                        probs[ModelNames.BAYESIAN_BETA] ?: subjMean.coerceIn(0.0, 1.0)
                    }
                    val ensCount = if (wSum > 1e-9) {
                        availableWeights.entries.sumOf { (m, w) -> (expCounts[m] ?: (subjMean * avgWhen)) * (w / wSum) }
                    } else {
                        ensProb * avgWhen
                    }
                    probs[ModelNames.ENSEMBLE_HYBRID] = ensProb
                    expCounts[ModelNames.ENSEMBLE_HYBRID] = ensCount

                    val nestedModel = foldSelectedModel.takeIf { it in probs }
                        ?: innerResult.bestBaselineModel.takeIf { it in probs }
                        ?: ModelNames.BAYESIAN_BETA
                    probs[ModelNames.NESTED_SELECTED_PIPELINE] = probs[nestedModel] ?: ensProb
                    expCounts[ModelNames.NESTED_SELECTED_PIPELINE] = expCounts[nestedModel] ?: ensCount

                    val bayesInt = PredictionEngine.computeModelInterval90(
                        ModelNames.BAYESIAN_BETA, f, subjMean, probs[ModelNames.BAYESIAN_BETA] ?: subjMean
                    )
                    val logInt = if (logisticModel.isTrained && logisticModel.converged && ModelNames.LOGISTIC_ML in probs) {
                        PredictionEngine.computeModelInterval90(
                            ModelNames.LOGISTIC_ML, f, subjMean, probs[ModelNames.LOGISTIC_ML]!!, logisticModel
                        )
                    } else null
                    val ensInt = PredictionEngine.computeModelInterval90(
                        ModelNames.ENSEMBLE_HYBRID, f, subjMean, ensProb, ensembleResidualQ90 = foldEnsResidualQ90
                    )

                    val actCount = actualAllocatedByTopic[f.topicId] ?: 0.0
                    allPoints.add(
                        EvalPoint(
                            year = testYear,
                            paperId = tp.id,
                            subject = f.subject,
                            chapterName = f.chapterName,
                            topicId = f.topicId,
                            actualPresent = if (isPresent) 1.0 else 0.0,
                            actualCount = actCount,
                            expectedPerPaperByModel = expCounts,
                            probsByModel = probs,
                            bayesCiLow = bayesInt.lower,
                            bayesCiHigh = bayesInt.upper,
                            logisticCiLow = logInt?.lower,
                            logisticCiHigh = logInt?.upper,
                            ensCiLow = ensInt.lower,
                            ensCiHigh = ensInt.upper,
                        )
                    )
                }
            }

            // Record outer-fold individual-paper interval coverage checks (aligned target:
            // binary outcome vs individual-paper prediction interval, NOT annual aggregated rate!).
            for (pt in allPoints.filter { it.year == testYear }) {
                foldTopicOutcomes.add(
                    FoldIntervalOutcome(
                        year = testYear,
                        observedRate = pt.actualPresent,
                        bayesCiLow = pt.bayesCiLow,
                        bayesCiHigh = pt.bayesCiHigh,
                        logisticCiLow = pt.logisticCiLow,
                        logisticCiHigh = pt.logisticCiHigh,
                        ensCiLow = pt.ensCiLow,
                        ensCiHigh = pt.ensCiHigh,
                    )
                )
            }
        }

        if (allPoints.isEmpty()) {
            return BacktestOutput(
                evaluationMode = evaluationMode,
                heldOutYears = emptyList(),
                testPaperCount = 0,
                testShiftCount = 0,
                excludedDuplicates = totalExcludedDuplicates,
                partialPapersExcludedFromAbsence = partialPapersExcluded,
                metrics = emptyList(),
                aggregateByModel = emptyList(),
                selectedModel = ModelNames.BAYESIAN_BETA,
                ensembleBeatBaseline = false,
                learnedWeights = mapOf(ModelNames.BAYESIAN_BETA to 1.0),
                calibrationBins = emptyList(),
                calibrationBinsJson = "[]",
                baselineComparisonNote = "No valid coverage-verified evaluation folds found for $evaluationMode.",
                limitationsNote = "Upload complete verified papers across at least 2 distinct exam years.",
                metricCiNote = "Bootstrap CI unavailable (no valid evaluation folds).",
                exactDuplicateRecurrenceCount = totalExcludedDuplicates,
                nearDuplicateRecurrenceCount = totalNearRecurrenceKept,
                logisticTrainedFolds = logisticTrainedFolds,
                independentEvalYears = 0,
            )
        }

        val bayesCi90Coverage = if (foldTopicOutcomes.isNotEmpty()) {
            foldTopicOutcomes.count { it.observedRate in it.bayesCiLow..it.bayesCiHigh }.toDouble() / foldTopicOutcomes.size
        } else CI_NOT_APPLICABLE
        val logOutcomes = foldTopicOutcomes.filter { it.logisticCiLow != null && it.logisticCiHigh != null }
        val logCi90Coverage = if (logOutcomes.isNotEmpty()) {
            logOutcomes.count { it.observedRate in it.logisticCiLow!!..it.logisticCiHigh!! }.toDouble() / logOutcomes.size
        } else CI_NOT_APPLICABLE
        val ensHits = foldTopicOutcomes.count { it.observedRate in it.ensCiLow..it.ensCiHigh }
        val ensCi90Coverage = if (foldTopicOutcomes.isNotEmpty()) {
            ensHits.toDouble() / foldTopicOutcomes.size
        } else CI_NOT_APPLICABLE

        val allModels = (CANDIDATE_MODELS + listOf(ModelNames.ENSEMBLE_HYBRID, ModelNames.NESTED_SELECTED_PIPELINE))
            .filter { model -> allPoints.any { model in it.probsByModel } }
        val metricRows = mutableListOf<BacktestMetricEntity>()

        fun computeMetrics(
            modelName: String,
            rawPts: List<EvalPoint>,
            year: Int,
            subject: String,
        ): BacktestMetricEntity? {
            val pts = rawPts.filter { modelName in it.probsByModel }
            if (pts.isEmpty()) return null

            var tp = 0; var fp = 0; var fn = 0; var tn = 0
            var brierSum = 0.0; var logLossSum = 0.0; var countMaeSum = 0.0
            val chapterActual = mutableMapOf<String, Double>()
            val chapterPred = mutableMapOf<String, Double>()

            for (pt in pts) {
                val pRaw = (pt.probsByModel[modelName] ?: continue).coerceIn(0.0, 1.0)
                val pLog = pRaw.coerceIn(1e-6, 1.0 - 1e-6)
                val predPos = pRaw >= DECISION_THRESHOLD
                val actPos = pt.actualPresent >= 0.5
                when {
                    predPos && actPos -> tp++
                    predPos && !actPos -> fp++
                    !predPos && actPos -> fn++
                    else -> tn++
                }
                brierSum += (pRaw - pt.actualPresent) * (pRaw - pt.actualPresent)
                logLossSum += -(pt.actualPresent * ln(pLog) + (1.0 - pt.actualPresent) * ln(1.0 - pLog))
                val predC = pt.expectedPerPaperByModel[modelName] ?: 0.0
                countMaeSum += abs(predC - pt.actualCount)
                chapterActual[pt.chapterName] = (chapterActual[pt.chapterName] ?: 0.0) + pt.actualCount
                chapterPred[pt.chapterName] = (chapterPred[pt.chapterName] ?: 0.0) + predC
            }

            val n = max(1, pts.size).toDouble()
            val precision = if (tp + fp > 0) tp.toDouble() / (tp + fp) else 0.0
            val recall = if (tp + fn > 0) tp.toDouble() / (tp + fn) else 0.0
            val f1 = if (precision + recall > 1e-9) 2 * precision * recall / (precision + recall) else 0.0
            val negPrec = if (tn + fn > 0) tn.toDouble() / (tn + fn) else 0.0
            val negRec = if (tn + fp > 0) tn.toDouble() / (tn + fp) else 0.0
            val negF1 = if (negPrec + negRec > 1e-9) 2 * negPrec * negRec / (negPrec + negRec) else 0.0
            val macroF1 = (f1 + negF1) / 2.0

            // Standard Recall@K = hits / totalPos, Precision@K = hits / min(K, candidates)
            val byPaper = pts.groupBy { it.year to it.paperId }.values
            val paperTop5Rec = mutableListOf<Double>()
            val paperTop5Prec = mutableListOf<Double>()
            val paperTop10Rec = mutableListOf<Double>()
            val paperTop10Prec = mutableListOf<Double>()
            for (paperPts in byPaper) {
                val totalPos = paperPts.count { it.actualPresent >= 0.5 }
                val ranked = paperPts.sortedByDescending { it.probsByModel[modelName] ?: 0.0 }
                val k5 = min(5, ranked.size)
                val k10 = min(10, ranked.size)
                val hits5 = ranked.take(k5).count { it.actualPresent >= 0.5 }
                val hits10 = ranked.take(k10).count { it.actualPresent >= 0.5 }
                if (k5 > 0) paperTop5Prec.add(hits5.toDouble() / k5)
                if (k10 > 0) paperTop10Prec.add(hits10.toDouble() / k10)
                if (totalPos > 0) {
                    paperTop5Rec.add((hits5.toDouble() / totalPos).coerceIn(0.0, 1.0))
                    paperTop10Rec.add((hits10.toDouble() / totalPos).coerceIn(0.0, 1.0))
                }
            }

            val actualChapters = chapterActual.filterValues { it >= 1.0 }.keys
            val predChapters = chapterPred.filterValues { it >= 0.75 }.keys
            val chapterRecall = if (actualChapters.isNotEmpty()) {
                actualChapters.count { it in predChapters }.toDouble() / actualChapters.size
            } else 0.0

            val allChapters = chapterActual.keys + chapterPred.keys
            val totalActQ = chapterActual.values.sum().coerceAtLeast(1.0)
            val chapterL1 = allChapters.sumOf { ch ->
                abs((chapterActual[ch] ?: 0.0) - (chapterPred[ch] ?: 0.0))
            } / totalActQ

            val bins = computeCalibrationBins(pts.map { (it.probsByModel[modelName] ?: 0.5) to it.actualPresent })
            val ece = bins.sumOf { (it.count / n) * abs(it.meanPredicted - it.observedFrequency) }

            val ciCov = when (modelName) {
                ModelNames.BAYESIAN_BETA -> bayesCi90Coverage
                ModelNames.LOGISTIC_ML -> logCi90Coverage
                ModelNames.ENSEMBLE_HYBRID -> ensCi90Coverage
                else -> CI_NOT_APPLICABLE
            }

            return BacktestMetricEntity(
                backtestRunId = 0L,
                modelName = modelName,
                heldOutYear = year,
                subject = subject,
                precision = precision,
                recall = recall,
                f1Score = f1,
                macroF1 = macroF1,
                top5Recall = if (paperTop5Rec.isNotEmpty()) paperTop5Rec.average() else 0.0,
                top5Precision = if (paperTop5Prec.isNotEmpty()) paperTop5Prec.average() else 0.0,
                top10Recall = if (paperTop10Rec.isNotEmpty()) paperTop10Rec.average() else 0.0,
                top10Precision = if (paperTop10Prec.isNotEmpty()) paperTop10Prec.average() else 0.0,
                chapterRecall = chapterRecall,
                brierScore = brierSum / n,
                logLoss = logLossSum / n,
                ece = ece,
                countMae = countMaeSum / n,
                chapterL1Error = chapterL1,
                ci90Coverage = ciCov,
                sampleSize = pts.size,
            )
        }

        for (model in allModels) {
            for (y in heldOutYears) {
                computeMetrics(model, allPoints.filter { it.year == y }, y, "All")?.let { metricRows.add(it) }
            }
            for (subj in activeSubjects) {
                computeMetrics(model, allPoints.filter { it.subject == subj }, -1, subj)?.let { metricRows.add(it) }
            }
        }

        // Primary outer aggregates use MACRO YEAR-BALANCED averaging (each held-out year equal weight)
        // alongside stored MICRO (pooled paper-topic) diagnostics!
        val aggregates = allModels.mapNotNull { model ->
            val micro = computeMetrics(model, allPoints, 0, "All") ?: return@mapNotNull null
            val yearly = heldOutYears.mapNotNull { y ->
                metricRows.firstOrNull { it.modelName == model && it.heldOutYear == y && it.subject == "All" }
            }
            val macroPrec = if (yearly.isNotEmpty()) yearly.map { it.precision }.average() else micro.precision
            val macroRec = if (yearly.isNotEmpty()) yearly.map { it.recall }.average() else micro.recall
            val macroF1Pos = if (yearly.isNotEmpty()) yearly.map { it.f1Score }.average() else micro.f1Score
            val macroF1All = if (yearly.isNotEmpty()) yearly.map { it.macroF1 }.average() else micro.macroF1
            val macroTop5R = if (yearly.isNotEmpty()) yearly.map { it.top5Recall }.average() else micro.top5Recall
            val macroTop5P = if (yearly.isNotEmpty()) yearly.map { it.top5Precision }.average() else micro.top5Precision
            val macroTop10R = if (yearly.isNotEmpty()) yearly.map { it.top10Recall }.average() else micro.top10Recall
            val macroTop10P = if (yearly.isNotEmpty()) yearly.map { it.top10Precision }.average() else micro.top10Precision
            val macroChapRec = if (yearly.isNotEmpty()) yearly.map { it.chapterRecall }.average() else micro.chapterRecall
            val macroBrier = if (yearly.isNotEmpty()) yearly.map { it.brierScore }.average() else micro.brierScore
            val macroLogLoss = if (yearly.isNotEmpty()) yearly.map { it.logLoss }.average() else micro.logLoss
            val macroEce = if (yearly.isNotEmpty()) yearly.map { it.ece }.average() else micro.ece
            val macroCountMae = if (yearly.isNotEmpty()) yearly.map { it.countMae }.average() else micro.countMae
            val macroChapL1 = if (yearly.isNotEmpty()) yearly.map { it.chapterL1Error }.average() else micro.chapterL1Error

            // Compute per-model Top-15 recall, JS similarity, and Cosine similarity on chapter weightages
            val byPaper = allPoints.filter { model in it.probsByModel }.groupBy { it.year to it.paperId }.values
            val paperTop15Rec = mutableListOf<Double>()
            for (paperPts in byPaper) {
                val totalPos = paperPts.count { it.actualPresent >= 0.5 }
                if (totalPos > 0) {
                    val ranked = paperPts.sortedByDescending { it.probsByModel[model] ?: 0.0 }
                    val k15 = min(15, ranked.size)
                    val hits15 = ranked.take(k15).count { it.actualPresent >= 0.5 }
                    paperTop15Rec.add((hits15.toDouble() / totalPos).coerceIn(0.0, 1.0))
                }
            }
            val chapActualMap = mutableMapOf<String, Double>()
            val chapPredMap = mutableMapOf<String, Double>()
            for (pt in allPoints) {
                if (model !in pt.probsByModel) continue
                chapActualMap[pt.chapterName] = (chapActualMap[pt.chapterName] ?: 0.0) + pt.actualCount
                chapPredMap[pt.chapterName] = (chapPredMap[pt.chapterName] ?: 0.0) + (pt.expectedPerPaperByModel[model] ?: 0.0)
            }
            val jsSim = DistributionMetrics.jensenShannonSimilarity(chapPredMap, chapActualMap)
            val cosSim = DistributionMetrics.cosineSimilarity(chapPredMap, chapActualMap)

            metricRows.add(
                micro.copy(
                    macroBrierScore = macroBrier,
                    microBrierScore = micro.brierScore,
                    macroRecall10 = macroTop10R,
                    microRecall10 = micro.top10Recall,
                )
            )
            ModelAggregateMetric(
                modelName = model,
                precision = macroPrec,
                recall = macroRec,
                f1Score = macroF1Pos,
                macroF1 = macroF1All,
                top5Recall = macroTop5R,
                top5Precision = macroTop5P,
                top10Recall = macroTop10R,
                top10Precision = macroTop10P,
                top15Recall = if (paperTop15Rec.isNotEmpty()) paperTop15Rec.average() else 0.0,
                chapterRecall = macroChapRec,
                brierScore = macroBrier,
                logLoss = macroLogLoss,
                ece = macroEce,
                countMae = macroCountMae,
                chapterL1Error = macroChapL1,
                jsSimilarity = jsSim,
                cosineSimilarity = cosSim,
                ci90Coverage = micro.ci90Coverage,
                sampleSize = micro.sampleSize,
                isBaseline = model in BASELINE_MODELS,
            )
        }.sortedBy { it.brierScore }

        val bestBaseline = aggregates.filter { it.isBaseline }.minByOrNull { it.brierScore }
        val ensembleMetric = aggregates.firstOrNull { it.modelName == ModelNames.ENSEMBLE_HYBRID }
        val nestedMetric = aggregates.firstOrNull { it.modelName == ModelNames.NESTED_SELECTED_PIPELINE }
        val ensembleBeatBaseline = if (ensembleMetric != null && bestBaseline != null) {
            ensembleMetric.brierScore < bestBaseline.brierScore - COMPLEXITY_BRIER_MARGIN
        } else false

        val productionInner = evaluateInnerFolds(
            syllabus = syllabus,
            trainPapers = papers,
            trainQuestions = usableQuestions,
            activeSubjects = activeSubjects,
            enabledMlModels = enabledMlModels,
        )
        val selectedModel = productionInner.selectedModel

        val calModel = if (nestedMetric != null) ModelNames.NESTED_SELECTED_PIPELINE else selectedModel
        val calAgg = aggregates.firstOrNull { it.modelName == calModel } ?: aggregates.firstOrNull()
        val baselineLiftPct = if (bestBaseline != null && calAgg != null) {
            DistributionMetrics.baselineLiftPercent(bestBaseline.brierScore, calAgg.brierScore)
        } else 0.0
        val questionsByPaperId = questions.groupBy { it.paperId }
        val confidenceTier = DistributionMetrics.computeConfidenceTier(
            completePapers = papers.count { p -> PredictionEngine.isPaperCompleteWithQuestions(p, questionsByPaperId[p.id].orEmpty()) },
            distinctShifts = testShiftsSeen.size,
            independentYears = papers.map { it.year }.distinct().size,
        )
        val calMicro = computeMetrics(calModel, allPoints, 0, "All")
        val calMacroBrier = aggregates.firstOrNull { it.modelName == calModel }?.brierScore ?: CI_NOT_APPLICABLE
        val selectedCalBins = computeCalibrationBins(
            allPoints.mapNotNull { pt -> pt.probsByModel[calModel]?.let { it to pt.actualPresent } }
        )
        val calJson = JSONArray().apply {
            for (b in selectedCalBins) {
                put(JSONObject().apply {
                    put("label", b.rangeLabel)
                    put("pred", b.meanPredicted)
                    put("obs", b.observedFrequency)
                    put("count", b.count)
                })
            }
        }.toString()

        // Cluster-aware YEAR-BLOCK bootstrap 95% CI on outer empirical coverage (individual-paper binary outcomes).
        // Single-year datasets CANNOT estimate between-year clustering -> report Unavailable honestly!
        val coverageByYear: Map<Int, Double> = foldTopicOutcomes
            .groupBy { it.year }
            .mapValues { (_, list) ->
                list.count { it.observedRate in it.ensCiLow..it.ensCiHigh }.toDouble() / list.size.toDouble()
            }
        val (empCov, covLo, covHi, covMethod) = if (foldTopicOutcomes.isNotEmpty() && coverageByYear.size >= 2) {
            val yearRates = coverageByYear.values.toList()
            val meanYearCov = yearRates.average()
            val (lo, hi) = clusterYearBootstrapCi95(yearRates)
            CoverageCiResult(meanYearCov, lo, hi, "Year-block bootstrap 95% (${yearRates.size} yrs, ind. paper outcome)")
        } else if (foldTopicOutcomes.isNotEmpty()) {
            CoverageCiResult(ensCi90Coverage, CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, "Unavailable (single year — clustering unestimable)")
        } else {
            CoverageCiResult(CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, "Unavailable")
        }

        // Year-block bootstrap 90% CIs over held-out years
        val (brierLo, brierHi, r10Lo, r10Hi, bootNote) = if (heldOutYears.size >= 2) {
            val brierByYear = heldOutYears.mapNotNull { y ->
                val ym = metricRows.firstOrNull { it.modelName == calModel && it.heldOutYear == y && it.subject == "All" }
                ym?.let { it.brierScore to it.top10Recall }
            }
            if (brierByYear.size >= 2) {
                val rng = Random(42L)
                val reps = 400
                val bootBrier = DoubleArray(reps)
                val bootR10 = DoubleArray(reps)
                val ny = brierByYear.size
                for (r in 0 until reps) {
                    var bSum = 0.0; var rSum = 0.0
                    for (k in 0 until ny) {
                        val pick = brierByYear[rng.nextInt(ny)]
                        bSum += pick.first; rSum += pick.second
                    }
                    bootBrier[r] = bSum / ny
                    bootR10[r] = rSum / ny
                }
                bootBrier.sort(); bootR10.sort()
                val loIdx = (reps * 0.05).toInt().coerceIn(0, reps - 1)
                val hiIdx = (ceil(reps * 0.95).toInt() - 1).coerceIn(loIdx, reps - 1)
                BootstrapSummary(
                    bootBrier[loIdx], bootBrier[hiIdx], bootR10[loIdx], bootR10[hiIdx],
                    "Year-block bootstrap 90% CI across ${brierByYear.size} held-out year(s) (400 resamples).",
                )
            } else {
                BootstrapSummary(CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, "Bootstrap CI unavailable (need ≥ 2 evaluated held-out years).")
            }
        } else {
            BootstrapSummary(CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, CI_NOT_APPLICABLE, "Bootstrap CI unavailable (only ${heldOutYears.size} held-out year).")
        }

        val comparisonNote = buildString {
            if (ensembleBeatBaseline && ensembleMetric != null && bestBaseline != null) {
                val delta = bestBaseline.brierScore - ensembleMetric.brierScore
                append("Nested Hybrid Ensemble beat best baseline (${bestBaseline.modelName}) by ${"%.4f".format(delta)} Brier score across ${heldOutYears.size} unseen year(s). ")
            } else if (bestBaseline != null && ensembleMetric != null) {
                append("Simpler baseline preferred on outer comparison: ${bestBaseline.modelName} (${"%.4f".format(bestBaseline.brierScore)}) vs Ensemble (${"%.4f".format(ensembleMetric.brierScore)}). ")
            } else {
                append("Nested chronological backtest completed across $totalTestPapers held-out paper(s). ")
            }
            if (nestedMetric != null) {
                val distinctPicked = foldSelectedModels.distinct().joinToString(", ")
                append("Production model chosen strictly from inner CV: $selectedModel (outer picks: $distinctPicked; nested Brier ${"%.4f".format(nestedMetric.brierScore)}).")
            }
        }

        val (empRhoOpt, empRhoNote) = PredictionEngine.estimateWithinYearCorrelation(papers, questions, syllabus)

        val limitations = buildString {
            append("Nested zero-leakage evaluation on complete verified $examLabel papers ($totalTestPapers held-out paper(s), ${heldOutYears.size} independent year(s), ${testShiftsSeen.size} shift(s)). ")
            append("Year-weighted rates prevent high-shift years from dominating point estimates. ")
            if (excludedIncompleteTestPapers > 0) {
                append("$excludedIncompleteTestPapers incomplete/unresolved held-out paper(s) excluded entirely from standard metrics ($partialTestPositiveOnlyCount positive-only verified Q(s) tracked separately). ")
            }
            if (logisticTrainedFolds == 0 && ModelNames.LOGISTIC_ML !in disabledModels) {
                append("Logistic Regression stayed untrained (insufficient years/samples/class balance or non-convergence); Bayesian Beta fallback used. ")
            }
            if (totalExcludedDuplicates > 0 || totalGenuineExactRepeats > 0 || totalNearRecurrenceKept > 0) {
                append("Recurrence audit: excluded $totalExcludedDuplicates copied-source duplicate(s), retained $totalGenuineExactRepeats genuine exact repeated exam question(s) and $totalNearRecurrenceKept near-duplicate recurring question(s). ")
            }
            append("Within-year dependence: $empRhoNote ")
            if (productionInner.residualQ90 == null) {
                append("Conformal 90% PI unavailable (${productionInner.residualCalibrationNote}). ")
            } else {
                append("Note: split-conformal coverage assumes exchangeability, which chronological exam shifts may violate. ")
            }
            if (foldTopicOutcomes.isNotEmpty()) {
                val ciRange = if (covLo >= 0.0 && covHi >= 0.0) {
                    " ($covMethod ${(covLo * 100).toInt()}–${(covHi * 100).toInt()}%)"
                } else {
                    " ($covMethod)"
                }
                append("Empirical outer individual-paper coverage (ensemble): ${(empCov * 100).toInt()}%$ciRange across n=${foldTopicOutcomes.size} rows / ${coverageByYear.size} yr. ")
            }
            append("No model can guarantee exact future exam questions.")
        }

        return BacktestOutput(
            evaluationMode = evaluationMode,
            heldOutYears = heldOutYears,
            testPaperCount = totalTestPapers,
            testShiftCount = testShiftsSeen.size,
            excludedDuplicates = totalExcludedDuplicates,
            partialPapersExcludedFromAbsence = partialPapersExcluded,
            metrics = metricRows,
            aggregateByModel = aggregates,
            selectedModel = selectedModel,
            ensembleBeatBaseline = ensembleBeatBaseline,
            learnedWeights = productionInner.weights,
            calibrationBins = selectedCalBins,
            calibrationBinsJson = calJson,
            baselineComparisonNote = comparisonNote.trim(),
            limitationsNote = limitations.trim(),
            ensembleResidualQ90 = productionInner.residualQ90,
            residualCalibrationNote = productionInner.residualCalibrationNote,
            empiricalCoverage90 = empCov,
            coverageWilsonLow = covLo,
            coverageWilsonHigh = covHi,
            coverageSampleCount = foldTopicOutcomes.size,
            coverageCiMethod = covMethod,
            exactDuplicateRecurrenceCount = totalExcludedDuplicates,
            nearDuplicateRecurrenceCount = totalNearRecurrenceKept,
            brierCiLow = brierLo,
            brierCiHigh = brierHi,
            recall10CiLow = r10Lo,
            recall10CiHigh = r10Hi,
            metricCiNote = bootNote,
            logisticTrainedFolds = logisticTrainedFolds,
            independentEvalYears = heldOutYears.size,
            metricAggregationMode = "MACRO_YEAR",
            microBrierScore = calMicro?.brierScore ?: CI_NOT_APPLICABLE,
            macroBrierScore = calMacroBrier,
            outerCoverageTarget = "Individual-paper binary outcome",
            commonComparisonFallbackUsed = productionInner.commonFallbackUsed,
            excludedIncompleteTestPapers = excludedIncompleteTestPapers,
            partialTestPositiveOnlyCount = partialTestPositiveOnlyCount,
            genuineExactRepeatCount = totalGenuineExactRepeats,
            empiricalRhoEstimate = empRhoOpt ?: CI_NOT_APPLICABLE,
            jsSimilarity = calAgg?.jsSimilarity ?: CI_NOT_APPLICABLE,
            cosineSimilarity = calAgg?.cosineSimilarity ?: CI_NOT_APPLICABLE,
            top15Recall = calAgg?.top15Recall ?: CI_NOT_APPLICABLE,
            baselineLiftPct = baselineLiftPct,
            confidenceTier = confidenceTier,
        )
    }

    /**
     * Exact finite-sample split-conformal quantile at 90% nominal coverage:
     * rank k = ceil((n + 1) * 0.90).
     * Requires n >= 9 independent calibration blocks so k <= n (NEVER clamps index!).
     */
    fun computeFiniteConformalQ90(blockResiduals: List<Double>): Pair<Double?, String> {
        val n = blockResiduals.size
        val k = ceil((n + 1) * 0.90).toInt()
        if (n < 9 || k > n) {
            return null to "Finite-sample 90% conformal PI unavailable: need ≥9 independent calibration year blocks so k=ceil((n+1)×0.90)≤n (have n=$n, k=$k)"
        }
        val sorted = blockResiduals.sorted()
        return sorted[k - 1].coerceIn(0.0, 1.0) to
            "Finite-sample year-block split-conformal 90% (n=$n independent calibration yrs, rank k=$k, unclipped)"
    }

    private data class CoverageCiResult(val cov: Double, val lo: Double, val hi: Double, val method: String)

    /** Cluster-aware year-block bootstrap 95% confidence interval over independent year rates. */
    fun clusterYearBootstrapCi95(yearRates: List<Double>, reps: Int = 400): Pair<Double, Double> {
        if (yearRates.size < 2) return CI_NOT_APPLICABLE to CI_NOT_APPLICABLE
        val rng = Random(42L)
        val n = yearRates.size
        val samples = DoubleArray(reps)
        for (r in 0 until reps) {
            var sum = 0.0
            for (k in 0 until n) sum += yearRates[rng.nextInt(n)]
            samples[r] = sum / n
        }
        samples.sort()
        val loIdx = (reps * 0.025).toInt().coerceIn(0, reps - 1)
        val hiIdx = (ceil(reps * 0.975).toInt() - 1).coerceIn(loIdx, reps - 1)
        return samples[loIdx].coerceIn(0.0, 1.0) to samples[hiIdx].coerceIn(0.0, 1.0)
    }

    /** 95% Wilson score binomial confidence interval (for independent Bernoulli trials only). */
    fun wilsonInterval95(hits: Int, total: Int): Pair<Double, Double> {
        if (total <= 0) return CI_NOT_APPLICABLE to CI_NOT_APPLICABLE
        val z = 1.96
        val n = total.toDouble()
        val p = hits.toDouble() / n
        val z2 = z * z
        val denom = 1.0 + z2 / n
        val center = (p + z2 / (2.0 * n)) / denom
        val margin = (z * sqrt((p * (1.0 - p) + z2 / (4.0 * n)) / n)) / denom
        return (center - margin).coerceIn(0.0, 1.0) to (center + margin).coerceIn(0.0, 1.0)
    }

    private data class BootstrapSummary(
        val brierLo: Double,
        val brierHi: Double,
        val r10Lo: Double,
        val r10Hi: Double,
        val note: String,
    )

    internal fun learnInnerFoldWeights(
        syllabus: List<SyllabusTopicEntity>,
        trainPapers: List<UploadedPaperEntity>,
        trainQuestions: List<QuestionEntity>,
        activeSubjects: List<String>,
        enabledMlModels: List<String>,
    ): Map<String, Double> = evaluateInnerFolds(
        syllabus, trainPapers, trainQuestions, activeSubjects, enabledMlModels
    ).weights

    /**
     * Evaluates ALL candidate models strictly on inner chronological folds inside [trainPapers].
     *
     * Key fix over v3.0:
     * Ensemble residuals (`residualQ90`) are CROSS-FITTED across inner validation years —
     * for each validation year `y`, residuals are computed using ensemble weights fit ONLY on
     * inner validation years `!= y` — with finite-sample split-conformal quantile
     * `k = ceil((n + 1) * 0.90)`!
     */
    internal fun evaluateInnerFolds(
        syllabus: List<SyllabusTopicEntity>,
        trainPapers: List<UploadedPaperEntity>,
        trainQuestions: List<QuestionEntity>,
        activeSubjects: List<String>,
        enabledMlModels: List<String>,
    ): InnerFoldResult {
        val nonLogistic = enabledMlModels.filter { it != ModelNames.LOGISTIC_ML }
            .ifEmpty { listOf(ModelNames.BAYESIAN_BETA) }
        val defaultWeights = nonLogistic.associateWith { 1.0 / nonLogistic.size }
        val innerYears = trainPapers.map { it.year }.distinct().sorted()
        if (innerYears.size < 2) {
            return InnerFoldResult(
                weights = defaultWeights,
                selectedModel = ModelNames.BAYESIAN_BETA,
                residualQ90 = null,
                residualCalibrationNote = "Need ≥2 inner training years",
                bestBaselineModel = ModelNames.BASELINE_FREQ,
                innerBrierByModel = emptyMap(),
                innerSampleCount = 0,
                logisticTrainedInnerFolds = 0,
            )
        }

        val allInnerCandidates = (CANDIDATE_MODELS + enabledMlModels).distinct()
        val sqErrSums = allInnerCandidates.associateWith { 0.0 }.toMutableMap()
        val modelCounts = allInnerCandidates.associateWith { 0 }.toMutableMap()
        var logisticTrainedInnerFolds = 0

        data class InnerRow(val valYear: Int, val paperId: Long, val probs: Map<String, Double>, val actual: Double)
        val innerRows = mutableListOf<InnerRow>()

        for (i in 1 until innerYears.size) {
            val valYear = innerYears[i]
            val innerTrain = trainPapers.filter { it.year < valYear }
            val innerVal = trainPapers.filter { it.year == valYear }
            if (innerTrain.isEmpty() || innerVal.isEmpty()) continue

            val innerTrainIds = innerTrain.map { it.id }.toSet()
            val innerTrainQs = trainQuestions.filter { it.paperId in innerTrainIds }
            val innerDupIndex = LocalSemanticClassifier.buildDuplicateIndex(innerTrainQs)
            val innerSyllabus = syllabus.filter { PredictionEngine.isTopicActiveForYear(it, valYear) }
            val innerSylById = innerSyllabus.associateBy { it.id }
            val innerRenameFwd = syllabus
                .filter { it.renamedFromId.isNotBlank() && it.renamedFromId != it.id }
                .associateBy { it.renamedFromId.trim() }
            val innerAllSylById = syllabus.associateBy { it.id }
            val innerTrainPaperById = innerTrain.associateBy { it.id }
            val innerQsByPaper = trainQuestions.groupBy { it.paperId }
            val features = PredictionEngine.computeTopicFeatures(
                syllabus = innerSyllabus,
                papers = innerTrain,
                questions = innerTrainQs,
                forecastTargetYear = valYear,
            )
            val logisticModel = PredictionEngine.trainLogisticRegression(innerSyllabus, innerTrain, innerTrainQs)
            if (logisticModel.isTrained) logisticTrainedInnerFolds++

            val subjectMeans = activeSubjects.associateWith { subj ->
                val sf = features.filter { it.subject == subj && it.absenceEligiblePapers > 0 }
                if (sf.isNotEmpty()) sf.map { it.yearWeightedRate }.average().coerceIn(0.0, 1.0) else 0.25
            }

            for (vp in innerVal) {
                val vpAllQs = innerQsByPaper[vp.id].orEmpty()
                // Exclude incomplete/unresolved validation papers from inner CV metrics
                if (!PredictionEngine.isPaperCompleteWithQuestions(vp, vpAllQs)) continue
                val vpQuestions = vpAllQs.filter { vq ->
                    val hit = innerDupIndex.findBestMatch(vq.questionText, EXACT_COPY_THRESHOLD)
                    if (hit != null && hit.similarity >= EXACT_COPY_THRESHOLD) {
                        val mp = innerTrainPaperById[hit.question.paperId]
                        val isCopied = mp != null && (
                            (vp.fileHash.isNotBlank() && vp.fileHash == mp.fileHash) ||
                                (vp.year == mp.year && vp.session.equals(mp.session, true) && vp.shift.equals(mp.shift, true))
                            )
                        !isCopied
                    } else true
                }
                val present = vpQuestions
                    .flatMap { q ->
                        val pri = PredictionEngine.resolveLineageTopicId(q.topicId, innerAllSylById, innerRenameFwd, vp.year, valYear)
                        val sec = q.secondaryTopicId?.let {
                            PredictionEngine.resolveLineageTopicId(it, innerAllSylById, innerRenameFwd, vp.year, valYear)
                        }
                        listOfNotNull(pri.takeIf(String::isNotBlank), sec?.takeIf(String::isNotBlank))
                    }
                    .toSet()

                for (f in features) {
                    if (f.absenceEligiblePapers <= 0) continue
                    val topicObj = innerSylById[f.topicId] ?: continue
                    val isPresent = f.topicId in present
                    if (!PredictionEngine.isPaperEligibleForTopic(vp, topicObj)) continue
                    if (!isPresent && !PredictionEngine.isPaperEligibleForAbsence(vp, topicObj, vpAllQs)) continue

                    val y = if (isPresent) 1.0 else 0.0
                    val subjMean = subjectMeans[f.subject] ?: 0.25
                    val rowProbs = mutableMapOf<String, Double>()
                    for (m in allInnerCandidates) {
                        val p = PredictionEngine.predictProbabilityOrNull(m, f, subjMean, logisticModel) ?: continue
                        rowProbs[m] = p
                        sqErrSums[m] = (sqErrSums[m] ?: 0.0) + (p - y) * (p - y)
                        modelCounts[m] = (modelCounts[m] ?: 0) + 1
                    }
                    if (rowProbs.isNotEmpty()) innerRows.add(InnerRow(valYear, vp.id, rowProbs, y))
                }
            }
        }

        if (innerRows.isEmpty()) {
            return InnerFoldResult(
                weights = defaultWeights,
                selectedModel = ModelNames.BAYESIAN_BETA,
                residualQ90 = null,
                residualCalibrationNote = "0 inner validation rows",
                bestBaselineModel = ModelNames.BASELINE_FREQ,
                innerBrierByModel = emptyMap(),
                innerSampleCount = 0,
                logisticTrainedInnerFolds = logisticTrainedInnerFolds,
            )
        }

        // Year-balanced Brier: average squared error per paper, then equally per year!
        fun yearBalancedBrier(rows: List<InnerRow>, model: String): Double? {
            val sub = rows.filter { model in it.probs }
            if (sub.isEmpty()) return null
            val byYear = sub.groupBy { it.valYear }
            return byYear.values.map { yearRows ->
                yearRows.groupBy { it.paperId }.values.map { paperRows ->
                    paperRows.sumOf { (it.probs[model]!! - it.actual) * (it.probs[model]!! - it.actual) } / paperRows.size
                }.average()
            }.average()
        }

        var commonFallbackUsed = false
        fun fitInvBrierWeights(rows: List<InnerRow>): Map<String, Double> {
            val active = enabledMlModels.filter { m -> rows.any { m in it.probs } }
                .ifEmpty { listOf(ModelNames.BAYESIAN_BETA) }
            if (active.size <= 1) return active.associateWith { 1.0 }
            // Prefer common rows across active models so no model benefits from easier-fold selection!
            val commonRows = rows.filter { r -> active.all { it in r.probs } }
            val evalSet = if (commonRows.size >= 10) {
                commonRows
            } else {
                commonFallbackUsed = true
                rows
            }
            val invScores = active.associateWith { m ->
                val brier = yearBalancedBrier(evalSet, m) ?: 0.25
                1.0 / brier.coerceAtLeast(0.01).let { it * it }
            }
            val sum = invScores.values.sum().coerceAtLeast(1e-9)
            return invScores.mapValues { (_, v) -> v / sum }
        }

        // Direct model comparison on common cases when feasible
        val alwaysPresentModels = allInnerCandidates.filter { m -> innerRows.any { m in it.probs } }
        val commonAllRows = innerRows.filter { r -> alwaysPresentModels.all { it in r.probs } }
        val compareRows = if (commonAllRows.size >= 10) {
            commonAllRows
        } else {
            commonFallbackUsed = true
            innerRows
        }

        val innerBrier = mutableMapOf<String, Double>()
        for (m in allInnerCandidates) {
            yearBalancedBrier(compareRows, m)?.let { innerBrier[m] = it }
        }
        val learnedWeights = fitInvBrierWeights(innerRows)

        // Issue 10: Strictly EXPANDING-WINDOW forward-chaining calibration residuals
        // (only earlier validation years < holdY fit weights used to score holdY!).
        val distinctValYears = innerRows.map { it.valYear }.distinct().sorted()
        val yearBlockResiduals = mutableListOf<Double>()
        val ensYearBriers = mutableListOf<Double>()

        if (distinctValYears.size >= 2) {
            for (yi in 1 until distinctValYears.size) {
                val holdY = distinctValYears[yi]
                val fitRows = innerRows.filter { it.valYear < holdY }
                val calRows = innerRows.filter { it.valYear == holdY }
                if (fitRows.isEmpty() || calRows.isEmpty()) continue
                val foldW = fitInvBrierWeights(fitRows)
                val paperRes = mutableListOf<Double>()
                val paperSqErrs = mutableListOf<Double>()
                for ((_, pRows) in calRows.groupBy { it.paperId }) {
                    val resList = mutableListOf<Double>()
                    val sqList = mutableListOf<Double>()
                    for (r in pRows) {
                        val availW = foldW.filterKeys { it in r.probs }
                        val wSum = availW.values.sum()
                        val pEns = if (wSum > 1e-9) {
                            availW.entries.sumOf { (m, w) -> (r.probs[m] ?: 0.5) * (w / wSum) }.coerceIn(0.0, 1.0)
                        } else {
                            r.probs[ModelNames.BAYESIAN_BETA] ?: 0.5
                        }
                        sqList.add((pEns - r.actual) * (pEns - r.actual))
                        resList.add(abs(r.actual - pEns))
                    }
                    if (sqList.isNotEmpty()) paperSqErrs.add(sqList.average())
                    if (resList.isNotEmpty()) {
                        val sortedRes = resList.sorted()
                        val idx = (ceil(sortedRes.size * 0.90).toInt() - 1).coerceIn(0, sortedRes.lastIndex)
                        paperRes.add(sortedRes[idx])
                    }
                }
                if (paperSqErrs.isNotEmpty()) ensYearBriers.add(paperSqErrs.average())
                if (paperRes.isNotEmpty()) yearBlockResiduals.add(paperRes.max())
            }
            if (ensYearBriers.isNotEmpty()) innerBrier[ModelNames.ENSEMBLE_HYBRID] = ensYearBriers.average()
        } else {
            val paperSqErrs = innerRows.groupBy { it.paperId }.values.map { pRows ->
                pRows.map { r ->
                    val availW = learnedWeights.filterKeys { it in r.probs }
                    val wSum = availW.values.sum()
                    val pEns = if (wSum > 1e-9) {
                        availW.entries.sumOf { (m, w) -> (r.probs[m] ?: 0.5) * (w / wSum) }.coerceIn(0.0, 1.0)
                    } else r.probs[ModelNames.BAYESIAN_BETA] ?: 0.5
                    (pEns - r.actual) * (pEns - r.actual)
                }.average()
            }
            if (paperSqErrs.isNotEmpty()) innerBrier[ModelNames.ENSEMBLE_HYBRID] = paperSqErrs.average()
        }

        val (residualQ90, rawCalNote) = computeFiniteConformalQ90(yearBlockResiduals)
        val calNote = buildString {
            append(rawCalNote)
            append(" | Expanding-window chronological residuals (note: conformal guarantee assumes exchangeability).")
            if (commonFallbackUsed) {
                append(" (Warning: <10 common evaluation rows; model comparison insufficiently comparable across folds)")
            }
        }

        val bestBaselineEntry = innerBrier.entries.filter { it.key in BASELINE_MODELS }.minByOrNull { it.value }
        val bestBaselineModel = bestBaselineEntry?.key ?: ModelNames.BASELINE_FREQ
        val bestBaselineBrier = bestBaselineEntry?.value ?: Double.MAX_VALUE

        val bestComplexEntry = innerBrier.entries
            .filter { it.key !in BASELINE_MODELS && (it.key == ModelNames.ENSEMBLE_HYBRID || it.key in enabledMlModels) }
            .minByOrNull { it.value }

        val selected = if (bestComplexEntry != null && bestComplexEntry.value < bestBaselineBrier - COMPLEXITY_BRIER_MARGIN) {
            bestComplexEntry.key
        } else {
            bestBaselineModel
        }

        return InnerFoldResult(
            weights = learnedWeights,
            selectedModel = selected,
            residualQ90 = residualQ90,
            residualCalibrationNote = calNote,
            bestBaselineModel = bestBaselineModel,
            innerBrierByModel = innerBrier,
            innerSampleCount = innerRows.size,
            logisticTrainedInnerFolds = logisticTrainedInnerFolds,
            commonFallbackUsed = commonFallbackUsed,
        )
    }

    internal fun parseChronologicalSessionKey(session: String): Pair<Int, Int> {
        val l = session.lowercase().trim()
        val monthOrder = when {
            Regex("""\bjan(uary)?\b""").containsMatchIn(l) -> 1
            Regex("""\bfeb(ruary)?\b""").containsMatchIn(l) -> 2
            Regex("""\bmar(ch)?\b""").containsMatchIn(l) -> 3
            Regex("""\bapr(il)?\b""").containsMatchIn(l) -> 4
            Regex("""\bmay\b""").containsMatchIn(l) -> 5
            Regex("""\bjun(e)?\b""").containsMatchIn(l) -> 6
            Regex("""\bjul(y)?\b""").containsMatchIn(l) -> 7
            Regex("""\baug(ust)?\b""").containsMatchIn(l) -> 8
            Regex("""\bsep(t|tember)?\b""").containsMatchIn(l) -> 9
            Regex("""\boct(ober)?\b""").containsMatchIn(l) -> 10
            Regex("""\bnov(ember)?\b""").containsMatchIn(l) -> 11
            Regex("""\bdec(ember)?\b""").containsMatchIn(l) -> 12
            else -> 0
        }
        val num = Regex("""(\d+)""").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return when {
            monthOrder > 0 -> monthOrder to num
            l.contains("pre") || l.contains("phase 1") -> 1 to num
            l.contains("session") -> 20 + num.coerceAtMost(99) to num
            l.contains("paper") -> 30 + num.coerceAtMost(99) to num
            l.contains("annual") || l.contains("final") || l.contains("main") -> 50 to num
            l.contains("supp") -> 60 to num
            else -> 40 to num
        }
    }

    internal fun parseChronologicalShiftKey(shift: String): Triple<Int, Int, Int> {
        val l = shift.lowercase().trim()
        val isoDate = Regex("""(\d{4})[-/](\d{1,2})[-/](\d{1,2})""").find(l)
        val dateNum = if (isoDate != null) {
            isoDate.groupValues[2].toInt() * 100 + isoDate.groupValues[3].toInt()
        } else {
            Regex("""\b([0-3]?\d)\s*(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)""").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
        val shiftNum = Regex("""shift[\s_\-]*(\d+)""").find(l)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""\bs(\d+)\b""").find(l)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0
        val slotOrder = when {
            l.contains("morning") || Regex("""\bfn\b""").containsMatchIn(l) || l.contains("forenoon") -> 1
            l.contains("afternoon") || Regex("""\ban\b""").containsMatchIn(l) || l.contains("noon") -> 2
            l.contains("evening") -> 3
            else -> 0
        }
        return Triple(dateNum, shiftNum, slotOrder)
    }

    fun computeCalibrationBins(pairs: List<Pair<Double, Double>>, numBins: Int = 5): List<CalibrationBin> {
        if (pairs.isEmpty()) return emptyList()
        val bins = mutableListOf<CalibrationBin>()
        for (i in 0 until numBins) {
            val lo = i.toDouble() / numBins
            val hi = (i + 1).toDouble() / numBins
            val subset = pairs.filter { (p, _) ->
                if (i == numBins - 1) p in lo..1.0 else p >= lo && p < hi
            }
            if (subset.isNotEmpty()) {
                bins.add(
                    CalibrationBin(
                        rangeLabel = "${(lo * 100).roundToInt()}–${(hi * 100).roundToInt()}%",
                        meanPredicted = subset.map { it.first }.average(),
                        observedFrequency = subset.map { it.second }.average(),
                        count = subset.size,
                    )
                )
            }
        }
        return bins
    }
}
