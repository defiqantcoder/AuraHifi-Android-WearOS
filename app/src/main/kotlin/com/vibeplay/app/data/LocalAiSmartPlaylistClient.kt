package com.vibeplay.app.data

import android.content.Context
import com.vibeplay.core.model.SmartPlaylistQuery
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class SmartPlaylistParserMode {
    OFFLINE_SQLITE,
    LOCAL_AI,
    GEMINI_CLOUD,
}

data class LocalAiConfig(
    val enabled: Boolean = false,
    val baseUrl: String = DEFAULT_BASE_URL,
    val modelOverride: String = "",
    val parserMode: SmartPlaylistParserMode = SmartPlaylistParserMode.OFFLINE_SQLITE,
) {
    companion object {
        const val DEFAULT_BASE_URL = "http://127.0.0.1:8080"
    }
}

/**
 * Persists opt-in Local AI (OpenAI-compatible / PocketPal AI) settings in private SharedPreferences.
 * No API key is required for localhost; `android:allowBackup="false"` keeps config local to the device.
 */
class LocalAiConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): LocalAiConfig {
        val modeName = prefs.getString(KEY_PARSER_MODE, SmartPlaylistParserMode.OFFLINE_SQLITE.name)
        val mode = runCatching { SmartPlaylistParserMode.valueOf(modeName.orEmpty()) }
            .getOrDefault(SmartPlaylistParserMode.OFFLINE_SQLITE)
        return LocalAiConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            baseUrl = prefs.getString(KEY_BASE_URL, LocalAiConfig.DEFAULT_BASE_URL)
                ?.trim()?.ifEmpty { LocalAiConfig.DEFAULT_BASE_URL }
                ?: LocalAiConfig.DEFAULT_BASE_URL,
            modelOverride = prefs.getString(KEY_MODEL_OVERRIDE, "").orEmpty().trim(),
            parserMode = mode,
        )
    }

    fun save(config: LocalAiConfig) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putString(KEY_BASE_URL, config.baseUrl.trim().ifEmpty { LocalAiConfig.DEFAULT_BASE_URL })
            .putString(KEY_MODEL_OVERRIDE, config.modelOverride.trim())
            .putString(KEY_PARSER_MODE, config.parserMode.name)
            .apply()
    }

    fun setParserMode(mode: SmartPlaylistParserMode) {
        prefs.edit().putString(KEY_PARSER_MODE, mode.name).apply()
    }

    companion object {
        private const val PREFS_NAME = "vibeplay_local_ai_prefs"
        private const val KEY_ENABLED = "local_ai_enabled"
        private const val KEY_BASE_URL = "local_ai_base_url"
        private const val KEY_MODEL_OVERRIDE = "local_ai_model"
        private const val KEY_PARSER_MODE = "smart_parser_mode"
    }
}

sealed interface LocalAiParseResult {
    data class Success(val query: SmartPlaylistQuery, val modelUsed: String) : LocalAiParseResult
    data class Failure(val reason: String) : LocalAiParseResult
}

/**
 * Opt-in OpenAI-compatible Local AI client (PocketPal AI / llama.cpp / Ollama / LM Studio)
 * that converts natural-language prompts into [SmartPlaylistQuery] JSON.
 */
