package app.pervio.data

import android.content.Context
import androidx.core.content.edit
import app.pervio.core.chat.ChatCommands
import java.util.UUID

/**
 * This phone, as each computer files it: whose runs are whose, and who a
 * notification goes to. A random id made on first use and kept with the app's
 * data — nothing of the device itself, so removing the app forgets it.
 */
object DeviceId {
    private const val KEY = "pervio.deviceId.v1"

    fun get(context: Context): String {
        val prefs = context.getSharedPreferences("pervio", Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.let { return ChatCommands.sanitizeDeviceId(it) }
        val made = UUID.randomUUID().toString()
        prefs.edit { putString(KEY, made) }
        return made
    }
}
