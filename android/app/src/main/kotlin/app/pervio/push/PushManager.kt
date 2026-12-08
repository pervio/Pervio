package app.pervio.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import app.pervio.R
import app.pervio.core.shq
import app.pervio.core.ssh.SshConnection
import app.pervio.data.DeviceId
import app.pervio.data.SecretStore
import app.pervio.data.ServerProfile
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How much this phone is told when work on a computer ends or waits for an
 * answer — the iOS app's NotificationMode, the same three choices. The words of
 * a notice are written on the computer, so that is where the choice takes
 * effect: the phone files its token there under the choice (`pervio-push
 * register-fcm --mode …`), or takes it away.
 */
enum class NotifyMode(val wire: String) {
    /** The project's name and the task's opening words; they pass through the relay and Google. */
    Full("full"),
    /** At once, but always the one fixed sentence: the words never leave the computer. What a phone that chose "on" before this setting gets. */
    NoContent("nocontent"),
    /** Nothing is sent: what happened is read when the app is next opened. */
    OnOpen("onopen");

    companion object {
        fun of(wire: String?): NotifyMode? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * Only a device registration token goes to the user's computer over their
 * existing, host-key-verified SSH connection. No Firebase admin key lives here.
 * A failed registration must never delay or break chat.
 */
class PushManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("pervio.push", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val revoking = AtomicBoolean(false)
    @Volatile private var active: Pair<SshConnection, ServerProfile>? = null
    /** What the connection in use was last told: the token and the choice, together. */
    private var uploaded: Pair<SshConnection, String>? = null

    init {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.push_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun available(): Boolean = FirebaseApp.getApps(context).isNotEmpty() &&
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    val enabled: Boolean get() = prefs.getBoolean("enabled", false)

    /**
     * The choice. A phone from before there was one is where it was: on meant
     * the fixed sentence, off meant nothing at all — an update changes nothing
     * anyone receives.
     */
    val mode: NotifyMode get() = if (!enabled) NotifyMode.OnOpen
        else NotifyMode.of(prefs.getString("mode", null))?.takeIf { it != NotifyMode.OnOpen } ?: NotifyMode.NoContent

    /** Choose. Full and no-content need the notifications themselves allowed first; the page asks for that before calling this. */
    fun choose(choice: NotifyMode) {
        if (choice == NotifyMode.OnOpen) return consent(false)
        prefs.edit { putString("mode", choice.wire) }
        consent(true)
    }

    /**
     * The saved computers that have not yet been told the choice now made — by
     * id. A computer is told when the app is next connected to it; until then
     * it notifies the way it did before, and the settings page says so by name.
     */
    fun behind(computers: List<ServerProfile>): List<ServerProfile> {
        val now = mode.wire
        return computers.filter { c ->
            val told = prefs.getString("told.${c.id}", null)
            // A computer never told anything holds nothing: true of "only when opened" already.
            if (told == null) now != NotifyMode.OnOpen.wire else told != now
        }
    }

    fun consent(allowed: Boolean) {
        prefs.edit {
            putBoolean("enabled", allowed)
            if (!allowed) putBoolean("revokePending", true)
        }
        if (!allowed) {
            NotificationManagerCompat.from(context).cancelAll()
            scope.launch {
                lock.withLock { secrets.remove(TOKEN_KEY); uploaded = null }
                syncActive()
            }
        }
        refresh()
    }

    private fun allowed() = prefs.getBoolean("enabled", false) &&
        !prefs.getBoolean("revokePending", false) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun refresh() {
        if (!available()) { syncActive(); return }
        runCatching {
            val messaging = FirebaseMessaging.getInstance()
            if (prefs.getBoolean("revokePending", false)) {
                // Retry an offline opt-out on the next foreground. Finish
                // revoking before creating another token if re-enabled meanwhile.
                messaging.isAutoInitEnabled = false
                syncActive()
                if (revoking.compareAndSet(false, true)) {
                    messaging.deleteToken().addOnSuccessListener {
                        scope.launch {
                            lock.withLock {
                                secrets.remove(TOKEN_KEY)
                                uploaded = null
                                prefs.edit { putBoolean("revokePending", false) }
                            }
                            revoking.set(false)
                            refresh()
                        }
                    }.addOnFailureListener {
                        revoking.set(false)
                        Log.w("PervioPush", "Token revocation pending; retry on next foreground")
                    }
                }
                return
            }
            messaging.isAutoInitEnabled = allowed()
            if (allowed()) {
                messaging.token.addOnSuccessListener(::rememberToken).addOnFailureListener {
                    Log.w("PervioPush", "FCM registration unavailable; retry on next foreground")
                }
            } else {
                syncActive()
            }
        }.onFailure {
            revoking.set(false)
            Log.w("PervioPush", "FCM unavailable; SSH remains usable")
        }
    }

    fun rememberToken(token: String) {
        if (!TOKEN.matches(token) || !allowed()) return
        scope.launch {
            runCatching {
                lock.withLock { if (allowed()) secrets.set(TOKEN_KEY, token) }
                syncActive()
            }.onFailure { Log.w("PervioPush", "Token storage unavailable; retry on next foreground") }
        }
    }

    /** Called only AFTER the computer's scripts have been provisioned. */
    fun attach(connection: SshConnection, profile: ServerProfile) {
        active = connection to profile
        syncActive()
    }

    fun detach() { active = null }

    private fun syncActive() {
        scope.launch {
            lock.withLock {
                val (connection, profile) = active ?: return@withLock
                if (!connection.isConnected) return@withLock
                val token = if (allowed()) secrets.get(TOKEN_KEY)?.takeIf(TOKEN::matches)
                    ?: return@withLock else "off"
                val choice = if (token == "off") NotifyMode.OnOpen else mode
                val told = token + "|" + choice.wire
                if (uploaded?.first === connection && uploaded?.second == told) return@withLock
                try {
                    val device = DeviceId.get(context)
                    val launcher = profile.turnSettings(device).safeLauncherDir
                    // stdin, not a command argument: tokens do not appear in ps
                    // output or command diagnostics on the computer.
                    fun register(command: String): Int = connection.exec(command).use { c ->
                        c.stdin.write(token.toByteArray(Charsets.UTF_8))
                        c.stdin.close()
                        c.awaitExit(5000) ?: -1
                    }
                    val base = "$launcher/pervio-push register-fcm --device ${shq(device)}"
                    var rc = register(if (choice == NotifyMode.OnOpen) base else "$base --mode ${choice.wire}")
                    // A computer whose scripts are older knows no choice. It can still be told the fixed sentence — what it always sent —
                    // but never "full": that it cannot do, so it is left untold, and the page says so.
                    if (rc == 2 && choice == NotifyMode.NoContent) rc = register(base)
                    if (rc == 0) {
                        uploaded = connection to told
                        prefs.edit { putString("told.${profile.id}", choice.wire) }
                    } else Log.w("PervioPush", "Token upload not confirmed; retry on next connection")
                } catch (_: Exception) {
                    // Do not log exception text; some SSH errors include argv.
                    Log.w("PervioPush", "Token upload failed; retry on next connection")
                }
            }
        }
    }

    companion object {
        const val CHANNEL = "pervio_tasks"
        private const val TOKEN_KEY = "pervio.fcm.registration.v1"
        private val TOKEN = Regex("[A-Za-z0-9_:-]{20,2048}")
    }
}
