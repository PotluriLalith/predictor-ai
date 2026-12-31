package com.example.data.seed

import com.example.data.db.ExamCategoryEntity
import com.example.data.db.ExamTypes
import com.example.data.db.Subjects
import com.example.data.db.SyllabusStatuses
import com.example.data.db.SyllabusTopicEntity

/**
 * Examination-specific syllabus and paper-pattern catalog.
 *
 * Each built-in examination has its own independent subjects, stream/group configuration,
 * section structure, marking rules, negative marking, and board-appropriate syllabus topics.
 * Zero synthetic question papers are stored here.
 */
object JeeSyllabusCatalog {

    const val MAIN_SYLLABUS_2026 = "NTA-2024-2026 Rationalized"
    const val MAIN_SYLLABUS_OLD = "NTA-2019-2023 Full"
    const val ADV_SYLLABUS_2026 = "IIT-JEE Adv 2023-2026"

    object StreamGroups {
        const val MPC = "MPC"
        const val BIPC = "BiPC"
        const val CEC = "CEC"
        const val MEC = "MEC"
        const val GENERAL = "General"
        val ALL = listOf(MPC, BIPC, CEC, MEC, GENERAL)

        fun defaultSubjects(stream: String): String = when (stream) {
            BIPC -> "Botany,Zoology,Physics,Chemistry"
            CEC -> "Civics,Economics,Commerce"
            MEC -> "Mathematics,Economics,Commerce"
            GENERAL -> "Mathematics,Science,Social Studies,English"
            else -> "Physics,Chemistry,Mathematics"
        }
    }

    fun builtInExamCategories(): List<ExamCategoryEntity> = listOf(
        ExamCategoryEntity(
            id = ExamTypes.JEE_MAIN,
            displayName = "JEE Main",
            board = "NTA (National)",
            isCustom = false,
            defaultMarksPerQuestion = 4,
            negativeMarksPerWrong = 1,
            subjectsCsv = "Physics,Chemistry,Mathematics",
            syllabusVersion = MAIN_SYLLABUS_2026,
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "NTA CBT • Sec A MCQ (+4/−1), Sec B Numerical (+4/−1)",
            sectionStructure = "Physics (20 MCQ + 5 Num), Chemistry (20 MCQ + 5 Num), Mathematics (20 MCQ + 5 Num)",
            questionFormatsCsv = "MCQ,Numerical",
            defaultQuestionCount = 75,
        ),
        ExamCategoryEntity(
            id = ExamTypes.JEE_ADVANCED,
            displayName = "JEE Advanced",
            board = "IIT (National)",
            isCustom = false,
            defaultMarksPerQuestion = 4,
            negativeMarksPerWrong = 1,
            subjectsCsv = "Physics,Chemistry,Mathematics",
            syllabusVersion = ADV_SYLLABUS_2026,
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "Paper 1 & 2 • Multi-Concept Objective + Numerical",
            sectionStructure = "Single-Correct (+3/−1), Multi-Correct (+4/−2 partial), Numerical (+3/0), Paragraph/Match",
            questionFormatsCsv = "Single-Correct MCQ,Multiple-Correct MCQ,Numerical,Paragraph-Based,Match-the-Following",
            defaultQuestionCount = 54,
        ),
        ExamCategoryEntity(
            id = ExamTypes.AP_EAPCET,
            displayName = "AP EAPCET",
            board = "APSCHE",
            isCustom = false,
            defaultMarksPerQuestion = 1,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Physics,Chemistry",
            syllabusVersion = "APSCHE-EAPCET-Engg",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "160 Objective MCQs (+1 / 0 — No Negative Marking)",
            sectionStructure = "Mathematics (80 MCQ), Physics (40 MCQ), Chemistry (40 MCQ)",
            questionFormatsCsv = "MCQ",
            defaultQuestionCount = 160,
        ),
        ExamCategoryEntity(
            id = ExamTypes.TG_EAPCET,
            displayName = "TG EAPCET",
            board = "TGCHE",
            isCustom = false,
            defaultMarksPerQuestion = 1,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Physics,Chemistry",
            syllabusVersion = "TGCHE-EAPCET-Engg",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "160 Objective MCQs (+1 / 0 — No Negative Marking)",
            sectionStructure = "Mathematics (80 MCQ), Physics (40 MCQ), Chemistry (40 MCQ)",
            questionFormatsCsv = "MCQ",
            defaultQuestionCount = 160,
        ),
        ExamCategoryEntity(
            id = ExamTypes.AP_INTER_1,
            displayName = "AP Inter 1st Year",
            board = "BIEAP",
            isCustom = false,
            defaultMarksPerQuestion = 4,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Physics,Chemistry",
            syllabusVersion = "BIEAP-IPE-1st-Year",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "BIEAP Descriptive Board (VSAQ 2M, SAQ 4M, LAQ 7M/8M)",
            sectionStructure = "Sec A: VSAQ (2M each), Sec B: SAQ (4M each), Sec C: LAQ (7M/8M each)",
            questionFormatsCsv = "VSAQ (2M),SAQ (4M),LAQ (8M)",
            defaultQuestionCount = 21,
        ),
        ExamCategoryEntity(
            id = ExamTypes.AP_INTER_2,
            displayName = "AP Inter 2nd Year",
            board = "BIEAP",
            isCustom = false,
            defaultMarksPerQuestion = 4,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Physics,Chemistry",
            syllabusVersion = "BIEAP-IPE-2nd-Year",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "BIEAP Descriptive Board (VSAQ 2M, SAQ 4M, LAQ 7M/8M)",
            sectionStructure = "Sec A: VSAQ (2M each), Sec B: SAQ (4M each), Sec C: LAQ (7M/8M each)",
            questionFormatsCsv = "VSAQ (2M),SAQ (4M),LAQ (8M)",
            defaultQuestionCount = 21,
        ),
        ExamCategoryEntity(
            id = ExamTypes.TG_INTER_1,
            displayName = "TG Inter 1st Year",
            board = "TGBIE",
            isCustom = false,
            defaultMarksPerQuestion = 4,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Physics,Chemistry",
            syllabusVersion = "TGBIE-IPE-1st-Year",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "TGBIE Descriptive Board (VSAQ 2M, SAQ 4M, LAQ 7M/8M)",
            sectionStructure = "Sec A: VSAQ (2M each), Sec B: SAQ (4M each), Sec C: LAQ (7M/8M each)",
            questionFormatsCsv = "VSAQ (2M),SAQ (4M),LAQ (8M)",
            defaultQuestionCount = 21,
        ),
        ExamCategoryEntity(
            id = ExamTypes.TG_INTER_2,
            displayName = "TG Inter 2nd Year",
            board = "TGBIE",
            isCustom = false,
            defaultMarksPerQuestion = 4,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Physics,Chemistry",
            syllabusVersion = "TGBIE-IPE-2nd-Year",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "TGBIE Descriptive Board (VSAQ 2M, SAQ 4M, LAQ 7M/8M)",
            sectionStructure = "Sec A: VSAQ (2M each), Sec B: SAQ (4M each), Sec C: LAQ (7M/8M each)",
            questionFormatsCsv = "VSAQ (2M),SAQ (4M),LAQ (8M)",
            defaultQuestionCount = 21,
        ),
        ExamCategoryEntity(
            id = ExamTypes.CBSE_10,
            displayName = "CBSE Class 10",
            board = "CBSE (National)",
            isCustom = false,
            defaultMarksPerQuestion = 3,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Mathematics,Science,Social Studies,English",
            syllabusVersion = "CBSE-Class10-Rationalized",
            streamGroup = StreamGroups.GENERAL,
            paperPatternLabel = "CBSE 80M Board (MCQ 1M, VSA 2M, SA 3M, LA 5M, Case 4M)",
            sectionStructure = "Sec A: MCQ/AR (1M), Sec B: VSA (2M), Sec C: SA (3M), Sec D: LA (5M), Sec E: Case-Based (4M)",
            questionFormatsCsv = "MCQ,VSA (2M),SA (3M),LA (5M),Case-Based (4M)",
            defaultQuestionCount = 38,
        ),
        ExamCategoryEntity(
            id = ExamTypes.CBSE_12,
            displayName = "CBSE Class 12",
            board = "CBSE (National)",
            isCustom = false,
            defaultMarksPerQuestion = 3,
            negativeMarksPerWrong = 0,
            subjectsCsv = "Physics,Chemistry,Mathematics",
            syllabusVersion = "CBSE-Class12-Rationalized",
            streamGroup = StreamGroups.MPC,
            paperPatternLabel = "CBSE 70M/80M Board (MCQ 1M, VSA 2M, SA 3M, Case 4M, LA 5M)",
            sectionStructure = "Sec A: MCQ/AR (1M), Sec B: VSA (2M), Sec C: SA (3M), Sec D: Case-Based (4M), Sec E: LA (5M)",
            questionFormatsCsv = "MCQ,VSA (2M),SA (3M),Case-Based (4M),LA (5M)",
            defaultQuestionCount = 33,
        ),
    )

