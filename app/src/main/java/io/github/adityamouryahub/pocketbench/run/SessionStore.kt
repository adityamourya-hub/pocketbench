package io.github.adityamouryahub.pocketbench.run

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import io.github.adityamouryahub.pocketbench.core.Record
import io.github.adityamouryahub.pocketbench.core.SessionReader
import io.github.adityamouryahub.pocketbench.core.SessionWriter
import java.io.File

data class StoredSession(val file: File, val header: Record.Header, val modelName: String?, val finished: Boolean)

/** Session files in the app's private storage. */
class SessionStore(private val context: Context) {
    private val directory = File(context.filesDir, "sessions").apply { mkdirs() }

    /** The id becomes a file name and can arrive from outside, so nothing but plain names may pass. */
    fun fileFor(sessionId: String): File {
        require(VALID_ID.matches(sessionId)) { "Not a valid session name: $sessionId" }
        return File(directory, "$sessionId.jsonl")
    }

    fun list(): List<StoredSession> =
        directory.listFiles { file -> file.extension == "jsonl" }.orEmpty()
            .mapNotNull { file ->
                val records = SessionReader.read(file)
                val header = records.firstOrNull() as? Record.Header ?: return@mapNotNull null
                StoredSession(
                    file, header,
                    modelName = records.firstNotNullOfOrNull { (it as? Record.Model)?.name },
                    finished = records.any { it is Record.End || it is Record.Crash },
                )
            }.sortedByDescending { it.header.createdAt }

    /** Call once at startup, before any run. A session without an ending means the process died in it. */
    fun closeInterrupted() {
        val open = directory.listFiles { file -> file.extension == "jsonl" }.orEmpty().filterNot(SessionReader::isFinished)
        if (open.isEmpty()) return
        val exit =
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()
        for (file in open) {
            SessionWriter(file).use { it.append(Record.Crash(exit?.reason.name(), exit?.description)) }
        }
    }

    private fun Int?.name(): String =
        when (this) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
            ApplicationExitInfo.REASON_CRASH -> "crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
            ApplicationExitInfo.REASON_ANR -> "not_responding"
            ApplicationExitInfo.REASON_SIGNALED -> "killed"
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "closed_by_user"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_use"
            else -> "unknown"
        }

    companion object {
        val VALID_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    }
}
