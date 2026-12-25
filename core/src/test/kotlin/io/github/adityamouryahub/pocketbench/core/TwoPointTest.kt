package io.github.adityamouryahub.pocketbench.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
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
import kotlin.random.Random

class TwoPointTest {
    private fun JsonObject.toGeneration() =
        Generation(
            wallNanos = getValue("wall_ns").jsonPrimitive.long,
            inputTokens = getValue("in").jsonPrimitive.int,
            cachedTokens = getValue("cached").jsonPrimitive.intOrNull,
            outputTokens = getValue("out").jsonPrimitive.int,
        )

    @Test
    fun `reproduces every shared vector`() {
        val file = File("../schema/vectors/two_point.json")
        val cases = Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray
        assertTrue("vector file is empty", cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val name = case.getValue("name").jsonPrimitive.content
            val expect = case.getValue("expect").jsonObject
            val actual =
                TwoPoint.estimate(
                    case.getValue("short").jsonObject.toGeneration(),
                    case.getValue("long").jsonObject.toGeneration(),
                    case.getValue("tail_steps").jsonPrimitive.int,
                )
            val rejected = expect["rejected"]?.jsonPrimitive?.content
            if (rejected != null) {
                assertEquals(name, TwoPointResult.Rejected(rejected), actual)
                continue
            }
            actual as TwoPointResult.Estimate
            assertEquals(name, expect.getValue("decode_tps").jsonPrimitive.double, actual.decodeTokensPerSecond, 1e-6)
            for ((key, value) in listOf("prefill_ms" to actual.prefillMs, "prefill_tps" to actual.prefillTokensPerSecond)) {
                val want = expect.getValue(key)
                if (want is JsonNull) assertNull("$name: $key", value)
                else assertEquals("$name: $key", want.jsonPrimitive.double, value!!, 1e-6)
            }
        }
    }

    /**
     * Mirrors the decode loop of RunAnywhere v0.20.37: text is withheld until more than 13 bytes are
     * buffered, and one extra decode step restores the prompt cache afterwards.
     */
    private fun simulate(prefillMs: Double, stepMs: Double, tokens: Int, random: Random): Pair<Double, Double> {
        var now = prefillMs
        var held = 0
        var firstText = -1.0
        repeat(tokens) {
            held += random.nextInt(2, 7)
            if (held > 13) {
                if (firstText < 0) firstText = now
                held = 13
            }
            now += stepMs
        }
        if (firstText < 0) firstText = now
        return firstText to now + stepMs
    }

    @Test
    fun `is unaffected by text the engine holds back, unlike time to first text`() {
        val random = Random(7)
        val (_, shortWall) = simulate(800.0, 100.0, 1, random)
        val (firstText, longWall) = simulate(800.0, 100.0, 128, random)
        val result =
            TwoPoint.estimate(
                Generation((shortWall * 1e6).toLong(), 256, 0, 1),
                Generation((longWall * 1e6).toLong(), 256, 0, 128),
                tailSteps = 1,
            ) as TwoPointResult.Estimate
        assertEquals(10.0, result.decodeTokensPerSecond, 1e-6)
        assertEquals(800.0, result.prefillMs!!, 1e-3)
        assertTrue("first text should be late, was $firstText", firstText >= 1000.0)
    }
}
