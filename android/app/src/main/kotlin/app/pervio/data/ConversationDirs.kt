package app.pervio.data

import android.content.Context
import org.json.JSONArray
import java.security.MessageDigest

/**
 * The folders handed to each conversation, kept on the phone.
 *
 * A folder the person picks with + becomes one its agent may write in, for
 * the whole conversation: the agent remembers it and keeps working there, so
 * the next message must not find it closed. The list is the person's picks
 * and nothing else — it is never read back out of what the conversation's
 * text says, since any text can reach a message (a pasted page, a summary)
 * and name a folder.
 *
 * Kept per computer AND conversation: an id is whatever a computer says, and
 * two computers may say the same one.
 */
class ConversationDirs(context: Context) {
    private val prefs = context.getSharedPreferences("conversation-dirs", Context.MODE_PRIVATE)

    /** Handed over, in the order given. */
    fun granted(scope: String, session: String): List<String> = read(key("on", scope, session))

    /** Ones the person told this conversation to stop using. */
    fun parked(scope: String, session: String): Set<String> = read(key("off", scope, session)).toSet()

    fun set(scope: String, session: String, granted: List<String>, parked: Set<String>) {
        prefs.edit().apply {
            write(key("on", scope, session), granted)
            write(key("off", scope, session), parked.toList())
        }.apply()
    }

    /**
     * Whether this conversation's turns tell the agent about the computer's
     * workflows (the key over the message field). Null when it was never set
     * either way: a page opened from somewhere about workflows then turns it on.
     */
    fun workflows(scope: String, session: String): Boolean? = key("wf", scope, session).let { if (prefs.contains(it)) prefs.getBoolean(it, false) else null }
    fun setWorkflows(scope: String, session: String, on: Boolean) = prefs.edit().putBoolean(key("wf", scope, session), on).apply()
    fun forgetWorkflows(scope: String, session: String) = prefs.edit().remove(key("wf", scope, session)).apply()

    private fun read(key: String): List<String> = try {
        prefs.getString(key, null)?.let { JSONArray(it) }?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
    } catch (t: Throwable) {
        emptyList()
    }

    private fun android.content.SharedPreferences.Editor.write(key: String, dirs: List<String>) {
        if (dirs.isEmpty()) remove(key) else putString(key, JSONArray(dirs).toString())
    }

    companion object {
        // The id goes LAST: no id, dots and all, can spell another conversation's key.
        private fun key(kind: String, scope: String, session: String) = "conv.$scope.$kind.$session"

        /**
         * The machine and account [profile] talks to, as a short stable word:
         * the host key it must show and the user logged in as. An entry that
         * is edited (a new name, another address for the same machine) keeps
         * its conversations' folders; another machine never inherits them.
         */
        fun scope(profile: ServerProfile): String {
            // "ssh-ed25519 AAAA… comment": the type and the key; the comment is not identity.
            val hostKey = profile.pinnedHostKey.trim().split(Regex("\\s+")).take(2).joinToString(" ")
            if (hostKey.isEmpty()) return "p" + profile.id.lowercase().take(16)
            val digest = MessageDigest.getInstance("SHA-256").digest((hostKey + "\n" + profile.username).toByteArray())
            return "m" + digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}
