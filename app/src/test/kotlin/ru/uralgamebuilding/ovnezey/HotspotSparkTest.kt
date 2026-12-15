package ru.uralgamebuilding.ovnezey

import ru.uralgamebuilding.ovnezey.engine.Node
import ru.uralgamebuilding.ovnezey.engine.ScriptParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HotspotSparkTest {

    @Test
    fun durationIsZeroWhenCountIsZeroOrNegative() {
        val sparkZero = TapSparkFx(x = 0.5f, y = 0.5f, count = 0, startTimeMs = 1000L)
        val sparkNegative = TapSparkFx(x = 0.5f, y = 0.5f, count = -2, startTimeMs = 1000L)

        assertEquals(0L, sparkZero.durationMs)
        assertEquals(0L, sparkNegative.durationMs)
    }

    @Test
    fun durationCalculatesCorrectlyForPositiveCounts() {
        // count = 1: 0 * 120 + 350 = 350
        val spark1 = TapSparkFx(x = 0.2f, y = 0.7f, count = 1, startTimeMs = 0L)
        assertEquals(350L, spark1.durationMs)

        // count = 3: 2 * 120 + 350 = 590
        val spark3 = TapSparkFx(x = 0.2f, y = 0.7f, count = 3, startTimeMs = 0L)
        assertEquals(590L, spark3.durationMs)

        // count = 5: 4 * 120 + 350 = 830
        val spark5 = TapSparkFx(x = 0.2f, y = 0.7f, count = 5, startTimeMs = 0L)
        assertEquals(830L, spark5.durationMs)
    }

    @Test
    fun touchCoordinatesClampingInsideHotspotBounds() {
        // Simulated spot: x=0.20, y=0.69, w=0.08, h=0.11
        val spotX = 0.20f
        val spotY = 0.69f
        val spotW = 0.08f
        val spotH = 0.11f

        // Touch slightly inside
        val rawTouchX = 0.23f
        val rawTouchY = 0.72f

        val clampedX = rawTouchX.coerceIn(spotX, spotX + spotW)
        val clampedY = rawTouchY.coerceIn(spotY, spotY + spotH)

        assertEquals(0.23f, clampedX, 0.001f)
        assertEquals(0.72f, clampedY, 0.001f)

        // Touch outside left/top
        val outLeftX = 0.15f
        val outTopY = 0.50f
        assertEquals(spotX, outLeftX.coerceIn(spotX, spotX + spotW), 0.001f)
        assertEquals(spotY, outTopY.coerceIn(spotY, spotY + spotH), 0.001f)

        // Touch outside right/bottom
        val outRightX = 0.35f
        val outBottomY = 0.90f
        assertEquals(spotX + spotW, outRightX.coerceIn(spotX, spotX + spotW), 0.001f)
        assertEquals(spotY + spotH, outBottomY.coerceIn(spotY, spotY + spotH), 0.001f)

        // Fallback center point calculation
        val centerX = spotX + spotW / 2f
        val centerY = spotY + spotH / 2f
        assertEquals(0.24f, centerX, 0.001f)
        assertEquals(0.745f, centerY, 0.001f)
        assertTrue(centerX in spotX..(spotX + spotW))
        assertTrue(centerY in spotY..(spotY + spotH))
    }

    @Test
    fun scriptParserParsesSparksParameterOnHotspot() {
        val script = """
            @scene start
            @goto test_scene
            @scene test_scene
            @explore
            * table 0.20 0.69 0.08 0.11 Стол -> apt_table sparks:3
            * door 0.50 0.50 0.10 0.10 Дверь -> next_scene
            @scene apt_table
            @end
            @scene next_scene
            @end
        """.trimIndent()

        val story = ScriptParser.parse(script)
        val explore = story.scenes.getValue("test_scene").single() as Node.Explore

        assertEquals(3, explore.hotspots[0].sparks)
        assertEquals(0, explore.hotspots[1].sparks)
    }
}
