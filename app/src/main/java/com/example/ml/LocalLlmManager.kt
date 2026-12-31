package com.example.ml

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.data.db.ChapterPredictionEntity
import com.example.data.db.PredictionRunEntity
import com.example.data.db.TopicPredictionEntity
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Manages optional on-device open-weights Google Gemma `.litertlm` models using the real
 * Google AI Edge LiteRT-LM Android runtime (`com.google.ai.edge.litertlm:litertlm-android:0.20.0`).
 *
 * Production safety & lifecycle guarantees:
 * - All native `Engine` and `Conversation` creation, initialization, inference, cancellation,
 *   and closing execute exclusively on a dedicated single-thread executor (`litertlm-worker`),
 *   never inside `viewModelScope` during `onCleared()`.
 * - `AUTO_GPU_FALLBACK` attempts `Backend.GPU()` first; if `Engine.initialize()` throws, it
 *   does NOT call `close()` on the failed engine instance (avoiding native teardown crashes),
 *   and falls back immediately to `Backend.CPU()`.
 * - Passes `cacheDir = context.cacheDir.path` in `EngineConfig` to speed up repeat reloads.
 * - Cancelling an active generation calls `conversation.cancelProcess()` before closing
 *   `Conversation` and `Engine` (each at most once).
 * - Zero cloud AI APIs, zero API keys, zero `INTERNET` permission, zero AICore / ML Kit GenAI.
 */
object LocalLlmManager {

    enum class LlmBackendMode(val key: String, val label: String) {
        AUTO_GPU_FALLBACK("AUTO_GPU_FALLBACK", "Auto (GPU → CPU)"),
        CPU_ONLY("CPU_ONLY", "CPU Only"),
        GPU_ONLY("GPU_ONLY", "GPU Only");

        companion object {
            fun fromKey(key: String?): LlmBackendMode =
                entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AUTO_GPU_FALLBACK
        }
    }

    private const val MODEL_DIR = "local_models"
    const val MIN_RECOMMENDED_RAM_MB = 6144L
    const val MIN_FREE_STORAGE_MB = 1500L
    private const val DEFAULT_MAX_NUM_TOKENS = 2048
    private const val DEFAULT_SYSTEM_PROMPT =
        "You are a factual offline JEE study assistant. Never invent prediction probabilities, fake accuracy metrics, or claim exact future NTA questions can be known."

    private val ALLOWED_EXTENSIONS = setOf("litertlm", "task", "gguf", "bin")
    private val cancelImportFlag = AtomicBoolean(false)