    fun allTopics(): List<SyllabusTopicEntity> =
        mainTopics() +
            advancedTopics() +
            eapcetTopics(ExamTypes.AP_EAPCET, "APSCHE-EAPCET-Engg") +
            eapcetTopics(ExamTypes.TG_EAPCET, "TGCHE-EAPCET-Engg") +
            interFirstYearTopics(ExamTypes.AP_INTER_1, "BIEAP-IPE-1st-Year") +
            interSecondYearTopics(ExamTypes.AP_INTER_2, "BIEAP-IPE-2nd-Year") +
            interFirstYearTopics(ExamTypes.TG_INTER_1, "TGBIE-IPE-1st-Year") +
            interSecondYearTopics(ExamTypes.TG_INTER_2, "TGBIE-IPE-2nd-Year") +
            cbse10Topics() +
            cbse12Topics()

    private fun eapcetTopics(exam: String, ver: String): List<SyllabusTopicEntity> {
        val p = exam.lowercase()
        val refPrefix = if (exam == ExamTypes.AP_EAPCET) "APSCHE" else "TGCHE"
        return listOf(
            // Mathematics (80Q weightage in EAPCET — decomposed into distinct concept topics)
            topic("${p}_m1a", exam, ver, Subjects.MATHEMATICS, "Algebra", "Functions", "Domain, Range & Types of Functions", "function,bijective,domain,range,inverse function,composition", "$refPrefix-M1", "domain,inverse,bijective,composition", "${p}_m1"),
            topic("${p}_m1b", exam, ver, Subjects.MATHEMATICS, "Algebra", "Mathematical Induction", "Divisibility & Series Proofs", "mathematical induction,base step,inductive hypothesis,divisibility", "$refPrefix-M1B", "induction,proof", "${p}_m1"),
            topic("${p}_m2", exam, ver, Subjects.MATHEMATICS, "Algebra", "Matrices & Determinants", "Rank, Inverse & Cramer Rule", "matrix,determinant,rank,cramer,adjoint,inverse matrix", "$refPrefix-M2", "rank,adjoint,cramer"),
            topic("${p}_m3", exam, ver, Subjects.MATHEMATICS, "Algebra", "Complex Numbers & De Moivre", "Modulus, Amplitude & Cube Roots", "complex,de moivre,argand,omega,modulus,cis", "$refPrefix-M3", "argand,roots-of-unity,de-moivre"),
            topic("${p}_m4", exam, ver, Subjects.MATHEMATICS, "Algebra", "Theory of Equations & Quadratics", "Roots Relation & Discriminant", "quadratic,roots,polynomial,discriminant,alpha,beta", "$refPrefix-M4", "vieta,discriminant,transformed-roots"),
            topic("${p}_m5a", exam, ver, Subjects.MATHEMATICS, "Algebra", "Permutations & Combinations", "Counting, Arrangement & Rank", "permutation,combination,ncr,npr,arrangement,rank", "$refPrefix-M5A", "counting,derangement,selection", "${p}_m5"),
            topic("${p}_m5b", exam, ver, Subjects.MATHEMATICS, "Algebra", "Binomial Theorem", "General, Middle Term & Coefficient", "binomial theorem,middle term,coefficient,binomial series", "$refPrefix-M5B", "expansion,middle-term,remainder", "${p}_m5"),
            topic("${p}_m6a", exam, ver, Subjects.MATHEMATICS, "Algebra", "Partial Fractions", "Rational Decomposition", "partial fraction,rational,denominator,linear factor", "$refPrefix-M6A", "decomposition,rational", "${p}_m6"),
            topic("${p}_m6b", exam, ver, Subjects.MATHEMATICS, "Algebra", "Probability & Random Variables", "Bayes Theorem & Distributions", "probability,bayes,mean,variance,random variable,binomial distribution", "$refPrefix-M6B", "bayes,random-variable,variance", "${p}_m6"),
            topic("${p}_m7", exam, ver, Subjects.MATHEMATICS, "Trigonometry", "Trigonometric Equations & Ratios", "Compound Angles & Properties of Triangles", "trigonometry,sine rule,cosine rule,hyperbolic,inverse trig", "$refPrefix-M7", "identities,triangles,inverse-trig"),
            topic("${p}_m8", exam, ver, Subjects.MATHEMATICS, "Vectors & 3D", "Vector Algebra & Product", "Dot, Cross & Scalar Triple Product", "vector,dot product,cross product,scalar triple,direction cosine,3d", "$refPrefix-M8", "dot,cross,stp,3d"),
            topic("${p}_m9a", exam, ver, Subjects.MATHEMATICS, "Coordinate Geom", "Straight Lines & Pair of Lines", "Angle, Distance & Homogenization", "straight line,pair of lines,slope,homogeniz,angle", "$refPrefix-M9A", "slope,locus,pair-of-lines", "${p}_m9"),
            topic("${p}_m9b", exam, ver, Subjects.MATHEMATICS, "Coordinate Geom", "Circles & System of Circles", "Tangent, Chord & Radical Axis", "circle,chord,radical axis,orthogonally,tangent", "$refPrefix-M9B", "tangent,radical-axis,chord", "${p}_m9"),
            topic("${p}_m10", exam, ver, Subjects.MATHEMATICS, "Coordinate Geom", "Conic Sections", "Parabola, Ellipse & Hyperbola", "parabola,ellipse,hyperbola,eccentricity,latus rectum,focus", "$refPrefix-M10", "conics,eccentricity,focal-chord"),
            topic("${p}_m11a", exam, ver, Subjects.MATHEMATICS, "Calculus", "Limits & Continuity", "Indeterminate Forms & Piecewise", "limit,continuity,l'hopital,piecewise,differentiability", "$refPrefix-M11A", "limits,continuity,differentiability", "${p}_m11"),
            topic("${p}_m11b", exam, ver, Subjects.MATHEMATICS, "Calculus", "Differentiation & AOD", "Chain Rule, Tangent & Maxima-Minima", "derivative,maxima,minima,tangent,normal,monotonic", "$refPrefix-M11B", "derivatives,extrema,tangent-normal", "${p}_m11"),
            topic("${p}_m12a", exam, ver, Subjects.MATHEMATICS, "Calculus", "Indefinite Integration", "Substitution & By Parts", "indefinite integral,substitution,integration by parts,partial", "$refPrefix-M12A", "substitution,by-parts", "${p}_m12"),
            topic("${p}_m12b", exam, ver, Subjects.MATHEMATICS, "Calculus", "Definite Integration & Area", "Reduction Formulae & Curves", "definite integral,reduction formula,area under curve,king property", "$refPrefix-M12B", "definite,area,reduction", "${p}_m12"),
            topic("${p}_m13", exam, ver, Subjects.MATHEMATICS, "Calculus", "Differential Equations", "Homogeneous & Linear ODEs", "differential equation,integrating factor,homogeneous,ode", "$refPrefix-M13", "ode,integrating-factor"),
            // Physics (40Q)
            topic("${p}_p1", exam, ver, Subjects.PHYSICS, "Mechanics", "Units, Motion & NLM", "Vectors, Projectile & Friction", "dimensional,projectile,velocity,friction,newton,impulse", "$refPrefix-P1", "kinematics,friction,nlm"),
            topic("${p}_p2", exam, ver, Subjects.PHYSICS, "Mechanics", "Work Energy Power & Rotation", "Collisions & Moment of Inertia", "work,energy,collision,torque,moment of inertia,rolling", "$refPrefix-P2", "work-energy,rotation,rolling"),
            topic("${p}_p3", exam, ver, Subjects.PHYSICS, "Mechanics", "Oscillations, Gravitation & Fluids", "SHM, Escape Velocity & Bernoulli", "shm,pendulum,gravitation,escape velocity,bernoulli,surface tension", "$refPrefix-P3", "shm,gravitation,fluids"),
            topic("${p}_p4", exam, ver, Subjects.PHYSICS, "Thermal", "Thermodynamics & KTG", "Heat Engines, Carnot & Thermal Expansion", "thermodynamics,carnot,isothermal,adiabatic,ktg,rms speed,specific heat", "$refPrefix-P4", "carnot,ktg,specific-heat"),
            topic("${p}_p5", exam, ver, Subjects.PHYSICS, "Waves & Optics", "Waves, Ray & Wave Optics", "Doppler, Lenses, Prisms & YDSE", "doppler,organ pipe,lens,prism,ydse,interference,polarization", "$refPrefix-P5", "doppler,lens,ydse"),
            topic("${p}_p6", exam, ver, Subjects.PHYSICS, "Electromagnetism", "Electrostatics & Capacitors", "Coulomb, Gauss & Dielectric Energy", "electric field,coulomb,gauss,potential,capacitor,dielectric", "$refPrefix-P6", "gauss,capacitance,dielectric"),
            topic("${p}_p7", exam, ver, Subjects.PHYSICS, "Electromagnetism", "Current Electricity & Magnetism", "Kirchhoff, Biot-Savart & Galvanometer", "kirchhoff,wheatstone,resistor,magnetic field,biot,ampere,galvanometer", "$refPrefix-P7", "kirchhoff,biot-savart"),
            topic("${p}_p8", exam, ver, Subjects.PHYSICS, "Electromagnetism", "EMI & Alternating Current", "Faraday, Self Inductance & LCR", "faraday,lenz,inductance,ac,lcr,transformer,impedance", "$refPrefix-P8", "faraday,lcr,transformer"),
            topic("${p}_p9", exam, ver, Subjects.PHYSICS, "Modern Physics", "Dual Nature, Atoms & Nuclei", "Photoelectric, Bohr & Binding Energy", "photoelectric,bohr,hydrogen,de broglie,half life,nucleus,binding", "$refPrefix-P9", "photoelectric,bohr,nuclei"),
            topic("${p}_p10", exam, ver, Subjects.PHYSICS, "Electronics", "Semiconductors & Communication", "Diodes, Logic Gates & Modulation", "diode,rectifier,logic gate,zener,modulation,semiconductor", "$refPrefix-P10", "diode,logic-gates"),
            // Chemistry (40Q — decomposed into distinct concept topics)
            topic("${p}_c1", exam, ver, Subjects.CHEMISTRY, "Inorganic", "Atomic Structure & Periodicity", "Quantum Numbers & Periodic Trends", "quantum number,orbital,bohr,ionization,electronegativity,periodic", "$refPrefix-C1", "quantum-numbers,periodic-trends"),
            topic("${p}_c2", exam, ver, Subjects.CHEMISTRY, "Inorganic", "Chemical Bonding", "VSEPR, Hybridization & MOT", "hybridization,vsepr,mot,bond order,dipole moment,hydrogen bond", "$refPrefix-C2", "vsepr,hybridization,mot"),
            topic("${p}_c3a", exam, ver, Subjects.CHEMISTRY, "Physical", "States of Matter", "Gas Laws, Kinetic Theory & Graham Law", "boyle,charles,ideal gas,graham,diffusion,van der waals", "$refPrefix-C3A", "gas-laws,kinetic-theory", "${p}_c3"),
            topic("${p}_c3b", exam, ver, Subjects.CHEMISTRY, "Physical", "Stoichiometry & Redox", "Mole Concept, Molarity & Balancing", "mole,molarity,redox,oxidation,empirical formula,limiting reagent", "$refPrefix-C3B", "mole,redox,molarity", "${p}_c3"),
            topic("${p}_c4", exam, ver, Subjects.CHEMISTRY, "Physical", "Thermodynamics & Equilibrium", "Enthalpy, Gibbs, pH & Buffers", "enthalpy,entropy,gibbs,equilibrium,ph,buffer,ksp,le chatelier", "$refPrefix-C4", "enthalpy,gibbs,ph,buffer"),
            topic("${p}_c5", exam, ver, Subjects.CHEMISTRY, "Physical", "Solutions, Electrochem & Kinetics", "Raoult, Nernst & First Order", "raoult,colligative,nernst,emf,faraday,first order,half life,arrhenius", "$refPrefix-C5", "raoult,nernst,kinetics"),
            topic("${p}_c6", exam, ver, Subjects.CHEMISTRY, "Inorganic", "s, p, d, f Block & Coordination", "Complexes, CFT & Transition Metals", "alkali,halogen,lanthanide,coordination,ligand,cft,isomerism,kmno4", "$refPrefix-C6", "cft,ligands,transition-metals"),
            topic("${p}_c7a", exam, ver, Subjects.CHEMISTRY, "Organic", "General Organic Chemistry", "Inductive, Resonance & Isomerism", "resonance,inductive,carbocation,isomerism,hyperconjugation,acidity", "$refPrefix-C7A", "goc,resonance,isomerism", "${p}_c7"),
            topic("${p}_c7b", exam, ver, Subjects.CHEMISTRY, "Organic", "Hydrocarbons", "Alkanes, Alkenes, Alkynes & Benzene", "alkene,alkyne,benzene,aromatic,ozonolysis,markownikoff,friedel", "$refPrefix-C7B", "alkenes,aromatic,electrophilic", "${p}_c7"),
            topic("${p}_c7c", exam, ver, Subjects.CHEMISTRY, "Organic", "Haloalkanes & Haloarenes", "SN1/SN2, E1/E2 & Elimination", "sn1,sn2,haloalkane,haloarene,elimination,grignard,alkyl halide", "$refPrefix-C7C", "sn1,sn2,elimination", "${p}_c7"),
            topic("${p}_c8", exam, ver, Subjects.CHEMISTRY, "Organic", "Alcohols, Carbonyls & Amines", "Aldol, Cannizzaro & Named Reactions", "alcohol,phenol,aldehyde,ketone,aldol,cannizzaro,amine,diazonium", "$refPrefix-C8", "aldol,cannizzaro,amines"),
            topic("${p}_c9", exam, ver, Subjects.CHEMISTRY, "Organic", "Biomolecules & Polymers", "Carbohydrates, Amino Acids & Drugs", "glucose,protein,vitamin,polymer,nylon,bakelite,amino acid", "$refPrefix-C9", "glucose,amino-acids,polymers"),
        )
    }

