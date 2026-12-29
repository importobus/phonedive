package com.jarvis.latency

import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * Routes each request across several providers, combining three ideas:
 *
 * 1. **Latency ordering.** Each provider has a smoothed latency (EMA). The fastest goes first.
 *    Providers not yet measured are tried first, once, so the router learns their speed.
 * 2. **Hedging.** If the first attempt is slow, a second provider is started after [hedgeAfterMs].
 *    The first success wins and the rest are cancelled (see [hedged]).
 * 3. **Failure penalty.** A failed provider gets a large latency penalty, so it drops in the ranking
 *    until it recovers.
 *
 * Only use it for idempotent text generation. Do not hedge actions that change the phone.
 */
class ProviderRouter(
    private val providers: List<LlmProvider>,
    private val hedgeAfterMs: Long = 2200L,
    private val maxParallel: Int = 2,
    private val metrics: LatencyMetrics? = null
) {
    init {
        require(providers.isNotEmpty()) { "At least one provider is required" }
        require(providers.map { it.id }.distinct().size == providers.size) { "Provider ids must be unique" }
        require(maxParallel >= 1) { "maxParallel must be >= 1" }
    }

    private val smoothedMs = ConcurrentHashMap<String, Double>()

    /** Current ranking, fastest first. Unmeasured providers come first, in config order. */
    fun ranked(): List<LlmProvider> = providers.sortedBy { smoothedMs[it.id] ?: 0.0 }

    /** Smoothed latency per provider id, for debugging and the settings screen. */
    fun snapshot(): Map<String, Double> = smoothedMs.toMap()

    suspend fun ask(request: LlmRequest): String {
        val order = ranked()
        val attempts = minOf(order.size, maxParallel)
        return hedged(hedgeAfterMs = hedgeAfterMs, maxAttempts = attempts) { attempt ->
            val provider = order[attempt]
            val startNs = System.nanoTime()
            try {
                val text = provider.complete(request)
                val ms = (System.nanoTime() - startNs) / 1_000_000L
                observe(provider.id, ms)
                metrics?.record("llm_call", ms, "provider" to provider.id)
                text
            } catch (e: CancellationException) {
                // A losing hedge was cancelled. That is not a provider failure, so do not penalize it.
                throw e
            } catch (e: Throwable) {
                smoothedMs.merge(provider.id, FAILURE_PENALTY_MS) { old, _ -> old + FAILURE_PENALTY_MS }
                metrics?.record("llm_fail", 0, "provider" to provider.id)
                throw e
            }
        }
    }

    private fun observe(id: String, ms: Long) {
        smoothedMs.merge(id, ms.toDouble()) { old, new -> old * (1 - EMA_ALPHA) + new * EMA_ALPHA }
    }

    companion object {
        private const val EMA_ALPHA = 0.3
        private const val FAILURE_PENALTY_MS = 10_000.0
    }
}
