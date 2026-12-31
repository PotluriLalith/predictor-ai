package com.example

import com.example.data.db.ExamTypes
import com.example.data.db.QuestionEntity
import com.example.data.db.SourceTypes
import com.example.data.db.SyllabusTopicEntity
import com.example.data.db.UploadedPaperEntity
import com.example.data.db.VerificationStatuses
import com.example.data.seed.JeeSyllabusCatalog
import kotlin.random.Random

/**
 * TEST-ONLY synthetic dataset generator.
 * Strictly isolated under src/test/ — never packaged in the production APK
 * and never inserted into user libraries.
 */
object SyntheticTestFixtures {

    fun buildSyntheticPapersAndQuestions(
        examType: String = ExamTypes.JEE_MAIN,
        years: List<Int> = listOf(2021, 2022, 2023, 2024),
        syllabus: List<SyllabusTopicEntity> = JeeSyllabusCatalog.mainTopics().take(12),
        seed: Int = 42,
    ): Pair<List<UploadedPaperEntity>, List<QuestionEntity>> {
        val rng = Random(seed)
        val papers = mutableListOf<UploadedPaperEntity>()
        val questions = mutableListOf<QuestionEntity>()
        var nextPaperId = 1L

        for (year in years) {
            for (shift in listOf("Shift 1", "Shift 2")) {
                val pid = nextPaperId++
                val code = "${ExamTypes.shortName(examType).replace(" ", "")}-$year-${shift.replace(" ", "")}"
                papers.add(
                    UploadedPaperEntity(
                        id = pid,
                        examType = examType,
                        board = ExamTypes.defaultBoard(examType),
                        year = year,
                        session = "Session 1",
                        shift = shift,
                        paperCode = code,
                        filename = "$code.pdf",
                        fileHash = "synthetic_test_hash_$pid",
                        sourceType = SourceTypes.USER_OFFICIAL_UPLOAD,
                        syllabusVersion = JeeSyllabusCatalog.MAIN_SYLLABUS_2026,
                        verificationStatus = VerificationStatuses.VERIFIED,
                        selectedForPrediction = true,
                    )
                )
                syllabus.forEachIndexed { idx, t ->
                    val include = ((idx + year) % 2 == 0) || rng.nextDouble() < 0.25
                    if (include) {
                        questions.add(
                            QuestionEntity(
                                paperId = pid,
                                examType = examType,
                                subject = t.subject,
                                questionNumber = idx + 1,
                                questionText = "Test fixture question on ${t.topicName} ($year $shift)",
                                questionType = if (idx % 4 == 0) "Numerical" else "MCQ",
                                archetype = "Conceptual MCQ",
                                difficulty = if (idx % 3 == 0) "Difficult" else "Moderate",
                                marks = 4,
                                chapterName = t.chapterName,
                                topicId = t.id,
                                isVerified = true,
                                sourceReference = "$code • Q${idx + 1}",
                            )
                        )
                    }
                }
            }
        }
        return papers to questions
    }
}