    /**
     * Provides complete starter syllabus configurations for Intermediate BiPC, CEC, and MEC
     * streams when users create an isolated stream library.
     */
    fun starterTopicsForStream(examId: String, streamGroup: String, syllabusVersion: String): List<SyllabusTopicEntity> {
        val p = examId.lowercase()
        return when (streamGroup) {
            StreamGroups.BIPC -> listOf(
                topic("${p}_bot1", examId, syllabusVersion, "Botany", "Plant Diversity", "Algae, Bryophytes & Angiosperms", "Classification, Life Cycles & Alternation", "algae,bryophyte,pteridophyte,gymnosperm,angiosperm,taxonomy", "$streamGroup-BOT1", "classification,life-cycle"),
                topic("${p}_bot2", examId, syllabusVersion, "Botany", "Cell Biology", "Cell Structure, Mitosis & Meiosis", "Organelles, Cell Cycle & Biomolecules", "mitosis,meiosis,chloroplast,ribosome,cell cycle,chromosome", "$streamGroup-BOT2", "cell-division,organelles"),
                topic("${p}_bot3", examId, syllabusVersion, "Botany", "Plant Physiology", "Photosynthesis & Respiration", "Calvin Cycle, C3/C4, Glycolysis & Krebs", "photosynthesis,calvin,krebs,glycolysis,atp,xylem,phloem,auxin", "$streamGroup-BOT3", "photosynthesis,respiration"),
                topic("${p}_zoo1", examId, syllabusVersion, "Zoology", "Human Physiology", "Digestion, Circulation & Excretion", "Cardiac Cycle, Nephron & Gas Exchange", "nephron,alveoli,hemoglobin,cardiac,enzyme,digestive,urea", "$streamGroup-ZOO1", "nephron,circulation"),
                topic("${p}_zoo2", examId, syllabusVersion, "Zoology", "Neural & Endocrine", "Neurons, Hormones & Immunity", "Action Potential, Pituitary & Antibodies", "neuron,synapse,hormone,endocrine,pituitary,immunity,antibody", "$streamGroup-ZOO2", "neural,hormones,immunity"),
                topic("${p}_zoo3", examId, syllabusVersion, "Zoology", "Genetics & Evolution", "Mendelian Laws, DNA & Biotech", "Transcription, Translation & PCR", "dna,rna,mendel,gene,mutation,pcr,plasmid,transcription", "$streamGroup-ZOO3", "genetics,molecular-biology"),
                topic("${p}_phy1", examId, syllabusVersion, Subjects.PHYSICS, "Mechanics & Thermal", "Kinematics, Fluids & Thermodynamics", "Motion, Bernoulli & Heat Laws", "velocity,force,bernoulli,thermodynamics,carnot,energy", "$streamGroup-PHY1", "kinematics,fluids"),
                topic("${p}_phy2", examId, syllabusVersion, Subjects.PHYSICS, "Electromagnetism & Optics", "Electrostatics, Current & Ray Optics", "Coulomb, Ohm, Lenses & Modern Physics", "electric,ohm,kirchhoff,lens,photoelectric,bohr", "$streamGroup-PHY2", "circuits,optics,modern"),
                topic("${p}_chm1", examId, syllabusVersion, Subjects.CHEMISTRY, "Physical & Inorganic", "Bonding, Equilibrium & Solutions", "VSEPR, pH, Buffers & Coordination", "hybridization,ph,buffer,raoult,nernst,ligand", "$streamGroup-CHM1", "bonding,equilibrium"),
                topic("${p}_chm2", examId, syllabusVersion, Subjects.CHEMISTRY, "Organic", "GOC, Carbonyls & Biomolecules", "SN1/SN2, Aldol, Glucose & Proteins", "resonance,sn1,sn2,aldol,glucose,amino acid,protein", "$streamGroup-CHM2", "goc,biomolecules"),
            )
            StreamGroups.CEC -> listOf(
                topic("${p}_civ1", examId, syllabusVersion, "Civics", "Political Theory", "State, Sovereignty & Democracy", "Definitions, Liberty, Equality & Justice", "sovereignty,democracy,liberty,equality,justice,state,rights", "$streamGroup-CIV1", "political-theory,democracy"),
                topic("${p}_civ2", examId, syllabusVersion, "Civics", "Indian Constitution", "Fundamental Rights, Parliament & Judiciary", "DPSPs, President, PM & Supreme Court", "constitution,fundamental rights,parliament,judiciary,president,federalism", "$streamGroup-CIV2", "constitution,judiciary"),
                topic("${p}_eco1", examId, syllabusVersion, "Economics", "Microeconomics", "Demand, Supply & Elasticity", "Consumer Equilibrium & Market Forms", "demand,supply,elasticity,utility,monopoly,oligopoly,marginal cost", "$streamGroup-ECO1", "demand-supply,markets"),
                topic("${p}_eco2", examId, syllabusVersion, "Economics", "Macroeconomics", "National Income, Banking & Fiscal Policy", "GDP, Inflation, RBI & Budget", "gdp,inflation,fiscal,monetary,budget,national income,multiplier", "$streamGroup-ECO2", "gdp,fiscal,monetary"),
                topic("${p}_com1", examId, syllabusVersion, "Commerce", "Financial Accounting", "Journal, Ledger & Final Accounts", "Trial Balance, Depreciation & Cash Flow", "journal,ledger,trial balance,balance sheet,depreciation,cash flow", "$streamGroup-COM1", "accounting,final-accounts"),
                topic("${p}_com2", examId, syllabusVersion, "Commerce", "Corporate & Business", "Partnership, Shares & Debentures", "Goodwill, Dividends & Audit", "partnership,goodwill,equity,dividend,debenture,audit", "$streamGroup-COM2", "corporate,partnership"),
            )
            StreamGroups.MEC -> listOf(
                topic("${p}_m1", examId, syllabusVersion, Subjects.MATHEMATICS, "Algebra", "Matrices, Determinants & Equations", "Rank, Inverse, Quadratics & Binomial", "matrix,determinant,quadratic,binomial,probability", "$streamGroup-M1", "matrices,algebra"),
                topic("${p}_m2", examId, syllabusVersion, Subjects.MATHEMATICS, "Calculus", "Limits, Differentiation & Integration", "Maxima-Minima, Area & ODEs", "limit,derivative,integral,differential equation", "$streamGroup-M2", "calculus"),
                topic("${p}_eco1", examId, syllabusVersion, "Economics", "Micro & Macroeconomics", "Demand, GDP, Fiscal & Monetary Policy", "Elasticity, Inflation & National Income", "demand,supply,elasticity,gdp,inflation,fiscal,monetary", "$streamGroup-ECO1", "micro-macro"),
                topic("${p}_com1", examId, syllabusVersion, "Commerce", "Accounting & Business", "Journal, Ledger, Balance Sheet & Shares", "Depreciation, Partnership & Cash Flow", "journal,ledger,balance sheet,depreciation,partnership,equity", "$streamGroup-COM1", "accounting,business"),
            )
            else -> emptyList()
        }
    }

