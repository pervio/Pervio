package app.pervio.core.ssh

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The sandbox sshd the iOS end-to-end tests use, as its own config.json
 * describes it (server/tests/e2e_ios/setup.sh start). A target and three hops,
 * each with its own host key; one hop takes only the second client key.
 */
@Serializable
data class SandboxHop(val host: String, val port: Int, val pinnedHostKey: String)

@Serializable
data class Sandbox(
    val host: String,
    val port: Int,
    val username: String,
    val privateKey: String,
    val privateKey2: String,
    val pinnedHostKey: String,
    val projectDir: String,
    val launcherDir: String,
    val jump: SandboxHop,
    val entry: SandboxHop,
    val keyed: SandboxHop,
) {
    val target get() = endpoint(host, port, pinnedHostKey)
    val jumpHop get() = endpoint(jump.host, jump.port, jump.pinnedHostKey)
    val entryHop get() = endpoint(entry.host, entry.port, entry.pinnedHostKey)
    val keyedHop get() = endpoint(keyed.host, keyed.port, keyed.pinnedHostKey, privateKey2)

    fun endpoint(host: String, port: Int, pin: String, key: String = privateKey) =
        SshEndpoint(host, port, username, SshCredential.PrivateKey(key), pin)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val configFile: File get() = File(System.getenv("PERVIO_E2E_CONFIG") ?: "/private/tmp/pervio-e2e-android/config.json")

        /** The sandbox, or the test is skipped with the reason. */
        fun require(): Sandbox {
            val f = configFile
            Assume.assumeTrue("no sandbox: ${f.path} is missing (bash server/tests/e2e_ios/setup.sh start)", f.isFile)
            val box = json.decodeFromString(serializer(), f.readText())
            val up = runCatching { Socket().use { it.connect(InetSocketAddress(box.host, box.port), 1500) } }.isSuccess
            Assume.assumeTrue("no sandbox: nothing listens on ${box.host}:${box.port}", up)
            return box
        }

        /** The loopback page the sandbox serves (the web preview's target), from http.json beside the config. */
        fun pagePort(): Int {
            val text = File(configFile.parentFile, "http.json").readText()
            return Regex("\"port\"\\s*:\\s*(\\d+)").find(text)!!.groupValues[1].toInt()
        }
    }
}
