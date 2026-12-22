package com.vibeplay.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcLyricsParserTest {

    @Test
    fun parsesTimestampsAndSortsMultipleTags() {
        val lrc = """
            [ar:Test Artist]
            [00:12.50]First line
            [00:05.00][00:25.100]Chorus line
            [01:02.05]Final line
        """.trimIndent()

        val parsed = LrcLyricsParser.parse(lrc)
        assertEquals(4, parsed.size)
        assertEquals(5_000L, parsed[0].timestampMs)
        assertEquals("Chorus line", parsed[0].text)
        assertEquals(12_500L, parsed[1].timestampMs)
        assertEquals("First line", parsed[1].text)
        assertEquals(25_100L, parsed[2].timestampMs)
        assertEquals(62_050L, parsed[3].timestampMs)

        assertEquals(-1, LrcLyricsParser.activeLineIndex(parsed, 1_000L))
        assertEquals(0, LrcLyricsParser.activeLineIndex(parsed, 5_000L))
        assertEquals(1, LrcLyricsParser.activeLineIndex(parsed, 20_000L))
        assertEquals(3, LrcLyricsParser.activeLineIndex(parsed, 90_000L))
    }

    @Test
    fun blankInputReturnsEmptyList() {
        assertTrue(LrcLyricsParser.parse("   \n\n  ").isEmpty())
        assertEquals(-1, LrcLyricsParser.activeLineIndex(emptyList(), 500L))
    }
}
