package app.pervio.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The saved computers, and which one is home. [name]: where they are kept — the app's own place, or a test's. */
class ProfileStore(context: Context, name: String = "pervio") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init { startInRunOnce() }

    /**
     * Run became what a conversation starts in on 2026-11-30 (ServerProfile.runMode). A computer saved
     * before that carries "Chat" written out — every field is — though nobody chose it, and would keep
     * the old start for good; so each is turned to Run ONCE, the way the iOS app did when its own start
     * changed (AppStore.migrateRunModeDefault). What a person chooses afterwards stays: the mark is what
     * says the turning is done.
     */
    private fun startInRunOnce() {
        if (prefs.getBoolean(STARTS_IN_RUN, false)) return
        val saved = profiles
        if (saved.any { !it.runMode }) profiles = saved.map { it.copy(runMode = true) }
        prefs.edit { putBoolean(STARTS_IN_RUN, true) }
    }

    var profiles: List<ServerProfile>
        get() = prefs.getString(PROFILES, null)
            ?.let { runCatching { json.decodeFromString(ListSerializer(ServerProfile.serializer()), it) }.getOrNull() }
            ?: emptyList()
        set(value) = prefs.edit { putString(PROFILES, json.encodeToString(ListSerializer(ServerProfile.serializer()), value)) }

    var homeProfileId: String?
        get() = prefs.getString(HOME, null)
        set(value) = prefs.edit { if (value == null) remove(HOME) else putString(HOME, value) }

    val home: ServerProfile? get() = profiles.firstOrNull { it.id == homeProfileId } ?: profiles.firstOrNull()

    fun upsert(profile: ServerProfile) {
        val all = profiles.toMutableList()
        val i = all.indexOfFirst { it.id == profile.id }
        if (i >= 0) all[i] = profile else all += profile
        profiles = all
        if (homeProfileId == null) homeProfileId = profile.id
    }

    /** Forgets every computer. Nothing saved under the old start is left, so the mark stays set (an editor clears first, then puts). */
    fun clear() = prefs.edit { clear(); putBoolean(STARTS_IN_RUN, true) }

    private companion object {
        const val PROFILES = "pervio.profiles.v1"
        const val HOME = "pervio.homeProfileId.v1"
        const val STARTS_IN_RUN = "pervio.runModeDefault.2026-11"
    }
}
