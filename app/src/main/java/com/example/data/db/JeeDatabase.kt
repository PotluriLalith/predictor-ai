package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ExamCategoryEntity::class,
        SyllabusTopicEntity::class,
        UploadedPaperEntity::class,
        QuestionEntity::class,
        PredictionRunEntity::class,
        TopicPredictionEntity::class,
        ChapterPredictionEntity::class,
        BacktestRunEntity::class,
        BacktestMetricEntity::class,
        GeneratedPaperEntity::class,
        GeneratedQuestionEntity::class,
        MockAttemptEntity::class,
        MockAttemptAnswerEntity::class,
        PostExamEvaluationEntity::class,
    ],
    version = 11,
    exportSchema = false,
)
abstract class JeeDatabase : RoomDatabase() {
    abstract fun jeeDao(): JeeDao

    companion object {
        @Volatile
        private var INSTANCE: JeeDatabase? = null

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE exam_categories ADD COLUMN streamGroup TEXT NOT NULL DEFAULT 'MPC'")
                db.execSQL("ALTER TABLE exam_categories ADD COLUMN paperPatternLabel TEXT NOT NULL DEFAULT 'Objective MCQ + Numerical'")
                db.execSQL("ALTER TABLE exam_categories ADD COLUMN sectionStructure TEXT NOT NULL DEFAULT 'Sec A: MCQ, Sec B: Numerical'")
                db.execSQL("ALTER TABLE exam_categories ADD COLUMN questionFormatsCsv TEXT NOT NULL DEFAULT 'MCQ,Numerical'")
                db.execSQL("ALTER TABLE exam_categories ADD COLUMN defaultQuestionCount INTEGER NOT NULL DEFAULT 75")

                // Safely exclude legacy synthetic CURATED_REFERENCE records without deleting genuine user uploads
                db.execSQL("DELETE FROM questions WHERE paperId IN (SELECT id FROM uploaded_papers WHERE sourceType = 'CURATED_REFERENCE')")
                db.execSQL("DELETE FROM uploaded_papers WHERE sourceType = 'CURATED_REFERENCE'")
                // Clear stale predictions/backtests computed from removed synthetic records
                db.execSQL("DELETE FROM prediction_runs")
                db.execSQL("DELETE FROM backtest_runs")
                // Migrate legacy 'CBSE' rows into CBSE_12 cleanly
                db.execSQL("UPDATE uploaded_papers SET examType = 'CBSE_12' WHERE examType = 'CBSE'")
                db.execSQL("UPDATE questions SET examType = 'CBSE_12' WHERE examType = 'CBSE'")
                db.execSQL("DELETE FROM exam_categories WHERE id = 'CBSE'")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backtest_metrics ADD COLUMN top5Precision REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE backtest_metrics ADD COLUMN top10Precision REAL NOT NULL DEFAULT 0.0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN processedPages INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN expectedQuestionCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN truncatedQuestionCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN partialCoverageConfirmed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN completenessNote TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN datasetHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN independentYearsUsed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN isStale INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN yearCoverageAvailable INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN allocatedQuestionCount REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN ciMethodLabel TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN independentYearsCount INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE chapter_predictions ADD COLUMN independentYearsCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chapter_predictions ADD COLUMN directChapterProb REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE chapter_predictions ADD COLUMN forecastSource TEXT NOT NULL DEFAULT 'Direct Chapter Model'")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE syllabus_topics ADD COLUMN officialChapterRef TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE syllabus_topics ADD COLUMN conceptTagsCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE syllabus_topics ADD COLUMN renamedFromId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE syllabus_topics ADD COLUMN parentTopicCode TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN missingPagesCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN coveredSubjectsCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN coveredSectionsCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN coveredQuestionRangesCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN unknownQuestionRangesCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN confirmedTopicIdsCsv TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN calibrationVersion TEXT NOT NULL DEFAULT 'v2-oof-conformal'")
                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN modelWeightsJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN trainingPaperIdsCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN featureConfigJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE prediction_runs ADD COLUMN partialPapersExcludedFromAbsence INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN empiricalCoverage90 REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN coverageWilsonLow REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN coverageWilsonHigh REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN coverageSampleCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN residualCalibrationNote TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN coverageConfirmedBy TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN coverageConfirmedScopeNote TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE uploaded_papers ADD COLUMN coverageConfirmedAt INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionAppearanceProbability REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionCoverageAvailable INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN yearCoverageScopeLabel TEXT NOT NULL DEFAULT 'Appearance across uploaded historical papers — complete examination-year coverage unavailable'")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionModelUsed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN forecastScopeNote TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN coverageCiMethod TEXT NOT NULL DEFAULT 'Year-block bootstrap (95%)'")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN exactDuplicateRecurrenceCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN nearDuplicateRecurrenceCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionAtLeastOnceProbability REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionAtLeastOnceAvailable INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN metricAggregationMode TEXT NOT NULL DEFAULT 'MACRO_YEAR'")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN microBrierScore REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN macroBrierScore REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN outerCoverageTarget TEXT NOT NULL DEFAULT 'Individual-paper binary outcome'")

                db.execSQL("ALTER TABLE backtest_metrics ADD COLUMN macroBrierScore REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_metrics ADD COLUMN microBrierScore REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_metrics ADD COLUMN macroRecall10 REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_metrics ADD COLUMN microRecall10 REAL NOT NULL DEFAULT -1.0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionAtLeastOnceLow REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN sessionAtLeastOnceHigh REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN completeOccurrences INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN partialPositivePapers INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE topic_predictions ADD COLUMN rhoSensitivitySummary TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN excludedIncompleteTestPapers INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN partialTestPositiveOnlyCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN genuineExactRepeatCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN empiricalRhoEstimate REAL NOT NULL DEFAULT -1.0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN jsSimilarity REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN cosineSimilarity REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN top15Recall REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN baselineLiftPct REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE backtest_runs ADD COLUMN confidenceTier TEXT NOT NULL DEFAULT 'Low'")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE generated_questions ADD COLUMN isAiVariation INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE generated_questions ADD COLUMN originalSlotJson TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS mock_attempts (
                        attemptId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        paperId INTEGER NOT NULL,
                        paperTitle TEXT NOT NULL,
                        examType TEXT NOT NULL,
                        startedAt INTEGER NOT NULL,
                        completedAt INTEGER NOT NULL,
                        durationSec INTEGER NOT NULL,
                        totalScore INTEGER NOT NULL,
                        maxScore INTEGER NOT NULL,
                        physicsScore INTEGER NOT NULL,
                        chemistryScore INTEGER NOT NULL,
                        mathsScore INTEGER NOT NULL,
                        correctCount INTEGER NOT NULL,
                        incorrectCount INTEGER NOT NULL,
                        unattemptedCount INTEGER NOT NULL,
                        accuracyPct REAL NOT NULL,
                        blueprintMode TEXT NOT NULL,
                        autoSubmitted INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mock_attempts_examType_completedAt ON mock_attempts(examType, completedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mock_attempts_paperId ON mock_attempts(paperId)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS mock_attempt_answers (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        attemptId INTEGER NOT NULL,
                        questionNumber INTEGER NOT NULL,
                        subject TEXT NOT NULL,
                        chapterName TEXT NOT NULL,
                        topicId TEXT NOT NULL,
                        topicName TEXT NOT NULL,
                        questionType TEXT NOT NULL,
                        questionText TEXT NOT NULL,
                        optionsJson TEXT NOT NULL,
                        selectedResponse TEXT NOT NULL,
                        correctAnswer TEXT NOT NULL,
                        solution TEXT NOT NULL,
                        isAttempted INTEGER NOT NULL,
                        isCorrect INTEGER NOT NULL,
                        marksAwarded INTEGER NOT NULL,
                        maxMarks INTEGER NOT NULL,
                        timeSpentSec INTEGER NOT NULL,
                        paletteStatus TEXT NOT NULL,
                        isAiVariation INTEGER NOT NULL,
                        sourcePaperRefs TEXT NOT NULL,
                        FOREIGN KEY(attemptId) REFERENCES mock_attempts(attemptId) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mock_attempt_answers_attemptId ON mock_attempt_answers(attemptId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mock_attempt_answers_subject_chapterName ON mock_attempt_answers(subject, chapterName)")
            }
        }

        fun getInstance(context: Context): JeeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JeeDatabase::class.java,
                    "jee_predictor_local.db",
                )
                    .addMigrations(
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                    )
                    .fallbackToDestructiveMigrationOnDowngrade(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
