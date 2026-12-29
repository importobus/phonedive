package com.jarvis.latency

import kotlinx.coroutines.CancellationException

/**
 * Ordered model list with automatic fallback. Ported from the idea behind phonedive's backup-model
 * failover (ContentView backup menu + OpenRouter latency routing), adapted to a single-provider app.
 *
 * - [run] tries the preferred model first. If the error is "fallbackable" (see [isFallbackError]),
 *   it moves to the next model.
 * - A model that succeeds becomes the preferred model for later calls, so a dead model is not retried
 *   on every turn. [reset] restores the original order (for example after a settings change).
 */
class ModelFallbackChain(models: List<String>) {
    init {
        require(models.isNotEmpty()) { "At least one model is required" }
        require(models.all { it.isNotBlank() }) { "Model names must not be blank" }
    }

    private val models: List<String> = models.map { it.trim() }.distinct()

    @Volatile
    private var preferredIndex = 0

    /** The model that will be tried first on the next call. */
    val preferred: String get() = models[preferredIndex]

    suspend fun <T> run(
        isFallbackError: (Throwable) -> Boolean = { isDefaultFallbackError(it) },
        call: suspend (model: String) -> T
    ): T {
        val start = preferredIndex
        var lastError: Throwable? = null
        for (offset in models.indices) {
            val index = (start + offset) % models.size
            try {
                val result = call(models[index])
                preferredIndex = index
                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                if (!isFallbackError(e)) throw e
            }
        }
        throw lastError ?: IllegalStateException("No model succeeded")
    }

    fun reset() {
        preferredIndex = 0
    }

    companion object {
        /** Errors that are worth trying another model for: model missing, quota, overload, or no network. */
        fun isDefaultFallbackError(error: Throwable): Boolean {
            val code = (error as? HttpStatusException)?.code ?: return error is java.io.IOException
            return code == 404 || code == 429 || code == 500 || code == 503
        }
    }
}

/** Throw this from the call lambda when the HTTP status is not 2xx, so the chain can decide. */
class HttpStatusException(val code: Int, message: String = "HTTP $code") : RuntimeException(message)
