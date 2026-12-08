package app.pervio.core.provision

import app.pervio.core.Commander
import app.pervio.core.shq
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/** One of the scripts (or seed templates) the app carries for the computer. */
class ScriptFile(val name: String, val data: ByteArray) {
    /** `.md` and `.py` are data (0644, as install.sh leaves them); everything else is run. */
    val executable: Boolean get() = !(name.endsWith(".md") || name.endsWith(".py"))
}

/**
 * Keeps the computer's `~/.pervio/bin` in step with this build of the app — the
 * same handshake and the same commands the iOS app's ServerProvisioner sends,
 * so that either app finds a set the other laid down current.
 *
 * The version is a content hash, never a number someone bumps: for each file in
 * name order, "name NUL content NUL" into SHA-256, the first 16 hex characters.
 * `server/install.sh` stamps the same value into `~/.pervio/bin/.pervio-rev`.
 *
 * The pave is plain shell over the exec channel, because a fresh computer has
 * no scripts to help: everything is written into `.stage`, the current set is
 * backed up to `bin.prev`, each file is moved into place, the stamp is written
 * last, and `pervio-run list` is run as a smoke test. A failed smoke puts
 * `bin.prev` back whole.
 *
 * The templates are seeds, not code kept in step: only the ones missing on the
 * computer are copied, and a file already there is never touched.
 */
object Provisioning {
    /** The files in [dir] that ship: no dotfiles, no python cache, in name order. */
    fun files(dir: File): List<ScriptFile> =
        (dir.list() ?: emptyArray())
            .filter { !it.startsWith(".") && it != "__pycache__" }
            .sorted()
            .map { ScriptFile(it, File(dir, it).readBytes()) }

    fun rev(files: List<ScriptFile>): String {
        val h = MessageDigest.getInstance("SHA-256")
        for (f in files) {
            h.update(f.name.toByteArray(Charsets.UTF_8)); h.update(0)
            h.update(f.data); h.update(0)
        }
        return h.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    const val probeCommand = "cat ~/.pervio/bin/.pervio-rev 2>/dev/null || echo PERVIO-NO-REV"

    const val stageInitCommand = "mkdir -p ~/.pervio/bin && rm -rf ~/.pervio/bin/.stage && mkdir ~/.pervio/bin/.stage"

    /** 48 KB of bytes a chunk is 64 KB of base64 a command: far under any limit on a command's length. */
    const val chunkBytes = 48 * 1024

    fun chunkCommands(name: String, data: ByteArray): List<String> {
        val cmds = ArrayList<String>()
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + chunkBytes, data.size)
            val chunk = Base64.getEncoder().encodeToString(data.copyOfRange(offset, end))
            cmds += "printf '%s' ${shq(chunk)} >> ~/.pervio/bin/.stage/${shq(name)}.b64"
            offset = end
        }
        // `--decode` is the one spelling BSD and GNU base64 share.
        var finish = "base64 --decode < ~/.pervio/bin/.stage/${shq(name)}.b64 " +
            "> ~/.pervio/bin/.stage/${shq(name)} && rm ~/.pervio/bin/.stage/${shq(name)}.b64"
        if (!(name.endsWith(".md") || name.endsWith(".py"))) {
            finish += " && chmod 755 ~/.pervio/bin/.stage/${shq(name)}"
        }
        cmds += finish
        return cmds
    }

    /** Before anything is replaced: `bin.prev` is what a failed smoke test restores. */
    const val backupCommand =
        "rm -rf ~/.pervio/bin.prev && mkdir -p ~/.pervio/bin.prev && " +
            "find ~/.pervio/bin -maxdepth 1 -type f -exec cp -p {} ~/.pervio/bin.prev/ \\; && echo PERVIO-BACKUP-OK"

    /** One command, in order: every rename first, the stamp last, the stage swept after. */
    fun publishCommand(names: List<String>, rev: String): String {
        val moves = names.joinToString(" && ") { "mv -f ~/.pervio/bin/.stage/${shq(it)} ~/.pervio/bin/${shq(it)}" }
        return moves + " && printf '%s' ${shq(rev)} > ~/.pervio/bin/.pervio-rev " +
            "&& rm -rf ~/.pervio/bin/.stage && echo PERVIO-PAVE-OK"
    }

    const val smokeCommand =
        "~/.pervio/bin/pervio-run list >/dev/null 2>&1 && echo PERVIO-SMOKE-OK || echo PERVIO-SMOKE-BAD"

    const val restoreCommand = "cp -p ~/.pervio/bin.prev/* ~/.pervio/bin/ && echo PERVIO-RESTORED"

    /** Prints the name of every seed the computer does not have yet, one a line. */
    fun seedProbeCommand(names: List<String>): String =
        "mkdir -p ~/.pervio/templates && " +
            names.joinToString("; ") { "[ -e ~/.pervio/templates/${shq(it)} ] || printf '%s\\n' ${shq(it)}" }

    /** One missing template; it lands only while the destination still does not exist. */
    fun seedChunkCommands(name: String, data: ByteArray): List<String> {
        val cmds = ArrayList<String>()
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + chunkBytes, data.size)
            val chunk = Base64.getEncoder().encodeToString(data.copyOfRange(offset, end))
            cmds += "mkdir -p ~/.pervio/templates/.seed && printf '%s' ${shq(chunk)}" +
                " >> ~/.pervio/templates/.seed/${shq(name)}.b64"
            offset = end
        }
        cmds += "if [ ! -e ~/.pervio/templates/${shq(name)} ]; then " +
            "base64 --decode < ~/.pervio/templates/.seed/${shq(name)}.b64 " +
            "> ~/.pervio/templates/.seed/${shq(name)} " +
            "&& mv -n ~/.pervio/templates/.seed/${shq(name)} " +
            "~/.pervio/templates/${shq(name)}; fi; " +
            "rm -f ~/.pervio/templates/.seed/${shq(name)}.b64 " +
            "~/.pervio/templates/.seed/${shq(name)}"
        return cmds
    }

    const val seedCleanupCommand = "rm -rf ~/.pervio/templates/.seed"
}

