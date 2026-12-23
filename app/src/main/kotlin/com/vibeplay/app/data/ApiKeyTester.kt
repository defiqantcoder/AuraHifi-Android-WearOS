package com.vibeplay.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class ApiKeyTestResult(
    val success: Boolean,
    val message: String,
)

/**
 * Performs lightweight live HTTPS validation checks for user-supplied API keys.
 * Keys are never logged and never echoed back in error strings.
 */
object ApiKeyTester {

    private const val TIMEOUT_MS = 8_000
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun test(provider: ApiKeyProvider, rawCredential: String): ApiKeyTestResult =
        withContext(Dispatchers.IO) {
            val credential = rawCredential.trim()
            if (credential.isEmpty()) {
                return@withContext ApiKeyTestResult(false, "No key entered")
            }
            runCatching {
                when (provider) {
                    ApiKeyProvider.GEMINI -> testGemini(credential)
                    ApiKeyProvider.DISCOGS -> testDiscogs(credential)
                    ApiKeyProvider.MUSICBRAINZ -> testMusicBrainz(credential)
                    ApiKeyProvider.ACOUSTID -> testAcoustId(credential)
                }
            }.getOrElse { err ->
                ApiKeyTestResult(false, err.javaClass.simpleName.ifBlank { "Network error" })
            }
        }

    private fun testGemini(apiKey: String): ApiKeyTestResult {
        val conn = openConnection("https://generativelanguage.googleapis.com/v1beta/models")
        conn.setRequestProperty("x-goog-api-key", apiKey)
        return conn.useResponse { code, _ ->
            when (code) {
                200 -> ApiKeyTestResult(true, "Valid · Gemini API reachable")
                400, 401, 403 -> ApiKeyTestResult(false, "Rejected (HTTP $code)")
                else -> ApiKeyTestResult(false, "Unexpected HTTP $code")
            }
        }
    }

    private fun testDiscogs(token: String): ApiKeyTestResult {
        val conn = openConnection("https://api.discogs.com/oauth/identity")
        conn.setRequestProperty("Authorization", "Discogs token=$token")
        conn.setRequestProperty("User-Agent", "AuraHiFi/0.1 (+https://github.com/defiqantcoder/AuraHifi-Android-WearOS)")
        return conn.useResponse { code, body ->
            when (code) {
                200 -> {
                    val user = runCatching {
                        json.parseToJsonElement(body).jsonObject["username"]?.jsonPrimitive?.content
                    }.getOrNull()
                    if (!user.isNullOrBlank()) {
                        ApiKeyTestResult(true, "Valid · @$user")
                    } else {
                        ApiKeyTestResult(true, "Valid · Discogs verified")
                    }
                }
                401, 403 -> ApiKeyTestResult(false, "Invalid token (HTTP $code)")
                429 -> ApiKeyTestResult(false, "Rate limited (HTTP 429)")
                else -> ApiKeyTestResult(false, "Unexpected HTTP $code")
            }
        }
    }

    private fun testMusicBrainz(contactOrUa: String): ApiKeyTestResult {
        val userAgent = formatMusicBrainzUserAgent(contactOrUa)
        val conn = openConnection(
            "https://musicbrainz.org/ws/2/artist/5b11f4ce-a62d-471e-81fc-a69a8278c7da?fmt=json",
        )
        conn.setRequestProperty("User-Agent", userAgent)
        return conn.useResponse { code, _ ->
            when (code) {
                200 -> ApiKeyTestResult(true, "Valid · MusicBrainz reachable")
                503 -> ApiKeyTestResult(false, "Rate limited (HTTP 503)")
                else -> ApiKeyTestResult(false, "HTTP $code")
            }
        }
    }

    private fun testAcoustId(apiKey: String): ApiKeyTestResult {
        val encoded = URLEncoder.encode(apiKey, "UTF-8")
        val url = "https://api.acoustid.org/v2/lookup?client=$encoded&meta=recordings&duration=180&fingerprint=AQAA"
        val conn = openConnection(url)
        conn.setRequestProperty("User-Agent", "AuraHiFi/0.1 (+https://github.com/defiqantcoder/AuraHifi-Android-WearOS)")
        return conn.useResponse { code, body ->
            val errCode = runCatching {
                json.parseToJsonElement(body).jsonObject["error"]
                    ?.jsonObject?.get("code")?.jsonPrimitive?.intOrNull
            }.getOrNull()
            when {
                code == 200 -> ApiKeyTestResult(true, "Valid · AcoustID verified")
                errCode == 4 -> ApiKeyTestResult(false, "Invalid AcoustID API key")
                errCode == 3 -> ApiKeyTestResult(true, "Valid · Key accepted by AcoustID")
                code == 400 && errCode != null -> ApiKeyTestResult(false, "AcoustID error code $errCode")
                else -> ApiKeyTestResult(false, "HTTP $code")
            }
        }
    }

    internal fun formatMusicBrainzUserAgent(contactOrUa: String): String {
        val trimmed = contactOrUa.trim()
        if (trimmed.isEmpty()) {
            return "AuraHiFi/0.1 (+https://github.com/defiqantcoder/AuraHifi-Android-WearOS)"
        }
        return if (trimmed.contains('/') && (trimmed.contains('(') || trimmed.contains('@'))) {
            trimmed
        } else {
            "AuraHiFi/0.1 ( $trimmed )"
        }
    }

    private fun openConnection(urlStr: String): HttpURLConnection {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private inline fun <T> HttpURLConnection.useResponse(block: (code: Int, body: String) -> T): T {
        return try {
            val code = responseCode
            val stream = if (code in 200..299) inputStream else errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            block(code, body)
        } finally {
            disconnect()
        }
    }
}
