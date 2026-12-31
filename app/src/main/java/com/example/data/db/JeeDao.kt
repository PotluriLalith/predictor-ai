package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface JeeDao {

    // Exam Categories (Built-in + Custom)
    @Query("SELECT * FROM exam_categories ORDER BY isCustom ASC, displayName ASC")
    fun observeExamCategories(): Flow<List<ExamCategoryEntity>>

    @Query("SELECT * FROM exam_categories ORDER BY isCustom ASC, displayName ASC")
    suspend fun getExamCategories(): List<ExamCategoryEntity>

    @Query("SELECT COUNT(*) FROM exam_categories")
    suspend fun countExamCategories(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExamCategory(category: ExamCategoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExamCategories(categories: List<ExamCategoryEntity>)

    @Query("DELETE FROM exam_categories WHERE id = :id AND isCustom = 1")
    suspend fun deleteCustomExamCategory(id: String)

    // Syllabus
    @Query("SELECT * FROM syllabus_topics WHERE examType = :examType ORDER BY subject, chapterName, topicName")
    fun observeSyllabus(examType: String): Flow<List<SyllabusTopicEntity>>

    @Query("SELECT * FROM syllabus_topics WHERE examType = :examType")
    suspend fun getSyllabus(examType: String): List<SyllabusTopicEntity>

    @Query("SELECT * FROM syllabus_topics")
    suspend fun getAllSyllabus(): List<SyllabusTopicEntity>

    @Query("SELECT COUNT(*) FROM syllabus_topics")
    suspend fun countSyllabus(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyllabusTopics(topics: List<SyllabusTopicEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyllabusTopic(topic: SyllabusTopicEntity)

    @Query("DELETE FROM syllabus_topics WHERE id = :topicId")
    suspend fun deleteSyllabusTopic(topicId: String)

    // Papers
    @Query("SELECT * FROM uploaded_papers WHERE examType = :examType ORDER BY year DESC, session DESC, shift ASC")
    fun observePapers(examType: String): Flow<List<UploadedPaperEntity>>

    @Query("SELECT * FROM uploaded_papers ORDER BY createdAt DESC")
    suspend fun getAllPapers(): List<UploadedPaperEntity>

    @Query("SELECT * FROM uploaded_papers WHERE examType = :examType ORDER BY year ASC, session ASC, shift ASC")
    suspend fun getPapers(examType: String): List<UploadedPaperEntity>

    @Query("SELECT * FROM uploaded_papers WHERE id = :paperId LIMIT 1")
    suspend fun getPaperById(paperId: Long): UploadedPaperEntity?

    @Query("SELECT * FROM uploaded_papers WHERE fileHash = :hash LIMIT 1")
    suspend fun findPaperByHash(hash: String): UploadedPaperEntity?

    @Query("SELECT COUNT(*) FROM uploaded_papers")
    suspend fun countPapers(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPaper(paper: UploadedPaperEntity): Long

    @Update
    suspend fun updatePaper(paper: UploadedPaperEntity)

    @Query("UPDATE uploaded_papers SET selectedForPrediction = :selected WHERE id = :paperId")
    suspend fun setPaperSelectedForPrediction(paperId: Long, selected: Boolean)

    @Query("DELETE FROM uploaded_papers WHERE id = :paperId")
    suspend fun deletePaper(paperId: Long)

    // Questions
    @Query("SELECT * FROM questions WHERE paperId = :paperId ORDER BY subject, questionNumber ASC")
    fun observeQuestionsForPaper(paperId: Long): Flow<List<QuestionEntity>>

    @Query("SELECT * FROM questions WHERE paperId = :paperId ORDER BY subject, questionNumber ASC")
    suspend fun getQuestionsForPaper(paperId: Long): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE examType = :examType")
    suspend fun getQuestionsForExam(examType: String): List<QuestionEntity>

    @Query("SELECT * FROM questions")
    suspend fun getAllQuestions(): List<QuestionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQuestion(question: QuestionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQuestions(questions: List<QuestionEntity>)

    @Update
    suspend fun updateQuestion(question: QuestionEntity)

    @Query("UPDATE questions SET isVerified = :verified WHERE paperId = :paperId AND isUnreadable = 0")
    suspend fun markAllPaperQuestionsVerified(paperId: Long, verified: Boolean)

    @Query("DELETE FROM questions WHERE id = :questionId")
    suspend fun deleteQuestion(questionId: Long)

    // Prediction Runs
    @Query("SELECT * FROM prediction_runs WHERE examType = :examType ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestPredictionRun(examType: String): PredictionRunEntity?

    @Query("SELECT * FROM prediction_runs WHERE examType = :examType ORDER BY createdAt DESC LIMIT 10")
    fun observePredictionHistory(examType: String): Flow<List<PredictionRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPredictionRun(run: PredictionRunEntity): Long

    @Query("SELECT * FROM topic_predictions WHERE predictionRunId = :runId ORDER BY appearanceProbability DESC")
    suspend fun getTopicPredictions(runId: Long): List<TopicPredictionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTopicPredictions(items: List<TopicPredictionEntity>)

    @Query("SELECT * FROM chapter_predictions WHERE predictionRunId = :runId ORDER BY expectedQuestionsPerPaper DESC, appearanceProbability DESC")
    suspend fun getChapterPredictions(runId: Long): List<ChapterPredictionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapterPredictions(items: List<ChapterPredictionEntity>)

    // Backtesting
    @Query("SELECT * FROM backtest_runs WHERE examType = :examType ORDER BY createdAt DESC LIMIT 1")
    fun observeLatestBacktestRun(examType: String): Flow<BacktestRunEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBacktestRun(run: BacktestRunEntity): Long

    @Query("SELECT * FROM backtest_metrics WHERE backtestRunId = :runId")
    suspend fun getBacktestMetrics(runId: Long): List<BacktestMetricEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBacktestMetrics(items: List<BacktestMetricEntity>)

    // Generated Papers
    @Query("SELECT * FROM generated_papers WHERE examType = :examType ORDER BY createdAt DESC")
    fun observeGeneratedPapers(examType: String): Flow<List<GeneratedPaperEntity>>

    @Query("SELECT * FROM generated_papers ORDER BY createdAt DESC")
    suspend fun getAllGeneratedPapers(): List<GeneratedPaperEntity>

    @Query("SELECT * FROM generated_questions WHERE paperId = :paperId ORDER BY questionNumber ASC")
    suspend fun getGeneratedQuestions(paperId: Long): List<GeneratedQuestionEntity>

    @Query("SELECT * FROM generated_questions ORDER BY paperId ASC, questionNumber ASC")
    suspend fun getAllGeneratedQuestions(): List<GeneratedQuestionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGeneratedPaper(paper: GeneratedPaperEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGeneratedQuestions(items: List<GeneratedQuestionEntity>)

    @Update
    suspend fun updateGeneratedQuestion(question: GeneratedQuestionEntity)

    @Query("DELETE FROM generated_papers WHERE id = :paperId")
    suspend fun deleteGeneratedPaper(paperId: Long)

    // CBT Mock Test Attempts
    @Query("SELECT * FROM mock_attempts WHERE examType = :examType ORDER BY completedAt DESC")
    fun observeMockAttempts(examType: String): Flow<List<MockAttemptEntity>>

    @Query("SELECT * FROM mock_attempts WHERE examType = :examType ORDER BY completedAt DESC")
    suspend fun getMockAttemptsForExam(examType: String): List<MockAttemptEntity>

    @Query("SELECT * FROM mock_attempts ORDER BY completedAt DESC")
    suspend fun getAllMockAttempts(): List<MockAttemptEntity>

    @Query("SELECT * FROM mock_attempts WHERE attemptId = :attemptId LIMIT 1")
    suspend fun getMockAttemptById(attemptId: Long): MockAttemptEntity?

    @Query("SELECT * FROM mock_attempt_answers WHERE attemptId = :attemptId ORDER BY questionNumber ASC")
    suspend fun getAnswersForAttempt(attemptId: Long): List<MockAttemptAnswerEntity>

    @Query("SELECT * FROM mock_attempt_answers ORDER BY attemptId ASC, questionNumber ASC")
    suspend fun getAllMockAttemptAnswers(): List<MockAttemptAnswerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMockAttempt(attempt: MockAttemptEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMockAttemptAnswers(answers: List<MockAttemptAnswerEntity>)

    @Query("DELETE FROM mock_attempts WHERE attemptId = :attemptId")
    suspend fun deleteMockAttempt(attemptId: Long)

    @Query("DELETE FROM mock_attempts")
    suspend fun clearAllMockAttempts()

    // Post-Exam Evaluations
    @Query("SELECT * FROM post_exam_evaluations WHERE examType = :examType ORDER BY createdAt DESC")
    fun observePostExamEvaluations(examType: String): Flow<List<PostExamEvaluationEntity>>

    @Query("SELECT * FROM post_exam_evaluations ORDER BY createdAt DESC")
    suspend fun getAllPostExamEvaluations(): List<PostExamEvaluationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPostExamEvaluation(evaluation: PostExamEvaluationEntity): Long

    @Update
    suspend fun updatePostExamEvaluation(evaluation: PostExamEvaluationEntity)

    // Cleanup
    @Query("UPDATE prediction_runs SET isStale = 1 WHERE examType = :examType")
    suspend fun markPredictionRunsStale(examType: String)

    @Query("DELETE FROM prediction_runs WHERE examType = :examType")
    suspend fun clearPredictionsForExam(examType: String)

    @Query("DELETE FROM backtest_runs WHERE examType = :examType")
    suspend fun clearBacktestsForExam(examType: String)

    @Query("DELETE FROM uploaded_papers WHERE sourceType = :sourceType")
    suspend fun deletePapersBySourceType(sourceType: String): Int

    @Query("DELETE FROM uploaded_papers")
    suspend fun clearAllPapers()

    @Query("DELETE FROM prediction_runs")
    suspend fun clearAllPredictions()

    @Query("DELETE FROM backtest_runs")
    suspend fun clearAllBacktests()

    @Query("DELETE FROM generated_papers")
    suspend fun clearAllGeneratedPapers()

    @Query("DELETE FROM post_exam_evaluations")
    suspend fun clearAllPostExamEvaluations()
}
