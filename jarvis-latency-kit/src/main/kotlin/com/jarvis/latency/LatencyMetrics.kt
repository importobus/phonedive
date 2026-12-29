package com.jarvis.latency

import kotlin.math.ceil

/**
 * Timing marks in the same spirit as phonedive's `PD_METRIC` lines, so before/after comparisons can be
 * made in numbers. Each mark is one log line:
 *
 *     JARVIS_METRIC name=<metric> ms=<value> [key=value ...]
 *
 * Route the lines to Logcat (or any sink) with [sink]. Use [summarize] on a captured log file to get
 * p50 and p95 per metric.
 */
class LatencyMetrics(
    private val sink: (String) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    /** Measures a block and emits its duration. The block's result is returned unchanged. */
    fun <T> measure(name: String, vararg tags: Pair<String, String>, block: () -> T): T {
        val start = clock()
        try {
            return block()
        } finally {
            record(name, clock() - start, *tags)
        }
    }

    fun record(name: String, ms: Long, vararg tags: Pair<String, String>) {
        val extra = tags.joinToString("") { " ${it.first}=${it.second}" }
        sink("JARVIS_METRIC name=$name ms=$ms$extra")
    }

    companion object {
        private val lineRegex = Regex("JARVIS_METRIC name=(\\S+) ms=(\\d+)")

        /** Returns "name count p50 p95 max" lines from captured log lines. */
        fun summarize(lines: Sequence<String>): List<String> {
            val byName = linkedMapOf<String, MutableList<Long>>()
            for (line in lines) {
                val m = lineRegex.find(line) ?: continue
                byName.getOrPut(m.groupValues[1]) { mutableListOf() }.add(m.groupValues[2].toLong())
            }
            return byName.map { (name, values) ->
                val sorted = values.sorted()
                "$name count=${sorted.size} p50=${percentile(sorted, 50)} p95=${percentile(sorted, 95)} max=${sorted.last()}"
            }
        }

        /** Nearest-rank percentile on an already sorted, non-empty list. */
        fun percentile(sorted: List<Long>, p: Int): Long {
            require(sorted.isNotEmpty()) { "empty" }
            val rank = ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
    }
}
