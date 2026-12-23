package com.vibeplay.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun extractsJsonObjectFromFencedOrChattyModelOutput() {
        val fenced = "Here is your filter:\n```json\n{\"genre\":\"jazz\",\"losslessOnly\":true}\n```"
        assertEquals(
            "{\"genre\":\"jazz\",\"losslessOnly\":true}",
            LocalAiSmartPlaylistClient.extractJsonObject(fenced),
        )
        assertNull(LocalAiSmartPlaylistClient.extractJsonObject("No JSON here"))
    }
}
