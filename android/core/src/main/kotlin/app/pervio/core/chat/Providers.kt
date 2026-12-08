package app.pervio.core.chat

import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.PervioJson
import app.pervio.core.sessions.SessionService
import app.pervio.core.shq
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.Base64

/**
 * A third-party endpoint an agent can be pointed at — a base URL, its API
 * key and its model names (GLM, Kimi, MiniMax, DeepSeek…) — as the computer
 * lists it. The key itself is never in this list, only whether there is one:
 * keys live on the computer (`~/.pervio/providers/<name>.env`), because
 * workflows and detached runs start their own processes there with no phone
 * in sight. Accounts (the Claude, Codex and Cursor logins) are not providers
 * and stay where their own tools keep them.
 */
@Serializable
data class ProviderInfo(
    val name: String = "",
    val engine: String = "claude",
    val label: String = "",
    val baseUrl: String = "",
    val models: List<String> = emptyList(),
    val defaultModel: String = "",
    val hasKey: Boolean = false,
    /** "pervio" for one of ours (editable); "claude-settings" / "codex-config" for one found in the tool's own settings (read-only here). */
    val source: String = "pervio",
    val wireApi: String? = null,
    val preset: String? = null,
    val region: String? = null,
    /** "live" (the vendor's own answer), "preset" (the table's, unverified) or "manual". */
    val modelsSource: String? = null,
) {
    val agent: AgentBackend get() = when (engine) { "codex" -> AgentBackend.Codex; "cursor" -> AgentBackend.Cursor; else -> AgentBackend.Claude }
    val isOurs: Boolean get() = source == "pervio"
}

/** A vendor people point Claude Code or Codex at, as the computer's own table lists it: the person adds just the key. */
@Serializable
data class ProviderPreset(
    val id: String = "",
    val label: String = "",
    val note: String? = null,
    val docs: String? = null,
    val models: List<String> = emptyList(),
    val defaultModel: String = "",
    val wireApi: String? = null,
    val regions: List<Region> = emptyList(),
) {
    @Serializable
    data class Region(val id: String = "", val label: String = "", val claudeUrl: String = "", val codexUrl: String = "", val modelsUrl: String = "")

    /** Several regions: the person must pick one. A key is issued per region, and nothing is assumed. */
    val needsRegion: Boolean get() = regions.size > 1

    fun region(id: String): Region? = if (regions.size == 1 && id.isEmpty()) regions.first() else regions.firstOrNull { it.id == id }

    fun url(agent: AgentBackend, region: String): String? = region(region)?.let { if (agent == AgentBackend.Codex) it.codexUrl else it.claudeUrl }
}

/** What a base URL looks like, from its path alone. The form only warns when it does not suit the agent; it never rewrites what was typed. */
enum class ProviderUrlShape {
    /** What Claude Code needs (…/anthropic). */
    Anthropic,
    /** What Codex needs (…/v1). */
    OpenAi;

    companion object {
        fun guess(url: String): ProviderUrlShape? {
            val u = url.trim().lowercase()
            val hostEnd = u.indexOf("://").takeIf { it >= 0 } ?: return null
            val path = u.substring(hostEnd + 3).dropWhile { it != '/' }
            if ("anthropic" in path || "claude-code-proxy" in path) return Anthropic
            if ("/paas/v4" in path || "compatible-mode" in path || path.endsWith("/v1") || "/v1/" in path || "/openai" in path) return OpenAi
            return null
        }
    }
}

/** Which agents can be pointed at a provider at all: Cursor only speaks to its own account. */
val AgentBackend.supportsProviders: Boolean get() = this == AgentBackend.Claude || this == AgentBackend.Codex

/** Agents with a reasoning level of their own (Cursor's and Antigravity's models carry it in their name). */
val AgentBackend.hasEffort: Boolean get() = this == AgentBackend.Claude || this == AgentBackend.Codex

/** Agents that can ask the phone to allow or deny a tool mid-turn; the other two get one of three fixed levels. */
val AgentBackend.asksThePhone: Boolean get() = this == AgentBackend.Claude || this == AgentBackend.Codex

/** The computer's side refused, and said why (its own line: "add: name must be …"). */
class ProviderRefused(val why: String) : Exception(why)

