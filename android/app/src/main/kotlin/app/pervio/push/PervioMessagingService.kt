package app.pervio.push

import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.pervio.MainActivity
import app.pervio.PervioApp
import app.pervio.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class PervioMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        (application as PervioApp).push.rememberToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // Background notification messages are displayed by FCM itself, and a
        // tap on one hands the launcher its data — the thread — as extras. This
        // callback covers foreground delivery, the same way. Nothing else in the
        // data is read: no action, no address.
        val shown = message.notification
        if (shown == null || !(application as PervioApp).push.enabled) return
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        val thread = message.data[THREAD]?.takeIf { NotificationRoute.parse(it) != null }
        val open = PendingIntent.getActivity(this, thread?.hashCode() ?: 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (thread != null) putExtra(THREAD, thread) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // The words, when the computer sent some (this phone chose "full"); else the fixed sentence.
        val notice = NotificationCompat.Builder(this, PushManager.CHANNEL)
            .setSmallIcon(R.drawable.ic_push)
            .setContentTitle(shown.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name))
            .setContentText(shown.body?.takeIf { it.isNotBlank() } ?: getString(R.string.push_status_updated))
            .setContentIntent(open).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        try { manager.notify(message.messageId?.hashCode() ?: 1, notice) }
        catch (_: SecurityException) { /* Permission revoked between check and delivery. */ }
    }

    companion object {
        /** The key the relay puts the thread under, and so the extra a tapped notification opens the app with. */
        const val THREAD = "thread"
    }
}
