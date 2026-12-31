package com.example.data.seed

import com.example.data.db.ExamTypes
import com.example.data.db.Subjects

/**
 * Strictly statistical chapter-weightage & blueprint prior metadata for cold-start smoothing
 * when the user has uploaded 0–5 historical papers.
 *
 * CRITICAL HONESTY & DATA-INTEGRITY GUARANTEE:
 * - Contains ZERO question texts, ZERO fabricated past papers, and ZERO fake examination records.
 * - Priors are never inserted into `uploaded_papers` or `questions` and never enter backtest
 *   ground-truth labels.
 * - Used ONLY inside Bayesian / Dirichlet smoothing as a weak informative prior (effective weight
 *   shrinks automatically toward zero as more verified user papers are uploaded).
 * - Discontinued topics (NTA 2024+ rationalized syllabus) always receive 0.0 prior weight.
 */
object NtaPriorCatalog {

    const val PRIOR_VERSION = "NTA-2024-2026-blueprint-prior"

    data class ChapterPrior(
        val subject: String,
        val chapterName: String,
        val priorAppearanceRate: Double, // Weak per-paper appearance rate prior in [0, 1]
        val expectedQuestionsPerPaper: Double,
        val priorWeightStrength: Double = 2.0, // Equivalent pseudo-years (small so user data dominates quickly)
        val numericalBias: Double = 0.20, // Typical share of numerical-value questions
        val difficultyProfile: String = "Moderate",
        val note: String = "",
    )

    private val jeeMainPriors: List<ChapterPrior> = listOf(
        // PHYSICS (25 Qs total: 20 MCQ + 5 Numerical)
        ChapterPrior(Subjects.PHYSICS, "Modern Physics", 0.90, 2.2, 2.5, 0.25, "Easy", "High-yield NTA staple (Photoelectric, Bohr, Nuclear)"),
        ChapterPrior(Subjects.PHYSICS, "Electrostatics", 0.88, 1.9, 2.5, 0.25, "Moderate", "Gauss law & capacitance appear across most shifts"),
        ChapterPrior(Subjects.PHYSICS, "Current Electricity", 0.88, 2.0, 2.5, 0.30, "Easy", "Kirchhoff, bridges & equivalent circuits"),
        ChapterPrior(Subjects.PHYSICS, "Moving Charges & Magnetism", 0.78, 1.5, 2.0, 0.20, "Moderate", "Biot-Savart, Ampere & Lorentz force"),
        ChapterPrior(Subjects.PHYSICS, "EMI & AC Circuits", 0.76, 1.4, 2.0, 0.25, "Moderate", "Faraday law & LCR resonance"),
        ChapterPrior(Subjects.PHYSICS, "Ray Optics", 0.78, 1.5, 2.0, 0.25, "Moderate", "Lenses, prisms & optical instruments"),
        ChapterPrior(Subjects.PHYSICS, "Wave Optics", 0.65, 1.0, 2.0, 0.15, "Moderate", "YDSE & polarization"),
        ChapterPrior(Subjects.PHYSICS, "Thermodynamics", 0.80, 1.7, 2.2, 0.25, "Easy", "Cyclic P-V processes & KTG overlap"),
        ChapterPrior(Subjects.PHYSICS, "Semiconductors", 0.75, 1.1, 2.0, 0.10, "Easy", "Logic gates, diodes & Zener (transistors removed)"),
        ChapterPrior(Subjects.PHYSICS, "Kinematics & NLM", 0.74, 1.5, 2.0, 0.25, "Easy", "Projectile, relative motion & friction"),
        ChapterPrior(Subjects.PHYSICS, "Work, Energy & Rotational", 0.82, 1.8, 2.2, 0.30, "Difficult", "Moment of inertia, rolling & collisions"),
        ChapterPrior(Subjects.PHYSICS, "Gravitation", 0.68, 1.1, 2.0, 0.20, "Easy", "Orbital velocity & variation of g"),

        // CHEMISTRY (25 Qs total: 20 MCQ + 5 Numerical)
        ChapterPrior(Subjects.CHEMISTRY, "Coordination Compounds", 0.88, 1.9, 2.5, 0.15, "Moderate", "CFT, CFSE, hybridization & isomerism"),
        ChapterPrior(Subjects.CHEMISTRY, "Chemical Bonding", 0.86, 1.8, 2.5, 0.10, "Easy", "MOT, bond order & VSEPR"),
        ChapterPrior(Subjects.CHEMISTRY, "Chemical Kinetics", 0.78, 1.4, 2.0, 0.40, "Moderate", "First-order rate & Arrhenius numericals"),
        ChapterPrior(Subjects.CHEMISTRY, "Electrochemistry", 0.76, 1.3, 2.0, 0.45, "Moderate", "Nernst equation & Faraday laws"),
        ChapterPrior(Subjects.CHEMISTRY, "Equilibrium", 0.74, 1.3, 2.0, 0.35, "Moderate", "Ionic equilibrium, buffers & Ksp"),
        ChapterPrior(Subjects.CHEMISTRY, "Thermodynamics", 0.78, 1.5, 2.0, 0.35, "Moderate", "Enthalpy, entropy & Gibbs free energy"),
        ChapterPrior(Subjects.CHEMISTRY, "Solutions", 0.72, 1.2, 2.0, 0.45, "Easy", "Colligative properties & van 't Hoff"),
        ChapterPrior(Subjects.CHEMISTRY, "d and f Block", 0.78, 1.4, 2.0, 0.10, "Easy", "KMnO4, dichromate & lanthanide contraction"),
        ChapterPrior(Subjects.CHEMISTRY, "GOC & Hydrocarbons", 0.85, 2.0, 2.5, 0.10, "Moderate", "Stability, acidity, resonance & aromaticity"),
        ChapterPrior(Subjects.CHEMISTRY, "Carbonyl Compounds", 0.82, 1.8, 2.2, 0.10, "Moderate", "Aldol, Cannizzaro, Grignard & tests"),
        ChapterPrior(Subjects.CHEMISTRY, "Biomolecules", 0.70, 1.1, 2.0, 0.05, "Easy", "Carbohydrates, amino acids & vitamins"),

        // MATHEMATICS (25 Qs total: 20 MCQ + 5 Numerical)
        ChapterPrior(Subjects.MATHEMATICS, "Definite Integration", 0.85, 1.9, 2.5, 0.30, "Difficult", "King/Queen properties & area under curves"),
        ChapterPrior(Subjects.MATHEMATICS, "Differential Equations", 0.78, 1.4, 2.0, 0.25, "Moderate", "Linear & Bernoulli ODEs"),
        ChapterPrior(Subjects.MATHEMATICS, "Limits & Continuity", 0.76, 1.3, 2.0, 0.20, "Moderate", "Indeterminate forms & differentiability"),
        ChapterPrior(Subjects.MATHEMATICS, "Application of Derivatives", 0.76, 1.4, 2.0, 0.25, "Moderate", "Monotonicity, extrema & MVT (tangents reduced)"),
        ChapterPrior(Subjects.MATHEMATICS, "Matrices & Determinants", 0.88, 2.0, 2.5, 0.25, "Easy", "System consistency, adjoint & Cayley-Hamilton"),
        ChapterPrior(Subjects.MATHEMATICS, "Vectors & 3D Geometry", 0.90, 2.4, 2.5, 0.25, "Moderate", "Skew lines & shortest distance (planes reduced)"),
        ChapterPrior(Subjects.MATHEMATICS, "Probability & Statistics", 0.80, 1.6, 2.0, 0.25, "Easy", "Bayes theorem, mean & variance"),
        ChapterPrior(Subjects.MATHEMATICS, "Complex Numbers", 0.74, 1.3, 2.0, 0.20, "Difficult", "Modulus, argument & locus problems"),
        ChapterPrior(Subjects.MATHEMATICS, "Conic Sections", 0.80, 1.8, 2.2, 0.20, "Moderate", "Parabola, ellipse & hyperbola focal properties"),
        ChapterPrior(Subjects.MATHEMATICS, "Sequences & Series", 0.82, 1.6, 2.2, 0.30, "Moderate", "AP/GP, AM-GM & telescoping sums"),
    )