    private fun interFirstYearTopics(exam: String, ver: String): List<SyllabusTopicEntity> {
        val p = exam.lowercase()
        return listOf(
            // Maths 1A & 1B
            topic("${p}_m1", exam, ver, Subjects.MATHEMATICS, "Maths 1A", "Functions", "Domain, Bijective & Inverse Theorems", "function,bijective,domain,range,inverse,theorem"),
            topic("${p}_m2", exam, ver, Subjects.MATHEMATICS, "Maths 1A", "Matrices", "Rank, Cramer, Matrix Inversion & Gauss-Jordan", "matrix,determinant,cramer,gauss jordan,rank,inverse"),
            topic("${p}_m3", exam, ver, Subjects.MATHEMATICS, "Maths 1A", "Vector Algebra", "Vector Addition, Products & Coplanarity", "vector,dot product,cross product,coplanar,scalar triple"),
            topic("${p}_m4", exam, ver, Subjects.MATHEMATICS, "Maths 1A", "Trigonometric Transformations & Triangles", "Transformations & Properties of Triangles", "trigonometry,transformation,sine rule,incircle,circumradius"),
            topic("${p}_m5", exam, ver, Subjects.MATHEMATICS, "Maths 1B", "Locus, Straight Lines & Pair of Lines", "Circumcentre, Orthocentre & Homogenization", "locus,straight line,orthocentre,circumcentre,pair of lines,homogeniz"),
            topic("${p}_m6", exam, ver, Subjects.MATHEMATICS, "Maths 1B", "3D Coordinates & Direction Cosines", "Direction Ratios & Plane Equations", "direction cosine,direction ratio,plane,3d"),
            topic("${p}_m7", exam, ver, Subjects.MATHEMATICS, "Maths 1B", "Limits, Continuity & Differentiation", "First Principles, Logarithmic & Implicit", "limit,continuity,derivative,differentiation,tangent,normal,maxima"),
            // Physics 1st Year (IPE 60M)
            topic("${p}_p1", exam, ver, Subjects.PHYSICS, "Mechanics", "Motion in a Straight Line & Plane", "Projectile Derivation & Vector Addition", "projectile,parallelogram law,kinematic,velocity,acceleration"),
            topic("${p}_p2", exam, ver, Subjects.PHYSICS, "Mechanics", "Laws of Motion & Work Energy Power", "Friction Laws & Work-Energy Theorem", "newton,friction,work energy theorem,conservation,collision,power"),
            topic("${p}_p3", exam, ver, Subjects.PHYSICS, "Mechanics", "System of Particles & Gravitation", "Torque, Angular Momentum & Kepler Laws", "torque,angular momentum,moment of inertia,kepler,escape velocity,orbital"),
            topic("${p}_p4", exam, ver, Subjects.PHYSICS, "Matter", "Properties of Solids, Fluids & SHM", "Young Modulus, Bernoulli & Simple Pendulum", "young modulus,surface tension,bernoulli,shm,pendulum,oscillation"),
            topic("${p}_p5", exam, ver, Subjects.PHYSICS, "Thermal", "Thermodynamics & Kinetic Theory", "Carnot Engine, Isothermal & Adiabatic Work", "carnot,thermodynamics,isothermal,adiabatic,cp cv,ktg,heat"),
            // Chemistry 1st Year (IPE 60M)
            topic("${p}_c1", exam, ver, Subjects.CHEMISTRY, "Inorganic", "Atomic Structure & Classification", "Bohr Postulates, Quantum Numbers & Periodicity", "bohr,quantum number,ionization energy,periodic,electronegativity"),
            topic("${p}_c2", exam, ver, Subjects.CHEMISTRY, "Inorganic", "Chemical Bonding", "Hybridization, Fajan Rules & MOT", "hybridization,vsepr,mot,fajan,bond order,dipole"),
            topic("${p}_c3", exam, ver, Subjects.CHEMISTRY, "Physical", "States of Matter, Stoichiometry & Thermo", "Kinetic Gas, Empirical Formula & Hess Law", "empirical formula,redox,ideal gas,hess law,enthalpy,entropy"),
            topic("${p}_c4", exam, ver, Subjects.CHEMISTRY, "Physical", "Chemical Equilibrium & Acids-Bases", "Le Chatelier, Haber & Bronsted-Lowry", "le chatelier,haber,kp,kc,bronsted,lewis acid,ph,buffer"),
            topic("${p}_c5", exam, ver, Subjects.CHEMISTRY, "Inorganic", "Hydrogen, s-Block & p-Block (13,14)", "Heavy Water, Diborane & Allotropes of Carbon", "diborane,borax,fullerene,graphite,diamond,heavy water,plaster of paris"),
            topic("${p}_c6", exam, ver, Subjects.CHEMISTRY, "Organic", "Organic Chemistry Basics & Hydrocarbons", "IUPAC, Resonance, Benzene & Markownikoff", "iupac,resonance,benzene,friedel,markownikoff,ozonolysis,hydrocarbon"),
        )
    }

