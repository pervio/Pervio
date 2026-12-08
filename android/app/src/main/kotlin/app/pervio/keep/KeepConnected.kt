package app.pervio.keep

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.pervio.MainActivity
import app.pervio.PervioApp
import app.pervio.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What is being worked on right now, for the line in the notification shade:
 * the conversation's name and when the turn began. Null: nothing is.
 */
data class Work(val title: String, val since: Long, val run: Boolean)

/**
 * Keeps the app's connection to the computer while a turn is going and the
 * app has been put away. Android freezes an app that is out of sight within
 * seconds; a Chat-mode answer, which streams over that connection, would stop
 * where it was. A foreground service is the one way an app may stay awake —
 * and it must say so, in a line that stays in the notification shade for as
 * long as it does. So it runs only while a turn does, and only if the person
 * has not switched it off in Settings. It says nothing when the turn ends:
 * that is what the notification setting above it decides.
 *
 * The type is "connected device" (a computer reached over the network), the
 * one Android's list has for this; it needs CHANGE_NETWORK_STATE, which is
 * granted with the app.
 */
object KeepConnected {
    const val CHANNEL = "pervio_keep"
    const val NOTICE_ID = 4711

    private val _work = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = _work

    /**
     * What the line in the shade may say of the task. Its words — the conversation's title, or the first line
     * the person typed — only for someone who chose notifications with content ([NotifyMode.Full]); anyone
     * else (no content, only when opened, notifications off) sees the app's name. The line is on the lock
     * screen and on a watch too, and "no content" has to mean it there as well.
     */
    internal fun shownTitle(mode: app.pervio.push.NotifyMode, title: String): String = if (mode == app.pervio.push.NotifyMode.Full) title else ""

    /** A turn began (or goes on): keep the connection, if the person allows it. Called while the app is in front — the only time Android lets a service begin. */
    fun begin(context: Context, title: String, run: Boolean) {
        val app = context.applicationContext as PervioApp
        val was = _work.value
        _work.value = Work(shownTitle(app.push.mode, title), was?.since ?: System.currentTimeMillis(), run)
        if (was != null) return
        if (!app.settings.keepConnected) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, KeepConnectedService::class.java))
        } catch (e: Exception) {
            // Not allowed now (the app already out of sight): the turn goes on as it would have without.
            Log.w("PervioKeep", "could not keep the connection", e)
        }
    }

    /** The turn is over, or was left: the line goes, and the app may sleep. */
    fun end() { _work.value = null }

    fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.keep_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    }
}

class KeepConnectedService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        KeepConnected.channel(this)
        val first = KeepConnected.work.value
        if (first == null) { stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, KeepConnected.NOTICE_ID, notice(first),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        } catch (e: Exception) {
            Log.w("PervioKeep", "could not stay in front", e)
            stopSelf(); return START_NOT_STICKY
        }
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        scope.launch {
            KeepConnected.work.collect { w ->
                if (w == null) {
                    ServiceCompat.stopForeground(this@KeepConnectedService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else getSystemService(NotificationManager::class.java).notify(KeepConnected.NOTICE_ID, notice(w))
            }
        }
        // Killed by the system, it is not brought back: the turn it was for is gone with the process.
        return START_NOT_STICKY
    }

    private fun notice(w: Work): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, KeepConnected.CHANNEL)
            .setSmallIcon(R.drawable.ic_push)
            .setContentTitle(w.title.ifBlank { getString(R.string.app_name) })
            .setContentText(getString(if (w.run) R.string.keep_running_run else R.string.keep_running_chat))
            .setWhen(w.since).setUsesChronometer(true).setShowWhen(true)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
