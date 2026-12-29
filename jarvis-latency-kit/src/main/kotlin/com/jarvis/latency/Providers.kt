package com.jarvis.latency

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Any OpenAI-compatible chat-completions endpoint. One adapter covers OpenAI, OpenRouter, DeepSeek,
 * Groq, and similar services. Only the base URL, key, and model change.
 *
 * Examples (verify current base URLs and model names before use):
 *   OpenRouter: https://openrouter.ai/api/v1
 *   OpenAI:     https://api.openai.com/v1
 *   DeepSeek:   https://api.deepseek.com/v1
 */
class OpenAiCompatibleProvider(
    override val id: String,
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val timeoutMs: Int = 25_000
) : LlmProvider {

    override suspend fun complete(request: LlmRequest): String {
        val messages = buildJsonArray {
            add(buildJsonObject { put("role", "system"); put("content", request.system) })
            request.turns.forEach { t ->
                add(buildJsonObject { put("role", t.role); put("content", t.text) })
            }
        }
        val body = buildJsonObject {
            put("model", model)
            put("max_tokens", request.maxOutputTokens)
            put("messages", messages)
        }.toString()

        val raw = postJson(
            url = "${baseUrl.trimEnd('/')}/chat/completions",
            headers = mapOf("Authorization" to "Bearer $apiKey"),
            body = body,
            timeoutMs = timeoutMs
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
        return content ?: throw IllegalStateException("Unexpected response shape from $id")
    }
}

/**
 * Google Gemini generateContent (non-streaming). The API key goes in the x-goog-api-key header.
 * Store the key in encrypted storage (SecureVault in Jarvis-OS), never in source.
 */
class GeminiProvider(
    private val apiKey: String,
    private val model: String,
    override val id: String = "gemini:$model",
    private val timeoutMs: Int = 25_000
) : LlmProvider {

    override suspend fun complete(request: LlmRequest): String {
        val contents = buildJsonArray {
            request.turns.forEach { t ->
                add(buildJsonObject {
                    put("role", if (t.role == "assistant") "model" else "user")
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", t.text) }) })
                })
            }
        }
        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", request.system) }) })
            })
            put("contents", contents)
            put("generationConfig", buildJsonObject { put("maxOutputTokens", request.maxOutputTokens) })
        }.toString()

        val raw = postJson(
            url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            headers = mapOf("x-goog-api-key" to apiKey),
            body = body,
            timeoutMs = timeoutMs
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        val parts: JsonArray? = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
        val text = parts?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.content }
            ?.joinToString("")
        return text?.takeIf { it.isNotEmpty() } ?: throw IllegalStateException("Unexpected response shape from $id")
    }
}
