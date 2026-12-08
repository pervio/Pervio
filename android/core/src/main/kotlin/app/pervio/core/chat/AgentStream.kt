package app.pervio.core.chat

import app.pervio.core.events.AgentEvent
import app.pervio.core.events.LineAssembler
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.ssh.SshConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.InputStream

/**
 * Run a command whose output is an agent's (a Chat-mode turn, the tail of a
 * run) and give each event as it arrives. The flow ends when the command
 * does; it fails when the connection is lost under it. Leaving the flow closes
 * the channel at once and does not stop what runs on the computer: a Chat turn
 * goes on to its end (see [ChatCommands.stopChat]), a run goes on regardless.
 *
 * Both of the command's outputs are read (the tools write some of their
 * progress to the second), each put into lines on its own, so a line is never
 * spliced from two. A line that is not an agent's goes to [onOtherOutput],
 * called from the reading threads.
 */
fun SshConnection.agentEvents(command: String, backend: AgentBackend, onOtherOutput: (String) -> Unit = {}): Flow<AgentEvent> = channelFlow {
    val exec = exec(command)
    // A read that is waiting for bytes cannot be interrupted; closing the
    // channel is what ends it, both when the reader leaves and at the end.
    invokeOnClose { exec.close() }
    val second = launch { pump(exec.stderr, backend, onOtherOutput) }
    pump(exec.stdout, backend, onOtherOutput)
    second.join()
}.flowOn(Dispatchers.IO)

private suspend fun ProducerScope<AgentEvent>.pump(input: InputStream, backend: AgentBackend, onOtherOutput: (String) -> Unit) {
    val lines = LineAssembler()
    val buffer = ByteArray(16 * 1024)
    suspend fun read(line: String) {
        // What is not an agent's line is a script or a shell saying something
        // ("claude: command not found", "unknown arg"): when a turn ends
        // without an answer, this is the only word on why.
        val said = line.trim()
        if (said.isNotEmpty() && !said.startsWith("{")) onOtherOutput(said)
        for (event in AgentEvent.parse(line, backend)) send(event)
    }
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        for (line in lines.feed(buffer, 0, n)) read(line)
    }
    for (line in lines.flush()) read(line)
}
