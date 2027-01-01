package app.trierarch

import android.content.Intent
import android.content.pm.PackageManager
import app.trierarch.core.LinkOpenServer
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.trierarch.core.Command
import app.trierarch.core.CommandOutcome
import app.trierarch.core.Core
import app.trierarch.core.ProfileService
import app.trierarch.core.RootfsService
import app.trierarch.core.SessionService
import app.trierarch.input.KeyboardPanelController
import app.trierarch.input.PointerMode
import app.trierarch.input.RootKeyboardCapture
import app.trierarch.runtime.RuntimeControlServer
import app.trierarch.terminal.DefaultTerminalViewModel
import app.trierarch.terminal.TrierarchTerminalViewClient
import app.trierarch.ui.FloatingActionMenuView
import app.trierarch.ui.FloatingMenuAction
import app.trierarch.wayland.WaylandSurfaceView
import app.trierarch.x11.X11HostController
import com.termux.view.TerminalView

/** The first Trierarch profile: a shell using the app's private files directory as its home. */
class MainActivity : AppCompatActivity() {
    private val terminalViewModel: DefaultTerminalViewModel by viewModels()
    private lateinit var core: Core
    private var runtimeControlServer: RuntimeControlServer? = null
    private var terminalView: TerminalView? = null
    private lateinit var terminalContainer: FrameLayout
    private lateinit var keyboardPanel: KeyboardPanelController
    private val x11Host by lazy { X11HostController(this) }
    private var x11Starting = false
    private var waylandSurface: WaylandSurfaceView? = null
    private lateinit var floatingMenu: FloatingActionMenuView
    /** Opaque layer that covers the runtime surfaces; the terminal stays alive underneath. */
    private val rootKeyboard by lazy { RootKeyboardCapture(this) }
    /** Authoritative presentation state for controls scoped to a runtime surface. */
    private var displayedSurface = DisplaySurface.INTERNAL_SHELL
    private val uiPreferences by lazy {
        getSharedPreferences("trierarch-ui", MODE_PRIVATE)
    }
    private var desktopImeMode = DesktopImeMode.OVERLAY
    private var pointerMode = PointerMode.TOUCHPAD

