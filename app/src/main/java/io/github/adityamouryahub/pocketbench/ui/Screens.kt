package io.github.adityamouryahub.pocketbench.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.adityamouryahub.pocketbench.BuildConfig
import io.github.adityamouryahub.pocketbench.core.Record
import io.github.adityamouryahub.pocketbench.core.RunState
import io.github.adityamouryahub.pocketbench.core.Summary
import io.github.adityamouryahub.pocketbench.core.TestPlan
import io.github.adityamouryahub.pocketbench.device.Check
import io.github.adityamouryahub.pocketbench.run.ModelRow
import io.github.adityamouryahub.pocketbench.run.Screen
import io.github.adityamouryahub.pocketbench.run.StoredSession
import io.github.adityamouryahub.pocketbench.run.UiState
import java.io.File

/** What the screens can ask for. The view model implements it; tests and previews need not. */
interface Actions {
    fun select(modelId: String)

    fun choose(plan: TestPlan)

    fun addModel(url: String)

    fun download(modelId: String)

    fun cancelDownload()

    fun deleteModel(modelId: String)

    fun start(override: Boolean)

    fun stop()

    fun open(session: StoredSession)

    fun deleteSession(file: File)

    fun goHome()

    fun dismissMessage()
}

@Composable
fun PocketBenchScreens(state: UiState, actions: Actions) {
    Scaffold { padding ->
        when (val screen = state.screen) {
            Screen.Home -> Home(state, actions, padding)
            Screen.Running -> Running(state.run, actions, padding)
            is Screen.Result -> Result(screen, actions, padding)
        }
    }
    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = actions::dismissMessage,
            confirmButton = { TextButton(onClick = actions::dismissMessage) { Text("OK") } },
            text = { Text(message, Modifier.testTag("message")) },
        )
    }
}

private val Gap = Arrangement.spacedBy(12.dp)

private fun PaddingValues.withMargin() =
    PaddingValues(start = 16.dp, end = 16.dp, top = calculateTopPadding() + 16.dp, bottom = calculateBottomPadding() + 24.dp)

/** For lists, which keep clear of the status bar themselves so that nothing scrolls beneath it. */
private fun PaddingValues.belowStatusBar() =
    PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = calculateBottomPadding() + 24.dp)

@Composable
private fun Title(text: String, below: String? = null) {
    Column(Modifier.padding(horizontal = 4.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        if (below != null) Quiet(below)
    }
}

@Composable
private fun Home(state: UiState, actions: Actions, padding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).testTag("home"), contentPadding = padding.belowStatusBar(), verticalArrangement = Gap) {
        item { Title("PocketBench", "Measures how fast a language model really runs on this phone.") }
        item { Models(state, actions) }
        item { Plans(state.plan, actions) }
        item { Checks(state.checks) }
        item { StartButton(state, actions) }
        if (state.sessions.isNotEmpty()) {
            item { Title("Past runs") }
            items(state.sessions, key = { it.file.name }) { session -> PastRun(session, actions) }
        }
    }
}

