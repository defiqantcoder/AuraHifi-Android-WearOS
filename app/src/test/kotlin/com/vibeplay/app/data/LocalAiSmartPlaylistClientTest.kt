package com.vibeplay.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAiSmartPlaylistClientTest {

    @Test
    fun resolvesChatCompletionsAndModelsUrlsCleanly() {
        assertEquals(
            "http://127.0.0.1:8080/v1/chat/completions",
            LocalAiSmartPlaylistClient.resolveChatCompletionsUrl("http://127.0.0.1:8080"),
        )
        assertEquals(
            "http://127.0.0.1:8080/v1/chat/completions",
            LocalAiSmartPlaylistClient.resolveChatCompletionsUrl("http://127.0.0.1:8080/v1/"),
        )
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            LocalAiSmartPlaylistClient.resolveChatCompletionsUrl("http://127.0.0.1:11434/v1/chat/completions"),
        )
        assertEquals(
            "http://127.0.0.1:8080/v1/models",
            LocalAiSmartPlaylistClient.resolveModelsUrl("http://127.0.0.1:8080/v1/chat/completions"),
        )
    }

    @Test
    fun allowsHttpOnlyForLoopbackAndRejectsRemoteCleartext() {
        assertTrue(LocalAiSmartPlaylistClient.isBaseUrlAllowed("http://127.0.0.1:8080/v1/chat/completions"))
        assertTrue(LocalAiSmartPlaylistClient.isBaseUrlAllowed("http://localhost:11434/v1/models"))
        assertTrue(LocalAiSmartPlaylistClient.isBaseUrlAllowed("https://llm.example.com/v1/chat/completions"))

        assertFalse(LocalAiSmartPlaylistClient.isBaseUrlAllowed("http://192.168.1.42:8080/v1/chat/completions"))
        assertFalse(LocalAiSmartPlaylistClient.isBaseUrlAllowed("http://10.0.0.5:8080/v1/models"))
        assertFalse(LocalAiSmartPlaylistClient.isBaseUrlAllowed("http://example.com/v1/chat/completions"))
        assertFalse(LocalAiSmartPlaylistClient.isBaseUrlAllowed("http://localhost.evil.com:8080/v1/models"))
        assertFalse(LocalAiSmartPlaylistClient.isBaseUrlAllowed("ftp://127.0.0.1/v1/models"))
    }

    @Test
    fun extractsJsonObjectFromFencedOrChattyModelOutput() {
        val fenced = "Here is your filter:\n```json\n{\"genre\":\"jazz\",\"losslessOnly\":true}\n```"
        assertEquals(
            "{\"genre\":\"jazz\",\"losslessOnly\":true}",
            LocalAiSmartPlaylistClient.extractJsonObject(fenced),
        )
        assertNull(LocalAiSmartPlaylistClient.extractJsonObject("No JSON here"))
    }
}
