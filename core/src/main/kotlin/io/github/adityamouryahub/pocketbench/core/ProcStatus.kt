package io.github.adityamouryahub.pocketbench.core

/** Resident memory of this process. Model weights are memory-mapped, so they show up as [fileKb]. */
data class MemoryReading(val residentKb: Long, val fileKb: Long?, val privateKb: Long?)

/** Parses `/proc/self/status`, which an app may always read about itself. */
object ProcStatus {
    fun parse(text: String): MemoryReading? {
        val fields =
            text.lineSequence()
                .mapNotNull { line ->
                    val key = line.substringBefore(':', missingDelimiterValue = "")
                    val kb = line.substringAfter(':', "").trim().substringBefore(' ').toLongOrNull()
                    if (key.isEmpty() || kb == null) null else key to kb
                }.toMap()
        val resident = fields["VmRSS"] ?: return null
        return MemoryReading(resident, fields["RssFile"], fields["RssAnon"])
    }
}
