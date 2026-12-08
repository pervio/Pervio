package app.pervio.core.workflow

import app.pervio.core.chat.ServerFiles
import app.pervio.core.chat.TurnSettings
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.SessionService
import app.pervio.core.shq
import app.pervio.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.Base64

/** The computer answered a workflow command with something other than what was asked for. [said] is what it printed. */
class WorkflowRefused(val said: String) : Exception(said.trim().lines().lastOrNull { it.isNotBlank() }?.trim().orEmpty().ifEmpty { "the computer gave no answer" })

/**
 * Every line the phone sends about workflows, word for word what the iOS app
 * sends (SSHService.swift, "Workflows", "Template library", "Archives",
 * "Scheduled workflows"), and how what comes back is read.
 */
object Workflows {
    private fun launcher(s: TurnSettings) = "${s.safeLauncherDir}/pervio-orchestrate"
    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    // ---- runs

    /** Start a workflow; it runs on the computer whether or not the phone stays. What it ends with is told to this phone only. */
    fun start(s: TurnSettings, spec: WorkflowSpec): String =
        "${launcher(s)} start --spec-b64 ${shq(b64(spec.toJson().toString()))} --device ${shq(s.deviceId)} --origin ${shq(s.origin)}"

    /** The ledger, one line each time it changes, until the workflow is over. */
    fun tail(s: TurnSettings, wfId: String): String = "${launcher(s)} tail --wf ${shq(wfId)}"
    fun status(s: TurnSettings, wfId: String): String = "${launcher(s)} status --wf ${shq(wfId)}"
    fun list(s: TurnSettings): String = "${launcher(s)} list"
    /** The spec a run was started from: what "Run again" opens the editor with. */
    fun spec(s: TurnSettings, wfId: String): String = "${launcher(s)} spec --wf ${shq(wfId)}"
    /** A run's ledger and outputs, gone; one still going is stopped first. */
    fun delete(s: TurnSettings, wfId: String): String = "${launcher(s)} delete --wf ${shq(wfId)}"

    // ---- the template library

    fun templatesList(s: TurnSettings): String = "${launcher(s)} templates list"

    /**
     * Write a template into `~/.pervio/templates`. The text goes as base64 and
     * is decoded there, so it never meets the shell's quoting; a file name
     * that is not already a clean `slug.json` is made one.
     */
    fun templateSave(filename: String, json: String): String {
        val name = if (Regex("^[a-z0-9-]+\\.json$").matches(filename)) filename else templateFilename(filename.removeSuffix(".json"))
        return "mkdir -p ~/.pervio/templates && printf '%s' ${b64(json)} | base64 -d > ~/.pervio/templates/${shq(name)}"
    }

    /** Remove one of the person's own templates by its bare file name. Anything else is not sent. */
    fun templateRemove(s: TurnSettings, file: String): String {
        require(Regex("^[A-Za-z0-9][A-Za-z0-9._-]*\\.json$").matches(file)) { "Not a template filename." }
        return "${launcher(s)} templates remove --file ${shq(file)}"
    }

    /** A lowercase `[a-z0-9-]` name: what is not a letter or digit becomes one "-". Nothing left (an all-Chinese name) is "workflow". */
    fun templateSlug(name: String): String {
        val out = StringBuilder()
        var lastDash = true
        for (ch in name.lowercase()) {
            if (ch.code < 128 && ch.isLetterOrDigit()) { out.append(ch); lastDash = false }
            else if (!lastDash) { out.append('-'); lastDash = true }
        }
        return out.toString().trimEnd('-').ifEmpty { "workflow" }
    }