object LocalAiSmartPlaylistClient {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val TEST_TIMEOUT_MS = 15_000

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
Return ONLY the JSON object with no explanation.
""".trimIndent()

    internal fun resolveChatCompletionsUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "${LocalAiConfig.DEFAULT_BASE_URL}/v1/chat/completions"
        return when {
            trimmed.endsWith("/chat/completions", ignoreCase = true) -> trimmed
            trimmed.endsWith("/v1", ignoreCase = true) -> "$trimmed/chat/completions"
            else -> "$trimmed/v1/chat/completions"
        }
    }

    /**
     * Allows `https://` for any valid host, and restricts cleartext `http://` strictly to
     * loopback (`127.0.0.1` or `localhost`) so prompts never traverse a LAN or WAN in cleartext.
     */
    internal fun isBaseUrlAllowed(urlStr: String): Boolean {
        val uri = runCatching { URI(urlStr.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.trim()?.lowercase()?.trimEnd('.')?.takeIf { it.isNotEmpty() } ?: return false
        return when (scheme) {
            "https" -> true
            "http" -> host == "127.0.0.1" || host == "localhost"
            else -> false
        }
    }

    internal fun resolveModelsUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "${LocalAiConfig.DEFAULT_BASE_URL}/v1/models"
        return when {
            trimmed.endsWith("/v1/chat/completions", ignoreCase = true) ->
                trimmed.removeSuffix("/chat/completions") + "/models"
            trimmed.endsWith("/chat/completions", ignoreCase = true) ->
                trimmed.removeSuffix("/chat/completions") + "/models"
            trimmed.endsWith("/v1", ignoreCase = true) -> "$trimmed/models"
            else -> "$trimmed/v1/models"
        }
    }

    /**
     * Extracts the first balanced JSON object from raw model output (handling markdown fences or prose).
     */
    internal fun extractJsonObject(raw: String): String? {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return stripped.substring(start, end + 1)
    }

    /**
     * Extracts a concise human-readable error message from OpenAI-compatible / llama.cpp error JSON
     * (e.g. `{"error":{"message":"Loading model","code":"no_model"}}`).
     */
    internal fun extractErrorDetail(rawBody: String): String? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching {
            val root = json.parseToJsonElement(trimmed).jsonObject
            val errEl = root["error"]
            when {
                errEl != null -> {
                    runCatching {
                        val obj = errEl.jsonObject
                        val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val code = obj["code"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        when {
                            msg.isNotEmpty() && code.isNotEmpty() && !msg.contains(code, ignoreCase = true) ->
                                "$msg ($code)"
                            msg.isNotEmpty() -> msg
                            code.isNotEmpty() -> code
                            else -> null
                        }
                    }.getOrNull() ?: runCatching {
                        errEl.jsonPrimitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    }.getOrNull()
                }
                else -> root["message"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
        val detail = parsed ?: trimmed.replace(Regex("\\s+"), " ")
        return detail.take(140).ifEmpty { null }
    }

    internal fun isTransientLoading503(code: Int, detail: String?): Boolean =
        code == 503 && detail?.contains("loading", ignoreCase = true) == true

    suspend fun testConnection(
        baseUrl: String,
        modelOverride: String = "",
    ): ApiKeyTestResult = withContext(Dispatchers.IO) {
        val modelsUrl = resolveModelsUrl(baseUrl)
        if (!isBaseUrlAllowed(modelsUrl)) {
            return@withContext ApiKeyTestResult(
                false,
                "Cleartext HTTP is only allowed for 127.0.0.1 / localhost (use HTTPS for remote hosts)",
            )
        }
        var discoveredModel: String? = null
        val modelsAttempt = runCatching {
            val conn = (URL(modelsUrl).openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = false
            conn.connectTimeout = TEST_TIMEOUT_MS
            conn.readTimeout = TEST_TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/json")
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                code to body
            } finally {
                conn.disconnect()
            }
        }

        modelsAttempt.onSuccess { (code, body) ->
            if (code in 200..299) {
                discoveredModel = runCatching {
                    json.parseToJsonElement(body).jsonObject["data"]
                        ?.jsonArray?.firstOrNull()
                        ?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
            }
        }

        // Probe /v1/chat/completions to confirm a model is actually loaded and ready for inference.
        // PocketPal AI / llama.cpp return HTTP 200 on /v1/models even when no model is loaded (503 no_model).
        val chatUrl = resolveChatCompletionsUrl(baseUrl)
        val model = modelOverride.trim().ifEmpty { discoveredModel?.ifBlank { null } ?: "local-model" }
        val label = discoveredModel ?: modelOverride.ifBlank { "OpenAI-compatible server" }
        runCatching {
            val payload = buildJsonObject {
                put("model", model)
                put("max_tokens", 1)
                put("temperature", 0.0)
                putJsonArray("messages") {
                    add(buildJsonObject { put("role", "user"); put("content", "Hi") })
                }
            }.toString()
            val (code, body) = postJson(chatUrl, payload, TEST_TIMEOUT_MS, TEST_TIMEOUT_MS)
            if (code in 200..299) {
                ApiKeyTestResult(true, "Connected · $label")
            } else {
                val detail = extractErrorDetail(body)
                val suffix = if (detail != null) ": $detail" else ""
                val hint = if (code == 503) " (ensure a model is loaded & disable Auto Offload)" else ""
                ApiKeyTestResult(false, "Local server HTTP $code$suffix$hint")
            }
        }.getOrElse { err ->
            ApiKeyTestResult(false, "Unreachable (${err.javaClass.simpleName})")
        }
    }

    suspend fun parsePrompt(
        prompt: String,
        config: LocalAiConfig,
    ): LocalAiParseResult = withContext(Dispatchers.IO) {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) return@withContext LocalAiParseResult.Failure("Prompt is empty")

        val endpoint = resolveChatCompletionsUrl(config.baseUrl)
        if (!isBaseUrlAllowed(endpoint)) {
            return@withContext LocalAiParseResult.Failure(
                "Cleartext HTTP is only allowed for 127.0.0.1 / localhost",
            )
        }
        val model = config.modelOverride.trim().ifEmpty { "local-model" }

        fun buildPayload(includeResponseFormat: Boolean): String = buildJsonObject {
            put("model", model)
            put("temperature", 0.1)
            put("max_tokens", 256)
            if (includeResponseFormat) {
                putJsonObject("response_format") {
                    put("type", "json_object")
                }
            }
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", SYSTEM_PROMPT) })
                add(buildJsonObject { put("role", "user"); put("content", cleaned) })
            }
        }.toString()

        runCatching {
            var (code, body) = postJson(endpoint, buildPayload(includeResponseFormat = true), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
            // Some lightweight local servers reject `response_format`; retry once without it.
            if (code == 400 || code == 422) {
                val retry = postJson(endpoint, buildPayload(includeResponseFormat = false), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
                code = retry.first
                body = retry.second
            }
            // Retry once after a short wait if the server reports the model is still loading (HTTP 503).
            if (isTransientLoading503(code, extractErrorDetail(body))) {
                delay(2_000L)
                val retry = postJson(endpoint, buildPayload(includeResponseFormat = true), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                val detail = extractErrorDetail(body)
                val message = if (detail != null) "Local AI HTTP $code: $detail" else "Local AI HTTP $code"
                return@withContext LocalAiParseResult.Failure(message)
            }

            val root = json.parseToJsonElement(body).jsonObject
            val actualModel = root["model"]?.jsonPrimitive?.contentOrNull?.ifBlank { model } ?: model
            val content = root["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")
                ?.jsonObject?.get("content")
                ?.jsonPrimitive?.contentOrNull
                ?: return@withContext LocalAiParseResult.Failure("Empty Local AI response")

            val jsonObj = extractJsonObject(content)
                ?: return@withContext LocalAiParseResult.Failure("Local AI did not return JSON")
            val query = runCatching {
                json.decodeFromString(SmartPlaylistQuery.serializer(), jsonObj)
            }.getOrElse {
                return@withContext LocalAiParseResult.Failure("Invalid SmartPlaylistQuery JSON")
            }
            LocalAiParseResult.Success(query = query, modelUsed = actualModel)
        }.getOrElse { err ->
            LocalAiParseResult.Failure("Local AI unreachable (${err.javaClass.simpleName})")
        }
    }

    private fun postJson(
        endpoint: String,
        payload: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Pair<Int, String> {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection)
        conn.requestMethod = "POST"
        conn.instanceFollowRedirects = false
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.setRequestProperty("Accept", "application/json")
        return try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }
}
