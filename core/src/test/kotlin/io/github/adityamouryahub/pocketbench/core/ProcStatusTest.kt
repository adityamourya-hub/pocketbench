package io.github.adityamouryahub.pocketbench.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProcStatusTest {
    @Test
    fun `reads resident memory split into file-backed and private`() {
        val text = "Name:\tpocketbench\nVmHWM:\t  900000 kB\nVmRSS:\t  812345 kB\nRssAnon:\t  212345 kB\nRssFile:\t  599000 kB\nRssShmem:\t    1000 kB\n"
        assertEquals(MemoryReading(812345, 599000, 212345), ProcStatus.parse(text))
    }

    @Test
    fun `missing resident size means no reading, not zero`() = assertNull(ProcStatus.parse("Name:\tx\n"))
}
