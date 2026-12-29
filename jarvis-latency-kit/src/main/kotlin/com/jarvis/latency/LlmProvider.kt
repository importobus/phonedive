package com.jarvis.latency

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** One message in the conversation. [role] is "user" or "assistant". */
data class ChatTurn(val role: String, val text: String)

/** Provider-neutral request. Keep [maxOutputTokens] small for quick answers to reduce latency. */
data class LlmRequest(
    val system: String,
    val turns: List<ChatTurn>,
    val maxOutputTokens: Int = 1024
)

/** A text model backend. Implementations must throw [HttpStatusException] for non-2xx responses. */
interface LlmProvider {
    val id: String
    suspend fun complete(request: LlmRequest): String
}

/** Blocking HTTP POST on the IO dispatcher. Uses only the JDK, so it works on Android and on the JVM. */
internal suspend fun postJson(
    url: String,
    headers: Map<String, String>,
    body: String,
    timeoutMs: Int
): String = withContext(Dispatchers.IO) {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = timeoutMs
        readTimeout = timeoutMs
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }
    try {
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw HttpStatusException(code, text.take(300))
        text
    } finally {
        conn.disconnect()
    }
}
