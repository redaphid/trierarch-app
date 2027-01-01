package app.trierarch

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.w3c.dom.Element

class DisplaySurfaceTest {
    @Test
    fun theWayBackToLinuxIsInTheAndroidShellOnly() {
        assertEquals(listOf(MenuItem.BACK_TO_LINUX), DisplaySurface.INTERNAL_SHELL.menu)
        assertEquals(emptyList<MenuItem>(), DisplaySurface.RUNTIME_SHELL.menu)
        val desktop = listOf(MenuItem.KEYBOARD, MenuItem.KEYBOARD_MODE, MenuItem.POINTER_MODE)
        assertEquals(desktop, DisplaySurface.WAYLAND.menu)
        assertEquals(desktop, DisplaySurface.X11.menu)
    }

    @Test
    fun backToLinuxPrefersTheDefaultThenWhateverRuns() {
        assertEquals("arch", linuxProfile("arch", setOf("debian", "arch")))
        assertEquals("debian", linuxProfile("arch", setOf("debian")))
        assertEquals("arch", linuxProfile("arch", emptySet()))
        assertNull(linuxProfile(null, emptySet()))
    }

    /** The component names are in home-screen icons, Tasker tasks and scripts. */
    @Test
    fun launcherEntriesAreLinuxFirstAndTheRescueShell() {
        val arch = "trierarch-arch-proot-hyprland"
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml")).documentElement
        val entries = listOf("activity", "activity-alias").flatMap { manifest.elements(it) }
        assertEquals(
            listOf(".MainActivity" to arch, ".HyprlandLauncher" to arch, ".ShellLauncher" to null),
            entries.map { entry ->
                entry.getAttribute("android:name") to entry.elements("meta-data")
                    .firstOrNull { it.getAttribute("android:name") == MainActivity.META_DATA_PROFILE }
                    ?.getAttribute("android:value")
            },
        )
        assertEquals(
            mapOf(".HyprlandLauncher" to "1", ".ShellLauncher" to ""),
            entries.filter { it.elements("category").isNotEmpty() }.associate { entry ->
                entry.getAttribute("android:name") to
                    entry.elements("intent-filter").single().getAttribute("android:order")
            },
        )
    }

    private fun Element.elements(tag: String): List<Element> =
        getElementsByTagName(tag).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }
}