    private fun interSecondYearTopics(exam: String, ver: String): List<SyllabusTopicEntity> {
        val p = exam.lowercase()
        return listOf(
            // Maths 2A & 2B
            topic("${p}_m1", exam, ver, Subjects.MATHEMATICS, "Maths 2A", "Complex Numbers & De Moivre", "Polar Form & n-th Roots", "complex,de moivre,polar,argand,omega"),
            topic("${p}_m2", exam, ver, Subjects.MATHEMATICS, "Maths 2A", "Quadratic Expressions & Theory of Equations", "Reciprocal Equations & Transformed Roots", "quadratic,reciprocal equation,roots,polynomial"),
            topic("${p}_m3", exam, ver, Subjects.MATHEMATICS, "Maths 2A", "Permutations, Binomial & Partial Fractions", "Rank of Word & Binomial Series", "permutation,rank,combination,binomial,partial fraction"),
            topic("${p}_m4", exam, ver, Subjects.MATHEMATICS, "Maths 2A", "Measures of Dispersion & Probability", "Mean Deviation, Bayes & Binomial Distribution", "variance,standard deviation,mean deviation,bayes,probability"),
            topic("${p}_m5", exam, ver, Subjects.MATHEMATICS, "Maths 2B", "Circles & System of Circles", "Tangent, Normal, Chord & Radical Axis", "circle,radical axis,orthogonally,pole,polar,tangent"),
            topic("${p}_m6", exam, ver, Subjects.MATHEMATICS, "Maths 2B", "Parabola, Ellipse & Hyperbola", "Standard Form Derivations & Eccentricity", "parabola,ellipse,hyperbola,eccentricity,latus rectum"),
            topic("${p}_m7", exam, ver, Subjects.MATHEMATICS, "Maths 2B", "Integration & Differential Equations", "Reduction Formulae, Area & Linear ODE", "integration,reduction formula,definite integral,area,differential equation"),
            // Physics 2nd Year (IPE 60M)
            topic("${p}_p1", exam, ver, Subjects.PHYSICS, "Waves & Optics", "Waves, Ray & Wave Optics", "Doppler, Organ Pipes, TIR & Interference", "doppler,organ pipe,open pipe,closed pipe,tir,prism,diffraction,ydse"),
            topic("${p}_p2", exam, ver, Subjects.PHYSICS, "Electricity", "Electrostatics & Current Electricity", "Gauss Law, Capacitors, Kirchhoff & Potentiometer", "gauss,dipole,capacitor,kirchhoff,wheatstone,potentiometer,meter bridge"),
            topic("${p}_p3", exam, ver, Subjects.PHYSICS, "Magnetism", "Moving Charges, EMI & AC", "Biot-Savart, Cyclotron, Faraday & Transformer", "biot savart,ampere,cyclotron,faraday,eddy,transformer,lcr"),
            topic("${p}_p4", exam, ver, Subjects.PHYSICS, "Modern Physics", "Dual Nature, Atoms & Nuclei", "Photoelectric, Bohr Spectra & Nuclear Reactor", "photoelectric,bohr,spectral series,nuclear reactor,fission,fusion,binding energy"),
            topic("${p}_p5", exam, ver, Subjects.PHYSICS, "Electronics", "Semiconductors & Communication", "Rectifiers, Zener Diode, Gates & Modulation", "rectifier,half wave,full wave,zener,logic gate,nand,nor,modulation"),
            // Chemistry 2nd Year (IPE 60M)
            topic("${p}_c1", exam, ver, Subjects.CHEMISTRY, "Physical", "Solid State & Solutions", "Bragg Equation, Raoult & Molar Mass", "bragg,schottky,frenkel,raoult,colligative,osmotic,molality"),
            topic("${p}_c2", exam, ver, Subjects.CHEMISTRY, "Physical", "Electrochemistry & Kinetics", "Kohlrausch, Faraday, Nernst & Order", "kohlrausch,faraday,nernst,rate constant,molecularity,order,half life"),
            topic("${p}_c3", exam, ver, Subjects.CHEMISTRY, "Inorganic", "Surface, p-Block (15-18) & Coordination", "Contact Process, Xenon & Werner Theory", "adsorption,colloid,haber,contact process,ostwald,xenon,werner,ligand,iupac"),
            topic("${p}_c4", exam, ver, Subjects.CHEMISTRY, "Organic", "Haloalkanes, Alcohols, Carbonyls & Amines", "Reimer-Tiemann, Kolbe, Aldol & Sandmeyer", "reimer tiemann,kolbe,williamson,aldol,cannizzaro,sandmeyer,carbylamine,sn1,sn2"),
            topic("${p}_c5", exam, ver, Subjects.CHEMISTRY, "Organic", "Biomolecules & Polymers", "Carbohydrates, Vitamins & Nucleic Acids", "glucose,dna,rna,vitamin,protein,hormone,polymer,nylon"),
        )
    }

    private fun cbse10Topics(): List<SyllabusTopicEntity> {
        val e = ExamTypes.CBSE_10
        val v = "CBSE-Class10-Rationalized"
        return listOf(
            // Mathematics
            topic("c10_m1", e, v, "Mathematics", "Number Systems", "Real Numbers", "Euclid/FTA, HCF-LCM & Irrationality Proofs", "hcf,lcm,irrational,prime factor,real number"),
            topic("c10_m2", e, v, "Mathematics", "Algebra", "Polynomials, Linear Eq & Quadratics", "Zeroes, Substitution & Quadratic Formula", "polynomial,zeroes,linear equation,quadratic,discriminant,ap,arithmetic progression"),
            topic("c10_m3", e, v, "Mathematics", "Geometry", "Triangles, Circles & Coordinate Geom", "BPT, Similarity, Tangent & Distance Formula", "triangle,bpt,thales,similarity,tangent,circle,distance formula,section formula"),
            topic("c10_m4", e, v, "Mathematics", "Trigonometry", "Trig Identities & Heights/Distances", "Ratios, Identities & Angle of Elevation", "trigonometry,elevation,depression,sin,cos,tan,sec"),
            topic("c10_m5", e, v, "Mathematics", "Mensuration & Stats", "Areas, Surface Areas, Volume, Stats & Prob", "Sector, Cylinder, Cone, Mean/Median/Mode", "sector,surface area,volume,cone,cylinder,sphere,mean,median,mode,probability"),
            // Science
            topic("c10_s1", e, v, "Science", "Chemistry", "Chemical Reactions, Acids, Metals & Carbon", "Balancing, pH, Reactivity & Functional Groups", "balancing,acid,base,salt,ph,metal,metallurgy,carbon,homologous,ethanol,esterification"),
            topic("c10_s2", e, v, "Science", "Biology", "Life Processes, Control, Reproduction & Heredity", "Nutrition, Neuron, Mendel & Ecosystem", "photosynthesis,respiration,nephron,neuron,hormone,reproduction,mendel,heredity,food chain"),
            topic("c10_s3", e, v, "Science", "Physics", "Light, Human Eye, Electricity & Magnetism", "Mirror/Lens, Ohm Law, Power & Solenoid", "mirror,lens,refraction,myopia,hypermetropia,ohm,resistor,joule heating,solenoid,fleming"),
            // Social Studies
            topic("c10_ss1", e, v, "Social Studies", "History", "Nationalism in Europe & India", "Non-Cooperation, Civil Disobedience & Print", "nationalism,gandhi,satyagraha,non-cooperation,dandi,print culture,french revolution"),
            topic("c10_ss2", e, v, "Social Studies", "Geography", "Resources, Agriculture, Minerals & Manufacturing", "Soil Types, Cropping & Industrial Clusters", "resource,soil,alluvial,black soil,kharif,rabi,mineral,industry,conservation"),
            topic("c10_ss3", e, v, "Social Studies", "Civics & Economics", "Power Sharing, Federalism, Development & Money", "SHG, Credit, GDP & Globalization", "federalism,power sharing,political party,democracy,gdp,credit,globalization,sector"),
            // English
            topic("c10_en1", e, v, "English", "Language & Literature", "Reading, Grammar, Letter & Literature", "Comprehension, Reported Speech & Prose/Poetry", "comprehension,tense,reported speech,letter to editor,analytical paragraph,poem,prose"),
        )
    }

    private fun cbse12Topics(): List<SyllabusTopicEntity> {
        val e = ExamTypes.CBSE_12
        val v = "CBSE-Class12-Rationalized"
        return listOf(
            // Physics (70M)
            topic("c12_p1", e, v, Subjects.PHYSICS, "Electrostatics & Current", "Electric Charges, Potential, Capacitors & Current", "Gauss Law, Kirchhoff, Drift Velocity & Cells", "gauss,dipole,capacitor,drift velocity,kirchhoff,wheatstone,emf"),
            topic("c12_p2", e, v, Subjects.PHYSICS, "Magnetism & EMI", "Moving Charges, Magnetism, EMI & AC", "Biot-Savart, Ampere, Lenz, LCR & Transformer", "biot savart,ampere,galvanometer,faraday,lenz,lcr,transformer,ac"),
            topic("c12_p3", e, v, Subjects.PHYSICS, "Optics & EM Waves", "EM Waves, Ray Optics & Wave Optics", "Lens Maker, Prism, Huygens, YDSE & Diffraction", "em wave,lens maker,prism,tir,huygens,ydse,diffraction,interference"),
            topic("c12_p4", e, v, Subjects.PHYSICS, "Modern & Semiconductors", "Dual Nature, Atoms, Nuclei & Diodes", "Photoelectric, Bohr, Binding Energy & Rectifiers", "photoelectric,einstein,bohr,nuclear binding,semiconductor,pn junction,rectifier"),
            // Chemistry (70M)
            topic("c12_c1", e, v, Subjects.CHEMISTRY, "Physical", "Solutions, Electrochemistry & Kinetics", "Raoult, Colligative, Nernst & First-Order", "raoult,colligative,osmotic,nernst,kohlrausch,first order,arrhenius,half life"),
            topic("c12_c2", e, v, Subjects.CHEMISTRY, "Inorganic", "d & f Block and Coordination Compounds", "Lanthanide Contraction, VBT, CFT & Isomerism", "lanthanide,kmno4,dichromate,coordination,ligand,vbt,cft,isomerism"),
            topic("c12_c3", e, v, Subjects.CHEMISTRY, "Organic", "Haloalkanes, Alcohols, Carbonyls, Amines & Biomolecules", "SN1/SN2, Aldol, Cannizzaro, Gabriel & Glucose", "sn1,sn2,alcohol,phenol,ether,aldol,cannizzaro,amine,diazonium,glucose,protein"),
            // Mathematics (80M)
            topic("c12_m1", e, v, Subjects.MATHEMATICS, "Algebra", "Relations, Inverse Trig, Matrices & Determinants", "Equivalence, Adjoint, Inverse & Linear Systems", "equivalence relation,inverse trig,matrix,determinant,adjoint,inverse"),
            topic("c12_m2", e, v, Subjects.MATHEMATICS, "Calculus", "Continuity, AOD, Integrals, AOI & ODE", "Maxima-Minima, Definite Integral, Area & Linear ODE", "continuity,differentiability,maxima,minima,integral,area,differential equation"),
            topic("c12_m3", e, v, Subjects.MATHEMATICS, "Vectors, 3D, LPP & Prob", "Vectors, Skew Lines, Linear Programming & Bayes", "Shortest Distance, Corner Points & Bayes Theorem", "vector,skew line,shortest distance,linear programming,lpp,bayes,probability"),
        )
    }

