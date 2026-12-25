package io.github.adityamouryahub.pocketbench.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val sample = Record.Sample(atNanos = 5, residentKb = 100, fileKb = 60, privateKb = 40)
    private val end = Record.End(atNanos = 9, status = EndStatus.COMPLETED, valid = 3, invalid = 1)

    private fun file(name: String = "a.jsonl") = File(folder.root, name)

    @Test
    fun `each record is on disk as soon as append returns`() {
        val file = file()
        SessionWriter(file).use { writer ->
            writer.append(sample)
            assertEquals(listOf(sample), SessionReader.read(file))
            writer.append(end)
            assertEquals(listOf(sample, end), SessionReader.read(file))
        }
    }

    @Test
    fun `lines carry the documented field names`() {
        val file = file()
        SessionWriter(file).use { it.append(end) }
        assertEquals("""{"t":"end","at_ns":9,"status":"completed","valid":3,"invalid":1,"detail":null}""", file.readText().trim())
    }

    @Test
    fun `a line cut off by a kill is dropped and the rest survives`() {
        val file = file()
        SessionWriter(file).use { it.append(sample) }
        file.appendText("""{"t":"trial","id":"b2""")
        assertEquals(listOf(sample), SessionReader.read(file))
    }

    @Test
    fun `appending after a cut-off line does not corrupt the new record`() {
        val file = file()
        SessionWriter(file).use { it.append(sample) }
        file.appendText("""{"t":"trial","id":"b2""")
        SessionWriter(file).use { it.append(end) }
        assertEquals(listOf(sample, end), SessionReader.read(file))
    }

    @Test
    fun `only a session with an ending counts as finished`() {
        val file = file()
        SessionWriter(file).use { it.append(sample) }
        assertFalse(SessionReader.isFinished(file))
        SessionWriter(file).use { it.append(Record.Crash(reason = "low_memory", description = null)) }
        assertTrue(SessionReader.isFinished(file))
    }

    @Test
    fun `an unknown record type is skipped, so old apps can list newer files`() {
        val file = file()
        file.writeText("""{"t":"from_the_future","x":1}""" + "\n")
        SessionWriter(file).use { it.append(end) }
        assertEquals(listOf(end), SessionReader.read(file))
    }

    @Test
    fun `a missing file reads as empty`() {
        assertTrue(SessionReader.read(file("nope.jsonl")).isEmpty())
        assertNull(SessionReader.read(file("nope.jsonl")).firstOrNull())
    }
}
