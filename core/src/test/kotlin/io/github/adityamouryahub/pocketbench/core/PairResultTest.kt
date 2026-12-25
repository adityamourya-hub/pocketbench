package io.github.adityamouryahub.pocketbench.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PairResultTest {
    private fun JsonObject.toTrial(): Record.Trial {
        val out = getValue("out").jsonPrimitive.int
        return Record.Trial(
            id = "x", pair = "p", startNanos = 0, requestedTokens = out,
            inputTokens = getValue("in").jsonPrimitive.int, cachedTokens = getValue("cached").jsonPrimitive.intOrNull,
            outputTokens = out, reportedTokens = out, countExact = getValue("out_exact").jsonPrimitive.boolean,
            wallNanos = getValue("wall_ns").jsonPrimitive.long, firstTextNanos = null, firstAnswerNanos = null,
            sdkTokensPerSecond = getValue("sdk_tps").jsonPrimitive.double, sdkTtftMs = null, valid = true, reason = null,
        )
    }

    @Test
    fun `reproduces every shared vector`() {
        val cases = Json.parseToJsonElement(File("../schema/vectors/pair.json").readText()).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val name = case.getValue("name").jsonPrimitive.content
            val result =
                PairResult.of(
                    case.getValue("short").jsonObject.toTrial(),
                    case.getValue("long").jsonObject.toTrial(),
                    case.getValue("tail_steps").jsonPrimitive.int,
                )!!
            val expect = case.getValue("expect").jsonObject
            val actual =
                mapOf(
                    "decode_tps" to result.decodeTokensPerSecond, "prefill_ms" to result.prefillMs,
                    "prefill_tps" to result.prefillTokensPerSecond, "paired_tps" to result.pairedTokensPerSecond,
                )
            for ((key, value) in actual) {
                val want = expect.getValue(key)
                if (want is JsonNull) assertNull("$name: $key", value) else assertEquals("$name: $key", want.jsonPrimitive.double, value!!, 1e-6)
            }
        }
    }

    @Test
    fun `without the engine's rate there is no result`() {
        val case = Json.parseToJsonElement(File("../schema/vectors/pair.json").readText()).jsonObject.getValue("cases").jsonArray[0].jsonObject
        val short = case.getValue("short").jsonObject.toTrial()
        assertNull(PairResult.of(short, case.getValue("long").jsonObject.toTrial().copy(sdkTokensPerSecond = null), 0))
    }
}
