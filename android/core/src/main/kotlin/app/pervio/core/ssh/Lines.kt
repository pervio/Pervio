package app.pervio.core.ssh

import app.pervio.core.events.LineAssembler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.InputStream

/**
 * Run a command that prints as it goes (a workflow's ledger, one line each
 * time it changes) and give each line as it arrives. The flow ends when the
 * command does and fails when the connection is lost under it. Leaving the
 * flow closes the channel at once; what runs on the computer goes on.
 *
 * Both of the command's outputs are read, each put into lines on its own, so
 * a line is never spliced from two.
 */
fun SshConnection.lines(command: String): Flow<String> = channelFlow {
    val exec = exec(command)
    // A read that is waiting for bytes cannot be interrupted; closing the channel is what ends it.
    invokeOnClose { exec.close() }
    val second = launch { pump(exec.stderr) }
    pump(exec.stdout)
    second.join()
}.flowOn(Dispatchers.IO)

private suspend fun ProducerScope<String>.pump(input: InputStream) {
    val lines = LineAssembler()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        for (line in lines.feed(buffer, 0, n)) send(line)
    }
    for (line in lines.flush()) send(line)
}
