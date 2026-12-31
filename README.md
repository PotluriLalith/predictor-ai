# JEE Predictor AI (Local / Offline Android App)

An offline, zero-API-key Android application (`applicationId: com.jeepredictor.ai`, `minSdk = 24`) for organizing authentic past examination papers, running strictly forward-chaining nested chronological backtests, estimating topic and chapter probabilities with correlation-aware uncertainty bounds, generating section-grouped practice papers, and practicing them in an interactive **3-hour / 1-hour NTA CBT Mock Test Mode** with weak-chapter diagnostics.

## Privacy & Offline Architecture
- **Zero API keys required.** This app makes **zero cloud AI calls** and declares **no `INTERNET` permission** in either debug or release merged manifests.
- **On-device storage only.** Uploaded PDFs, scans, DOCX/TXT/CSV/JSON/Markdown files, generated papers, mock attempts, and Room SQLite records (**schema v11**) stay inside app-private storage (`filesDir/paper_library/`). Android cloud backup is disabled (`android:allowBackup="false"`).
- **Zero broad storage permissions.** Imports use Android's Storage Access Framework (`OpenMultipleDocuments`) and Photo Picker (`PickMultipleVisualMedia`).

## Modular Architecture
- **ML & Statistical Engine (`com.example.ml`)**
  - `SyllabusLineageResolver.kt` — temporal syllabus eligibility, hard chronological cutoffs, rename-lineage forwarding, and strict negative-evidence coverage checks.
  - `TopicAllocationEngine.kt` — cluster-adjusted effective sample size (`n_eff`), ANOVA intra-year ICC estimation, correlated Beta-Binomial probabilities, exact Beta quantiles, and observed year coverage.
  - `ChapterScoringModel.kt` — fractional `0.5/0.5` multi-concept chapter allocation, recency-decayed Beta blending, decline-guarded cyclic-gap adjustments, and subject distribution breakdowns.
  - `PredictionEngine.kt` — backward-compatible facade orchestrating topic modeling, nested logistic calibration, and chapter forecasting (`v8.0-nta-prior-js-v10`).
  - `BacktestEngine.kt` — strictly forward-chaining nested chronological validation and honest active-syllabus baselines.
  - `MockExamEngine.kt` — pure deterministic NTA CBT scoring (`+4 / −1` for both MCQ and mandatory Numerical within `±0.01`, `0` unattempted), 5-state palette transitions, subject breakdowns, and weak-chapter ranking (`predicted probability × low mock accuracy`).
  - `PaperGenerator.kt` — JEE Main 2025–2027 section-grouped blueprints (`Sec A 20 MCQ +4/−1`, `Sec B 5 mandatory Numerical +4/−1`), strengthened Gemma JSON sanity checks (truncated stem, duplicate normalized options, numerical solution-value consistency), `originalSlotJson` snapshots, and one-tap `revertGemmaVariation`.
  - `LocalLlmManager.kt` & `LocalStudyAssistant.kt` — real **Google LiteRT-LM 0.20.0** on-device worker (`AUTO_GPU_FALLBACK`, `CPU_ONLY`, `GPU_ONLY`) with SQLite RAG fallback including live mock-test weak-chapter feedback.
- **UI Coordinators (`com.example.ui.coordinators`)**
  - `PaperImportCoordinator.kt` — two-pass mixed-exam bulk/ZIP/DOCX/PDF+OCR imports and draft management.
  - `MockExamCoordinator.kt` — CBT mock launch, persistence (`mock_attempts` + `mock_attempt_answers`), results, and deletion.
  - `LocalAiCoordinator.kt` — paper generation, one-tap Gemma revert, PDF exports, `.litertlm` staging, and assistant queries.
  - `LibraryBackupCoordinator.kt` — transactional **ZIP v3** backup/restore (backward-compatible with v1/v2) and library clears.
- **UI Screens (`com.example.ui.screens`)**
  - `MockTestScreen.kt` — countdown timer (`180m` for 75 Qs / `60m` for 25 Qs), Pause/Resume, auto-submit on timeout, P/C/M subject tabs, MCQ + Numerical input, NTA 5-state color-coded Question Palette sheet, and **"Local Gemma Variation · Verify Math"** warning chips.
  - `MockResultScreen.kt` — total score/max, subject accuracy/time cards, weakest chapters ranked by negative marks + misses × predicted probability, filterable solution review, and one-tap assistant weak-topic analysis.
  - `PaperGeneratorScreen.kt` — 9/12/18/25/30/75-Q blueprints, **Start CBT Test** launch buttons, recent mock attempts list, and per-question **Revert to PYQ** controls for AI-varied items.

## Optional Free On-Device Google Gemma (`.litertlm`) Setup
1. Download a free quantized open-weights Gemma `.litertlm` model (e.g., Gemma 3n / Gemma 4 small quantized, ~1.5–3 GB) from Hugging Face **`litert-community`**.
2. Copy the `.litertlm` file onto your Android device (**6 GB+ RAM** and **1.5 GB+ free storage** required).
3. Open **Settings → Local Model Manager**, pick your backend mode (**Auto GPU → CPU**, **CPU Only**, or **GPU Only**), and tap **Import Model**. Files are staged to `.tmp`, validated, and moved into app-private storage (`filesDir/local_models/`) with zero cloud calls.
4. Every Gemma-rewritten question is flagged `isAiVariation = true`, tagged visibly with **"Local Gemma Variation · Verify Math"**, validated against deterministic math-safety checks, and reversible in one tap via **Revert to PYQ**.

## Verified Benchmark Snapshot (Historical Fixture Backtest)
`PredictionAccuracyBenchmarkTest` (chronological forward folds, honest active-syllabus Naive Historical Average baseline):
- **Average (2025–2026)**: JS `0.847` | Cosine `0.838` | Top-15 Chapter Recall `53.3%` | Top-15 Topic Recall `55.5%` | MAE `0.357` | Ensemble Brier `0.1761` vs. Honest Naive `0.2089` (**`+15.71%` Brier lift**)
- **Fold 2025**: JS `0.827` | Cosine `0.824` | Top-15 Ch `60.0%` | Honest Lift `+13.24%`
- **Fold 2026**: JS `0.867` | Cosine `0.852` | Top-15 Ch `46.7%` | Honest Lift `+18.23%`

*(These metrics measure benchmark-fixture backtesting only — never guaranteed real-world future exam accuracy.)*

## Known Honest Limitations
- **No non-Latin OCR bundled**: ML Kit Text Recognition uses the Latin script recognizer only.
- **No bundled Gemma weights**: Without an imported `.litertlm` model (or on `< 6 GB` RAM devices), the app degrades cleanly to deterministic SQLite RAG and Grounded Blueprint Mode.
- **No bundled official exam corpus**: Real-world predictive accuracy depends on the authentic multi-year papers imported by the user.
- **Release APK signing**: `:app:compileReleaseKotlin` and `:app:minifyReleaseWithR8` run cleanly without a keystore, while `:app:packageRelease` requires a local upload keystore (`my-upload-key.jks` / `KEYSTORE_PATH`).

## Verification Commands
Run tasks separately on low-memory/remote runners to avoid timeouts:
- `./gradlew :app:testDebugUnitTest --console=plain`
- `./gradlew :app:assembleDebug --console=plain`
- `./gradlew :app:minifyReleaseWithR8 --console=plain`
