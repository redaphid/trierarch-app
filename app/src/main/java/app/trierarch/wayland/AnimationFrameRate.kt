package app.trierarch.wayland

import android.os.Build
import android.view.Display
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.roundToInt

/** [alternatives] are the rates the panel reaches from this mode without a visible interruption. */
internal data class PanelMode(
    val id: Int,
    val width: Int,
    val height: Int,
    val rate: Float,
    val alternatives: List<Float> = emptyList(),
) {
    val highestRate: Float get() = maxOf(rate, alternatives.maxOrNull() ?: 0f)
}

@RequiresApi(Build.VERSION_CODES.S)
internal fun Display.Mode.toPanelMode() =
    PanelMode(modeId, physicalWidth, physicalHeight, refreshRate, alternativeRefreshRates.toList())

/** Display.DISPLAY_MODE_ID_FOR_FRAME_RATE_OVERRIDE, which the SDK hides. */
internal const val STAND_IN_MODE_ID = 0xFF

/**
 * The highest rate the panel can reach from [current] without a visible interruption.
 *
 * An app that targets SDK 30 or lower is not told the panel's mode while Android
 * runs it slower. It gets a stand-in with the slower rate and no alternatives, so
 * look for the modes the panel may really be in: the stand-in's rate divides theirs.
 */
internal fun highestSeamlessRate(current: PanelMode, supported: List<PanelMode>): Float {
    if (current.id != STAND_IN_MODE_ID) return current.highestRate
    val sameSize = supported.filter {
        it.id != STAND_IN_MODE_ID && it.width == current.width && it.height == current.height
    }
    val possible = sameSize.filter { current.rate divides it.rate }
        .ifEmpty { sameSize.filter { it.alternatives.isNotEmpty() } }
    return possible.maxOfOrNull { it.highestRate } ?: current.rate
}

private infix fun Float.divides(rate: Float): Boolean {
    val times = rate / this
    return times.roundToInt() >= 1 && abs(times - times.roundToInt()) < 0.01f
}