    private val linkOpenServer by lazy { LinkOpenServer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        linkOpenServer.start()
        desktopImeMode = DesktopImeMode.from(
            uiPreferences.getString(KEY_DESKTOP_IME_MODE, null),
        )
        pointerMode = runCatching {
            PointerMode.valueOf(
                uiPreferences.getString(KEY_POINTER_MODE, PointerMode.TOUCHPAD.name)
                    ?: PointerMode.TOUCHPAD.name,
            )
        }.getOrDefault(PointerMode.TOUCHPAD)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK

        val terminalView = TerminalView(this, null)
        this.terminalView = terminalView
        terminalView.isFocusable = true
        terminalView.isFocusableInTouchMode = true
        terminalView.keepScreenOn = true
        terminalView.setBackgroundColor(android.graphics.Color.BLACK)
        val initialTextSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            14f,
            resources.displayMetrics,
        ).toInt().coerceAtLeast(1)
        terminalView.setTextSize(initialTextSizePx)
        terminalView.setTerminalViewClient(
            TrierarchTerminalViewClient(terminalView, initialTextSizePx),
        )
        terminalContainer = FrameLayout(this).apply {
            addView(
                terminalView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        keyboardPanel = KeyboardPanelController(terminalContainer)
        val profiles = ProfileService(this)
        core = Core(
            profiles = profiles,
            rootfs = RootfsService(filesDir),
            sessionService = SessionService(
                profiles = profiles,
                terminal = terminalViewModel,
                displayHost = object : SessionService.DisplayHost {
                    override fun attachTerminal() = attachTerminalSession()
                    override fun showInternalTerminal() {
                        attachTerminalSession()
                        showTerminal(DisplaySurface.INTERNAL_SHELL)
                    }
                    override fun showRuntimeTerminal() = showTerminal(DisplaySurface.RUNTIME_SHELL)
                    override fun showWayland() = showWaylandSurface()
                    override fun showX11(onReady: () -> Unit, onFailure: (String) -> Unit) =
                        showX11Display(onReady, onFailure)
                    override fun showSession(id: String, display: String) = openSession(id, display)
                    override fun releaseX11() = x11Host.release()
                    override fun runOnMain(action: () -> Unit) = runOnUiThread(action)
                },
            ),
        )
        runtimeControlServer = RuntimeControlServer(this, core)
        LinuxService.attach(this, core)
        floatingMenu = FloatingActionMenuView(
            context = this,
            preferences = getSharedPreferences("trierarch-ui", MODE_PRIVATE),
        )
        terminalContainer.addView(
            floatingMenu,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setDisplayedSurface(DisplaySurface.INTERNAL_SHELL)
        ViewCompat.setOnApplyWindowInsetsListener(terminalContainer) { _, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            if (displayedSurface == DisplaySurface.WAYLAND ||
                displayedSurface == DisplaySurface.X11
            ) {
                applyDesktopBottomInset(
                    if (desktopImeMode == DesktopImeMode.RESIZE) ime else 0,
                )
            }
            floatingMenu.setImeBottomInset(ime)
            insets
        }
        setContentView(terminalContainer)
        // Finishing would clear the view model, which stops every running
        // session. Back only hides the app, so the launcher can re-show it.
        onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
        applyImeMode(displayedSurface)
        ViewCompat.requestApplyInsets(terminalContainer)

        attachTerminalSession()
        if (savedInstanceState == null) openRequestedProfile(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRequestedProfile(intent)
    }

    /**
     * Opens the profile an intent names, in its `profile` extra or in the
     * meta-data of the launcher entry that sent it. An entry that names none
     * shows Android's shell.
     */
    private fun openRequestedProfile(intent: Intent) {
        requestedProfile(intent)?.let(::openProfile) ?: showAndroidShell()
    }

    /** Shows a running profile and starts a stopped one, as `trierarch open` and `run` do. */
    private fun openProfile(id: String) {
        val command = if (terminalViewModel.isProfileRunning(id)) {
            Command.Session.Open(id)
        } else {
            Command.Session.Run(id)
        }
        core.submit(command) { outcome ->
            when (outcome) {
                is CommandOutcome.Success -> outcome.afterReply?.invoke()
                is CommandOutcome.Failure ->
                    Toast.makeText(this, outcome.error.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun requestedProfile(intent: Intent): String? =
        intent.getStringExtra(EXTRA_PROFILE) ?: intent.component?.let { component ->
            runCatching {
                packageManager.getActivityInfo(component, PackageManager.GET_META_DATA)
                    .metaData?.getString(META_DATA_PROFILE)
            }.getOrNull()
        }

    /** Leaves a running profile as it is, behind the shell. */
    private fun showAndroidShell() {
        terminalViewModel.showInternalShell()
        showTerminal(DisplaySurface.INTERNAL_SHELL)
        attachTerminalSession()
    }

    private fun attachTerminalSession() {
        val view = terminalView ?: return
        val session = terminalViewModel.session
        view.attachSession(session)
        session.setScreenChangedListener(view::onScreenUpdated)
        view.post(view::updateSize)
    }

    private fun showWaylandSurface() {
        Log.i(TAG, "showWaylandSurface current=$displayedSurface wayland=${waylandSurface != null}")
        // Switching between two display hosts must not leave the other surface
        // visible: it sits above this one in the view order.
        x11Starting = false
        x11Host.hide()
        if (waylandSurface == null) {
            val surface = WaylandSurfaceView(this)
            waylandSurface = surface
            terminalContainer.addView(
                surface,
                0,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        waylandSurface?.apply {
            setPointerMode(pointerMode)
            visibility = android.view.View.VISIBLE
            attachHostSurface()
            requestFocus()
        }
        terminalView?.visibility = android.view.View.INVISIBLE
        setDisplayedSurface(DisplaySurface.WAYLAND)
        rootKeyboard.start()
    }

    private fun showX11Display(onReady: () -> Unit, onFailure: (String) -> Unit) {
        // Keep the terminal laid out while the runtime session is created. Native
        // sessions are opened lazily from TerminalView.updateSize(); hiding it
        // before that callback can leave the container with no PTY at all.
        x11Starting = true
        x11Host.showIn(
            terminalContainer,
            onReady = {
                onReady()
                if (x11Starting) {
                    hideWaylandSurface()
                    terminalView?.visibility = android.view.View.INVISIBLE
                    setDisplayedSurface(DisplaySurface.X11)
                }
            },
            onFailure = onFailure,
        )
        x11Host.setPointerMode(pointerMode)
    }

    private fun showTerminal(surface: DisplaySurface) {
        Log.i(TAG, "showTerminal target=$surface current=$displayedSurface")
        x11Starting = false
        rootKeyboard.stop()
        x11Host.hide()
        hideWaylandSurface()
        terminalView?.apply {
            visibility = android.view.View.VISIBLE
            requestFocus()
        }
        setDisplayedSurface(surface)
    }

    private fun hideWaylandSurface() {
        waylandSurface?.let {
            it.releasePressedKeys()
            it.visibility = android.view.View.INVISIBLE
        }
    }

    /** Re-shows a running session without starting, stopping or restarting it. */
    private fun openSession(id: String, display: String) {
        if (!terminalViewModel.showRuntime(id)) return
        when (display) {
            ProfileService.DISPLAY_X11 -> showX11Display(
                onReady = { attachTerminalSession() },
                onFailure = { message ->
                    Toast.makeText(this, "Unable to show X11: $message", Toast.LENGTH_LONG).show()
                    terminalViewModel.showInternalShell()
                    showTerminal(DisplaySurface.INTERNAL_SHELL)
                    attachTerminalSession()
                },
            )
            ProfileService.DISPLAY_WAYLAND -> {
                showWaylandSurface()
                attachTerminalSession()
            }
            else -> {
                showTerminal(DisplaySurface.RUNTIME_SHELL)
                attachTerminalSession()
            }
        }
    }

    private fun setDisplayedSurface(surface: DisplaySurface) {
        displayedSurface = surface
        applySystemBars(surface)
        applyImeMode(surface)
        floatingMenu.setActions(actionsFor(surface))

    }

    /**
     * Edge-to-edge desktop windows no longer resize for the IME automatically,
     * so shrink the desktop surface explicitly when the resize mode is active.
     */
    private fun applyDesktopBottomInset(inset: Int) {
        when (displayedSurface) {
            DisplaySurface.WAYLAND -> waylandSurface?.let { view ->
                val params = view.layoutParams as? FrameLayout.LayoutParams ?: return
                if (params.bottomMargin == inset) return
                params.bottomMargin = inset
                view.layoutParams = params
            }
            DisplaySurface.X11 -> x11Host.setBottomInset(inset)
            else -> Unit
        }
    }

    /** The terminal shows the native status bar; desktop surfaces hide it. */
    private fun applySystemBars(surface: DisplaySurface) {
        val terminal = surface == DisplaySurface.INTERNAL_SHELL ||
            surface == DisplaySurface.RUNTIME_SHELL
        WindowCompat.setDecorFitsSystemWindows(window, terminal)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (terminal) {
            controller.show(WindowInsetsCompat.Type.statusBars())
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.statusBars())
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        }
        controller.isAppearanceLightStatusBars = false
        window.decorView.post { ViewCompat.requestApplyInsets(window.decorView) }
    }

    private fun actionsFor(surface: DisplaySurface): List<FloatingMenuAction> =
        surface.menu.map { item ->
            when (item) {
                MenuItem.BACK_TO_LINUX -> backToLinuxAction()
                MenuItem.KEYBOARD -> keyboardAction()
                MenuItem.KEYBOARD_MODE -> desktopImeModeAction()
                MenuItem.POINTER_MODE -> pointerModeAction()
            }
        }

    private fun backToLinuxAction() = FloatingMenuAction(
        id = "back-to-linux",
        icon = R.drawable.ic_notification_linux,
        label = "Back to Linux",
        contentDescription = "Back to Linux",
    ) {
        linuxProfile(LinuxService.launcherProfile(this), terminalViewModel.runningProfileIds())
            ?.let(::openProfile)
    }

    private fun keyboardAction() = FloatingMenuAction(
        id = "toggle-keyboard",
        icon = R.drawable.ic_floating_action_keyboard,
        label = "Keyboard",
        contentDescription = "Show or hide Android keyboard",
    ) {
        when (displayedSurface) {
            DisplaySurface.X11 -> keyboardPanel.toggle(x11Host::showAndroidKeyboard)
            DisplaySurface.WAYLAND -> waylandSurface?.let { surface ->
                keyboardPanel.toggle(surface::showAndroidKeyboard)
            }
            else -> Unit
        }
    }

    private fun desktopImeModeAction() = FloatingMenuAction(
        id = "desktop-ime-mode",
        icon = if (desktopImeMode == DesktopImeMode.OVERLAY) {
            R.drawable.ic_floating_action_ime_overlay
        } else {
            R.drawable.ic_floating_action_ime_resize
        },
        label = if (desktopImeMode == DesktopImeMode.OVERLAY) "Keyboard covers" else "Keyboard pushes",
        contentDescription = if (desktopImeMode == DesktopImeMode.OVERLAY) {
            "Keyboard overlays the desktop; switch to resizing it"
        } else {
            "Keyboard resizes the desktop; switch to overlaying it"
        },
    ) {
        toggleDesktopImeMode()
    }

    private fun pointerModeAction() = FloatingMenuAction(
        id = "pointer-mode",
        icon = if (pointerMode == PointerMode.TOUCHPAD) {
            R.drawable.ic_floating_action_touchpad
        } else {
            R.drawable.ic_floating_action_touchscreen
        },
        label = if (pointerMode == PointerMode.TOUCHPAD) "Touchpad" else "Touch",
        contentDescription = if (pointerMode == PointerMode.TOUCHPAD) {
            "Touchpad mode; switch to direct touchscreen"
        } else {
            "Touchscreen mode; switch to touchpad"
        },
    ) {
        pointerMode = if (pointerMode == PointerMode.TOUCHPAD) {
            PointerMode.TOUCHSCREEN
        } else {
            PointerMode.TOUCHPAD
        }
        uiPreferences.edit().putString(KEY_POINTER_MODE, pointerMode.name).apply()
        waylandSurface?.setPointerMode(pointerMode)
        x11Host.setPointerMode(pointerMode)
        setDisplayedSurface(displayedSurface)
    }

    private fun toggleDesktopImeMode() {
        desktopImeMode = when (desktopImeMode) {
            DesktopImeMode.OVERLAY -> DesktopImeMode.RESIZE
            DesktopImeMode.RESIZE -> DesktopImeMode.OVERLAY
        }
        uiPreferences.edit()
            .putString(KEY_DESKTOP_IME_MODE, desktopImeMode.value)
            .apply()
        setDisplayedSurface(displayedSurface)
        Toast.makeText(
            this,
            if (desktopImeMode == DesktopImeMode.OVERLAY) {
                "Keyboard now overlays the desktop"
            } else {
                "Keyboard now resizes the desktop"
            },
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun applyImeMode(surface: DisplaySurface) {
        val mode = when (surface) {
            DisplaySurface.X11,
            DisplaySurface.WAYLAND -> desktopImeMode
            else -> DesktopImeMode.RESIZE
        }
        window.setSoftInputMode(
            when (mode) {
                DesktopImeMode.OVERLAY -> WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                DesktopImeMode.RESIZE -> WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            },
        )
        window.decorView.post {
            ViewCompat.requestApplyInsets(window.decorView)
            window.decorView.requestLayout()
        }
    }

    override fun onPause() {
        Log.i(TAG, "onPause display=$displayedSurface")
        rootKeyboard.stop()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        Log.i(TAG, "onResume display=$displayedSurface")
        if (displayedSurface == DisplaySurface.WAYLAND) rootKeyboard.start()
    }

    override fun onDestroy() {
        if (::core.isInitialized) LinuxService.detach(core)
        linkOpenServer.stop()
        rootKeyboard.stop()
        x11Host.release()
        runtimeControlServer?.close()
        runtimeControlServer = null
        super.onDestroy()
    }

    private enum class DesktopImeMode(val value: String) {
        OVERLAY("overlay"),
        RESIZE("resize");

        companion object {
            fun from(value: String?): DesktopImeMode =
                values().firstOrNull { it.value == value } ?: OVERLAY
        }
    }
    companion object {
        /** Intent extra naming the profile to open, e.g. from `am start --es profile <id>`. */
        const val EXTRA_PROFILE = "profile"
        /** Activity meta-data naming the profile a launcher entry opens. */
        const val META_DATA_PROFILE = "app.trierarch.profile"
        private const val TAG = "TrierarchSurface"
        private const val KEY_DESKTOP_IME_MODE = "desktop_ime_mode"
        private const val KEY_POINTER_MODE = "pointer_mode"
    }
}
