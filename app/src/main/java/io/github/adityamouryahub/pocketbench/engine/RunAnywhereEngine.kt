@file:Suppress("DEPRECATION")

package io.github.adityamouryahub.pocketbench.engine

import ai.runanywhere.proto.v1.InferenceFramework
import ai.runanywhere.proto.v1.LLMStreamEventKind
import ai.runanywhere.proto.v1.ModelCategory
import ai.runanywhere.proto.v1.SDKEnvironment
import android.content.Context
import com.runanywhere.sdk.foundation.errors.SDKException
import com.runanywhere.sdk.llm.llamacpp.LlamaCPP
import com.runanywhere.sdk.public.RunAnywhere
import com.runanywhere.sdk.public.api.DownloadEvent
import com.runanywhere.sdk.public.api.LoadOptions
import com.runanywhere.sdk.public.api.ModelRegistration
import com.runanywhere.sdk.public.api.models
import com.runanywhere.sdk.public.extensions.generateStream
import com.runanywhere.sdk.public.types.RALLMGenerationOptions
import io.github.adityamouryahub.pocketbench.core.Clock
import io.github.adityamouryahub.pocketbench.core.EngineEvent
import io.github.adityamouryahub.pocketbench.core.GenRequest
import io.github.adityamouryahub.pocketbench.core.InferenceEngine
import io.github.adityamouryahub.pocketbench.core.LoadOutcome
import io.github.adityamouryahub.pocketbench.core.ModelIdentity
import io.github.adityamouryahub.pocketbench.core.ModelSpec
import io.github.adityamouryahub.pocketbench.core.ReleaseCount
import io.github.adityamouryahub.pocketbench.core.Usage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * The only class that knows about RunAnywhere.
 *
 * It uses the SDK's older `RunAnywhere.generateStream` on purpose. The newer
 * `RunAnywhere.llm.generateStream` returns a trimmed result that does not say whether token counts
 * were measured or estimated, and a speed built on estimated counts is worthless.
 */
class RunAnywhereEngine(private val context: Context, private val clock: Clock) : InferenceEngine {
    /**
     * True of 0.20.27, which clears its cache before each generation and stops after the last token.
     * Later versions keep the prompt cached and run one more step to restore it: this becomes 1 there,
     * and `cached_input_tokens` appears in the usage record. See docs/METHOD.md before upgrading.
     */
    override val tailSteps = 0

    private val setup = Mutex()
    private var ready = false
    private val loadedBefore = mutableSetOf<String>()
    private val hashes = context.getSharedPreferences("model_hashes", Context.MODE_PRIVATE)

    /** Safe to call repeatedly. Registers the backend before initializing, as the SDK requires. */
    suspend fun initialize() =
        setup.withLock {
            if (ready) return@withLock
            withContext(Dispatchers.IO) {
                LlamaCPP.register()
                RunAnywhere.initialize(context = context, environment = SDKEnvironment.SDK_ENVIRONMENT_DEVELOPMENT)
            }
            ready = true
        }

    suspend fun register(model: CatalogModel, sizeBytes: Long? = null) {
        initialize()
        RunAnywhere.models.register(
            ModelRegistration.url(
                name = model.name,
                url = model.url,
                framework = InferenceFramework.INFERENCE_FRAMEWORK_LLAMA_CPP,
                category = ModelCategory.MODEL_CATEGORY_LANGUAGE,
                id = model.id,
                downloadBytes = sizeBytes,
            ),
        )
    }