    /**
     * The file a template of the person's own is saved under: the slug, and
     * six hex digits of the whole name wherever making the slug lost
     * characters — so two different names never share a file, while one name
     * always lands on the same file (saving again changes it).
     */
    fun templateFilename(name: String): String {
        val trimmed = name.trim()
        val slug = templateSlug(trimmed)
        if (trimmed.isNotEmpty() && trimmed.lowercase().all { it.code < 128 }) return "$slug.json"
        var h = -0x340d631b7bdddcdbL   // FNV-1a's offset, 0xcbf29ce484222325
        for (b in trimmed.toByteArray(Charsets.UTF_8)) { h = h xor (b.toLong() and 0xff); h *= 0x100000001b3L }
        return slug + "-" + String.format("%06x", h and 0xffffff) + ".json"
    }

    // ---- publications

    fun archivesList(s: TurnSettings): String = "${launcher(s)} archives list"

    /**
     * One issue, or its first [limitBytes]. [file] must look exactly like the
     * dated names the computer lists: nothing with a slash or a space reaches
     * the shell, and the folder before it means it is never read as an option.
     */
    fun archiveRead(dir: String, file: String, limitBytes: Int? = null): String {
        require(Regex("^[A-Za-z0-9._-]+\\.md$").matches(file)) { "Unexpected archive file name." }
        val path = "${ServerFiles.quoted(dir)}/${shq(file)}"
        return if (limitBytes != null) "head -c $limitBytes $path" else "cat $path"
    }

    /**
     * Start the reader for one issue ON THE COMPUTER and answer with the
     * address to open in a browser there. The computer raises the page itself;
     * the reader stops by itself after [idleSeconds] with nobody looking.
     */
    fun desktopView(s: TurnSettings, dir: String, file: String, idleSeconds: Int = 600): String {
        require(Regex("^[A-Za-z0-9._-]+\\.md$").matches(file)) { "Unexpected archive file name." }
        return "${s.safeLauncherDir}/pervio-view --dir ${ServerFiles.quoted(dir)} --file ${shq(file)} --idle ${idleSeconds.coerceIn(60, 3600)} --detach --open"
    }

    /** The address `pervio-view` answered with — only one on the computer's own loopback is taken. */
    fun desktopViewUrl(output: String): String? =
        (parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject)?.str("url")?.takeIf { it.startsWith("http://127.0.0.1:") }

    // ---- schedules

    /** Save a spec as a daily schedule. The computer sets its own clock for it; the runs it fires are told to this phone only. */
    fun scheduleAdd(s: TurnSettings, spec: WorkflowSpec, name: String, time: String, keepRuns: Int = 7): String {
        val payload = buildJsonObject {
            put("name", JsonPrimitive(name)); put("time", JsonPrimitive(time)); put("keepRuns", JsonPrimitive(keepRuns)); put("spec", spec.toJson())
            put("device", JsonPrimitive(s.deviceId)); put("origin", JsonPrimitive(s.origin))
        }
        return "${launcher(s)} schedule add --b64 ${shq(b64(payload.toString()))}"
    }

    fun scheduleList(s: TurnSettings): String = "${launcher(s)} schedule list --device ${shq(s.deviceId)}"
    fun scheduleEnable(s: TurnSettings, id: String, enabled: Boolean): String = "${launcher(s)} schedule ${if (enabled) "enable" else "disable"} --id ${shq(id)}"
    fun scheduleRemove(s: TurnSettings, id: String): String = "${launcher(s)} schedule remove --id ${shq(id)}"

    /** The same schedule at another time of day. */
    fun scheduleUpdateTime(s: TurnSettings, id: String, time: String): String {
        require(isTime(time)) { "Not a time." }
        val payload = buildJsonObject { put("id", JsonPrimitive(id)); put("time", JsonPrimitive(time)) }
        return "${launcher(s)} schedule update --b64 ${shq(b64(payload.toString()))}"
    }

    /** Run a schedule now, once. It does not count as today's. */
    fun scheduleFire(s: TurnSettings, id: String): String = "${launcher(s)} schedule fire --id ${shq(id)}"

    fun isTime(text: String): Boolean = Regex("^[0-2][0-9]:[0-5][0-9]$").matches(text)

