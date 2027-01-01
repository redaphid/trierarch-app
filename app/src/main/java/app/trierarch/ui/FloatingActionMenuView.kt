package app.trierarch.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PointF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.min
import kotlin.math.roundToInt

data class FloatingMenuAction(
    val id: String,
    val icon: Int,
    val label: String,
    val contentDescription: String,
    val onClick: () -> Unit,
)

/**
 * A draggable in-app action menu.
 */
class FloatingActionMenuView(
    context: Context,
    preferences: SharedPreferences,
) : FrameLayout(context) {
    private val satelliteHeight = context.dp(48)
    private val satellites = mutableListOf<View>()
    private val mainOrb = FloatingMenuOrbView(
        context = context,
        preferences = preferences,
        onClick = ::toggle,
        onDragStarted = { collapse(withBounce = false) },
        onPositionChanged = { if (expanded) placeSatellites(animate = false) },
    )

    private var expanded = false
    private var imeBottomInset = 0

    init {
        clipChildren = false
        clipToPadding = false
        addView(mainOrb)
    }

    fun setImeBottomInset(inset: Int) {
        imeBottomInset = inset.coerceAtLeast(0)
        mainOrb.setImeBottomInset(imeBottomInset)
        if (expanded) post { placeSatellites(animate = false) }
    }

    /** Replaces the actions available for the active presentation surface. */
    fun setActions(actions: List<FloatingMenuAction>) {
        collapseImmediately()
        satellites.forEach(::removeView)
        satellites.clear()
        actions.forEach { action ->
            createSatellite(action).also { satellite ->
                satellites += satellite
                addView(satellite)
            }
        }
        visibility = if (actions.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun collapseImmediately() {
        expanded = false
        mainOrb.cancelShellMotion()
        satellites.forEach { satellite ->
            satellite.animate().cancel()
            satellite.visibility = View.INVISIBLE
            satellite.alpha = 0f
            satellite.scaleX = COLLAPSED_SCALE
            satellite.scaleY = COLLAPSED_SCALE
        }
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        post {
            mainOrb.refreshPosition()
            if (expanded) placeSatellites(animate = false)
        }
    }

    private fun toggle() {
        if (satellites.isEmpty()) return
        if (expanded) collapse() else expand()
    }

    private fun expand() {
        if (expanded) return
        expanded = true
        mainOrb.playShellBounce(launching = true)
        val targets = satelliteTargets()
        satellites.zip(targets).forEachIndexed { index, (satellite, target) ->
            val origin = satelliteOrigin(satellite)
            satellite.animate().cancel()
            satellite.x = origin.x
            satellite.y = origin.y
            satellite.alpha = 0f
            satellite.scaleX = COLLAPSED_SCALE
            satellite.scaleY = COLLAPSED_SCALE
            satellite.visibility = View.VISIBLE
            satellite.animate()
                .x(target.x)
                .y(target.y)
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(BOUNCE_LAUNCH_DELAY + index * STAGGER_MILLIS)
                .setDuration(EXPAND_MILLIS)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun collapse(withBounce: Boolean = true) {
        if (!expanded) return
        expanded = false
        if (withBounce) mainOrb.playShellBounce(launching = false)
        val launchDelay = if (withBounce) BOUNCE_LAUNCH_DELAY else 0L
        satellites.forEachIndexed { index, satellite ->
            val origin = satelliteOrigin(satellite)
            satellite.animate().cancel()
            satellite.animate()
                .x(origin.x)
                .y(origin.y)
                .alpha(0f)
                .scaleX(COLLAPSED_SCALE)
                .scaleY(COLLAPSED_SCALE)
                .setStartDelay(launchDelay + (satellites.lastIndex - index) * COLLAPSE_STAGGER_MILLIS)
                .setDuration(COLLAPSE_MILLIS)
                .withEndAction { if (!expanded) satellite.visibility = View.INVISIBLE }
                .start()
        }
    }

    private fun placeSatellites(animate: Boolean) {
        if (!expanded) return
        satellites.zip(satelliteTargets()).forEach { (satellite, target) ->
            satellite.animate().cancel()
            if (animate) satellite.animate().x(target.x).y(target.y).setDuration(REPOSITION_MILLIS).start()
            else {
                satellite.x = target.x
                satellite.y = target.y
            }
        }
    }

    private fun satelliteTargets(): List<PointF> = menuPositions(
        orb = MenuBox(mainOrb.x.roundToInt(), mainOrb.y.roundToInt(), mainOrb.width, mainOrb.height),
        widths = satellites.map { it.width },
        height = satelliteHeight,
        gap = context.dp(8),
        areaWidth = width,
        areaHeight = height - imeBottomInset,
    ).map { PointF(it.left.toFloat(), it.top.toFloat()) }

    private fun satelliteOrigin(satellite: View): PointF = PointF(
        mainOrb.x + (mainOrb.width - satellite.width) / 2f,
        mainOrb.y + (mainOrb.height - satellite.height) / 2f,
    )

    private fun createSatellite(action: FloatingMenuAction): View = AppCompatTextView(context).apply {
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, satelliteHeight)
        tag = action.id
        contentDescription = action.contentDescription
        text = action.label
        textSize = 14f
        setTextColor(Color.WHITE)
        isSingleLine = true
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(context.dp(12), 0, context.dp(16), 0)
        compoundDrawablePadding = context.dp(8)
        setCompoundDrawablesRelativeWithIntrinsicBounds(action.icon, 0, 0, 0)
        background = GradientDrawable().apply {
            cornerRadius = satelliteHeight / 2f
            setColor(Color.argb(235, 38, 42, 54))
            setStroke(context.dp(1), Color.argb(155, 218, 232, 255))
        }
        elevation = context.dp(6).toFloat()
        visibility = View.INVISIBLE
        isClickable = true
        isFocusable = true
        setOnClickListener {
            collapse()
            action.onClick()
        }
    }

    private fun Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val COLLAPSED_SCALE = 0.52f
        const val EXPAND_MILLIS = 180L
        const val COLLAPSE_MILLIS = 140L
        const val REPOSITION_MILLIS = 120L
        const val STAGGER_MILLIS = 28L
        const val COLLAPSE_STAGGER_MILLIS = 16L
        const val BOUNCE_LAUNCH_DELAY = 54L
    }
}

internal data class MenuBox(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right get() = left + width
    val bottom get() = top + height
}

/**
 * Stacks the menu's buttons beside the orb, on its roomier side, or above or
 * below it where neither side is wide enough. In an area too low for the stack
 * the buttons overlap instead of leaving it.
 */
internal fun menuPositions(
    orb: MenuBox,
    widths: List<Int>,
    height: Int,
    gap: Int,
    areaWidth: Int,
    areaHeight: Int,
): List<MenuBox> {
    if (widths.isEmpty()) return emptyList()
    val step = min(height + gap, (areaHeight - height).coerceAtLeast(0) / widths.lastIndex.coerceAtLeast(1))
    val stackHeight = step * widths.lastIndex + height
    val roomLeft = orb.left - gap
    val roomRight = areaWidth - orb.right - gap
    val beside = maxOf(roomLeft, roomRight) >= widths.max()
    val top = when {
        beside -> orb.top + (orb.height - stackHeight) / 2
        orb.top > areaHeight - orb.bottom -> orb.top - gap - stackHeight
        else -> orb.bottom + gap
    }.coerceIn(0, (areaHeight - stackHeight).coerceAtLeast(0))
    return widths.mapIndexed { index, width ->
        val left = when {
            !beside -> orb.left + (orb.width - width) / 2
            roomLeft > roomRight -> roomLeft - width
            else -> orb.right + gap
        }.coerceIn(0, (areaWidth - width).coerceAtLeast(0))
        MenuBox(left, top + index * step, width, height)
    }
}
