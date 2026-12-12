package app.trierarch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.trierarch.core.Command
import app.trierarch.core.CommandOutcome
import app.trierarch.core.Core
import app.trierarch.core.CoreEvent
import app.trierarch.core.SessionPhase

/**
 * Keeps the app in the foreground while it runs, so Android does not reclaim a
 * backgrounded Linux session, and shows a notification that starts the main
 * launcher entry's profile when it is stopped and stops it when it runs.
 *
 * Sessions live in [MainActivity]'s view model, so the activity lends its
 * [Core] here with [attach]. With no activity there is no session: the
 * notification then offers Start, which opens the activity.
 */
class LinuxService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val coreListener: (CoreEvent) -> Unit = { event ->
        if (event == CoreEvent.SessionsChanged) main.post(::refresh)
    }
    private var listening: Core? = null
    private var profile: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        profile = launcherProfile(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.linux_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
            )
        }
        startForeground(NOTIFICATION_ID, build())
        listen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopProfile()
        refresh()
        return START_STICKY
    }

    override fun onDestroy() {
        listening?.removeListener(coreListener)
        listening = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun stopProfile() {
        val id = profile ?: return
        val core = attachedCore ?: return
        core.submit(Command.Session.Stop(id)) { outcome ->
            if (outcome is CommandOutcome.Success) outcome.afterReply?.invoke()
            main.post(::refresh)
        }
    }

    /** Follows whichever [Core] the activity currently lends. */
    private fun listen() {
        val core = attachedCore
        if (core === listening) return
        listening?.removeListener(coreListener)
        core?.addListener(coreListener)
        listening = core
    }

    private fun refresh() {
        listen()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build())
    }

    private fun phase(): SessionPhase {
        val id = profile ?: return SessionPhase.STOPPED
        return attachedCore?.sessions()?.sessions?.get(id)?.phase ?: SessionPhase.STOPPED
    }

    private fun build(): Notification {
        val phase = phase()
        val open = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply { profile?.let { putExtra(MainActivity.EXTRA_PROFILE, it) } },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when (phase) {
            SessionPhase.RUNNING -> R.string.linux_running
            SessionPhase.STARTING -> R.string.linux_starting
            SessionPhase.STOPPING -> R.string.linux_stopping
            SessionPhase.STOPPED -> R.string.linux_stopped
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_linux)
            .setContentTitle(getString(title))
            .setContentText(profile)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            // Android 14+ lets the user swipe a foreground notification away;
            // put it back, since it is the only way to stop Linux from outside.
            .setDeleteIntent(serviceIntent(ACTION_REFRESH, REQUEST_REFRESH))
        when (phase) {
            SessionPhase.RUNNING -> builder.addAction(
                0,
                getString(R.string.linux_stop),
                serviceIntent(ACTION_STOP, REQUEST_STOP),
            )
            SessionPhase.STOPPED -> if (profile != null) {
                builder.addAction(0, getString(R.string.linux_start), open)
            }
            // Starting or stopping: no button until the session settles.
            SessionPhase.STARTING, SessionPhase.STOPPING -> Unit
        }
        return builder.build()
    }

    private fun serviceIntent(action: String, request: Int): PendingIntent =
        PendingIntent.getService(
            this,
            request,
            Intent(this, LinuxService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val CHANNEL_ID = "linux"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "app.trierarch.action.STOP_LINUX"
        private const val ACTION_REFRESH = "app.trierarch.action.REFRESH_LINUX"
        private const val REQUEST_OPEN = 1
        private const val REQUEST_STOP = 2
        private const val REQUEST_REFRESH = 3

        @Volatile private var attachedCore: Core? = null
        @Volatile private var instance: LinuxService? = null

        /** The activity lends its core and makes sure the service runs. */
        fun attach(context: Context, core: Core) {
            if (launcherProfile(context) == null) return
            attachedCore = core
            ContextCompat.startForegroundService(context, Intent(context, LinuxService::class.java))
            instance?.refresh()
        }

        /** The activity is going away; its sessions go with it. */
        fun detach(core: Core) {
            if (attachedCore !== core) return
            attachedCore = null
            instance?.refresh()
        }

        /** The profile the main launcher entry opens, or null when it opens none. */
        fun launcherProfile(context: Context): String? = runCatching {
            context.packageManager.getActivityInfo(
                ComponentName(context, MainActivity::class.java),
                PackageManager.GET_META_DATA,
            ).metaData?.getString(MainActivity.META_DATA_PROFILE)
        }.getOrNull()
    }
}