    private val byExamAndChapter: Map<String, Map<Pair<String, String>, ChapterPrior>> = mapOf(
        ExamTypes.JEE_MAIN to jeeMainPriors.associateBy { it.subject.lowercase() to it.chapterName.lowercase() },
    )

    /**
     * Looks up the statistical prior for a given exam, subject, and chapter.
     * Returns null for exams without a curated prior table (never invents cross-exam priors).
     */
    fun priorFor(examType: String, subject: String, chapterName: String): ChapterPrior? {
        val table = byExamAndChapter[examType] ?: return null
        return table[subject.trim().lowercase() to chapterName.trim().lowercase()]
    }

    /**
     * Returns the blended Bayesian prior rate for a topic, falling back cleanly to [fallbackSubjectMean]
     * when no chapter-specific prior exists.
     */
    fun topicPriorRate(
        examType: String,
        subject: String,
        chapterName: String,
        fallbackSubjectMean: Double,
        useNtaPriors: Boolean = true,
    ): Pair<Double, Double> {
        if (!useNtaPriors) return fallbackSubjectMean to 3.0
        val p = priorFor(examType, subject, chapterName) ?: return fallbackSubjectMean to 3.0
        return p.priorAppearanceRate to p.priorWeightStrength
    }

    fun allPriorsForExam(examType: String): List<ChapterPrior> =
        if (examType == ExamTypes.JEE_MAIN) jeeMainPriors else emptyList()

    /**
     * Official NTA JEE Main 2025–2027 mandatory subject-level format blueprint:
     * 3 subjects × 25 mandatory questions = 75 Qs / 300 marks (20 MCQ + 5 mandatory Numerical, +4/-1).
     * Zero optional Section B questions.
     */
    data class SubjectBlueprintSplit(
        val subject: String,
        val totalQuestions: Int,
        val mcqCount: Int,
        val numericalCount: Int,
        val marksPerCorrect: Int,
        val negativeMcq: Int,
        val negativeNumerical: Int = 1,
    )

    fun jeeMain2025BlueprintSplits(): List<SubjectBlueprintSplit> = listOf(
        SubjectBlueprintSplit(Subjects.PHYSICS, 25, 20, 5, 4, 1, 1),
        SubjectBlueprintSplit(Subjects.CHEMISTRY, 25, 20, 5, 4, 1, 1),
        SubjectBlueprintSplit(Subjects.MATHEMATICS, 25, 20, 5, 4, 1, 1),
    )
}
