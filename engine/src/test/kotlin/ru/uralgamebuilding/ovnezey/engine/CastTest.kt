package ru.uralgamebuilding.ovnezey.engine

import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CastTest {
    private fun runner(body: String) = StoryRunner(ScriptParser.parse("@scene start\n$body\n"))

    @Test
    fun castIsSetReplacedAndClearedByEmptyCommand() {
        val r = runner("@cast a:0.2 b:0.8:f\n> x\n@cast c:0.5\n> y\n@cast\n> z\n@end")
        assertEquals(listOf(CastMember("a", 0.2f), CastMember("b", 0.8f, true)), r.state.cast)
        r.advance()
        assertEquals(listOf(CastMember("c", 0.5f)), r.state.cast)
        r.advance()
        assertTrue(r.state.cast.isEmpty())
    }

    @Test
    fun changingLocationClearsCastButSameLocationKeepsIt() {
        val r = runner("@location l1 Один\n@cast a:0.2\n@location l1\n> x\n@location l2 Два\n> y\n@end")
        assertEquals(1, r.state.cast.size)
        r.advance()
        assertTrue(r.state.cast.isEmpty())
    }

    @Test
    fun resetClearsCast() {
        val r = runner("@cast a:0.2\n@reset\n> x\n@end")
        assertTrue(r.state.cast.isEmpty())
    }

    @Test
    fun invalidCastIsRejected() {
        assertFailsWith<StoryParseException> { ScriptParser.parse("@scene start\n@cast a\n@end\n") }
        assertFailsWith<StoryParseException> { ScriptParser.parse("@scene start\n@cast a:1.5\n@end\n") }
        assertFailsWith<StoryParseException> { ScriptParser.parse("@scene start\n@cast a:0.5:x\n@end\n") }
    }

    @Test
    fun castSurvivesSaveAndOldSavesWithoutCastStillLoad() {
        val state = GameState("start", 2, location = "l1", cast = listOf(
            CastMember("a", 0.25f),
            CastMember("b", 0.75f, true),
            CastMember("c", 0.50f, bottom = 0.85f, scale = 0.8f)
        ))
        val text = SaveFormat.encode(SaveData(state, "s", 1, 5L))
        assertEquals(state, (SaveFormat.decode(text) as DecodeResult.Ok).data.state)
        val body = text.lines().filter { it.isNotEmpty() && !it.startsWith("cast=") && !it.startsWith("crc32=") }.joinToString("") { it + "\n" }
        val crc = CRC32().apply { update(body.toByteArray(Charsets.UTF_8)) }.value
        val old = (SaveFormat.decode(body + "crc32=%08X\n".format(crc)) as DecodeResult.Ok).data.state
        assertTrue(old.cast.isEmpty())
        assertEquals("l1", old.location)
    }

    @Test
    fun castWithScaleIsParsedCorrectly() {
        val r = runner("@cast a:0.3:0.9:0.5 b:0.7:_:1.5:f\n> x\n@end")
        assertEquals(2, r.state.cast.size)
        assertEquals(CastMember("a", 0.3f, bottom = 0.9f, scale = 0.5f), r.state.cast[0])
        assertEquals(CastMember("b", 0.7f, flip = true, bottom = null, scale = 1.5f), r.state.cast[1])
    }

    @Test
    fun invalidScaleIsRejected() {
        assertFailsWith<StoryParseException> { ScriptParser.parse("@scene start\n@cast a:0.5:0.9:0\n@end\n") }
        assertFailsWith<StoryParseException> { ScriptParser.parse("@scene start\n@cast a:0.5:0.9:-1\n@end\n") }
    }
}