sealed interface ProvisionOutcome {
    /** The computer already runs this build's scripts. */
    data object UpToDate : ProvisionOutcome
    data class Paved(val rev: String) : ProvisionOutcome
    /** The new set failed its smoke test; the previous one was put back. */
    data class Restored(val rev: String) : ProvisionOutcome
    /** Could not provision; the computer is as it was found. */
    data class Failed(val reason: String) : ProvisionOutcome
    /** The app carries no scripts. */
    data object Skipped : ProvisionOutcome
}

class Provisioner(
    private val computer: Commander,
    private val scripts: List<ScriptFile>,
    private val templates: List<ScriptFile> = emptyList(),
    private val log: (String) -> Unit = {},
) {
    /**
     * Compares the computer's stamp with this build's and paves when they
     * differ. Any failure on the way leaves the computer as it was found — a
     * bad network must never leave it half upgraded.
     */
    fun ensureCurrent(): ProvisionOutcome {
        if (scripts.isEmpty()) return ProvisionOutcome.Skipped
        val want = Provisioning.rev(scripts)
        return try {
            val have = computer.run(Provisioning.probeCommand).stdout.trim()
            if (have == want) {
                seedTemplates()   // an older app may have paved without them
                return ProvisionOutcome.UpToDate
            }
            computer.run(Provisioning.stageInitCommand)
            for (f in scripts) for (cmd in Provisioning.chunkCommands(f.name, f.data)) computer.run(cmd)
            if ("PERVIO-BACKUP-OK" !in computer.run(Provisioning.backupCommand).stdout) {
                return ProvisionOutcome.Failed("backup refused — the computer is untouched")
            }
            if ("PERVIO-PAVE-OK" !in computer.run(Provisioning.publishCommand(scripts.map { it.name }, want)).stdout) {
                return ProvisionOutcome.Failed("publish incomplete — no stamp written, the next connect tries again")
            }
            if ("PERVIO-SMOKE-OK" in computer.run(Provisioning.smokeCommand).stdout) {
                seedTemplates()
                log("scripts paved to $want")
                return ProvisionOutcome.Paved(want)
            }
            val restored = computer.run(Provisioning.restoreCommand).stdout.trim()
            log("pave failed its smoke test; previous scripts restored ($restored)")
            ProvisionOutcome.Restored(want)
        } catch (t: Throwable) {
            log("provisioning failed, the computer is as it was found: $t")
            ProvisionOutcome.Failed(t.toString())
        }
    }

    /** Best effort: the outcome of provisioning never depends on the seeds. */
    private fun seedTemplates() {
        val seeds = templates.filter { it.name.endsWith(".json") }
        if (seeds.isEmpty()) return
        try {
            val missing = computer.run(Provisioning.seedProbeCommand(seeds.map { it.name })).stdout
                .lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val wanted = seeds.filter { it.name in missing }
            if (wanted.isEmpty()) return
            for (f in wanted) for (cmd in Provisioning.seedChunkCommands(f.name, f.data)) computer.run(cmd)
            computer.run(Provisioning.seedCleanupCommand)
            log("seeded ${wanted.size} template(s): ${wanted.joinToString(", ") { it.name }}")
        } catch (t: Throwable) {
            log("template seeding skipped: $t")
        }
    }
}
