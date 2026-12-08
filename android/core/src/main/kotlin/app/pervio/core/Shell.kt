package app.pervio.core

/** One argument, quoted for a POSIX shell: wrapped in single quotes, with any inside it closed, escaped and reopened. */
fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"

/** What a command printed and how it ended. */
data class CommandResult(val stdout: String, val stderr: String, val exitStatus: Int?)

/** Something that runs a shell command on the computer and hands back what it printed. */
fun interface Commander {
    fun run(command: String): CommandResult
}
