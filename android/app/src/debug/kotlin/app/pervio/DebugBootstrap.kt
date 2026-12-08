package app.pervio

import android.content.Context
import android.content.Intent
import android.util.Base64
import app.pervio.data.ProfileStore
import app.pervio.data.SecretStore
import app.pervio.data.ServerProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Lets a test harness tell the app which computer to know, so that an end-to-end
 * run does not have to type a private key on a software keyboard:
 *
 *     adb shell am start -n app.pervio/.MainActivity --es pervio_e2e_config <base64 of the sandbox's config.json>
 *     adb shell am start -n app.pervio/.MainActivity --ez pervio_e2e_reset true
 *
 * Two things keep it away from people: this file is in the debug source set, so
 * a release build does not contain it at all; and it does nothing unless the
 * launching intent carries the extra, which a tapped icon never does.
 */
object DebugBootstrap {
    @Serializable
    private data class Config(
        val name: String = "E2E Sandbox",
        val host: String,
        val port: Int,
        val username: String,
        val privateKey: String,
        val pinnedHostKey: String,
        val projectDir: String = "~",
        val launcherDir: String = "~/.pervio/bin",
        /** Chat (false) or Run (true), as if the person had chosen it; absent, the computer is remembered as a new one is. */
        val runMode: Boolean? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun apply(context: Context, intent: Intent?) {
        intent ?: return
        val profiles = ProfileStore(context)
        val secrets = SecretStore(context)
        if (intent.getBooleanExtra("pervio_e2e_reset", false)) {
            profiles.clear(); secrets.clear()
        }
        val b64 = intent.getStringExtra("pervio_e2e_config") ?: return
        val cfg = json.decodeFromString(Config.serializer(), String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
        val profile = ServerProfile(
            id = "e2e00000-0000-4000-8000-000000000001",
            name = cfg.name, host = cfg.host, port = cfg.port, username = cfg.username,
            projectDir = cfg.projectDir, pinnedHostKey = cfg.pinnedHostKey, launcherDir = cfg.launcherDir,
        ).let { p -> cfg.runMode?.let { p.copy(runMode = it) } ?: p }
        profiles.upsert(profile)
        profiles.homeProfileId = profile.id
        secrets.set(profile.id, cfg.privateKey)
        // A second computer the person has saved, for what is carried from one to another (never the home one).
        intent.getStringExtra("pervio_e2e_config_other")?.let { other ->
            val c = json.decodeFromString(Config.serializer(), String(Base64.decode(other, Base64.DEFAULT), Charsets.UTF_8))
            val second = ServerProfile(
                id = "e2e00000-0000-4000-8000-000000000002",
                name = c.name, host = c.host, port = c.port, username = c.username,
                projectDir = c.projectDir, pinnedHostKey = c.pinnedHostKey, launcherDir = c.launcherDir,
            ).let { p -> c.runMode?.let { p.copy(runMode = it) } ?: p }
            profiles.upsert(second)
            secrets.set(second.id, c.privateKey)
        }
    }
}
