package app.trierarch.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/** In dp, with the real sizes: orb 68, buttons 48 high, the widest label about 170. */
class MenuPositionsTest {
    private val widths = listOf(118, 170, 116)

    @Test
    fun buttonsStayInsideClearOfTheOrbAndOfEachOther() {
        val screens = listOf(
            "inner" to (740 to 820),
            "inner, keyboard open" to (740 to 480),
            "cover" to (411 to 960),
            "cover, keyboard open" to (411 to 560),
            "cover, sideways" to (960 to 411),
            "narrow" to (360 to 780),
        )
        for ((name, area) in screens) {
            val (width, height) = area
            everyOrb(width, height) { orb ->
                val buttons = menuPositions(orb, widths, 48, 8, width, height)
                val at = "$name, orb at ${orb.left},${orb.top}: $buttons"
                assertTrue(at, buttons.all { it.isInside(width, height) })
                assertTrue(at, buttons.none { it.overlaps(orb) })
                assertTrue(at, buttons.zipWithNext().none { (a, b) -> a.overlaps(b) })
            }
        }
    }

    @Test
    fun buttonsStayInsideAnAreaTooLowForAllOfThem() {
        everyOrb(960, 130) { orb ->
            val buttons = menuPositions(orb, widths, 48, 8, 960, 130)
            assertTrue("$orb: $buttons", buttons.all { it.isInside(960, 130) })
            assertTrue("$orb: $buttons", buttons.map { it.top }.toSet().size == buttons.size)
        }
    }

    private fun everyOrb(width: Int, height: Int, check: (MenuBox) -> Unit) {
        for (left in 0..width - 68 step 4) for (top in 0..height - 68 step 4) check(MenuBox(left, top, 68, 68))
    }

    private fun MenuBox.isInside(width: Int, height: Int) =
        left >= 0 && top >= 0 && right <= width && bottom <= height

    private fun MenuBox.overlaps(other: MenuBox) =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}
