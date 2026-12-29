package com.jarvis.latency

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProviderRouterTest {

    private class FakeProvider(
        override val id: String,
        private val delayMs: Long = 0,
        private val fail: Boolean = false
    ) : LlmProvider {
        override suspend fun complete(request: LlmRequest): String {
            delay(delayMs)
            if (fail) throw HttpStatusException(503)
            return "reply from $id"
        }
    }

    private val request = LlmRequest(system = "s", turns = listOf(ChatTurn("user", "hi")), maxOutputTokens = 64)

    @Test
    fun hedgeReturnsFastProviderWhenSlowOneStalls() = runBlocking {
        val router = ProviderRouter(
            listOf(FakeProvider("slow", delayMs = 5_000), FakeProvider("fast", delayMs = 10)),
            hedgeAfterMs = 50
        )
        assertEquals("reply from fast", router.ask(request))
    }

    @Test
    fun failingProviderIsPenalizedAndRankedLast() = runBlocking {
        val router = ProviderRouter(
            listOf(FakeProvider("broken", fail = true), FakeProvider("ok", delayMs = 5)),
            hedgeAfterMs = 10
        )
        assertEquals("reply from ok", router.ask(request))
        assertEquals("ok", router.ranked().first().id)
        assertTrue((router.snapshot()["broken"] ?: 0.0) >= 10_000.0)
    }

    @Test
    fun rejectsDuplicateIds() {
        val error = runCatching {
            ProviderRouter(listOf(FakeProvider("same"), FakeProvider("same")))
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