    private fun topic(
        id: String,
        examType: String,
        syllabusVersion: String,
        subject: String,
        unit: String,
        chapter: String,
        topicName: String,
        keywords: String,
        officialChapterRef: String = "",
        conceptTagsCsv: String = "",
        renamedFromId: String = "",
    ) = SyllabusTopicEntity(
        id = id,
        examType = examType,
        subject = subject,
        unitName = unit,
        chapterName = chapter,
        topicName = topicName,
        subtopicName = "Official $unit concepts",
        syllabusVersion = syllabusVersion,
        syllabusStatus = SyllabusStatuses.ACTIVE,
        effectiveFromYear = 2019,
        keywordsCsv = keywords,
        officialChapterRef = officialChapterRef,
        conceptTagsCsv = conceptTagsCsv.ifBlank { keywords.split(",").take(4).joinToString(",") },
        renamedFromId = renamedFromId,
        parentTopicCode = "${examType.take(4)}_${subject.take(2).uppercase()}_${chapter.take(6).uppercase().replace(' ', '_')}",
    )

    fun mainTopics(): List<SyllabusTopicEntity> = listOf(
        // PHYSICS — ACTIVE
        main("jm_p_es1", Subjects.PHYSICS, "Electromagnetism", "Electrostatics", "Gauss Law & Electric Flux", "Flux through symmetric surfaces & shells", SyllabusStatuses.ACTIVE, 2019, null, "", "gauss,flux,electric field,charge,shell,dipole"),
        main("jm_p_es2", Subjects.PHYSICS, "Electromagnetism", "Electrostatics", "Capacitance & Dielectrics", "Equivalent capacitance & energy density", SyllabusStatuses.ACTIVE, 2019, null, "", "capacitor,capacitance,dielectric,energy,plate"),
        main("jm_p_ce1", Subjects.PHYSICS, "Electromagnetism", "Current Electricity", "Kirchhoff & Equivalent Circuits", "Bridge circuits, cells & power transfer", SyllabusStatuses.ACTIVE, 2019, null, "", "resistor,current,kirchhoff,wheatstone,ohm,power,circuit"),
        main("jm_p_mg1", Subjects.PHYSICS, "Electromagnetism", "Moving Charges & Magnetism", "Biot-Savart & Ampere Law", "Field of loops, solenoids & Lorentz force", SyllabusStatuses.ACTIVE, 2019, null, "", "magnetic,biot,ampere,solenoid,lorentz,cyclotron"),
        main("jm_p_em1", Subjects.PHYSICS, "Electromagnetism", "EMI & AC Circuits", "Faraday Law & LCR Resonance", "Induced EMF, impedance & power factor", SyllabusStatuses.ACTIVE, 2019, null, "", "faraday,lenz,inductance,lcr,resonance,ac,impedance"),
        main("jm_p_op1", Subjects.PHYSICS, "Optics", "Ray Optics", "Lenses, Prisms & Instruments", "Lens maker formula & total internal reflection", SyllabusStatuses.ACTIVE, 2019, null, "", "lens,prism,refraction,mirror,tir,focal"),
        main("jm_p_op2", Subjects.PHYSICS, "Optics", "Wave Optics", "YDSE & Polarization", "Interference fringes, path difference & Malus law", SyllabusStatuses.ACTIVE, 2019, null, "", "ydse,interference,fringe,diffraction,polarization"),
        main("jm_p_mp1", Subjects.PHYSICS, "Modern Physics", "Modern Physics", "Photoelectric & Bohr Model", "de Broglie wavelength & atomic transitions", SyllabusStatuses.ACTIVE, 2019, null, "", "photoelectric,photon,bohr,de broglie,hydrogen,work function"),
        main("jm_p_mp2", Subjects.PHYSICS, "Modern Physics", "Modern Physics", "Nuclear Binding & Q-Value", "Mass defect, fission & fusion energetics", SyllabusStatuses.REDUCED, 2019, null, "Radioactivity decay law reduced in NTA 2024+.", "nucleus,binding energy,mass defect,q-value,fission"),
        main("jm_p_sc1", Subjects.PHYSICS, "Electronics", "Semiconductors", "Diodes & Logic Gates", "Zener regulator, rectifiers & Boolean gates", SyllabusStatuses.REDUCED, 2019, null, "Transistors removed; diodes & logic gates retained.", "diode,zener,logic gate,nand,nor,rectifier,semiconductor"),
        main("jm_p_th1", Subjects.PHYSICS, "Heat & Thermo", "Thermodynamics", "First Law & Cyclic Processes", "P-V diagrams, work, entropy & efficiency", SyllabusStatuses.ACTIVE, 2019, null, "", "thermodynamics,isothermal,adiabatic,carnot,pv diagram,heat"),
        main("jm_p_me1", Subjects.PHYSICS, "Mechanics", "Kinematics & NLM", "Projectile & Friction Dynamics", "Relative velocity, pulleys & wedge friction", SyllabusStatuses.ACTIVE, 2019, null, "", "projectile,velocity,friction,pulley,acceleration,newton"),
        main("jm_p_me2", Subjects.PHYSICS, "Mechanics", "Work, Energy & Rotational", "Moment of Inertia & Angular Momentum", "Parallel axis theorem & pure rolling", SyllabusStatuses.ACTIVE, 2019, null, "", "torque,inertia,rolling,angular momentum,collision,energy"),
        main("jm_p_gr1", Subjects.PHYSICS, "Mechanics", "Gravitation", "Orbital Velocity & Satellites", "Kepler laws, escape speed & variation of g", SyllabusStatuses.ACTIVE, 2019, null, "", "gravity,satellite,kepler,escape velocity,orbit"),
        // PHYSICS — DISCONTINUED (2024+)
        main("jm_p_disc1", Subjects.PHYSICS, "Electronics", "Communication Systems", "Modulation & Bandwidth", "Amplitude modulation & carrier frequency", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Removed in official NTA JEE Main 2024 rationalized syllabus.", "modulation,bandwidth,antenna,carrier,communication"),
        main("jm_p_disc2", Subjects.PHYSICS, "Electronics", "Semiconductors", "Transistors & Amplifiers", "CE amplifier current gain & feedback", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Transistors dropped from JEE Main 2024+ syllabus.", "transistor,amplifier,npn,pnp,beta gain"),

        // CHEMISTRY — ACTIVE
        main("jm_c_co1", Subjects.CHEMISTRY, "Inorganic", "Coordination Compounds", "CFT, Hybridization & Isomerism", "Crystal field splitting, CFSE & magnetic moment", SyllabusStatuses.ACTIVE, 2019, null, "", "coordination,ligand,cfse,cft,isomerism,complex,spin"),
        main("jm_c_cb1", Subjects.CHEMISTRY, "Inorganic", "Chemical Bonding", "MOT, VSEPR & Hybridization", "Bond order, dipole moment & molecular shape", SyllabusStatuses.ACTIVE, 2019, null, "", "mot,bond order,vsepr,hybridization,dipole,orbital"),
        main("jm_c_ck1", Subjects.CHEMISTRY, "Physical", "Chemical Kinetics", "First-Order & Arrhenius", "Rate constant, half-life & activation energy", SyllabusStatuses.ACTIVE, 2019, null, "", "first order,rate constant,half life,arrhenius,kinetics,activation"),
        main("jm_c_ec1", Subjects.CHEMISTRY, "Physical", "Electrochemistry", "Nernst & Conductance", "Cell EMF, Faraday electrolysis & Kohlrausch law", SyllabusStatuses.ACTIVE, 2019, null, "", "nernst,emf,faraday,conductance,electrode,electrolysis"),
        main("jm_c_eq1", Subjects.CHEMISTRY, "Physical", "Equilibrium", "Ionic Equilibrium & Buffers", "pH, Ksp solubility product & Le Chatelier", SyllabusStatuses.ACTIVE, 2019, null, "", "ph,buffer,ksp,solubility,equilibrium,kp,kc"),
        main("jm_c_th1", Subjects.CHEMISTRY, "Physical", "Thermodynamics", "Enthalpy & Gibbs Energy", "Hess law, spontaneity & ΔG = ΔH - TΔS", SyllabusStatuses.ACTIVE, 2019, null, "", "enthalpy,entropy,gibbs,hess,spontaneous,delta g"),
        main("jm_c_so1", Subjects.CHEMISTRY, "Physical", "Solutions", "Colligative Properties", "Raoult law, boiling elevation & van 't Hoff", SyllabusStatuses.ACTIVE, 2019, null, "", "raoult,colligative,osmotic,molality,van't hoff,depression"),
        main("jm_c_df1", Subjects.CHEMISTRY, "Inorganic", "d and f Block", "Transition Metal Oxidation & KMnO4", "Magnetic behavior, colour & lanthanide contraction", SyllabusStatuses.ACTIVE, 2019, null, "", "lanthanide,kmno4,dichromate,oxidation,transition metal"),
        main("jm_c_goc1", Subjects.CHEMISTRY, "Organic", "GOC & Hydrocarbons", "Inductive, Resonance & Aromaticity", "Carbocation stability, acidity & Huckel rule", SyllabusStatuses.ACTIVE, 2019, null, "", "resonance,inductive,carbocation,aromatic,acidity,huckel,goc"),
        main("jm_c_ak1", Subjects.CHEMISTRY, "Organic", "Carbonyl Compounds", "Aldol, Cannizzaro & Grignard", "Nucleophilic addition & oxidation tests", SyllabusStatuses.ACTIVE, 2019, null, "", "aldol,cannizzaro,aldehyde,ketone,grignard,tollens"),
        main("jm_c_bm1", Subjects.CHEMISTRY, "Organic", "Biomolecules", "Carbohydrates & Amino Acids", "Glucose anomers, zwitterion & peptide linkages", SyllabusStatuses.ACTIVE, 2019, null, "", "glucose,amino acid,protein,vitamin,peptide,carbohydrate"),
        // CHEMISTRY — DISCONTINUED (2024+)
        main("jm_c_disc1", Subjects.CHEMISTRY, "Physical", "States of Matter", "Real Gases & van der Waals", "Compressibility factor & critical constants", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Removed in official NTA JEE Main 2024 syllabus.", "van der waals,boyle,real gas,compressibility"),
        main("jm_c_disc2", Subjects.CHEMISTRY, "Organic", "Polymers & Everyday Chem", "Addition & Condensation Polymers", "Nylon-6,6, Bakelite & drug classifications", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Polymers & Chemistry in Everyday Life removed in 2024+.", "polymer,nylon,bakelite,antacid,analgesic,drug"),
        main("jm_c_disc3", Subjects.CHEMISTRY, "Inorganic", "Surface & Metallurgy", "Ellingham & Adsorption Isotherms", "Freundlich adsorption & ore refining", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Surface Chemistry & Metallurgy removed in 2024+.", "adsorption,colloid,ellingham,roasting,smelting,metallurgy"),

        // MATHEMATICS — ACTIVE
        main("jm_m_di1", Subjects.MATHEMATICS, "Calculus", "Definite Integration", "King & Queen Properties", "Symmetry properties, reduction & area bounded", SyllabusStatuses.ACTIVE, 2019, null, "", "definite integral,integration,king property,area,limits"),
        main("jm_m_de1", Subjects.MATHEMATICS, "Calculus", "Differential Equations", "Linear & Bernoulli ODEs", "Integrating factor & orthogonal trajectories", SyllabusStatuses.ACTIVE, 2019, null, "", "differential equation,dy/dx,integrating factor,ode"),
        main("jm_m_lc1", Subjects.MATHEMATICS, "Calculus", "Limits & Continuity", "L'Hopital, Series & Differentiability", "Indeterminate forms & piecewise continuity", SyllabusStatuses.ACTIVE, 2019, null, "", "limit,continuity,differentiability,l'hopital,taylor"),
        main("jm_m_ad1", Subjects.MATHEMATICS, "Calculus", "Application of Derivatives", "Monotonicity & Maxima-Minima", "Local extrema, Rolle & Lagrange MVT", SyllabusStatuses.REDUCED, 2019, null, "Tangents & normals section removed in 2024+; extrema retained.", "maxima,minima,monotonic,derivative,mvt,rolle"),
        main("jm_m_md1", Subjects.MATHEMATICS, "Algebra", "Matrices & Determinants", "System of Equations & Adjoint", "Cramer rule, consistency & Cayley-Hamilton", SyllabusStatuses.ACTIVE, 2019, null, "", "matrix,determinant,adjoint,inverse,eigen,cramer"),
        main("jm_m_v31", Subjects.MATHEMATICS, "Vectors & 3D", "Vectors & 3D Geometry", "Shortest Distance & Skew Lines", "Dot/cross products, image of point & lines", SyllabusStatuses.REDUCED, 2019, null, "Scalar triple product & planes reduced in 2024+; skew lines high priority.", "vector,skew line,shortest distance,dot product,cross product,3d"),
        main("jm_m_pr1", Subjects.MATHEMATICS, "Algebra", "Probability & Statistics", "Bayes Theorem & Variance", "Conditional probability, mean & standard deviation", SyllabusStatuses.ACTIVE, 2019, null, "", "probability,bayes,variance,standard deviation,binomial,mean"),
        main("jm_m_cn1", Subjects.MATHEMATICS, "Algebra", "Complex Numbers", "Argand Plane & Roots of Unity", "Modulus, argument, cube roots & locus", SyllabusStatuses.ACTIVE, 2019, null, "", "complex,modulus,argument,omega,argand,locus"),
        main("jm_m_cs1", Subjects.MATHEMATICS, "Coordinate Geom", "Conic Sections", "Parabola, Ellipse & Hyperbola", "Focal chord, eccentricity & director circle", SyllabusStatuses.ACTIVE, 2019, null, "", "parabola,ellipse,hyperbola,eccentricity,focus,chord"),
        main("jm_m_ss1", Subjects.MATHEMATICS, "Algebra", "Sequences & Series", "AP, GP & Telescoping Sums", "AM-GM inequality & summation techniques", SyllabusStatuses.ACTIVE, 2019, null, "", "progression,ap,gp,am-gm,sum,series"),
        // MATHEMATICS — DISCONTINUED (2024+)
        main("jm_m_disc1", Subjects.MATHEMATICS, "Algebra", "Mathematical Reasoning", "Tautology & Contrapositive", "Truth tables & logical equivalence", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Dropped from NTA JEE Main 2024+ official syllabus.", "tautology,contrapositive,truth table,negation,logic"),
        main("jm_m_disc2", Subjects.MATHEMATICS, "Algebra", "Mathematical Induction", "Principle of Induction", "Base step & inductive hypothesis proofs", SyllabusStatuses.DISCONTINUED, 2019, 2024, "Dropped from NTA JEE Main 2024+ official syllabus.", "induction,base step,divisibility proof"),
    )

    fun advancedTopics(): List<SyllabusTopicEntity> = listOf(
        // JEE ADVANCED PHYSICS
        adv("ja_p_rb1", Subjects.PHYSICS, "Mechanics", "Rigid Body Dynamics", "Rolling, Angular Impulse & Collisions", "Instantaneous axis & eccentric impact", SyllabusStatuses.ACTIVE, 2019, null, "", "rolling,angular impulse,collision,torque,inertia"),
        adv("ja_p_es1", Subjects.PHYSICS, "Electromagnetism", "Electrostatics & Conductors", "Concentric Shells & Method of Images", "Cavity fields, earthing & induced charges", SyllabusStatuses.ACTIVE, 2019, null, "", "conductor,shell,cavity,earthing,gauss,dipole"),
        adv("ja_p_em1", Subjects.PHYSICS, "Electromagnetism", "EMI & RL/LC Circuits", "Motional EMF & Transient Decay", "Rail problems, energy dissipation & flux linkage", SyllabusStatuses.ACTIVE, 2019, null, "", "motional emf,inductor,flux,transient,eddy,rail"),
        adv("ja_p_op1", Subjects.PHYSICS, "Optics", "Wave & Ray Optics", "Thin Film & Modified YDSE", "Slabs in front of slits, chromatic aberration", SyllabusStatuses.ACTIVE, 2019, null, "", "thin film,ydse,slab,prism,dispersion,optics"),
        adv("ja_p_th1", Subjects.PHYSICS, "Thermal", "Thermodynamics & KTG", "Polytropic Processes & Conduction", "Molar heat capacity, Stefan law & radiation", SyllabusStatuses.ACTIVE, 2019, null, "", "polytropic,radiation,stefan,entropy,ktg,heat"),
        adv("ja_p_mp1", Subjects.PHYSICS, "Modern Physics", "Quantum & Nuclear Physics", "Photoelectric Stopping & Decay Chains", "Sequential decay, recoil & Bohr transitions", SyllabusStatuses.ACTIVE, 2019, null, "", "decay,bohr,recoil,photoelectric,x-ray,nuclear"),
        adv("ja_p_fl1", Subjects.PHYSICS, "Mechanics", "Fluid Mechanics & SHM", "Bernoulli, Viscosity & Coupled SHM", "Buoyancy oscillations & surface tension", SyllabusStatuses.ACTIVE, 2019, null, "", "bernoulli,viscosity,shm,surface tension,fluid"),
        adv("ja_p_wv1", Subjects.PHYSICS, "Waves", "Sound & String Waves", "Doppler Effect & Standing Modes", "Beats, organ pipes & wave reflection", SyllabusStatuses.ACTIVE, 2019, null, "", "doppler,standing wave,beats,pipe,frequency"),
        adv("ja_p_er1", Subjects.PHYSICS, "Experimental", "Errors & Instruments", "Vernier, Screw Gauge & Error Propagation", "Significant figures & indirect measurement", SyllabusStatuses.ACTIVE, 2019, null, "", "vernier,screw gauge,error,percentage error,least count"),

        // JEE ADVANCED CHEMISTRY
        adv("ja_c_co1", Subjects.CHEMISTRY, "Inorganic", "Coordination & d-Block", "Isomerism, CFT & Synergic Bonding", "Metal carbonyls, π-backbonding & spin states", SyllabusStatuses.ACTIVE, 2019, null, "", "carbonyl,backbonding,cft,isomerism,complex,ligand"),
        adv("ja_c_qa1", Subjects.CHEMISTRY, "Inorganic", "Qualitative Salt Analysis", "Cation Groups & Anion Confirmatory Tests", "Sulphide precipitation & brown ring test", SyllabusStatuses.ACTIVE, 2019, null, "", "salt analysis,precipitate,cation,anion,brown ring,chromyl"),
        adv("ja_c_th1", Subjects.CHEMISTRY, "Physical", "Thermodynamics & Electrochem", "Reversible Work, ΔG° & Nernst", "Cell thermodynamics & temperature coefficients", SyllabusStatuses.ACTIVE, 2019, null, "", "nernst,gibbs,electrochem,cell,reversible,enthalpy"),
        adv("ja_c_ck1", Subjects.CHEMISTRY, "Physical", "Chemical Kinetics", "Parallel/Sequential & Arrhenius", "Effective activation energy & steady state", SyllabusStatuses.ACTIVE, 2019, null, "", "parallel reaction,sequential,kinetics,arrhenius,half life"),
        adv("ja_c_eq1", Subjects.CHEMISTRY, "Physical", "Ionic & Chemical Equilibrium", "Polyprotic Acids, Titration & Ksp", "Buffer capacity & indicator selection", SyllabusStatuses.ACTIVE, 2019, null, "", "titration,polyprotic,buffer,ksp,equilibrium"),
        adv("ja_c_ss1", Subjects.CHEMISTRY, "Physical", "Solid State & Solutions", "Lattice Packing & Voids", "HCP/FCC unit cells, defects & Raoult deviations", SyllabusStatuses.ACTIVE, 2019, null, "", "fcc,bcc,void,lattice,packing,raoult,solid state"),
        adv("ja_c_st1", Subjects.CHEMISTRY, "Organic", "Stereochemistry & GOC", "Optical Activity, Conformations & Acidity", "Meso, diastereomers & axial/equatorial flips", SyllabusStatuses.ACTIVE, 2019, null, "", "chiral,meso,diastereomer,conformation,stereochemistry"),
        adv("ja_c_nr1", Subjects.CHEMISTRY, "Organic", "Multi-Step Synthesis", "Aldol, Claisen, Hofmann & Pericyclic", "Selective reagents & structure elucidation", SyllabusStatuses.ACTIVE, 2019, null, "", "aldol,claisen,hofmann,ozonolysis,reagent,synthesis"),
        adv("ja_c_ar1", Subjects.CHEMISTRY, "Organic", "Aromatic & Biomolecules", "EAS Directing Effects & Disaccharides", "Diazonium coupling, nitration & ring activation", SyllabusStatuses.ACTIVE, 2019, null, "", "diazonium,aromatic,nitration,mutarotation,glucose"),

        // JEE ADVANCED MATHEMATICS
        adv("ja_m_di1", Subjects.MATHEMATICS, "Calculus", "Definite Integration & Area", "Leibniz Rule, Inequalities & Limits of Sum", "Integral bounds, symmetry & curve intersections", SyllabusStatuses.ACTIVE, 2019, null, "", "leibniz,integral,inequality,limit of sum,area"),
        adv("ja_m_ad1", Subjects.MATHEMATICS, "Calculus", "Functions & AOD", "Roots, Inflection & Functional Equations", "Global extrema, convexity & MVT proofs", SyllabusStatuses.ACTIVE, 2019, null, "", "functional equation,convex,extrema,mvt,roots"),
        adv("ja_m_de1", Subjects.MATHEMATICS, "Calculus", "Differential Equations", "Exact Forms & Geometric Applications", "Tangential/normal curves & family of solutions", SyllabusStatuses.ACTIVE, 2019, null, "", "differential equation,exact,trajectory,ode"),
        adv("ja_m_ma1", Subjects.MATHEMATICS, "Algebra", "Matrices & Linear Systems", "Rank, Nilpotent & Eigen Properties", "Trace, characteristic polynomial & transformations", SyllabusStatuses.ACTIVE, 2019, null, "", "matrix,nilpotent,trace,characteristic,rank,inverse"),
        adv("ja_m_cn1", Subjects.MATHEMATICS, "Algebra", "Complex Numbers Geometry", "Rotation, Locus & De Moivre", "Polygon vertices, circles & chord conditions", SyllabusStatuses.ACTIVE, 2019, null, "", "rotation,locus,de moivre,complex,circle"),
        adv("ja_m_pr1", Subjects.MATHEMATICS, "Algebra", "Probability & Combinatorics", "Inclusion-Exclusion & Markov/Bayes", "Derangements, distributions & conditional trees", SyllabusStatuses.ACTIVE, 2019, null, "", "derangement,bayes,combinatorics,probability,distribution"),
        adv("ja_m_v31", Subjects.MATHEMATICS, "Vectors & 3D", "Vectors & 3D Planes", "STP, VTP & Orthogonal Projections", "Plane intersections, spheres & tetrahedron volume", SyllabusStatuses.ACTIVE, 2019, null, "", "triple product,plane,tetrahedron,projection,3d"),
        adv("ja_m_co1", Subjects.MATHEMATICS, "Coordinate Geom", "Conic Sections Locus", "Reflection Properties & Common Tangents", "Parametric normals, chord of contact & director locus", SyllabusStatuses.ACTIVE, 2019, null, "", "common tangent,reflection,locus,conic,normal"),
        adv("ja_m_tr1", Subjects.MATHEMATICS, "Algebra", "Trig & Quadratic Systems", "Location of Roots & Newton Sums", "Identity bounds & inverse trigonometric ranges", SyllabusStatuses.ACTIVE, 2019, null, "", "quadratic,newton sum,location of roots,trigonometry"),
    )

    private fun main(
        id: String,
        subject: String,
        unit: String,
        chapter: String,
        topic: String,
        subtopic: String,
        status: String,
        effYear: Int,
        discYear: Int?,
        note: String,
        keywords: String,
    ) = SyllabusTopicEntity(
        id = id,
        examType = ExamTypes.JEE_MAIN,
        subject = subject,
        unitName = unit,
        chapterName = chapter,
        topicName = topic,
        subtopicName = subtopic,
        syllabusVersion = if (status == SyllabusStatuses.DISCONTINUED) MAIN_SYLLABUS_OLD else MAIN_SYLLABUS_2026,
        syllabusStatus = status,
        effectiveFromYear = effYear,
        discontinuedYear = discYear,
        mappingNote = note,
        keywordsCsv = keywords,
        officialChapterRef = "NTA-$id",
        conceptTagsCsv = keywords.split(",").take(4).joinToString(","),
        parentTopicCode = "JM_${subject.take(2).uppercase()}_${chapter.take(6).uppercase().replace(' ', '_')}",
    )

    private fun adv(
        id: String,
        subject: String,
        unit: String,
        chapter: String,
        topic: String,
        subtopic: String,
        status: String,
        effYear: Int,
        discYear: Int?,
        note: String,
        keywords: String,
    ) = SyllabusTopicEntity(
        id = id,
        examType = ExamTypes.JEE_ADVANCED,
        subject = subject,
        unitName = unit,
        chapterName = chapter,
        topicName = topic,
        subtopicName = subtopic,
        syllabusVersion = ADV_SYLLABUS_2026,
        syllabusStatus = status,
        effectiveFromYear = effYear,
        discontinuedYear = discYear,
        mappingNote = note,
        keywordsCsv = keywords,
        officialChapterRef = "IIT-$id",
        conceptTagsCsv = keywords.split(",").take(4).joinToString(","),
        parentTopicCode = "JA_${subject.take(2).uppercase()}_${chapter.take(6).uppercase().replace(' ', '_')}",
    )
}
