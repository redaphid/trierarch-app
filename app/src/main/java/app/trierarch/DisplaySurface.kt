package app.trierarch

internal enum class MenuItem { BACK_TO_LINUX, KEYBOARD, KEYBOARD_MODE, POINTER_MODE }

/** What [MainActivity] shows, and the floating menu's buttons there. */
internal enum class DisplaySurface(val menu: List<MenuItem>) {
    /** Android's own shell, outside Linux. */
    INTERNAL_SHELL(listOf(MenuItem.BACK_TO_LINUX)),
    RUNTIME_SHELL(emptyList()),
    X11(DESKTOP_MENU),
    WAYLAND(DESKTOP_MENU),
}

private val DESKTOP_MENU = listOf(MenuItem.KEYBOARD, MenuItem.KEYBOARD_MODE, MenuItem.POINTER_MODE)

/** The profile "Back to Linux" opens: a running one, [default] before others, or else [default]. */
internal fun linuxProfile(default: String?, running: Set<String>): String? =
    default.takeIf { it in running } ?: running.firstOrNull() ?: default