    // ---- a line of the person's own choosing (a report's held-down menu)

    private const val RC_MARK = "\n__PERVIO_RC="

    /** [command] wrapped so that what it printed and how it ended both come back as text. */
    fun adhoc(command: String): String = "{ $command ; } 2>&1; printf '\\n__PERVIO_RC=%d' \$?"

    /** What a wrapped command printed. One that ended badly is thrown, with its own words. */
    fun adhocResult(output: String): String {
        // The mark is printed last, so looking from the end cannot be fooled by output that happens to hold the same text.
        val at = output.lastIndexOf(RC_MARK)
        if (at < 0) return output
        val body = output.substring(0, at)
        val rc = output.substring(at + RC_MARK.length).trim().toIntOrNull() ?: -1
        if (rc != 0) throw WorkflowRefused(body.trim().ifEmpty { "command failed" } + " (exit $rc)")
        return body
    }

    // ---- what comes back

    private fun obj(output: String): JsonObject? = parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject

    /** A list, one record at a time: a record that is not an object is passed over and never takes the list down with it. */
    private fun <T> list(output: String, read: (JsonObject) -> T): List<T> {
        val arr = parseJsonOrNull(SessionService.extractJson(output)) as? JsonArray ?: throw WorkflowRefused(output)
        return arr.mapNotNull { (it as? JsonObject)?.let(read) }
    }

    /** The id a `start` or a `schedule fire` answered with. */
    fun startedId(output: String): String = obj(output)?.str("wfId")?.takeIf { it.isNotEmpty() } ?: throw WorkflowRefused(output)
    /** The id a `schedule add` answered with. */
    fun scheduleId(output: String): String = obj(output)?.str("id")?.takeIf { it.isNotEmpty() } ?: throw WorkflowRefused(output)

    /** A ledger, or null for a line that is not one (a heartbeat, half a line). */
    /** The computer's answer to [status] for a workflow it has no record of: `pervio-orchestrate` says "no such workflow" and leaves with 3. */
    fun isMissing(answer: app.pervio.core.CommandResult): Boolean = answer.exitStatus == 3 && answer.stderr.contains("no such workflow")

    fun ledger(line: String): WorkflowLedger? = (parseJsonOrNull(line.trim()) as? JsonObject)?.let(WorkflowLedger::from)?.takeIf { it.wfId.isNotEmpty() }
    fun specOf(output: String): WorkflowSpec? = obj(output)?.takeIf { it["steps"] is JsonArray }?.let(WorkflowSpec::from)
    fun summaries(output: String): List<WorkflowSummary> = list(output, WorkflowSummary::from)
    fun schedules(output: String): List<WorkflowSchedule> = list(output, WorkflowSchedule::from)
    /** A record with no file name is dropped: the name is what a row is known by. */
    fun templates(output: String): List<ServerTemplate> = list(output, ServerTemplate::from).filter { it.file.isNotEmpty() }
    fun archives(output: String): List<ArchivePublication> = list(output, ArchivePublication::from).filter { it.dir.isNotEmpty() }
}

/**
 * Saying "this workflow prints a card on the home page" in one place: where
 * its issues land, what time a subscription is set for, and how its folder is
 * named — so no two pages say different things about one workflow.
 */
object PublicationTarget {
    /** Where `publish: true` keeps issues: the computer's own default. */
    const val ROOT = "~/.pervio/archives"
    /** The time a one-tap subscribe is set for when the template suggests none. */
    const val DEFAULT_DAILY_TIME = "06:30"