    /** The file on disk, or null when the model has not been downloaded. */
    suspend fun localFile(id: String): File? {
        initialize()
        val path = RunAnywhere.models.get(id)?.local_path?.takeIf { it.isNotEmpty() } ?: return null
        val file = File(path.removePrefix("file://"))
        if (file.isFile) return file
        return file.walkTopDown().filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }.maxByOrNull { it.length() }
    }

    /** Emits progress from 0 to 1, or null while the total is unknown. Throws when the download fails. */
    fun download(model: CatalogModel): Flow<Float?> =
        flow {
            initialize()
            emit(null)
            val size = withContext(Dispatchers.IO) { RemoteFile.size(model.url) }
            val free = context.filesDir.usableSpace
            if (free < size + STORAGE_RESERVE) {
                throw IOException("It needs ${size / 1_000_000} MB, but only ${free / 1_000_000} MB are free.")
            }
            register(model, size)
            RunAnywhere.models.download(model.id).collect { event ->
                when (event) {
                    is DownloadEvent.Progress ->
                        emit(event.fraction ?: event.bytesTotal.takeIf { it > 0 }?.let { event.bytesDone.toFloat() / it })
                    is DownloadEvent.Failed -> throw event.error
                    is DownloadEvent.Completed -> emit(1f)
                    else -> Unit
                }
            }
        }

    suspend fun delete(id: String) = RunAnywhere.models.delete(id)

    override suspend fun identify(model: ModelSpec): ModelIdentity {
        // Also the moment to make sure nothing else is resident, outside the timed load.
        initialize()
        unload()
        val file = localFile(model.id) ?: return ModelIdentity(sha256 = null, sizeBytes = null)
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        val hash = hashes.getString(key, null) ?: withContext(Dispatchers.IO) { sha256(file) }.also { hashes.edit().putString(key, it).apply() }
        return ModelIdentity(hash, file.length())
    }

    override suspend fun load(model: ModelSpec, contextLength: Int): LoadOutcome {
        val loaded =
            RunAnywhere.models.load(
                model.id,
                LoadOptions(contextLength = contextLength, forceReload = true),
            )
        return LoadOutcome(
            backend = loaded.actualBackend.name.removePrefix("INFERENCE_FRAMEWORK_").lowercase(),
            firstInProcess = loadedBefore.add(model.id),
        )
    }

    override fun generate(request: GenRequest): Flow<EngineEvent> =
        flow {
            val options =
                RALLMGenerationOptions(
                    max_output_tokens = request.maxOutputTokens,
                    temperature = 0f,
                )
            RunAnywhere.generateStream(request.prompt, options).collect { event ->
                val now = clock.nanos()
                when (event.event_kind) {
                    LLMStreamEventKind.LLM_STREAM_EVENT_KIND_TOKEN,
                    LLMStreamEventKind.LLM_STREAM_EVENT_KIND_THINKING,
                    ->
                        if (event.token.isNotEmpty()) {
                            val reasoning = event.event_kind == LLMStreamEventKind.LLM_STREAM_EVENT_KIND_THINKING
                            emit(EngineEvent.Text(now, event.token.length, reasoning))
                        }
                    LLMStreamEventKind.LLM_STREAM_EVENT_KIND_COMPLETED -> {
                        val usage = event.result?.usage
                        emit(
                            if (usage == null) {
                                EngineEvent.Failed(now, "no_usage")
                            } else {
                                // This version counts text releases and calls them tokens.
                                val decoded = ReleaseCount.tokens(request.maxOutputTokens, usage.output_tokens)
                                EngineEvent.Done(
                                    now,
                                    Usage(
                                        inputTokens = usage.input_tokens,
                                        cachedTokens = null,
                                        outputTokens = decoded ?: usage.output_tokens,
                                        reportedTokens = usage.output_tokens,
                                        sdkTokensPerSecond = usage.decode_tokens_per_second.takeIf { it > 0 },
                                        sdkTtftMs = usage.ttft_ms.takeIf { it > 0 },
                                        countProblem =
                                            when {
                                                usage.counts_estimated -> "estimated_counts"
                                                decoded == null -> "uncertain_count"
                                                else -> null
                                            },
                                    ),
                                )
                            },
                        )
                    }
                    LLMStreamEventKind.LLM_STREAM_EVENT_KIND_ERROR ->
                        emit(EngineEvent.Failed(now, event.error?.code?.name?.lowercase() ?: "engine_error"))
                    else -> Unit
                }
            }
        }

    override suspend fun unload() {
        try {
            RunAnywhere.models.unloadAll(ModelCategory.MODEL_CATEGORY_LANGUAGE)
        } catch (_: SDKException) {
            // Thrown when nothing is loaded, which is the state this call is meant to reach.
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val STORAGE_RESERVE = 300_000_000L
    }
}
