package io.github.adityamouryahub.pocketbench.run

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.adityamouryahub.pocketbench.BuildConfig
import io.github.adityamouryahub.pocketbench.PocketBenchApp
import io.github.adityamouryahub.pocketbench.core.Clock
import io.github.adityamouryahub.pocketbench.core.EndStatus
import io.github.adityamouryahub.pocketbench.core.ForegroundTracker
import io.github.adityamouryahub.pocketbench.core.Record
import io.github.adityamouryahub.pocketbench.core.RunCoordinator
import io.github.adityamouryahub.pocketbench.core.RunState
import io.github.adityamouryahub.pocketbench.core.SessionReader
import io.github.adityamouryahub.pocketbench.core.SessionWriter
import io.github.adityamouryahub.pocketbench.core.TestPlan
import io.github.adityamouryahub.pocketbench.device.Check
import io.github.adityamouryahub.pocketbench.engine.CatalogModel
import io.github.adityamouryahub.pocketbench.ui.Actions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class ModelRow(val model: CatalogModel, val downloaded: Boolean, val downloading: Boolean = false, val progress: Float? = null)

sealed interface Screen {
    data object Home : Screen

    data object Running : Screen

    data class Result(val file: File, val records: List<Record>) : Screen
}

data class UiState(
    val screen: Screen = Screen.Home,
    /** Null until the engine is ready. */
    val models: List<ModelRow>? = null,
    val selectedModel: String? = null,
    val plan: TestPlan = TestPlan.BASELINE,
    val checks: List<Check> = emptyList(),
    val sessions: List<StoredSession> = emptyList(),
    val run: RunState? = null,
    val message: String? = null,
)

