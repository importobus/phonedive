package com.jarvis.latency

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LatencyKitTest {

    // ---- hedged ----

    @Test
    fun hedgeWinsWhenPrimaryIsSlow() = runBlocking {
        val started = mutableListOf<Int>()
        val result = hedged(hedgeAfterMs = 50) { attempt ->
            started += attempt
            if (attempt == 0) delay(5_000)
            "from-$attempt"
        }
        assertEquals("from-1", result)
        assertEquals(listOf(0, 1), started)
    }

    @Test
    fun noHedgeWhenPrimaryIsFast() = runBlocking {
        val started = mutableListOf<Int>()
        val result = hedged(hedgeAfterMs = 500) { attempt ->
            started += attempt
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(listOf(0), started)
    }

    @Test
    fun failureStartsNextAttemptImmediately() = runBlocking {
        val result = hedged(hedgeAfterMs = 10_000) { attempt ->
            if (attempt == 0) throw IllegalStateException("503")
            "recovered"
        }
        assertEquals("recovered", result)
    }

    @Test
    fun throwsWhenAllAttemptsFail() = runBlocking {
        assertFailsWith<IllegalStateException> {
            hedged(hedgeAfterMs = 10) { throw IllegalStateException("down") }
        }
    }

    // ---- fallback chain ----

    @Test
    fun fallsBackOnRetryableStatusAndRemembersWinner() = runBlocking {
        val chain = ModelFallbackChain(listOf("model-a", "model-b"))
        val tried = mutableListOf<String>()
        val answer = chain.run { model ->
            tried += model
            if (model == "model-a") throw HttpStatusException(404)
            "answer from $model"
        }
        assertEquals("answer from model-b", answer)
        assertEquals("model-b", chain.preferred)

        tried.clear()
        chain.run { model -> tried += model; "ok" }
        assertEquals(listOf("model-b"), tried)
    }

    @Test
    fun doesNotFallBackOnNonRetryableError() = runBlocking {
        val chain = ModelFallbackChain(listOf("model-a", "model-b"))
        assertFailsWith<HttpStatusException> {
            chain.run<String> { throw HttpStatusException(400) }
        }
        assertEquals("model-a", chain.preferred)
    }

    @Test
    fun resetRestoresOrder() = runBlocking {
        val chain = ModelFallbackChain(listOf("a", "b"))
        chain.run { model -> if (model == "a") throw HttpStatusException(503) else "x" }
        assertEquals("b", chain.preferred)
        chain.reset()
        assertEquals("a", chain.preferred)
    }

    // ---- instant commands ----

    @Test
    fun matchesEnglishAndArabicCommands() {
        assertEquals(InstantCommand.STOP, InstantCommands.match("Stop"))
        assertEquals(InstantCommand.WAIT, InstantCommands.match("hold on"))
        assertEquals(InstantCommand.RESUME, InstantCommands.match("كمل"))
        assertEquals(InstantCommand.QUIET, InstantCommands.match("اسكت"))
        assertEquals(InstantCommand.TALK, InstantCommands.match("احكي معي"))
    }

    @Test
    fun matchesPoliteWrappersAndDiacritics() {
        assertEquals(InstantCommand.STOP, InstantCommands.match("please stop"))
        assertEquals(InstantCommand.STOP, InstantCommands.match("وقف، من فضلك"))
        assertEquals(InstantCommand.WAIT, InstantCommands.match("اسْتَنَى"))
    }

    @Test
    fun ignoresSentencesThatOnlyContainACommandWord() {
        assertNull(InstantCommands.match("stop the music and open maps"))
        assertNull(InstantCommands.match("ما أبغى أوقف الفاتورة")) // not a whole-utterance match
        assertNull(InstantCommands.match(""))
    }

    // ---- metrics ----

    @Test
    fun summarizeComputesPercentiles() {
        val lines = (1..20).map { "JARVIS_METRIC name=first_token ms=$it" }.asSequence() +
            sequenceOf("unrelated line")
        val out = LatencyMetrics.summarize(lines)
        assertEquals(listOf("first_token count=20 p50=10 p95=19 max=20"), out)
    }

    @Test
    fun recordEmitsParseableLine() {
        val captured = mutableListOf<String>()
        LatencyMetrics({ captured += it }).record("tts", 42, "model" to "gemini-x")
        assertEquals(listOf("JARVIS_METRIC name=tts ms=42 model=gemini-x"), captured)
    }
}