    /**
     * The computer's own naming of a publication's folder: lowercase, each run
     * of what is not a letter or digit one "-". Letters of any script count —
     * unlike a template's FILE name — because the folder really is named so:
     * a workflow called 论文晨报 keeps its issues in `…/archives/论文晨报`.
     */
    fun slug(name: String): String {
        val out = StringBuilder()
        var lastDash = true
        // By whole characters, as the computer's script reads them (a rare ideograph is two units here and one letter there).
        name.lowercase().codePoints().forEach { c ->
            if (isAlnum(c)) { out.appendCodePoint(c); lastDash = false }
            else if (!lastDash) { out.append('-'); lastDash = true }
        }
        return out.toString().trimEnd('-').ifEmpty { "workflow" }
    }

    /** Python's `str.isalnum` for one character, which is what names the folder: a letter of any script, or a number of any kind. */
    private fun isAlnum(codePoint: Int): Boolean = when (Character.getType(codePoint).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    fun archiveDir(workflowName: String, publishDir: String?): String = publishDir?.trim()?.takeIf { it.isNotEmpty() } ?: "$ROOT/${slug(workflowName)}"
}

/** The publication a spec makes: which step prints it and where the issues are kept. */
data class PublicationNotice(
    /** The step whose output is the issue. Empty for the older form, which names a folder and no step. */
    val stepId: String,
    val archiveDir: String,
    /** The folder was named, not worked out from the workflow's name. */
    val isCustomDir: Boolean,
)

/** This spec's publication, or null: never a guess. A step's `publish` first, the older `display.archiveDir` after. */
val WorkflowSpec.publicationNotice: PublicationNotice? get() {
    steps.firstOrNull { it.publishEnabled }?.let { s ->
        val custom = s.publishDir?.trim().orEmpty()
        return PublicationNotice(s.id, PublicationTarget.archiveDir(name, custom), custom.isNotEmpty())
    }
    val legacy = display?.archiveDir?.trim().orEmpty()
    return if (legacy.isNotEmpty()) PublicationNotice("", legacy, true) else null
}

/** A workflow as it is handed from one person to another: pasted into a market's Import on another phone. */
object WorkflowShare {
    /**
     * [spec] in the wrapper the iOS app's market reads (WorkflowMarketItem):
     * its folder made the home folder, and a step's own folder kept only when
     * it is one under home with no way out of it — somebody else's computer
     * has no `/Users/me/…`, and `~/../x` is not under home at all.
     */
    fun exportJson(spec: WorkflowSpec, id: String = "shared-" + java.util.UUID.randomUUID().toString().take(8).lowercase()): String {
        val clean = spec.copy(dir = "~", steps = spec.steps.map { s ->
            val d = s.dir
            if (d != null && !((d == "~" || d.startsWith("~/")) && !d.contains(".."))) s.copy(dir = null) else s
        })
        val item = buildJsonObject {
            put("id", JsonPrimitive(id)); put("title", JsonPrimitive(spec.name.ifEmpty { "Shared workflow" })); put("author", JsonPrimitive("me"))
            put("summary", JsonPrimitive("")); put("tags", JsonArray(emptyList())); put("spec", clean.toJson())
            put("category", JsonPrimitive("")); put("version", JsonPrimitive(1))
        }
        return pretty.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), sorted(item))
    }

    /** A whole market item, the same way: its own title, author and line about it are kept, and none of the folders it was run in. */
    fun exportJson(item: MarketItem): String {
        val clean = item.spec.copy(dir = "~", steps = item.spec.steps.map { s ->
            val d = s.dir
            if (d != null && !((d == "~" || d.startsWith("~/")) && !d.contains(".."))) s.copy(dir = null) else s
        })
        return pretty.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), sorted(item.copy(spec = clean).toJson()))
    }

    private val pretty = kotlinx.serialization.json.Json { prettyPrint = true; prettyPrintIndent = "  " }

    /** The same value with every object's keys in order, as the iOS app writes it: two exports of one workflow read the same. */
    private fun sorted(e: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (e) {
        is JsonObject -> JsonObject(e.toSortedMap().mapValues { sorted(it.value) })
        is JsonArray -> JsonArray(e.map(::sorted))
        else -> e
    }
}
