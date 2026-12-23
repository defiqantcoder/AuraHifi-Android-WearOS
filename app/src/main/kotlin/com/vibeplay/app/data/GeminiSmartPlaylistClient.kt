package com.vibeplay.app.data

import com.vibeplay.core.model.SmartPlaylistQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

sealed interface GeminiParseResult {
    data class Success(val query: SmartPlaylistQuery, val modelUsed: String) : GeminiParseResult
    data class Failure(val reason: String) : GeminiParseResult
}

/**
 * Opt-in HTTPS client for Gemini `generateContent` API.
 * Converts natural-language playlist descriptions into structured [SmartPlaylistQuery] JSON.
 * Falls back gracefully if network fails or the key is invalid; never logs API keys.
 */
object GeminiSmartPlaylistClient {

    private const val TIMEOUT_MS = 12_000
    private val CANDIDATE_MODELS = listOf("gemini-2.0-flash", "gemini-1.5-flash")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val SYSTEM_PROMPT = """
You translate natural-language music smart playlist requests into a single JSON object.
Allowed keys (omit unknown keys, use null when unspecified):
- artist: string or null
- album: string or null
- genre: string or null
- minBpm: number or null (float, e.g. 115.0)
- maxBpm: number or null (float, e.g. 128.0)
- minDanceability: number or null (0.0 to 1.0)
- maxDanceability: number or null (0.0 to 1.0)
- minEnergy: number or null (0.0 to 1.0)
- musicalKey: string or null (e.g. "C", "F#", "A")
- musicalScale: "major" | "minor" | null
- camelotKey: string or null (e.g. "8A", "11B")
- minPlayCount: integer or null
- losslessOnly: boolean (default false; true for lossless/flac/alac/wav/dsd/hi-res)
- favoritesOnly: boolean (default false; true for favorites/liked/loved)
- sortBy: one of "title", "artist", "album", "bpm", "danceability", "added_at", "play_count"
- ascending: boolean (default true)
Return ONLY the JSON object.
""".trimIndent()

    suspend fun parsePrompt(prompt: String, apiKey: String): GeminiParseResult =
        withContext(Dispatchers.IO) {
            val cleaned = prompt.trim()
            if (cleaned.isEmpty()) {
                return@withContext GeminiParseResult.Failure("Prompt is empty")
            }
            if (apiKey.isBlank()) {
                return@withContext GeminiParseResult.Failure("No Gemini API key configured")
            }

            var lastError = "Unable to reach Gemini"
            for (model in CANDIDATE_MODELS) {
                val attempt = runCatching { callModel(model, cleaned, apiKey.trim()) }
                    .getOrElse { err ->
                        lastError = err.javaClass.simpleName.ifBlank { "Network error" }
                        null
                    }
                if (attempt is GeminiParseResult.Success) return@withContext attempt
                if (attempt is GeminiParseResult.Failure) {
                    lastError = attempt.reason
                    if (!attempt.reason.contains("404")) {
                        return@withContext attempt
                    }
                }
            }
            GeminiParseResult.Failure(lastError)
        }

    private fun callModel(model: String, userPrompt: String, apiKey: String): GeminiParseResult {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection)
        conn.requestMethod = "POST"
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.setRequestProperty("x-goog-api-key", apiKey)

        val requestPayload = buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    add(buildJsonObject { put("text", SYSTEM_PROMPT) })
                }
            }
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            add(buildJsonObject { put("text", userPrompt) })
                        }
                    },
                )
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.1)
                put("responseMimeType", "application/json")
            }
        }.toString()

        return try {
            conn.outputStream.use { out ->
                out.write(requestPayload.toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return GeminiParseResult.Failure("Gemini HTTP $code")
            }
            val text = runCatching {
                json.parseToJsonElement(body).jsonObject["candidates"]
                    ?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")
                    ?.jsonObject?.get("parts")
                    ?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")
                    ?.jsonPrimitive?.content
            }.getOrNull() ?: return GeminiParseResult.Failure("Empty Gemini response")

            val stripped = text.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val query = runCatching {
                json.decodeFromString(SmartPlaylistQuery.serializer(), stripped)
            }.getOrElse {
                return GeminiParseResult.Failure("Invalid JSON returned by Gemini")
            }
            GeminiParseResult.Success(query = query, modelUsed = model)
        } finally {
            conn.disconnect()
        }
    }
}
