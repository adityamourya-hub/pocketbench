package io.github.adityamouryahub.pocketbench

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.adityamouryahub.pocketbench.core.EndStatus
import io.github.adityamouryahub.pocketbench.core.Record
import io.github.adityamouryahub.pocketbench.core.SessionReader
import io.github.adityamouryahub.pocketbench.core.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Uses the real app, SDK and engine: downloads the smallest model (about 150 MB), runs the quick
 * check through the screens a person would use, and reads the result back. Needs a network.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class EndToEndTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    /** Waits for [done], but gives up at once when the app reports a problem. */
    private fun waitFor(timeoutMs: Long, done: () -> Boolean) {
        rule.waitUntil(timeoutMs) { done() || rule.onAllNodesWithTag("message").fetchSemanticsNodes().isNotEmpty() }
        val shown = rule.onAllNodesWithTag("message").fetchSemanticsNodes()
        assertTrue("The app reported: ${shown.map { it.config.getOrNull(SemanticsProperties.Text) }}", shown.isEmpty())
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("home").performScrollToNode(hasTestTag(tag))

    /** From the home screen to a running test, downloading the model when it is missing. */
    private fun startRun(plan: String) {
        rule.waitUntilAtLeastOneExists(hasTestTag("model-$MODEL"), 60_000)
        rule.onNodeWithTag("model-$MODEL").performClick()
        if (rule.onAllNodesWithText(", on this phone").isEmpty()) {
            rule.onAllNodes(hasText("Download"))[0].performClick()
        }
        scrollTo("plan-$plan")
        rule.onNodeWithTag("plan-$plan").performClick()
        waitFor(600_000) { rule.onAllNodesWithText(", on this phone").isNotEmpty() }

        // An emulator always reports that it is charging, so the run has to override that check.
        scrollTo("start")
        rule.waitUntil(30_000) {
            rule.onAllNodesWithTag("start-anyway").fetchSemanticsNodes().isNotEmpty() || runCatching { rule.onNodeWithTag("start").assertIsEnabled() }.isSuccess
        }
        val override = rule.onAllNodesWithTag("start-anyway").fetchSemanticsNodes().isNotEmpty()
        if (override) scrollTo("start-anyway")
        rule.onNodeWithTag(if (override) "start-anyway" else "start").performClick()
    }

    @Test
    fun downloadsAModelRunsTheQuickCheckAndShowsAResult() {
        startRun("smoke")
        waitFor(900_000) { rule.onAllNodesWithTag("result").fetchSemanticsNodes().isNotEmpty() }
        val file = File(rule.activity.filesDir, "sessions").listFiles()!!.maxBy { it.lastModified() }
        val records = SessionReader.read(file)
        val end = records.last() as Record.End
        assertEquals(end.toString(), EndStatus.COMPLETED, end.status)
        val trials = records.filterIsInstance<Record.Trial>()
        assertEquals(4, trials.size)
        assertTrue(trials.toString(), trials.all { it.valid })
        val row = Summary.of(records).baseline.single()
        assertEquals(2, row.pairs)
        assertTrue("implausible speed $row", row.decodeMedian in 0.1..2_000.0)
        assertTrue("memory was never sampled", (Summary.of(records).peakMemory?.residentKb ?: 0) > 50_000)
        rule.onNodeWithTag("result").performScrollToNode(hasTestTag("decode-p64"))
        rule.onNodeWithTag("result").performScrollToNode(hasTestTag("done"))
        rule.onNodeWithTag("done").performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("home"), 10_000)
        rule.onNodeWithTag("home").performScrollToNode(hasText("Past runs"))
        rule.onNodeWithText("Past runs").assertExists()
    }

    @Test
    fun aStoppedRunKeepsItsDataAndCanBeDeleted() {
        startRun("baseline")
        waitFor(300_000) { rule.onAllNodesWithText("repeat 1 of 5").isNotEmpty() }
        rule.onNodeWithText("Stop").performClick()
        rule.onAllNodesWithTag("confirm-stop")[0].performClick()

        waitFor(60_000) { rule.onAllNodesWithTag("result").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Stopped early").assertExists()
        val directory = File(rule.activity.filesDir, "sessions")
        val file = directory.listFiles()!!.maxBy { it.lastModified() }
        assertEquals(EndStatus.CANCELLED, (SessionReader.read(file).last() as Record.End).status)

        rule.onNodeWithTag("result").performScrollToNode(hasTestTag("delete"))
        rule.onNodeWithTag("delete").performClick()
        rule.onNodeWithTag("confirm-delete").performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("home"), 10_000)
        assertFalse(file.exists())
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithText(text: String) =
        onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes()

    private companion object {
        const val MODEL = "lfm2.5-230m-q4_k_m"
    }
}