@Composable
private fun Models(state: UiState, actions: Actions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    Section("Model") {
        val rows = state.models
        if (rows == null) {
            Quiet("Starting the engine…")
            return@Section
        }
        Column(Modifier.selectableGroup()) {
            rows.forEach { row -> ModelChoice(row, row.model.id == state.selectedModel, actions) }
        }
        TextButton(onClick = { adding = true }) { Text("Add a model by link") }
    }
    if (adding) {
        var url by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a model") },
            text = {
                Column {
                    Text("Paste a direct link to a .gguf file, for example from Hugging Face.")
                    OutlinedTextField(url, { url = it }, label = { Text("Link") }, modifier = Modifier.padding(top = 12.dp).fillMaxWidth(), maxLines = 4)
                }
            },
            confirmButton = {
                TextButton(enabled = url.isNotBlank(), onClick = {
                    adding = false
                    actions.addModel(url)
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ModelChoice(row: ModelRow, selected: Boolean, actions: Actions) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(selected, role = Role.RadioButton) { actions.select(row.model.id) }
                    .testTag("model-${row.model.id}"),
        ) {
            RadioButton(selected, onClick = null)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(row.model.name, style = MaterialTheme.typography.bodyLarge)
                val size = row.model.approxMegabytes?.let { ", about $it MB" }.orEmpty()
                Quiet(if (row.downloaded) "${row.model.spec.quantization}, on this phone" else "${row.model.spec.quantization}$size")
            }
            when {
                row.downloading -> TextButton(onClick = actions::cancelDownload) { Text("Cancel") }
                !row.downloaded -> TextButton(onClick = { actions.download(row.model.id) }) { Text("Download") }
                else -> TextButton(onClick = { actions.deleteModel(row.model.id) }) { Text("Remove") }
            }
        }
        if (row.downloading) {
            val progress = row.progress
            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Plans(chosen: TestPlan, actions: Actions) {
    Section("Test") {
        Column(Modifier.selectableGroup()) {
            TestPlan.ALL.forEach { plan ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(plan == chosen, role = Role.RadioButton) { actions.choose(plan) }
                            .testTag("plan-${plan.id}").padding(vertical = 6.dp),
                ) {
                    RadioButton(plan == chosen, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(plan.title(), style = MaterialTheme.typography.bodyLarge)
                        Quiet(plan.description())
                    }
                }
            }
        }
    }
}

@Composable
private fun Checks(checks: List<Check>) {
    if (checks.isEmpty()) return
    val open = checks.filterNot { it.condition.ok }
    Section("Before you start") {
        if (open.isEmpty()) {
            Quiet("The phone is ready.")
            return@Section
        }
        open.forEach { check ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(
                    if (check.blocking) "Needs attention: ${check.condition.value}" else "Optional: ${check.title.lowercase()}",
                    fontWeight = FontWeight.Medium,
                    color = if (check.blocking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Quiet(check.advice)
            }
        }
    }
}

@Composable
private fun StartButton(state: UiState, actions: Actions) {
    val downloaded = state.models?.firstOrNull { it.model.id == state.selectedModel }?.downloaded == true
    val blocked = state.checks.any { it.blocking && !it.condition.ok }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(
            onClick = { actions.start(override = false) },
            enabled = downloaded && !blocked,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("start"),
        ) { Text(if (downloaded) "Start ${state.plan.title().lowercase()}" else "Download the model first") }
        if (downloaded && blocked) {
            TextButton(onClick = { actions.start(override = true) }, modifier = Modifier.fillMaxWidth().testTag("start-anyway")) {
                Text("Start anyway and note it in the results")
            }
        }
    }
}

@Composable
private fun PastRun(session: StoredSession, actions: Actions) {
    Section(null, Modifier.clickable(onClickLabel = "Open results") { actions.open(session) }) {
        Text(session.modelName ?: "No model loaded", style = MaterialTheme.typography.bodyLarge)
        val plan = TestPlan.byId(session.header.planId)?.title() ?: session.header.planId
        Quiet("$plan, ${session.header.createdAt.asDate()}")
    }
}

@Composable
private fun Running(run: RunState?, actions: Actions, padding: PaddingValues) {
    var confirming by remember { mutableStateOf(false) }
    val speeds = remember { mutableStateListOf<Double>() }
    val measuring = run as? RunState.Measuring
    measuring?.lastTokensPerSecond?.let { if (speeds.lastOrNull() != it) speeds.add(it) }
    BackHandler { confirming = true }
    Column(
        Modifier.fillMaxSize().padding(padding.withMargin()).testTag("running"),
        verticalArrangement = Gap,
    ) {
        Title("Measuring", "Leave this screen open and do not use the phone.")
        Section(null) {
            Text(
                when (run) {
                    null -> "Starting"
                    is RunState.Preparing -> run.step
                    is RunState.Measuring -> run.label
                    RunState.CoolingDown -> "Letting the phone cool down"
                    RunState.Paused -> "Paused while the app was in the background"
                    is RunState.Finished -> "Finished"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            if (measuring != null) {
                LinearProgressIndicator(
                    { measuring.step.toFloat() / measuring.totalSteps.coerceAtLeast(1) },
                    Modifier.fillMaxWidth().padding(vertical = 14.dp),
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 14.dp))
            }
            speeds.lastOrNull()?.let {
                Figure("Latest generation, as reported by the SDK", "${figure(it)} tokens/s")
            }
        }
        OutlinedButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Stop") }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Stop this run?") },
            text = { Text("What has been measured so far is kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    actions.stop()
                }, modifier = Modifier.testTag("confirm-stop")) { Text("Stop") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep going") } },
        )
    }
}

@Composable
private fun Result(screen: Screen.Result, actions: Actions, padding: PaddingValues) {
    val context = LocalContext.current
    val summary = remember(screen) { Summary.of(screen.records) }
    val header = screen.records.firstOrNull() as? Record.Header
    val model = screen.records.firstNotNullOfOrNull { it as? Record.Model }
    var deleting by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = actions::goHome)
    LazyColumn(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).testTag("result"), contentPadding = padding.belowStatusBar(), verticalArrangement = Gap) {
        item {
            val plan = header?.planId?.let { TestPlan.byId(it)?.title() ?: it }.orEmpty()
            Title(model?.name ?: "No model loaded", listOfNotNull(plan, header?.createdAt?.asDate()).joinToString(", "))
        }
        problemWith(screen.records)?.let { (title, detail) ->
            item { Section(title) { Quiet(detail) } }
        }
        val overridden = header?.conditions.orEmpty().filter { !it.ok && it.name != "airplane_mode" }
        if (overridden.isNotEmpty() && model != null) {
            item {
                Section("Not run under standard conditions") {
                    Quiet(overridden.joinToString { "${it.name.replace('_', ' ')}: ${it.value}" })
                }
            }
        }
        if (summary.baseline.isNotEmpty()) item { BaselineResult(summary.baseline) }
        if (summary.sustained.size > 1) item { SustainedResult(summary) }
        if (model != null) item { Resources(summary, model) }
        val excluded = screen.records.filterIsInstance<Record.Trial>().filter { !it.valid }.groupingBy { it.reason.orEmpty() }.eachCount()
        if (excluded.isNotEmpty()) {
            item {
                Section("Left out of the results") {
                    excluded.forEach { (reason, count) -> Quiet("${reasonText(reason)}: $count") }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { share(context, screen.file) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Share session file") }
                OutlinedButton(onClick = actions::goHome, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("done")) { Text("Done") }
                TextButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth().testTag("delete")) { Text("Delete this run") }
            }
        }
        item { Quiet("On a computer, the pocketbench tool turns the session file into a full report and compares runs.") }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this run?") },
            text = { Text("The session file is removed from this phone and cannot be recovered.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    actions.deleteSession(screen.file)
                }, modifier = Modifier.testTag("confirm-delete")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BaselineResult(rows: List<Summary.Row>) {
    Section("Decode speed, tokens per second") {
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${row.label.removePrefix("p")}-token prompt", style = MaterialTheme.typography.bodyLarge)
                    val prefill = row.prefillMedian?.let { ", reads the prompt at ${figure(it)}" }.orEmpty()
                    Quiet("${figure(row.decodeMin)} to ${figure(row.decodeMax)} over ${row.pairs} runs$prefill")
                }
                Text(
                    figure(row.decodeMedian),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 12.dp).widthIn(min = 64.dp).testTag("decode-${row.label}"),
                )
            }
        }
    }
}

@Composable
private fun SustainedResult(summary: Summary) {
    Section("Decode speed over time, tokens per second") {
        summary.retention?.let {
            Figure("Speed kept", "${(it * 100).toInt()}%", "last 2 minutes compared with the first 2", Modifier.padding(bottom = 12.dp))
        }
        SpeedChart(summary.sustained)
    }
}

@Composable
private fun Resources(summary: Summary, model: Record.Model) {
    Section("Memory and loading") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            summary.peakMemory?.let { memory ->
                val file = memory.fileKb?.let { "${figure(it / 1024.0)} MiB of it from files" }
                Figure("Peak memory", "${figure(memory.residentKb / 1024.0)} MiB", file, Modifier.weight(1f))
            }
            Figure("Load time", "${figure(model.loadNanos / 1e9)} s", if (model.firstLoad) "first load" else "repeat load", Modifier.weight(1f))
        }
    }
}

private fun share(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, file.name))
}