class BenchViewModel(application: Application) : AndroidViewModel(application), Actions {
    private val app = application as PocketBenchApp
    private val saved = application.getSharedPreferences("models", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = state.asStateFlow()
    val foreground = ForegroundTracker()
    private var runJob: Job? = null
    private var downloadJob: Job? = null
    private val starting: Job

    init {
        starting =
            viewModelScope.launch {
                guarded("The engine could not start") {
                    withContext(Dispatchers.IO) { app.sessions.closeInterrupted() }
                    app.engine.initialize()
                    (CatalogModel.BUILT_IN + customModels()).forEach { app.engine.register(it) }
                    refreshModels()
                }
                refresh()
            }
    }

    override fun select(modelId: String) {
        state.update { it.copy(selectedModel = modelId) }
        refresh()
    }

    override fun choose(plan: TestPlan) = state.update { it.copy(plan = plan) }

    override fun dismissMessage() = state.update { it.copy(message = null) }

    override fun goHome() {
        state.update { it.copy(screen = Screen.Home, run = null) }
        refresh()
    }

    /** Re-reads checks and past sessions. Cheap enough to call whenever the home screen shows. */
    fun refresh() {
        viewModelScope.launch {
            val bytes = state.value.selectedModel?.let { id -> runCatching { app.engine.localFile(id)?.length() }.getOrNull() }
            val checks = withContext(Dispatchers.IO) { app.probe.checks(bytes) }
            val sessions = withContext(Dispatchers.IO) { app.sessions.list() }
            state.update { it.copy(checks = checks, sessions = sessions) }
        }
    }

    override fun addModel(url: String) {
        val model =
            CatalogModel.fromUrl(url) ?: run {
                state.update { it.copy(message = "That is not a direct https link to a .gguf file.") }
                return
            }
        viewModelScope.launch {
            guarded("The model could not be added") {
                app.engine.register(model)
                saved.edit().putStringSet(CUSTOM, saved.getStringSet(CUSTOM, emptySet()).orEmpty() + model.url).apply()
                refreshModels()
                select(model.id)
            }
        }
    }

    override fun download(modelId: String) {
        if (downloadJob?.isActive == true) {
            state.update { it.copy(message = "Another model is still downloading.") }
            return
        }
        downloadJob = viewModelScope.launch { guarded("The download failed") { fetch(modelId) } }
    }

    override fun cancelDownload() {
        downloadJob?.cancel()
    }

    override fun start(override: Boolean) {
        val current = state.value
        val model = current.models?.firstOrNull { it.model.id == current.selectedModel && it.downloaded } ?: return
        val allow = if (override) current.checks.filter { it.blocking }.map { it.condition.name }.toSet() else emptySet()
        val name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        launchRun(RunRequest(current.plan, model.model.id, "$name-${current.plan.id}", allow))
    }

    /** Entry point for `pocketbench run`. Every outcome ends up in the session file, where it looks. */
    fun startFromAdb(request: RunRequest) = launchRun(request)

    override fun deleteModel(modelId: String) {
        viewModelScope.launch {
            guarded("The model could not be removed") { app.engine.delete(modelId) }
            guarded("The model list could not be read") { refreshModels() }
            refresh()
        }
    }

    override fun deleteSession(file: File) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { file.delete() }
            goHome()
        }
    }

    override fun stop() {
        runJob?.cancel()
    }

    override fun open(session: StoredSession) {
        viewModelScope.launch { show(session.file) }
    }

    private fun launchRun(request: RunRequest) {
        if (runJob?.isActive == true) return
        state.update { it.copy(screen = Screen.Running, run = RunState.Preparing("Starting the engine")) }
        runJob =
            viewModelScope.launch {
                val file = app.sessions.fileFor(request.sessionId)
                try {
                    starting.join()
                    execute(request, file)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    state.update { it.copy(message = error.message ?: "The run failed") }
                } finally {
                    // The scope is still alive after stop(), which cancels only this job.
                    viewModelScope.launch { if (file.isFile) show(file) else goHome() }
                }
            }
    }

    private suspend fun execute(request: RunRequest, file: File) {
        if (file.exists()) throw IllegalStateException("A session named ${request.sessionId} already exists")
        val model = state.value.models?.firstOrNull { it.model.id == request.modelId }
        val checks = withContext(Dispatchers.IO) { app.probe.checks(app.engine.localFile(request.modelId)?.length()) }
        val header =
            Record.Header(
                sessionId = request.sessionId,
                createdAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                appVersion = BuildConfig.VERSION_NAME,
                sdkVersion = BuildConfig.SDK_VERSION,
                planId = request.plan.id,
                planVersion = request.plan.version,
                device = app.probe.info(),
                conditions = checks.map { it.condition },
            )
        val refusal =
            when {
                model == null -> "Unknown model ${request.modelId}"
                else ->
                    checks.filter { it.blocking && !it.condition.ok && it.condition.name !in request.allow }
                        .takeIf { it.isNotEmpty() }
                        ?.joinToString("; ", prefix = "Checks failed: ") { "${it.condition.name} (${it.condition.value})" }
            }
        if (refusal != null) return refuse(file, header, refusal)
        checkNotNull(model)
        if (!model.downloaded) {
            state.update { it.copy(run = RunState.Preparing("Downloading the model")) }
            try {
                fetch(model.model.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return refuse(file, header, "The download failed: ${error.message ?: error.javaClass.simpleName}")
            }
        }
        // Off the main thread, so that drawing the screen cannot delay a timestamp.
        withContext(Dispatchers.Default) {
            SessionWriter(file).use { writer ->
                RunCoordinator(
                    engine = app.engine,
                    sink = writer,
                    clock = Clock.System,
                    thermal = app.probe,
                    sampler = app.probe::sample,
                    foreground = foreground,
                    samplerContext = Dispatchers.IO,
                    onState = { run -> state.update { it.copy(run = run) } },
                ).run(request.plan, model.model.spec, header)
            }
        }
    }

    /** A run that cannot start still leaves a file, because that is where `pocketbench run` looks. */
    private suspend fun refuse(file: File, header: Record.Header, reason: String) =
        withContext(Dispatchers.IO) {
            SessionWriter(file).use {
                it.append(header)
                it.append(Record.End(Clock.System.nanos(), EndStatus.REFUSED, 0, 0, reason))
            }
        }

    private suspend fun show(file: File) {
        val records = withContext(Dispatchers.IO) { SessionReader.read(file) }
        state.update { it.copy(screen = Screen.Result(file, records), run = null) }
    }

    private suspend fun fetch(modelId: String) {
        try {
            val model = checkNotNull(state.value.models?.firstOrNull { it.model.id == modelId }).model
            app.engine.download(model).collect { progress -> updateRow(modelId) { it.copy(downloading = true, progress = progress) } }
        } finally {
            withContext(NonCancellable) { refreshModels() }
        }
    }

    private suspend fun refreshModels() {
        val rows = (CatalogModel.BUILT_IN + customModels()).distinctBy { it.id }.map { ModelRow(it, app.engine.localFile(it.id) != null) }
        state.update { current ->
            current.copy(models = rows, selectedModel = current.selectedModel ?: (rows.firstOrNull { it.downloaded } ?: rows.first()).model.id)
        }
    }

    private fun updateRow(id: String, change: (ModelRow) -> ModelRow) =
        state.update { current -> current.copy(models = current.models?.map { if (it.model.id == id) change(it) else it }) }

    private fun customModels() = saved.getStringSet(CUSTOM, emptySet()).orEmpty().sorted().mapNotNull(CatalogModel::fromUrl)

    private suspend fun guarded(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            state.update { it.copy(message = "$what: ${error.message ?: error.javaClass.simpleName}") }
        }
    }

    private companion object {
        const val CUSTOM = "custom_urls"
    }
}
