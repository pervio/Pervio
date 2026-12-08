package app.pervio

import android.app.NotificationManager
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.push.PervioMessagingService
import app.pervio.push.PushManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Device-side configuration checks. No Google request or real push is sent. */
@RunWith(AndroidJUnit4::class)
class PushSetupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun notificationChannelExistsBeforeAnyMessageArrives() {
        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(PushManager.CHANNEL)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test fun registrationAndAnalyticsAreNotEnabledByTheManifest() {
        val meta = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
        assertFalse(meta.getBoolean("firebase_messaging_auto_init_enabled", true))
        assertFalse(meta.getBoolean("firebase_analytics_collection_enabled", true))
        assertEquals(PushManager.CHANNEL, meta.getString("com.google.firebase.messaging.default_notification_channel_id"))
    }

    @Test fun otherAppsCannotCallTheMessageServiceDirectly() {
        val service = context.packageManager.getServiceInfo(ComponentName(context, PervioMessagingService::class.java), 0)
        assertFalse(service.exported)
    }
}
