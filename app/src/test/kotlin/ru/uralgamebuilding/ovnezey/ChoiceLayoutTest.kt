package ru.uralgamebuilding.ovnezey

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChoiceLayoutTest {
    private val bounds = ChoiceBounds(left = 48, top = 160, right = 1872, bottom = 1032) // 1824 x 872

    @Test
    fun centerRemainsAtTargetAcrossAllFourTextSizeSteps() {
        val expectedCenterX = bounds.left + 0.5f * (bounds.right - bounds.left)
        val expectedCenterY = bounds.top + 0.5f * (bounds.bottom - bounds.top)

        val sizes = listOf(
            320 to 180,  // мелкий
            440 to 260,  // обычный
            620 to 400,  // крупный
            900 to 620,  // очень крупный
        )

        for ((w, h) in sizes) {
            val p = ChoiceLayout.computePlacement(bounds, w, h, 0.50f, 0.50f)
            assertFalse(p.needsScroll)
            assertEquals(w, p.width)
            assertEquals(h, p.height)
            assertEquals(expectedCenterX, p.left + p.width / 2f, 1f)
            assertEquals(expectedCenterY, p.top + p.height / 2f, 1f)
        }
    }

    @Test
    fun offCenterCoordinatesPositionGroupCenter() {
        val p = ChoiceLayout.computePlacement(bounds, 400, 200, 0.25f, 0.75f)
        assertFalse(p.needsScroll)
        val cx = p.left + p.width / 2f
        val cy = p.top + p.height / 2f
        assertEquals(bounds.left + 0.25f * (bounds.right - bounds.left), cx, 1f)
        assertEquals(bounds.top + 0.75f * (bounds.bottom - bounds.top), cy, 1f)
    }

    @Test
    fun edgeCoordinatesClampInsideAvailableBounds() {
        val topLeft = ChoiceLayout.computePlacement(bounds, 400, 200, 0f, 0f)
        assertEquals(bounds.left, topLeft.left)
        assertEquals(bounds.top, topLeft.top)

        val bottomRight = ChoiceLayout.computePlacement(bounds, 400, 200, 1f, 1f)
        assertEquals(bounds.right, bottomRight.left + bottomRight.width)
        assertEquals(bounds.bottom, bottomRight.top + bottomRight.height)
    }

    @Test
    fun verticalOverflowConstrainsHeightAndEnablesScrollingFromTop() {
        val availH = bounds.bottom - bounds.top
        val p = ChoiceLayout.computePlacement(bounds, 700, availH + 350, 0.50f, 0.50f)
        assertTrue(p.needsScroll)
        assertEquals(bounds.top, p.top)
        assertEquals(availH, p.height)
        assertEquals(700, p.width)
    }
}
