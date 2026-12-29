package com.jarvis.latency

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hedged request runner, ported from phonedive `PlannerHTTP.hedgedBytes`.
 *
 * Starts [block] once. If no attempt has finished after [hedgeAfterMs], starts a duplicate attempt
 * and returns whichever succeeds first. A failed attempt immediately starts the next one (if any
 * attempts remain). Only use this for idempotent calls (e.g. a Gemini generateContent request).
 *
 * [block] receives the attempt index (0 = primary, 1 = hedge, ...). To treat a retryable response
 * (e.g. HTTP 429/503) as a failure, throw inside [block]. Non-retryable responses should be returned.
 */
suspend fun <T> hedged(
    hedgeAfterMs: Long = 2200L,
    maxAttempts: Int = 2,
    block: suspend (attempt: Int) -> T
): T {
    require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
    return coroutineScope {
        val results = Channel<Result<T>>(Channel.UNLIMITED)
        val jobs = mutableListOf<Job>()

        fun launchAttempt(index: Int) {
            jobs += launch {
                val outcome = try {
                    Result.success(block(index))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                results.send(outcome)
            }
        }

        try {
            var launched = 1
            var failures = 0
            var lastError: Throwable? = null
            launchAttempt(0)

            while (true) {
                // While attempts remain, wait only hedgeAfterMs before starting the next one.
                val outcome = if (launched < maxAttempts) {
                    withTimeoutOrNull(hedgeAfterMs) { results.receive() }
                } else {
                    results.receive()
                }

                if (outcome == null) {
                    // No answer in time: send the hedge.
                    launchAttempt(launched++)
                    continue
                }

                outcome.onSuccess { return@coroutineScope it }
                lastError = outcome.exceptionOrNull()
                failures++
                if (failures >= maxAttempts) throw lastError ?: IllegalStateException("hedged: all attempts failed")
                if (launched < maxAttempts) launchAttempt(launched++)
            }
            @Suppress("UNREACHABLE_CODE")
            throw IllegalStateException("unreachable")
        } finally {
            // Losing attempts are cancelled, so duplicate work stops as soon as a winner exists.
            jobs.forEach { it.cancel() }
            results.close()
        }
    }
}
