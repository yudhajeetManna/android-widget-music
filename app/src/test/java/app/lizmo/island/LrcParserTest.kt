package app.lizmo.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {
    @Test
    fun standardLrcBuildsWeightedWords() {
        val lines = LrcParser.parse("[00:10.00]Hello world today!\n[00:13.00]Next line here\n[00:16.00]", 20_000L)
        assertEquals(3, lines.size)
        assertFalse(lines[0].exactWords)
        assertEquals(listOf("Hello", "world", "today!"), lines[0].words.map { it.text })
        assertTrue(lines[0].words[0].space)
        assertFalse(lines[0].words[2].space)
        assertTrue(lines[0].words.first().t >= 10_000L)
        assertTrue(lines[0].words.last().t + lines[0].words.last().d <= 13_000L)
        assertEquals("", lines[2].text)
    }

    @Test
    fun enhancedLrcParsesExactWordTagsAndSpaces() {
        val lines = LrcParser.parse("[00:05.00]<00:05.00>Hel<00:05.30>lo<00:05.50> world <00:06.10>", 20_000L)
        assertEquals(1, lines.size)
        assertTrue(lines[0].exactWords)
        assertEquals("Hello world", lines[0].text)
        assertEquals(3, lines[0].words.size)
        assertEquals("Hel", lines[0].words[0].text)
        assertFalse(lines[0].words[0].space)
        assertEquals(5000L, lines[0].words[0].t)
        assertEquals(300L, lines[0].words[0].d)
        assertEquals("lo", lines[0].words[1].text)
        assertTrue(lines[0].words[1].space)
        assertEquals("world", lines[0].words[2].text)
        assertEquals(600L, lines[0].words[2].d)
    }

    @Test
    fun neteaseYrcParsesWordsAndCjkCharacters() {
        val yrc = """
            {"t":0,"c":[{"tx":"info"}]}
            [1000,2000](1000,400,0)Keep (1400,600,0)smiling
            [3500,1500](3500,500,0)君(4000,500,0)の(4500,500,0)声
        """.trimIndent()
        val lines = LrcParser.parseYrc(yrc, 10_000L)
        assertEquals(2, lines.size)
        assertTrue(lines[0].exactWords)
        assertEquals("Keep smiling", lines[0].text)
        assertEquals(1000L, lines[0].words[0].t)
        assertEquals(400L, lines[0].words[0].d)
        assertEquals(listOf("君", "の", "声"), lines[1].words.map { it.text })
    }

    @Test
    fun multiTimestampAndCreditsHandledCleanly() {
        val lines = LrcParser.parse("[00:01.00]Lyrics by: Someone\n[00:10.00][00:40.00]Chorus line", 60_000L)
        assertEquals(2, lines.size)
        assertEquals(10_000L, lines[0].t)
        assertEquals(40_000L, lines[1].t)
    }
}