    // Dedicated single-thread executor for safe native LiteRT-LM lifecycle ownership.
    private val llmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "litertlm-worker").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val llmDispatcher = llmExecutor.asCoroutineDispatcher()

    // Guarded by `conversationLock` for safe cross-thread cancel/close coordination (never held during blocking inference).
    private val conversationLock = Any()
    @Volatile
    private var preferredBackendMode: LlmBackendMode = LlmBackendMode.AUTO_GPU_FALLBACK
    @Volatile
    private var activeConversationRef: Conversation? = null
    private val activeConversationClosed = AtomicBoolean(true)

    @Volatile
    private var activeEngine: Engine? = null
    @Volatile
    private var activeEngineClosed: Boolean = false
    @Volatile
    private var activeModelPath: String? = null
    @Volatile
    private var activeBackendLabel: String = "CPU"
    @Volatile
    private var activeBackendModeKey: String = LlmBackendMode.AUTO_GPU_FALLBACK.key

    data class LocalModelStatus(
        val modelFileName: String? = null,
        val modelSizeBytes: Long = 0L,
        val sha256Prefix: String = "",
        val hashIsFullFile: Boolean = false,
        val hashLabel: String = "",
        val totalRamMb: Long = 0L,
        val availableRamMb: Long = 0L,
        val freeStorageMb: Long = 0L,
        val isLowMemoryDevice: Boolean = false,
        val hasEnoughStorage: Boolean = true,
        val runtimeAvailable: Boolean = false,
        val engineLoaded: Boolean = false,
        val backendLabel: String = "CPU",
        val backendMode: String = LlmBackendMode.AUTO_GPU_FALLBACK.key,
        val recommendedModelNote: String = "Recommended free open-weights model: Gemma 3n / Gemma 4 small quantized (.litertlm, ~1.5–3 GB) from Hugging Face litert-community.",
        val engineLabel: String = "Offline Study Assistant (SQLite RAG)",
        val detailNote: String = "Deterministic local SQLite retrieval is active. Import a free quantized Gemma .litertlm model on a 6 GB+ RAM device to enable on-device inference via LiteRT-LM.",
    )

    fun isLiteRtLmPresent(): Boolean = true

    fun isMediaPipeGenAiPresent(): Boolean = false

    fun setBackendMode(modeKey: String) {
        val next = LlmBackendMode.fromKey(modeKey)
        if (preferredBackendMode != next) {
            preferredBackendMode = next
            unloadOnWorkerNonBlocking()
        }
    }

    fun getBackendMode(): LlmBackendMode = preferredBackendMode

    fun canEnableLocalLlm(
        totalRamMb: Long,
        freeStorageMb: Long,
        hasModelFile: Boolean,
        runtimePresent: Boolean,
    ): Boolean {
        return hasModelFile &&
            runtimePresent &&
            totalRamMb >= MIN_RECOMMENDED_RAM_MB &&
            freeStorageMb >= 256L
    }

    fun inspectStatus(context: Context): LocalModelStatus {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val availMb = memInfo.availMem / (1024L * 1024L)
        val lowMem = totalMb in 1 until MIN_RECOMMENDED_RAM_MB

        val freeStorageMb = runCatching {
            val st = StatFs(context.filesDir.absolutePath)
            (st.availableBlocksLong * st.blockSizeLong) / (1024L * 1024L)
        }.getOrDefault(0L)
        val enoughStorage = freeStorageMb == 0L || freeStorageMb >= MIN_FREE_STORAGE_MB

        val dir = File(context.filesDir, MODEL_DIR)
        val modelFile = dir.listFiles()?.firstOrNull { f ->
            f.isFile && f.extension.lowercase() in ALLOWED_EXTENSIONS && f.length() > 1024L
        }

        if (modelFile == null) {
            return LocalModelStatus(
                totalRamMb = totalMb,
                availableRamMb = availMb,
                freeStorageMb = freeStorageMb,
                isLowMemoryDevice = lowMem,
                hasEnoughStorage = enoughStorage,
                runtimeAvailable = false,
                engineLoaded = false,
                backendLabel = activeBackendLabel,
                backendMode = preferredBackendMode.key,
                engineLabel = "Offline Study Assistant (SQLite RAG)",
                detailNote = buildString {
                    append("LiteRT-LM 0.20.0 (${preferredBackendMode.label}) • Zero API keys • Zero INTERNET permission. ")
                    if (lowMem) {
                        append("Device RAM (${totalMb} MB) is below the 6 GB recommended threshold for local Gemma; deterministic SQLite RAG keeps the app fast & crash-free.")
                    } else if (!enoughStorage) {
                        append("Low free storage (${freeStorageMb} MB); free at least 1.5 GB before importing a quantized Gemma .litertlm model.")
                    } else {
                        append("No local Gemma .litertlm model imported yet. Import a free quantized model from Hugging Face litert-community to enable real on-device inference.")
                    }
                },
            )
        }

        val sizeMb = modelFile.length() / (1024L * 1024L)
        val (hashPrefix, isFullHash) = computeSha256Fingerprint(modelFile)
        val hashDesc = if (isFullHash) {
            "SHA-256 $hashPrefix (full file)"
        } else {
            "Partial SHA-256 $hashPrefix (first 2 MB + file size)"
        }
        val ext = modelFile.extension.lowercase()
        val isSupportedFormat = ext == "litertlm"
        val ready = isSupportedFormat && canEnableLocalLlm(totalMb, freeStorageMb, true, isLiteRtLmPresent())
        val loaded = ready && activeModelPath == modelFile.absolutePath && activeEngine != null && !activeEngineClosed

        val label = when {
            loaded -> "On-Device Gemma Active • LiteRT-LM ($activeBackendLabel)"
            ready -> "Gemma Ready • ${preferredBackendMode.label}"
            lowMem -> "RAM < 6 GB • SQLite RAG Fallback"
            !isSupportedFormat -> "Unsupported Format • SQLite RAG"
            else -> "Model Staged • SQLite RAG Active"
        }
        val note = when {
            loaded -> "Running real on-device Google Gemma (${modelFile.name}, ${sizeMb} MB, $hashDesc) via LiteRT-LM $activeBackendLabel backend (cache enabled). Zero cloud calls."
            ready -> "Validated ${modelFile.name} (${sizeMb} MB, $hashDesc). Mode: ${preferredBackendMode.label}. Initializes lazily on dedicated worker thread."
            lowMem -> "Staged ${modelFile.name} (${sizeMb} MB, $hashDesc), but device RAM (${totalMb} MB) < 6 GB minimum. Using deterministic SQLite RAG to prevent OOM crashes."
            !isSupportedFormat -> "Staged ${modelFile.name} (${sizeMb} MB, $hashDesc). Only .litertlm files execute on LiteRT-LM 0.20.0; .task/.gguf/.bin fall back to SQLite RAG."
            else -> "Staged ${modelFile.name} (${sizeMb} MB, $hashDesc). Insufficient free storage (${freeStorageMb} MB) to initialize safely; using deterministic SQLite RAG."
        }

        return LocalModelStatus(
            modelFileName = modelFile.name,
            modelSizeBytes = modelFile.length(),
            sha256Prefix = hashPrefix,
            hashIsFullFile = isFullHash,
            hashLabel = hashDesc,
            totalRamMb = totalMb,
            availableRamMb = availMb,
            freeStorageMb = freeStorageMb,
            isLowMemoryDevice = lowMem,
            hasEnoughStorage = enoughStorage,
            runtimeAvailable = ready,
            engineLoaded = loaded,
            backendLabel = activeBackendLabel,
            backendMode = preferredBackendMode.key,
            engineLabel = label,
            detailNote = note,
        )
    }

    fun cancelImport() {
        cancelImportFlag.set(true)
    }

    /**
     * Cancels any in-flight native inference immediately (safe to call from any thread).
     */
    fun cancelActiveGeneration() {
        synchronized(conversationLock) {
            val conv = activeConversationRef
            if (conv != null && !activeConversationClosed.get()) {
                runCatching { conv.cancelProcess() }
            }
        }
    }

    suspend fun importLocalModel(
        context: Context,
        uri: Uri,
        onProgress: (Float) -> Unit = {},
    ): Result<LocalModelStatus> = withContext(Dispatchers.IO) {
        runCatching {
            cancelImportFlag.set(false)
            val displayName = resolveName(context, uri)
            val ext = displayName.substringAfterLast('.', "").lowercase()
            require(ext in ALLOWED_EXTENSIONS) {
                "Unsupported model format '.$ext'. Select a .litertlm open-weights Gemma model file."
            }

            val freeBytes = runCatching {
                val st = StatFs(context.filesDir.absolutePath)
                st.availableBlocksLong * st.blockSizeLong
            }.getOrDefault(Long.MAX_VALUE)
            val declaredSize = resolveSize(context, uri)
            if (declaredSize > 0L && freeBytes < declaredSize + 100L * 1024L * 1024L) {
                error("Insufficient storage: need ~${declaredSize / (1024 * 1024) + 100} MB free.")
            }

            val dir = File(context.filesDir, MODEL_DIR)
            if (!dir.exists()) dir.mkdirs()

            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
            val tmpFile = File(dir, "$safeName.tmp")
            val target = File(dir, safeName)
            runCatching { tmpFile.delete() }
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmpFile.outputStream().use { output ->
                        val buf = ByteArray(65536)
                        var copied = 0L
                        while (true) {
                            if (cancelImportFlag.get()) {
                                error("Model import cancelled by user.")
                            }
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            copied += n
                            if (declaredSize > 0L) {
                                onProgress((copied.toFloat() / declaredSize.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                } ?: error("Could not read the selected model file.")

                require(tmpFile.length() > 1024L) {
                    "Selected file is too small to be a valid quantized Gemma .litertlm model."
                }
                // Only unload & remove previously working model AFTER the new file is fully staged and validated.
                unloadModel()
                dir.listFiles()?.forEach { f ->
                    if (f.absolutePath != tmpFile.absolutePath) runCatching { f.delete() }
                }
                if (!tmpFile.renameTo(target)) {
                    tmpFile.copyTo(target, overwrite = true)
                    runCatching { tmpFile.delete() }
                }
            } catch (t: Throwable) {
                runCatching { tmpFile.delete() }
                throw t
            }
            onProgress(1f)
            inspectStatus(context)
        }
    }

    /**
     * Safely cancels any active conversation and closes the active `Engine` on the
     * dedicated `litertlm-worker` thread (each handle closed at most once).
     */
    suspend fun unloadModel() = withContext(llmDispatcher) {
        cancelAndCloseActiveConversationOnce()
        closeActiveEngineOnce()
    }

    /**
     * Non-blocking lifecycle teardown safe to invoke directly from `ViewModel.onCleared()`
     * without touching `viewModelScope`.
     */
    fun unloadOnWorkerNonBlocking() {
        cancelActiveGeneration()
        runCatching {
            llmExecutor.execute {
                cancelAndCloseActiveConversationOnce()
                closeActiveEngineOnce()
            }
        }
    }

    fun deleteLocalModel(context: Context): LocalModelStatus {
        unloadOnWorkerNonBlocking()
        val dir = File(context.filesDir, MODEL_DIR)
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        return inspectStatus(context)
    }

    /**
     * Executes a single grounded prompt against the real LiteRT-LM `Engine` & `Conversation`
     * on the dedicated single-thread worker. Always calls `cancelProcess()` if interrupted and
     * closes `Conversation` strictly before `Engine` (each at most once).
     */
    suspend fun generateGroundedResponse(
        context: Context,
        prompt: String,
        systemInstruction: String = DEFAULT_SYSTEM_PROMPT,
        temperature: Double = 0.35,
        backendModeOverride: LlmBackendMode? = null,
    ): String? = withContext(llmDispatcher) {
        val status = inspectStatus(context)
        if (!status.runtimeAvailable || status.modelFileName == null) return@withContext null
        val modelFile = File(context.filesDir, "$MODEL_DIR/${status.modelFileName}")
        if (!modelFile.exists() || !modelFile.extension.equals("litertlm", ignoreCase = true)) {
            return@withContext null
        }

        val mode = backendModeOverride ?: preferredBackendMode
        val engine = getOrCreateEngineOnWorker(context.applicationContext, modelFile, mode)
            ?: return@withContext null

        var conversation: Conversation? = null
        try {
            val convConfig = ConversationConfig(
                systemInstruction = Contents.of(systemInstruction),
                samplerConfig = SamplerConfig(
                    topK = 16,
                    topP = 0.90,
                    temperature = temperature.coerceIn(0.0, 1.2),
                ),
            )
            conversation = engine.createConversation(convConfig)
            synchronized(conversationLock) {
                activeConversationRef = conversation
                activeConversationClosed.set(false)
            }
            val reply = conversation.sendMessage(prompt)
            extractMessageText(reply).takeIf { it.isNotBlank() }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            synchronized(conversationLock) {
                if (conversation != null && conversation === activeConversationRef && !activeConversationClosed.get()) {
                    runCatching { conversation.cancelProcess() }
                }
            }
            throw ce
        } catch (_: Throwable) {
            synchronized(conversationLock) {
                if (conversation != null && conversation === activeConversationRef && !activeConversationClosed.get()) {
                    runCatching { conversation.cancelProcess() }
                }
            }
            null
        } finally {
            closeConversationOnce(conversation)
        }
    }

    /**
     * Streaming variant returning token chunks via Kotlin Flow backed by LiteRT-LM's
     * `sendMessageAsync(...)` on the dedicated single-thread worker.
     */
    fun streamGroundedResponse(
        context: Context,
        prompt: String,
        systemInstruction: String = DEFAULT_SYSTEM_PROMPT,
        temperature: Double = 0.35,
        backendModeOverride: LlmBackendMode? = null,
    ): Flow<String> = flow {
        val status = inspectStatus(context)
        if (!status.runtimeAvailable || status.modelFileName == null) return@flow
        val modelFile = File(context.filesDir, "$MODEL_DIR/${status.modelFileName}")
        if (!modelFile.exists() || !modelFile.extension.equals("litertlm", ignoreCase = true)) return@flow

        val mode = backendModeOverride ?: preferredBackendMode
        val engine = getOrCreateEngineOnWorker(context.applicationContext, modelFile, mode) ?: return@flow
        var conversation: Conversation? = null
        try {
            val convConfig = ConversationConfig(
                systemInstruction = Contents.of(systemInstruction),
                samplerConfig = SamplerConfig(
                    topK = 16,
                    topP = 0.90,
                    temperature = temperature.coerceIn(0.0, 1.2),
                ),
            )
            conversation = engine.createConversation(convConfig)
            synchronized(conversationLock) {
                activeConversationRef = conversation
                activeConversationClosed.set(false)
            }
            conversation.sendMessageAsync(prompt).collect { chunk ->
                val text = extractMessageText(chunk)
                if (text.isNotEmpty()) emit(text)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            synchronized(conversationLock) {
                if (conversation != null && conversation === activeConversationRef && !activeConversationClosed.get()) {
                    runCatching { conversation.cancelProcess() }
                }
            }
            throw ce
        } catch (_: Throwable) {
            synchronized(conversationLock) {
                if (conversation != null && conversation === activeConversationRef && !activeConversationClosed.get()) {
                    runCatching { conversation.cancelProcess() }
                }
            }
        } finally {
            closeConversationOnce(conversation)
        }
    }.flowOn(llmDispatcher)

    private fun getOrCreateEngineOnWorker(
        appContext: Context,
        modelFile: File,
        mode: LlmBackendMode,
    ): Engine? {
        val existing = activeEngine
        if (
            existing != null &&
            !activeEngineClosed &&
            activeModelPath == modelFile.absolutePath &&
            activeBackendModeKey == mode.key &&
            existing.isInitialized()
        ) {
            return existing
        }
        cancelAndCloseActiveConversationOnce()
        closeActiveEngineOnce()

        val cachePath = File(appContext.cacheDir, "litertlm_cache").apply { mkdirs() }.path
        val initialized = when (mode) {
            LlmBackendMode.CPU_ONLY -> tryInitEngineNoCloseOnFailure(modelFile, cachePath, Backend.CPU(), "CPU", mode.key)
            LlmBackendMode.GPU_ONLY -> tryInitEngineNoCloseOnFailure(modelFile, cachePath, Backend.GPU(), "GPU", mode.key)
            LlmBackendMode.AUTO_GPU_FALLBACK -> {
                // Attempt GPU first; if Engine.initialize() throws, do NOT close the failed GPU engine!
                tryInitEngineNoCloseOnFailure(modelFile, cachePath, Backend.GPU(), "GPU", mode.key)
                    ?: tryInitEngineNoCloseOnFailure(modelFile, cachePath, Backend.CPU(), "CPU (GPU fallback)", mode.key)
            }
        }
        return initialized
    }

    /**
     * Initializes an `Engine` with `cacheDir` for fast repeat model loading.
     * Deliberately does NOT call `close()` if `Engine.initialize()` throws, because
     * LiteRT-LM native handles can crash when closing an uninitialized/failed GPU engine.
     */
    private fun tryInitEngineNoCloseOnFailure(
        modelFile: File,
        cachePath: String,
        backend: Backend,
        label: String,
        modeKey: String,
    ): Engine? {
        return try {
            val config = EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = backend,
                maxNumTokens = DEFAULT_MAX_NUM_TOKENS,
                cacheDir = cachePath,
            )
            val candidate = Engine(config)
            candidate.initialize()
            activeEngine = candidate
            activeEngineClosed = false
            activeModelPath = modelFile.absolutePath
            activeBackendLabel = label
            activeBackendModeKey = modeKey
            candidate
        } catch (_: Throwable) {
            // Do NOT call candidate.close() on a failed/uninitialized engine.
            activeEngine = null
            activeEngineClosed = true
            activeModelPath = null
            null
        }
    }

    private fun closeConversationOnce(conv: Conversation?) {
        if (conv == null) return
        val shouldClose = synchronized(conversationLock) {
            if (conv === activeConversationRef) {
                if (activeConversationClosed.compareAndSet(false, true)) {
                    activeConversationRef = null
                    true
                } else {
                    false
                }
            } else {
                true
            }
        }
        if (shouldClose) {
            runCatching { conv.close() }
        }
    }

    private fun cancelAndCloseActiveConversationOnce() {
        val convToClose = synchronized(conversationLock) {
            val conv = activeConversationRef ?: return@synchronized null
            if (activeConversationClosed.compareAndSet(false, true)) {
                activeConversationRef = null
                runCatching { conv.cancelProcess() }
                conv
            } else {
                null
            }
        }
        if (convToClose != null) {
            runCatching { convToClose.close() }
        }
    }

    private fun closeActiveEngineOnce() {
        val engine = activeEngine
        if (engine != null && !activeEngineClosed) {
            activeEngineClosed = true
            activeEngine = null
            activeModelPath = null
            runCatching { engine.close() }
        }
    }

    private fun extractMessageText(message: Message): String {
        return message.contents.contents
            .filterIsInstance<Content.Text>()
            .joinToString(separator = "") { it.text }
            .trim()
    }

    /**
     * Constructs a strictly grounded context prompt containing exact SQLite statistics
     * so an attached local Gemma model can never invent prediction probabilities.
     */
    fun buildGroundedContextPrompt(
        query: String,
        examLabel: String,
        run: PredictionRunEntity?,
        topChapters: List<ChapterPredictionEntity>,
        topTopics: List<TopicPredictionEntity>,
        ragSummary: String = "",
        weakChaptersSummary: String = "",
    ): String = buildString {
        appendLine("You are an offline study assistant for $examLabel.")
        appendLine("RULES: Use ONLY the SQLite facts below. Never invent probabilities or claim exact future questions can be known.")
        appendLine("Model: ${run?.selectedModel ?: "N/A"} | Papers: ${run?.paperCountUsed ?: 0} | Years: ${run?.yearRangeLabel ?: "None"}")
        if (ragSummary.isNotBlank()) {
            appendLine("SQLite RAG Retrieval Summary:")
            appendLine(ragSummary.take(1200))
        }
        if (weakChaptersSummary.isNotBlank()) {
            appendLine("CBT Mock Weak Chapters (high predicted yield × low accuracy):")
            appendLine(weakChaptersSummary.take(800))
        }
        appendLine("Top Chapters:")
        topChapters.take(6).forEach {
            appendLine("- ${it.chapterName} (${it.subject}): expected ${it.expectedRangeLabel} Qs, ${it.totalOccurrences} historical Qs, trend ${it.trendLabel}")
        }
        appendLine("Top Topics:")
        topTopics.take(8).forEach {
            appendLine("- ${it.topicName}: ${(it.appearanceProbability * 100).roundToInt()}% (90% CI ${(it.lowerCi * 100).roundToInt()}-${(it.upperCi * 100).roundToInt()}%), ${it.confidenceLabel}")
        }
        appendLine("User question: $query")
        appendLine("Respond concisely with actionable study guidance grounded strictly in the data above.")
    }

    private const val FULL_HASH_MAX_BYTES = 100L * 1024L * 1024L // 100 MB
    private const val PARTIAL_HASH_BYTES = 2L * 1024L * 1024L // first 2 MB

    private fun computeSha256Fingerprint(file: File): Pair<String, Boolean> = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        val fullFile = file.length() <= FULL_HASH_MAX_BYTES
        var readTotal = 0L
        file.inputStream().use { ins ->
            while (fullFile || readTotal < PARTIAL_HASH_BYTES) {
                val r = ins.read(buf)
                if (r <= 0) break
                val toHash = if (!fullFile && readTotal + r > PARTIAL_HASH_BYTES) {
                    (PARTIAL_HASH_BYTES - readTotal).toInt()
                } else r
                digest.update(buf, 0, toHash)
                readTotal += toHash
            }
        }
        if (!fullFile) {
            digest.update(file.length().toString().toByteArray())
        }
        digest.digest().joinToString("") { "%02x".format(it) }.take(12) to fullFile
    }.getOrDefault("unavailable" to false)

    private fun resolveName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "local_model.litertlm"
    }.getOrDefault("local_model.litertlm")

    private fun resolveSize(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)
}