object Providers {
    private fun launcher(s: TurnSettings) = "${s.safeLauncherDir}/pervio-provider"
    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    /**
     * What is sent to add a provider, or to change one of ours (the same
     * name): what was typed, and nothing the person did not choose. [apiKey]
     * empty on a change keeps the key the computer has. With a [preset], the
     * vendor is asked for its own model list on save.
     */
    fun payload(name: String, agent: AgentBackend, label: String, baseUrl: String, apiKey: String, models: String, defaultModel: String, wireApi: String,
                preset: ProviderPreset? = null, region: String = ""): String = buildJsonObject {
        put("name", JsonPrimitive(name.trim().lowercase()))
        put("engine", JsonPrimitive(agent.wire))
        put("label", JsonPrimitive(label.trim()))
        put("baseUrl", JsonPrimitive(baseUrl.trim()))
        put("models", JsonArray(models.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::JsonPrimitive)))
        put("defaultModel", JsonPrimitive(defaultModel.trim()))
        put("wireApi", JsonPrimitive(wireApi))
        if (apiKey.isNotEmpty()) put("apiKey", JsonPrimitive(apiKey))
        if (preset != null) {
            put("preset", JsonPrimitive(preset.id))
            put("region", JsonPrimitive(region))
            preset.region(region)?.modelsUrl?.takeIf { it.isNotEmpty() }?.let {
                put("modelsUrl", JsonPrimitive(it))
                put("fetchModels", JsonPrimitive(true))   // the vendor's own list beats the table's
            }
        }
    }.toString()

    // The commands, word for word what the iOS app sends (SSHService.providerAdd and its neighbours).
    // The key rides ONE command, as base64, once; it is never part of anything the phone keeps or writes down.
    fun add(s: TurnSettings, payload: String): String = "${launcher(s)} add --b64 ${b64(payload)} 2>&1; true"
    fun refresh(s: TurnSettings, name: String): String = "${launcher(s)} refresh --name ${shq(name)} 2>&1; true"
    fun remove(s: TurnSettings, name: String): String = "${launcher(s)} remove --name ${shq(name)}"

    /** A `claude setup-token` result for the computer's credentials file (what a login over SSH can use); empty clears it. */
    fun claudeToken(s: TurnSettings, token: String): String = credential(s, "claude-token", token)

    /** A Cursor API key for the same file; empty clears it. */
    fun cursorKey(s: TurnSettings, key: String): String = credential(s, "cursor-key", key)

    private fun credential(s: TurnSettings, verb: String, value: String): String =
        "${launcher(s)} $verb ${if (value.isEmpty()) "--clear" else "--b64 ${b64(value)}"} 2>&1; true"

    /** Logging Cursor's agent in on the computer: start, status, cancel. */
    fun cursorLogin(s: TurnSettings, action: String): String = "${launcher(s)} cursor-login --$action 2>&1; true"

    /** The roster a verb answers with. A refusal ("add: …", "refresh: …") is thrown with the computer's own words. */
    fun roster(output: String, verb: String): List<ProviderInfo> {
        refusal(output, verb)?.let { throw ProviderRefused(it) }
        return try {
            PervioJson.decodeFromString(ListSerializer(ProviderInfo.serializer()), SessionService.extractJson(output))
        } catch (t: Throwable) {
            throw ProviderRefused(output.trim().take(300))
        }
    }

    private fun refusal(output: String, verb: String): String? =
        output.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("$verb:") || it.startsWith("pervio-provider: $verb:") }

    /** Whether the credential is on the computer after a write: `{"claudeToken": true}`. A refusal is thrown. */
    fun credentialOnFile(output: String, verb: String, field: String): Boolean {
        refusal(output, verb)?.let { throw ProviderRefused(it) }
        val o = app.pervio.core.parseJsonOrNull(output.substringAfter('{', "").let { if (it.isEmpty()) "" else "{" + it.substringBeforeLast('}') + "}" }) as? JsonObject
            ?: throw ProviderRefused(output.trim().take(300))
        return (o[field] as? JsonPrimitive)?.content == "true"
    }
}

/** Where a Cursor sign-in started on the computer has got to. */
data class CursorLoginState(val phase: Phase = Phase.Idle, val url: String = "", val account: String = "", val error: String = "", val login: Boolean = false) {
    enum class Phase { Idle, Waiting, Done, Failed }

    companion object {
        /** The verb's one line of JSON, whatever a noisy shell printed around it; null when it is not there. */
        fun parse(output: String): CursorLoginState? {
            val open = output.indexOf('{'); val close = output.lastIndexOf('}')
            if (open < 0 || close < open) return null
            val o = app.pervio.core.parseJsonOrNull(output.substring(open, close + 1)) as? JsonObject ?: return null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
            val phase = when (s("state")) { "idle" -> Phase.Idle; "waiting" -> Phase.Waiting; "done" -> Phase.Done; "failed" -> Phase.Failed; else -> return null }
            return CursorLoginState(phase, s("url"), s("account"), s("error"), s("login") == "true")
        }
    }
}

/**
 * Logging Cursor's agent in to the store on the computer that a login over
 * SSH can read: start it, hand its link to the browser, and ask until the
 * person has signed in. Pure over what runs one verb and what opens a link,
 * so a page and a test drive the same loop.
 */
object CursorLoginFlow {
    suspend fun run(run: suspend (action: String) -> String, open: (url: String) -> Unit, pollMs: Long = 2000, timeoutMs: Long = 300_000,
                    now: () -> Long = System::currentTimeMillis, wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }): CursorLoginState {
        try {
            val started = CursorLoginState.parse(run("start")) ?: return CursorLoginState(CursorLoginState.Phase.Failed, error = "cursor-login: no answer from the computer")
            if (started.phase == CursorLoginState.Phase.Done) return started
            if (started.phase != CursorLoginState.Phase.Waiting || started.url.isEmpty()) return started
            open(started.url)
            val deadline = now() + timeoutMs
            while (now() < deadline) {
                wait(pollMs)
                val st = CursorLoginState.parse(run("status")) ?: continue
                if (st.phase == CursorLoginState.Phase.Done || st.phase == CursorLoginState.Phase.Failed) return st
                if (st.phase == CursorLoginState.Phase.Idle) return CursorLoginState(CursorLoginState.Phase.Failed, error = "login stopped")
            }
            runCatching { run("cancel") }
            return CursorLoginState(CursorLoginState.Phase.Failed, error = "timed out waiting for the sign-in")
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            return CursorLoginState(CursorLoginState.Phase.Failed, error = t.message ?: "SSH")
        }
    }
}
