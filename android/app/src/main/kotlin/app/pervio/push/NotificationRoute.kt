package app.pervio.push

/**
 * Where a tapped notification lands (the iOS app's NotificationRoute). Read
 * from the thread every notice carries — a random id of a fixed shape the
 * computer stamps on it (`pervio-run-<runId>`, `pervio-wf-<wfId>`,
 * `pervio-digest`, …), never anyone's words. A thread not known here routes
 * nowhere: the app simply opens where it was.
 */
sealed interface NotificationRoute {
    /** A run ended or waits for an answer: its conversation, found by asking the computer's run list at tap time. */
    data class Run(val runId: String) : NotificationRoute
    /** A workflow ended: its page. */
    data class Workflow(val wfId: String) : NotificationRoute
    /** The morning issue, an approval, a release: the home page is where those are. */
    data object Home : NotificationRoute

    companion object {
        private val ID = Regex("[A-Za-z0-9_-]{1,64}")

        fun parse(thread: String?): NotificationRoute? {
            thread ?: return null
            fun id(prefix: String) = thread.removePrefix(prefix).takeIf { thread.startsWith(prefix) && ID.matches(it) }
            id("pervio-run-")?.let { return Run(it) }
            id("pervio-wf-")?.let { return Workflow(it) }
            return when (thread) {
                "pervio-digest", "pervio-approve", "pervio-deploy" -> Home
                else -> null
            }
        }
    }
}
