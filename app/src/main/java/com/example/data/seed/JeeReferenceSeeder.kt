package com.example.data.seed

import com.example.data.db.JeeDao
import com.example.data.db.SourceTypes

/**
 * Production bootstrap initializer.
 *
 * Strictly NEVER seeds synthetic/fake historical question papers or generated questions.
 * On a fresh install, this initializes only:
 * 1. Built-in examination category definitions (marking schemes, streams, section structures).
 * 2. Official examination-specific syllabus topic catalogs.
 *
 * Statistical cold-start chapter-weightage priors live separately in [NtaPriorCatalog] (strictly
 * blueprint metadata, NEVER inserted into `uploaded_papers` or `questions`).
 *
 * The historical question-paper library always starts empty until the user uploads
 * and verifies authentic examination papers.
 */
object JeeReferenceSeeder {

    const val CATALOG_VERSION = "2026.1-official"
    const val PRIOR_CATALOG_VERSION = NtaPriorCatalog.PRIOR_VERSION

    fun getJeeMainBlueprintPriors(): List<NtaPriorCatalog.ChapterPrior> =
        NtaPriorCatalog.allPriorsForExam(com.example.data.db.ExamTypes.JEE_MAIN)

    suspend fun seedIfEmpty(dao: JeeDao) {
        // Ensure all built-in exam categories (including newly added CBSE Class 10 / 12) exist
        // without overwriting user-created custom exams.
        val builtIn = JeeSyllabusCatalog.builtInExamCategories()
        dao.insertExamCategories(builtIn)

        // Insert missing built-in syllabus topics; preserve user-added custom syllabus topics untouched.
        val existingSyllabusIds = dao.getAllSyllabus().map { it.id }.toSet()
        val missingTopics = JeeSyllabusCatalog.allTopics().filter { it.id !in existingSyllabusIds }
        if (missingTopics.isNotEmpty()) {
            dao.insertSyllabusTopics(missingTopics)
        }

        // Safety migration check: ensure legacy synthetic CURATED_REFERENCE rows never enter production
        purgeLegacySyntheticRecords(dao)
    }

    /**
     * Safely deletes any legacy synthetic CURATED_REFERENCE papers and stale predictions
     * without ever deleting genuine user-uploaded or post-exam evaluation papers.
     */
    suspend fun purgeLegacySyntheticRecords(dao: JeeDao): Int {
        val removed = dao.deletePapersBySourceType(SourceTypes.CURATED_REFERENCE)
        if (removed > 0) {
            dao.clearAllPredictions()
            dao.clearAllBacktests()
        }
        return removed
    }
}
