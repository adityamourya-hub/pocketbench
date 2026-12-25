package io.github.adityamouryahub.pocketbench.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Raise on any change of meaning. The Python tool refuses versions it does not know. */
const val SCHEMA_VERSION = 1

@Serializable
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val soc: String,
    @SerialName("android_sdk") val androidSdk: Int,
    val cores: Int,
    @SerialName("ram_bytes") val ramBytes: Long,
    /** Inferred from the engine's own rule. The SDK neither reports nor accepts a thread count. */
    @SerialName("threads_inferred") val threadsInferred: Int,
)

/** One thing checked before a run. [ok] = false with a run anyway means the user overrode it. */
@Serializable
data class Condition(val name: String, val ok: Boolean, val value: String)

@Serializable
enum class EndStatus {
    @SerialName("completed") COMPLETED,
    @SerialName("cancelled") CANCELLED,

    /** The app declined to start; [Record.End.detail] says why. */
    @SerialName("refused") REFUSED,
    @SerialName("load_failed") LOAD_FAILED,
    @SerialName("engine_hung") ENGINE_HUNG,
    @SerialName("stopped_hot") STOPPED_HOT,
    @SerialName("failed") FAILED,
}

/** One line of a session file. `docs/SCHEMA.md` describes every field. */
@Serializable
sealed interface Record {
    @Serializable
    @SerialName("header")
    data class Header(
        @SerialName("session_id") val sessionId: String,
        /** Wall-clock time for people. Every other time in the file is monotonic. */
        @SerialName("created_at") val createdAt: String,
        @SerialName("app_version") val appVersion: String,
        @SerialName("sdk_version") val sdkVersion: String,
        @SerialName("plan_id") val planId: String,
        @SerialName("plan_version") val planVersion: Int,
        val device: DeviceInfo,
        val conditions: List<Condition> = emptyList(),
        @SerialName("schema") val schema: Int = SCHEMA_VERSION,
    ) : Record

    @Serializable
    @SerialName("model")
    data class Model(
        @SerialName("at_ns") val atNanos: Long,
        val id: String,
        val name: String,
        val file: String,
        val quantization: String,
        val sha256: String?,
        @SerialName("size_bytes") val sizeBytes: Long?,
        @SerialName("context_length") val contextLength: Int,
        val backend: String,
        /** See [InferenceEngine.tailSteps]. Needed to evaluate the trials. */
        @SerialName("tail_steps") val tailSteps: Int,
        @SerialName("load_ns") val loadNanos: Long,
        @SerialName("first_load") val firstLoad: Boolean,
    ) : Record

    @Serializable
    @SerialName("trial")
    data class Trial(
        val id: String,
        /** Trials that share a pair are evaluated together. Null for sustained iterations. */
        val pair: String?,
        @SerialName("start_ns") val startNanos: Long,
        @SerialName("req_out") val requestedTokens: Int,
        @SerialName("in") val inputTokens: Int?,
        @SerialName("cached") val cachedTokens: Int?,
        @SerialName("out") val outputTokens: Int?,
        /** The engine's own count, which can differ. See [ReleaseCount]. */
        @SerialName("out_reported") val reportedTokens: Int?,
        @SerialName("out_exact") val countExact: Boolean,
        @SerialName("wall_ns") val wallNanos: Long,
        /** Request to the first text of any kind. */
        @SerialName("first_text_ns") val firstTextNanos: Long?,
        /** Request to the first text that is not reasoning. */
        @SerialName("first_answer_ns") val firstAnswerNanos: Long?,
        @SerialName("sdk_tps") val sdkTokensPerSecond: Double?,
        @SerialName("sdk_ttft_ms") val sdkTtftMs: Long?,
        val valid: Boolean,
        val reason: String?,
    ) : Record

    @Serializable
    @SerialName("sample")
    data class Sample(
        @SerialName("at_ns") val atNanos: Long,
        @SerialName("rss_kb") val residentKb: Long?,
        @SerialName("rss_file_kb") val fileKb: Long?,
        @SerialName("rss_private_kb") val privateKb: Long?,
        /** Current clock per core in MHz, null where the phone does not reveal it. */
        @SerialName("cpu_mhz") val cpuMhz: List<Int?>? = null,
        val headroom: Float? = null,
        @SerialName("thermal_status") val thermalStatus: Int? = null,
        @SerialName("battery_c") val batteryTempC: Float? = null,
    ) : Record

    /** Something that happened between trials: warmup, cooldown, reload. */
    @Serializable
    @SerialName("event")
    data class Event(
        @SerialName("at_ns") val atNanos: Long,
        val kind: String,
        @SerialName("waited_ms") val waitedMs: Long? = null,
        val met: Boolean? = null,
        val basis: String? = null,
    ) : Record

    @Serializable
    @SerialName("end")
    data class End(
        @SerialName("at_ns") val atNanos: Long,
        val status: EndStatus,
        val valid: Int,
        val invalid: Int,
        val detail: String? = null,
    ) : Record

    /** Added at the next launch to a session that has no [End]. */
    @Serializable
    @SerialName("crash")
    data class Crash(val reason: String, val description: String?) : Record
}

fun Record.Trial.toGeneration() =
    Generation(
        wallNanos = wallNanos,
        inputTokens = inputTokens ?: 0,
        cachedTokens = cachedTokens,
        outputTokens = outputTokens ?: 0,
    )
