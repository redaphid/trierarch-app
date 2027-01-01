package app.trierarch.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class AnimationFrameRateTest {
    private fun panel(firstId: Int, width: Int, height: Int, seamless: List<Float>, alone: Float) =
        seamless.mapIndexed { i, rate -> PanelMode(firstId + i, width, height, rate, seamless - rate) } +
            PanelMode(firstId + seamless.size, width, height, alone)

    private val inner = panel(1, 2232, 2484, listOf(24f, 30f, 60f, 120f), alone = 90f)
    private val cover = panel(11, 1080, 2520, listOf(60f, 120f), alone = 165f)

    private fun List<PanelMode>.at(rate: Float) = highestSeamlessRate(first { it.rate == rate }, this)

    /** What Android reports while it runs the panel, or only this app, at [rate]. */
    private fun List<PanelMode>.slowedTo(rate: Float): Float {
        val standIn = PanelMode(STAND_IN_MODE_ID, first().width, first().height, rate)
        return highestSeamlessRate(standIn, this + standIn)
    }

    @Test
    fun `asks for 120 when the first reading is a stand-in at 30`() {
        assertEquals(120f, inner.slowedTo(30f))
    }

    @Test
    fun `asks for 120 at 30 on a panel without a 30 Hz mode`() {
        assertEquals(120f, inner.filter { it.rate >= 60f }.slowedTo(30f))
        assertEquals(120f, cover.slowedTo(30f))
    }

    @Test
    fun `keeps asking for 120 as the panel slows down`() {
        assertEquals(120f, inner.at(120f))
        assertEquals(120f, inner.slowedTo(60f))
        assertEquals(120f, inner.slowedTo(30f))
    }

    @Test
    fun `asks for 120 from a real 30 Hz mode`() {
        assertEquals(120f, inner.at(30f))
    }

    @Test
    fun `stays at a rate with no seamless alternative`() {
        assertEquals(90f, inner.at(90f))
        assertEquals(90f, inner.slowedTo(45f))
        assertEquals(165f, cover.at(165f))
        assertEquals(165f, cover.slowedTo(55f))
        assertEquals(165f, cover.slowedTo(82.5f))
    }

    @Test
    fun `never asks for 165 from 120 on the cover`() {
        assertEquals(120f, cover.at(120f))
        assertEquals(120f, cover.slowedTo(60f))
    }

    @Test
    fun `each panel answers for itself across a fold`() {
        assertEquals(165f, cover.at(165f))
        assertEquals(120f, inner.slowedTo(30f))
        assertEquals(120f, cover.slowedTo(30f))
    }

    @Test
    fun `ignores modes of another size`() {
        val halfSize = PanelMode(21, 1116, 1242, 240f)
        assertEquals(120f, (inner + halfSize).slowedTo(30f))
    }

    @Test
    fun `falls back to the seamless modes when no rate fits`() {
        assertEquals(120f, inner.slowedTo(80f))
    }

    @Test
    fun `keeps the reported rate when the panel lists nothing at this size`() {
        assertEquals(60f, highestSeamlessRate(PanelMode(STAND_IN_MODE_ID, 1080, 2520, 60f), inner))
    }
}
