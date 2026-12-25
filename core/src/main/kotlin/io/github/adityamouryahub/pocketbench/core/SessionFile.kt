package io.github.adityamouryahub.pocketbench.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

fun interface RecordSink {
    fun append(record: Record)
}

private val sessionJson =
    Json {
        classDiscriminator = "t"
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

/**
 * Appends one JSON object per line. Every record reaches the file before [append] returns, so an
 * out-of-memory kill costs at most the trial in progress. Samples skip the disk sync: they arrive
 * twice a second during measurement, and the page cache survives a killed process anyway.
 */
class SessionWriter(file: File) : RecordSink, Closeable {
    private val output = RandomAccessFile(file, "rw")

    init {
        // A kill can leave half a line behind. End it, so that it cannot swallow the next record.
        val length = output.length()
        if (length > 0) {
            output.seek(length - 1)
            val last = output.read()
            output.seek(length)
            if (last != '\n'.code) output.write('\n'.code)
        }
    }

    @Synchronized
    override fun append(record: Record) {
        output.write((sessionJson.encodeToString(Record.serializer(), record) + "\n").toByteArray())
        if (record !is Record.Sample) output.fd.sync()
    }

    @Synchronized
    override fun close() = output.close()
}

object SessionReader {
    /** Unreadable lines are skipped: a truncated tail, or record types from a newer app. */
    fun read(file: File): List<Record> {
        if (!file.isFile) return emptyList()
        return file.useLines { lines ->
            lines.filter { it.isNotBlank() }
                .mapNotNull { line ->
                    try {
                        sessionJson.decodeFromString(Record.serializer(), line)
                    } catch (_: SerializationException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }.toList()
        }
    }

    fun isFinished(file: File): Boolean = read(file).any { it is Record.End || it is Record.Crash }
}
