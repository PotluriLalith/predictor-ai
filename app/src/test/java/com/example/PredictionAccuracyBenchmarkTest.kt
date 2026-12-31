package com.example

import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.seed.JeeSyllabusCatalog
import com.example.data.seed.NtaPriorCatalog
import com.example.ml.BacktestEngine
import com.example.ml.DistributionMetrics
import com.example.ml.ModelNames
import com.example.ml.PaperGenerator
import com.example.ml.PredictionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.random.Random

/**
 * STRICTLY TEST-ONLY multi-year JEE Main walk-forward accuracy benchmark (2019–2026, 24 shifts).
 * Never bundled into app production data or Room seeders.
 *
 * Models real-world examination dynamics:
 * - High-yield persistent chapters appearing across nearly all shifts
 * - Cyclic chapters alternating every 1–2 years
 * - Multi-year recency drift (topics rising 2023–2026 vs tapering off 2019–2022)
 * - 2024 NTA deleted-syllabus cutoff (discontinued topics active 2019–2023, zero in 2024–2026)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PredictionAccuracyBenchmarkTest {

    @Test
    fun verifyJeeMain2026And2027ExactMandatoryPattern() {
        for (yr in listOf(2026, 2027)) {
            val bp = PaperGenerator.blueprintFor(ExamTypes.JEE_MAIN, year = yr)
            assertTrue("Expected non-null JEE Main blueprint for $yr", bp != null)
            assertEquals(75, bp!!.totalQuestions)
            assertEquals(300, bp.totalMarks)
            assertEquals(25, bp.subjectCounts[Subjects.PHYSICS])
            assertEquals(25, bp.subjectCounts[Subjects.CHEMISTRY])
            assertEquals(25, bp.subjectCounts[Subjects.MATHEMATICS])
            assertTrue(bp.sectionSummary.contains("5 mandatory Numerical (+4/-1", ignoreCase = true))
        }
        val splits = NtaPriorCatalog.jeeMain2025BlueprintSplits()
        assertEquals(3, splits.size)
        assertEquals(75, splits.sumOf { it.totalQuestions })
        assertEquals(60, splits.sumOf { it.mcqCount })
        assertEquals(15, splits.sumOf { it.numericalCount })
        assertTrue(splits.all { it.marksPerCorrect == 4 && it.negativeMcq == 1 && it.negativeNumerical == 1 })

        val slots = PaperGenerator.buildSectionGroupedSlots(ExamTypes.JEE_MAIN, totalCount = 25, defaultMarks = 4, defaultNeg = 1)
        assertEquals(20, slots.count { it.first == "MCQ" && it.second == 4 && it.third == 1 })
        assertEquals(5, slots.count { it.first == "Numerical" && it.second == 4 && it.third == 1 })
    }

    @Test
    fun walkForwardBenchmark_2019to2026_printsScorecardAndBeatsNaiveBaseline() {
        val syllabus = JeeSyllabusCatalog.mainTopics()
        val activeTopics = syllabus.filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
        val discTopics = syllabus.filter { it.syllabusStatus == SyllabusStatuses.DISCONTINUED }
        assertTrue("Syllabus must include active and discontinued topics", activeTopics.size >= 30 && discTopics.isNotEmpty())

        val rng = Random(20260131)
        // Assign deterministic realistic regime archetypes across chapters
        val chaptersBySubj = activeTopics.groupBy { it.subject }
        val persistentChapters = mutableSetOf<String>()
        val risingChapters = mutableSetOf<String>()
        val fadingChapters = mutableSetOf<String>()
        val cyclicChapters = mutableSetOf<String>()
        for ((_, list) in chaptersBySubj) {
            val chNames = list.map { it.chapterName }.distinct()
            chNames.forEachIndexed { idx, ch ->
                when {
                    idx < 3 -> persistentChapters.add(ch)
                    idx in 3..5 -> risingChapters.add(ch)
                    idx in 6..8 -> fadingChapters.add(ch)
                    idx in 9..11 -> cyclicChapters.add(ch)
                }
            }
        }

        val papers = mutableListOf<UploadedPaperEntity>()
        val questions = mutableListOf<QuestionEntity>()
        var pid = 1L
        // 2019–2026 × 3 shifts/year = 24 complete shifts
        for (yr in 2019..2026) {
            for (sh in 1..3) {
                val session = if (sh <= 2) "Session 1" else "Session 2"
                val paper = UploadedPaperEntity(
                    id = pid++,
                    examType = ExamTypes.JEE_MAIN,
                    year = yr,
                    session = session,
                    shift = "Shift $sh",
                    paperCode = "BM-$yr-S$sh",
                    filename = "bm_${yr}_s$sh.pdf",
                    fileHash = "hbm_${yr}_s$sh",
                    sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                    syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                    verificationStatus = VerificationStatuses.VERIFIED,
                    pageCount = 6,
                    processedPages = 6,
                    expectedQuestionCount = 0, // updated after generating Qs
                    totalQuestions = 0,
                    subjectScope = "All",
                    coveredSubjectsCsv = "Physics,Chemistry,Mathematics",
                    coveredSectionsCsv = "Sec A,Sec B",
                )
                var qNum = 1
                val paperQs = mutableListOf<QuestionEntity>()
                for (t in activeTopics) {
                    val baseProb = when {
                        t.chapterName in persistentChapters -> 0.80
                        t.chapterName in risingChapters -> when {
                            yr <= 2021 -> 0.10
                            yr <= 2023 -> 0.45
                            else -> 0.86
                        }
                        t.chapterName in fadingChapters -> when {
                            yr <= 2021 -> 0.85
                            yr <= 2023 -> 0.40
                            else -> 0.08
                        }
                        t.chapterName in cyclicChapters -> if (yr % 2 == 0) 0.72 else 0.15
                        else -> 0.18
                    }
                    if (rng.nextDouble() < baseProb) {
                        paperQs.add(
                            QuestionEntity(
                                paperId = paper.id,
                                examType = ExamTypes.JEE_MAIN,
                                subject = t.subject,
                                questionNumber = qNum++,
                                questionText = "Benchmark ${t.chapterName} ${t.topicName} ($yr S$sh #$qNum)",
                                questionType = if (qNum % 5 == 0) "Numerical" else "MCQ",
                                archetype = "Calculation",
                                difficulty = "Moderate",
                                chapterName = t.chapterName,
                                topicId = t.id,
                                marks = 4,
                                isVerified = true,
                            )
                        )
                    }
                }
                // 2024 deleted-topic cutoff: discontinued topics appear ONLY in 2019–2023
                if (yr <= 2023) {
                    for (dt in discTopics.take(6)) {
                        if (rng.nextDouble() < 0.70) {
                            paperQs.add(
                                QuestionEntity(
                                    paperId = paper.id,
                                    examType = ExamTypes.JEE_MAIN,
                                    subject = dt.subject,
                                    questionNumber = qNum++,
                                    questionText = "Deleted topic ${dt.chapterName} ${dt.topicName} ($yr S$sh)",
                                    questionType = "MCQ",
                                    archetype = "Conceptual",
                                    difficulty = "Easy",
                                    chapterName = dt.chapterName,
                                    topicId = dt.id,
                                    marks = 4,
                                    isVerified = true,
                                )
                            )
                        }
                    }
                }
                val finalPaper = paper.copy(
                    expectedQuestionCount = paperQs.size,
                    totalQuestions = paperQs.size,
                    coveredQuestionRangesCsv = "1-${paperQs.size}",
                )
                papers.add(finalPaper)
                questions.addAll(paperQs)
            }
        }

        // Strict zero-leakage walk-forward folds: train <= 2024 -> predict 2025; train <= 2025 -> predict 2026
        val evalYears = listOf(2025, 2026)
        val jsScores = mutableListOf<Double>()
        val cosScores = mutableListOf<Double>()
        val top15ChapterRecalls = mutableListOf<Double>()
        val top15TopicRecalls = mutableListOf<Double>()
        val chapterMaes = mutableListOf<Double>()
        val ensembleBriers = mutableListOf<Double>()
        val honestNaiveBriers = mutableListOf<Double>()
        val strawmanNaiveBriers = mutableListOf<Double>()

        for (targetYr in evalYears) {
            val trainPapers = papers.filter { it.year < targetYr }
            val trainPaperIds = trainPapers.map { it.id }.toSet()
            val trainQs = questions.filter { it.paperId in trainPaperIds }

            val testPapers = papers.filter { it.year == targetYr }
            val testPaperIds = testPapers.map { it.id }.toSet()
            val testQs = questions.filter { it.paperId in testPaperIds }
            val numTestPapers = testPapers.size.toDouble()

            val bt = BacktestEngine.runBacktest(ExamTypes.JEE_MAIN, syllabus, trainPapers, trainQs)
            val (topicPreds, chapterPreds, _) = PredictionEngine.generatePredictions(
                examType = ExamTypes.JEE_MAIN,
                targetYear = targetYr,
                syllabus = syllabus,
                papers = trainPapers,
                questions = trainQs,
                modelWeights = bt.learnedWeights.ifEmpty {
                    mapOf(
                        ModelNames.RECENCY_DECAY to 0.45,
                        ModelNames.BAYESIAN_BETA to 0.30,
                        ModelNames.BASELINE_RECENT to 0.25,
                    )
                },
                selectedModel = bt.selectedModel,
                targetSession = "Session 1",
                strictLatestSyllabus = true,
                useNtaPriors = true,
            )

            // Actual chapter distribution & counts per paper in targetYr
            val actualChCountsPerPaper = testQs.groupingBy { it.chapterName }.eachCount()
                .mapValues { it.value.toDouble() / numTestPapers }
            val predChCountsPerPaper = chapterPreds
                .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
                .associate { it.chapterName to it.expectedQuestionsPerPaper }
            val predChProbByName = chapterPreds
                .filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
                .associate { it.chapterName to it.appearanceProbability }

            val js = DistributionMetrics.jensenShannonSimilarity(predChCountsPerPaper, actualChCountsPerPaper)
            val cos = DistributionMetrics.cosineSimilarity(predChCountsPerPaper, actualChCountsPerPaper)

            val allChapters = (actualChCountsPerPaper.keys + predChCountsPerPaper.keys).distinct()
            val mae = allChapters.sumOf { ch -> abs((predChCountsPerPaper[ch] ?: 0.0) - (actualChCountsPerPaper[ch] ?: 0.0)) } /
                allChapters.size.coerceAtLeast(1)

            // Deterministic tie-breaking: expected count, then appearance probability, then chapter name
            val top15PredCh = predChCountsPerPaper.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Double>> { it.value }
                        .thenByDescending { predChProbByName[it.key] ?: 0.0 }
                        .thenBy { it.key }
                )
                .take(15).map { it.key }.toSet()
            val top15ActualCh = actualChCountsPerPaper.entries
                .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
                .take(15).map { it.key }.toSet()
            val top15ChRecall = top15PredCh.intersect(top15ActualCh).size.toDouble() / top15ActualCh.size.coerceAtLeast(1)

            // Per-paper topic Top-15 recall (aligned with BacktestEngine.top15Recall)
            val activeTopicPreds = topicPreds.filter { it.syllabusStatus != SyllabusStatuses.DISCONTINUED }
            val rankedTop15TopicIds = activeTopicPreds
                .sortedWith(compareByDescending<com.example.data.db.TopicPredictionEntity> { it.appearanceProbability }.thenBy { it.topicId })
                .take(15).map { it.topicId }.toSet()
            val paperTopicTop15 = testPapers.mapNotNull { tp ->
                val actualTopics = testQs.filter { it.paperId == tp.id }.map { it.topicId }.toSet()
                if (actualTopics.isEmpty()) null else rankedTop15TopicIds.intersect(actualTopics).size.toDouble() / actualTopics.size
            }
            val top15TopicRec = if (paperTopicTop15.isNotEmpty()) paperTopicTop15.average() else 0.0

            // Brier score vs:
            // (a) HONEST Naive Historical Average: SAME strictLatestSyllabus filter (discontinued -> 0.0)
            // (b) Diagnostic legacy strawman (includes pre-2024 deleted topics) to show previous inflation
            val trainByTopic = trainQs.groupBy { it.topicId }
            val actualHitRateByTopic = testQs.groupBy { it.topicId }.mapValues { (_, qs) ->
                qs.map { it.paperId }.distinct().size.toDouble() / numTestPapers
            }
            var ensBrierSum = 0.0
            var honestNaiveBrierSum = 0.0
            var strawmanNaiveBrierSum = 0.0
            val activeOnlyEvalCount = activeTopicPreds.size.coerceAtLeast(1)
            var activeEnsBrierSum = 0.0
            var activeNaiveBrierSum = 0.0
            for (tp in topicPreds) {
                val pEns = tp.appearanceProbability
                val trainDistinctPapers = trainByTopic[tp.topicId]?.map { it.paperId }?.distinct()?.size ?: 0
                val pRawHist = trainDistinctPapers.toDouble() / trainPapers.size.coerceAtLeast(1)
                val isDisc = tp.syllabusStatus == SyllabusStatuses.DISCONTINUED
                val pHonestNaive = if (isDisc) 0.0 else pRawHist
                val yMean = actualHitRateByTopic[tp.topicId] ?: 0.0
                val eB = yMean * (1.0 - pEns) * (1.0 - pEns) + (1.0 - yMean) * pEns * pEns
                val hB = yMean * (1.0 - pHonestNaive) * (1.0 - pHonestNaive) + (1.0 - yMean) * pHonestNaive * pHonestNaive
                val sB = yMean * (1.0 - pRawHist) * (1.0 - pRawHist) + (1.0 - yMean) * pRawHist * pRawHist
                ensBrierSum += eB
                honestNaiveBrierSum += hB
                strawmanNaiveBrierSum += sB
                if (!isDisc) {
                    activeEnsBrierSum += eB
                    activeNaiveBrierSum += hB
                }
            }
            val ensBrier = ensBrierSum / topicPreds.size.coerceAtLeast(1)
            val honestNaiveBrier = honestNaiveBrierSum / topicPreds.size.coerceAtLeast(1)
            val strawmanNaiveBrier = strawmanNaiveBrierSum / topicPreds.size.coerceAtLeast(1)
            val activeEnsBrier = activeEnsBrierSum / activeOnlyEvalCount
            val activeNaiveBrier = activeNaiveBrierSum / activeOnlyEvalCount

            // Regime diagnostic: how many of actual top-15 are cyclic/rising/persistent/fading vs predicted top-15
            fun regimeTag(ch: String): String = when (ch) {
                in persistentChapters -> "PERS"
                in risingChapters -> "RISE"
                in fadingChapters -> "FADE"
                in cyclicChapters -> "CYCL"
                else -> "BASE"
            }
            val actRegimes = top15ActualCh.groupingBy { regimeTag(it) }.eachCount()
            val predRegimes = top15PredCh.groupingBy { regimeTag(it) }.eachCount()

            jsScores.add(js)
            cosScores.add(cos)
            top15ChapterRecalls.add(top15ChRecall)
            top15TopicRecalls.add(top15TopicRec)
            chapterMaes.add(mae)
            ensembleBriers.add(ensBrier)
            honestNaiveBriers.add(honestNaiveBrier)
            strawmanNaiveBriers.add(strawmanNaiveBrier)

            val honestLift = DistributionMetrics.baselineLiftPercent(honestNaiveBrier, ensBrier)
            val activeLift = DistributionMetrics.baselineLiftPercent(activeNaiveBrier, activeEnsBrier)
            val strawmanLift = DistributionMetrics.baselineLiftPercent(strawmanNaiveBrier, ensBrier)
            println(
                "BENCHMARK FOLD target=$targetYr (train=${trainPapers.size}, test=${testPapers.size}): " +
                    "JS=${"%.3f".format(js)} | Cos=${"%.3f".format(cos)} | " +
                    "Top15Ch=${"%.1f".format(top15ChRecall * 100)}% | Top15Topic=${"%.1f".format(top15TopicRec * 100)}% | " +
                    "MAE=${"%.3f".format(mae)} | EnsBrier=${"%.4f".format(ensBrier)} | " +
                    "HonestNaive=${"%.4f".format(honestNaiveBrier)} | HonestLift=${"%+.2f".format(honestLift)}% | " +
                    "ActiveLift=${"%+.2f".format(activeLift)}% | (OldStrawmanLift=${"%+.2f".format(strawmanLift)}%) | " +
                    "BT.selected=${bt.selectedModel}"
            )
            println("  DIAG $targetYr Top15 regimes: Actual=$actRegimes | Predicted=$predRegimes")
        }

        val avgJs = jsScores.average()
        val avgCos = cosScores.average()
        val avgTop15Ch = top15ChapterRecalls.average()
        val avgTop15Topic = top15TopicRecalls.average()
        val avgMae = chapterMaes.average()
        val avgEnsBrier = ensembleBriers.average()
        val avgHonestNaiveBrier = honestNaiveBriers.average()
        val avgStrawmanNaiveBrier = strawmanNaiveBriers.average()
        val avgHonestLift = DistributionMetrics.baselineLiftPercent(avgHonestNaiveBrier, avgEnsBrier)
        val avgStrawmanLift = DistributionMetrics.baselineLiftPercent(avgStrawmanNaiveBrier, avgEnsBrier)

        println("================================================================")
        println("JEE MAIN 2019-2026 WALK-FORWARD ACCURACY SCORECARD (24 shifts)")
        println("  Jensen-Shannon Similarity   : ${"%.3f".format(avgJs)}")
        println("  Cosine Similarity           : ${"%.3f".format(avgCos)}")
        println("  Top-15 Chapter Recall       : ${"%.1f".format(avgTop15Ch * 100)}%")
        println("  Top-15 Topic Recall/Paper   : ${"%.1f".format(avgTop15Topic * 100)}%")
        println("  Chapter Count MAE           : ${"%.3f".format(avgMae)}")
        println("  Ensemble Brier Score        : ${"%.4f".format(avgEnsBrier)}")
        println("  Honest Hist Avg Brier       : ${"%.4f".format(avgHonestNaiveBrier)} (same active-syllabus filter)")
        println("  Honest Baseline Lift %      : ${"%+.2f".format(avgHonestLift)}%")
        println("  (Legacy Strawman Lift %     : ${"%+.2f".format(avgStrawmanLift)}% — inflated by deleted topics)")
        println("================================================================")

        assertTrue("Expected positive Honest Baseline Lift % vs active-syllabus historical average, got ${"%+.2f".format(avgHonestLift)}%", avgHonestLift > 0.0)
        assertTrue("Expected strong JS similarity (>= 0.60), got $avgJs", avgJs >= 0.60)
        assertTrue("Expected strong Cosine similarity (>= 0.70), got $avgCos", avgCos >= 0.70)
        assertTrue("Expected Top-15 chapter recall >= 45%, got $avgTop15Ch", avgTop15Ch >= 0.45)
    }
}
