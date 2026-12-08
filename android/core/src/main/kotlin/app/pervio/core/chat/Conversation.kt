package app.pervio.core.chat

import app.pervio.core.events.AgentEvent
import app.pervio.core.events.BackgroundBoard
import app.pervio.core.events.BackgroundTask
import app.pervio.core.events.TaskKind
import app.pervio.core.events.ToolCall

enum class Role { User, Assistant, System }

/** Where a message said into a running turn is on its way: still travelling, or with the computer and not yet taken by the agent. */
enum class Delivery { Sending, Awaiting }

/** One piece of a reply, in the order it happened. */
sealed interface Segment {
    data class Text(val text: String) : Segment
    data class Thinking(val text: String) : Segment
    data class Tool(val call: ToolCall) : Segment
    /** Something the agent's tool reported going wrong mid-reply. */
    data class Problem(val text: String) : Segment
}

data class ChatMessage(
    /** Stable for as long as the row is on screen. */
    val id: Long,
    val role: Role,
    /** A person's or a note's words; for a reply, all its text put together. */
    val text: String = "",
    val segments: List<Segment> = emptyList(),
    /** The reply is still being written. */
    val streaming: Boolean = false,
    val isError: Boolean = false,
    val costUsd: Double? = null,
    val delivery: Delivery? = null,
    /** Said while the agent was answering, and taken into that reply. */
    val interjected: Boolean = false,
    /** The turn was a `/compact` that left nothing to show but that it worked. */
    val compacted: Boolean = false,
    /** What a typed message carried besides its words — files, a photo, a background conversation — as the chips shown with it. */
    val chips: List<String> = emptyList(),
    /**
     * What the agent was actually sent, when that is more than [text]: the
     * attached paths ride ahead of the words. Null when the two are the same.
     */
    val wire: String? = null,
    /**
     * Who a saved turn was from, when a group delivered it: "human" is the
     * person's own words said to the group; anything else ("synth", "relay",
     * "watcher", "review", "fix", "critique") is text the group itself put in.
     * Null for words typed in this conversation.
     */
    val via: String? = null,
) {
    /** The message as the computer has it: what it is matched by, there and back. */
    val sent: String get() = wire ?: text

    val toolCount: Int get() = segments.count { it is Segment.Tool }
    val isBlank: Boolean get() = text.isEmpty() && segments.isEmpty() && !compacted
}

/** A tool stopped on the person's answer. */
data class PermissionAsk(val requestId: String, val call: ToolCall)

/**
 * A conversation as the screen shows it, and how each line of an agent's
 * output changes it. Nothing here touches the network or the clock: the same
 * events give the same conversation, which is what lets the recorded outputs
 * of the real tools stand as its tests.
 */
data class Conversation(
    val messages: List<ChatMessage> = emptyList(),
    /** What the agent resumes this conversation by; none until its first turn. */
    val sessionId: String? = null,
    val model: String? = null,
    /** The size of the latest request, and of the window it has to fit in. */
    val contextTokens: Int = 0,
    val contextWindow: Int = 0,
    val compacting: Boolean = false,
    /** Tools waiting for Allow or Deny, the oldest first. */
    val asks: List<PermissionAsk> = emptyList(),
    val board: BackgroundBoard = BackgroundBoard(),
    val lastCostUsd: Double? = null,
    /** The reply being written lands in this message; none between turns, when the next thing said opens a new one. */
    val target: Long? = null,
    private val rebuild: Rebuild? = null,
    private val turnCompacted: Boolean = false,
    private val nextId: Long = 1,
) {
    /**
     * A reply already on screen from the saved conversation, being rebuilt
     * from a run's output replayed from the start of its turn. The row keeps
     * what it shows ([floor]) until the replay ([scratch]) has caught up with
     * it, so a reply never shrinks and grows back in front of the person.
     */
    data class Rebuild(val floor: ChatMessage, val scratch: ChatMessage)

    /** A turn is in flight. */
    val isAnswering: Boolean get() = target != null

    // ---- what the person does

    /** A new turn: the person's words, and the reply that will be written under them. */
    fun userSays(text: String, chips: List<String> = emptyList(), wire: String? = null): Conversation {
        val user = ChatMessage(nextId, Role.User, text, chips = chips, wire = wire?.takeIf { it != text })
        val reply = ChatMessage(nextId + 1, Role.Assistant, streaming = true)
        val closed = settled()
        return closed.copy(messages = closed.messages + user + reply, target = reply.id, rebuild = null, nextId = nextId + 2)
    }

    /** Words said into a turn that is still running: shown at once, marked as on their way. Gives the row's id. */
    fun interjects(text: String, chips: List<String> = emptyList(), wire: String? = null): Pair<Conversation, Long> {
        val user = ChatMessage(nextId, Role.User, text, delivery = Delivery.Sending, chips = chips, wire = wire?.takeIf { it != text })
        return copy(messages = messages + user, nextId = nextId + 1) to user.id
    }

    /**
     * The computer took the words. An agent that says when it takes them
     * ([announced]: Codex) leaves the row waiting for that; with one that does
     * not, they count as part of the turn from here and the rest of the reply
     * lands below them.
     */
    fun fed(id: Long, announced: Boolean): Conversation {
        val i = messages.indexOfFirst { it.id == id }
        if (i < 0) return this
        if (announced) {
            return if (messages[i].delivery == Delivery.Sending) replaceAt(i, messages[i].copy(delivery = Delivery.Awaiting)) else this
        }
        return replaceAt(i, messages[i].copy(delivery = null, interjected = true)).replyBelow(i)
    }

    /** The computer would not take the words: the row goes, and they are the caller's to send another way. */
    fun refused(id: Long): Conversation = copy(messages = messages.filter { it.id != id })

    /** A line of the app's own between the turns. */
    fun note(text: String): Conversation =
        copy(messages = messages + ChatMessage(nextId, Role.System, text), nextId = nextId + 1)

    /** The person answered a request (or it went away): it is no longer waiting. */
    fun answered(requestId: String): Conversation = copy(asks = asks.filter { it.requestId != requestId })

    // ---- what the connection does

    /** The output ended. A reply left open is closed; one that never got a word is taken away. */
    fun streamEnded(): Conversation {
        val done = settled()
        val id = target ?: return done.copy(rebuild = null)
        return done.copy(messages = done.messages.filter { !(it.id == id && it.isBlank) }, target = null, rebuild = null)
    }

    /**
     * The run's process is gone — it ended, or was stopped. So is everything
     * it had in its background (a run stays alive for as long as a task of
     * its own is pending), and nothing says so one task at a time.
     */
    fun runEnded(): Conversation = streamEnded().let { it.copy(board = it.board.copy(running = emptyList()), asks = emptyList()) }

    /** The saved conversation, read from the computer. Rows that did not change keep their ids. */
    fun loaded(turns: List<TranscriptTurn>, contextLabel: String = "Context", builder: BuilderWords = BuilderWords()): Conversation {
        var id = nextId
        val built = turns.mapIndexedNotNull { i, turn ->
            val fresh = when (turn.role) {
                // The list of attached paths a message was sent with is shown as chips, not as text.
                "user" -> Attachments.fold(turn.text, contextLabel, builder).let { f ->
                    ChatMessage(0, Role.User, f.text, interjected = turn.mid == true, chips = f.chips, wire = turn.text.takeIf { f.chips.isNotEmpty() }, via = turn.via)
                }
                "assistant" -> ChatMessage(0, Role.Assistant, turn.text, segments = segmentsOf(turn))
                else -> return@mapIndexedNotNull null
            }
            val before = messages.getOrNull(i)
            if (before != null && before.role == fresh.role && before.text == fresh.text) fresh.copy(id = before.id)
            else fresh.copy(id = id++)
        }
        // Ids must stay unique even when rows moved.
        val seen = HashSet<Long>()
        val unique = built.map { m -> if (seen.add(m.id)) m else m.copy(id = id++).also { seen.add(it.id) } }
        return copy(messages = unique, target = null, rebuild = null, nextId = id)
    }

    /**
     * Pick a running run back up after opening the conversation. Its output
     * will be replayed from the start of its current turn. [landed]: the run
     * has answered and only waits for more, so there is nothing to rebuild.
     */
    fun reattached(landed: Boolean): Conversation {
        val base = copy(asks = emptyList(), rebuild = null)
        if (landed) return base.copy(target = null)
        // Words still on their way into the turn sit at the bottom; the reply
        // being rebuilt is the row above them.
        val anchor = messages.indexOfLast { !(it.role == Role.User && it.delivery != null) }
        if (anchor >= 0 && messages[anchor].role == Role.Assistant) {
            val loaded = messages[anchor]
            return base.replaceAt(anchor, loaded.copy(streaming = true))
                .copy(target = loaded.id, rebuild = Rebuild(loaded, ChatMessage(loaded.id, Role.Assistant, streaming = true)))
        }
        val reply = ChatMessage(nextId, Role.Assistant, streaming = true)
        val at = anchor + 1
        return base.copy(messages = messages.subList(0, at) + reply + messages.subList(at, messages.size),
            target = reply.id, nextId = nextId + 1)
    }

    /**
     * The tasks a run already has in its background, as the run list reports
     * them. The replay of a run picked back up starts at its current turn, and
     * the lines that announced these tasks came before it.
     */
    fun withBackground(tasks: List<RunBackgroundTask>, nowMs: Long = System.currentTimeMillis()): Conversation =
        copy(board = BackgroundBoard(
            running = tasks.filter { !it.ambient && it.taskId.isNotEmpty() }.take(BackgroundBoard.ROW_CAP).map { t ->
                BackgroundTask(
                    id = t.taskId, description = t.description.ifEmpty { t.taskType },
                    // The computer's own start time when it gives one.
                    startedAtMs = if (t.startedAt > 0) t.startedAt * 1000 else nowMs,
                    kind = TaskKind.of(t.taskType), agentType = t.agentType.ifEmpty { null }, parentId = t.parent.ifEmpty { null },
                    tokens = t.tokens, toolUses = t.toolUses, activity = t.activity.ifEmpty { null },
                )
            },
            done = board.done,
        ))

    // ---- what the agent says

    /**
     * One event of the agent's output. [announced]: this agent says when it
     * takes a message fed into its turn (see [fed]).
     */
    fun apply(event: AgentEvent, nowMs: Long = System.currentTimeMillis(), announced: Boolean = false): Conversation {
        var c = copy(board = board.apply(event, nowMs))
        when (event) {
            is AgentEvent.TurnSent -> return c.noteSent(event.text, announced)
            is AgentEvent.TurnTaken -> return c.noteTaken(event.text)
            is AgentEvent.Ignored,
            is AgentEvent.BackgroundTasks, is AgentEvent.BackgroundTaskStarted, is AgentEvent.BackgroundTaskProgress,
            is AgentEvent.BackgroundTaskUpdate, is AgentEvent.BackgroundTaskDone, is AgentEvent.ToolResult -> return c
            is AgentEvent.Initialized -> return c.copy(
                sessionId = event.sessionId.ifEmpty { null } ?: c.sessionId,
                model = event.model?.takeIf { it.isNotEmpty() } ?: c.model,
            )
            is AgentEvent.ContextUsage -> return c.copy(contextTokens = event.tokens)
            is AgentEvent.Compacting -> return c.copy(compacting = event.started, turnCompacted = c.turnCompacted || event.started)
            is AgentEvent.PermissionResolved -> return c.answered(event.requestId)
            is AgentEvent.PermissionRequest ->
                if (c.asks.none { it.requestId == event.requestId }) c = c.copy(asks = c.asks + PermissionAsk(event.requestId, event.call))
            is AgentEvent.Result -> c = c.copy(
                compacting = false,
                asks = emptyList(),   // the turn is over: nothing is waiting any more
                sessionId = event.sessionId?.takeIf { it.isNotEmpty() } ?: c.sessionId,
                contextWindow = event.contextWindow?.takeIf { it > 0 } ?: c.contextWindow,
                lastCostUsd = event.costUsd ?: c.lastCostUsd,
            )
            else -> Unit
        }
        // The process spoke again after its answer (a background task of its
        // own came back): a new reply, never more of the finished one.
        if (c.target == null) {
            if (!opensNewReply(event)) return c.copy(turnCompacted = if (event is AgentEvent.Result) false else c.turnCompacted)
            val reply = ChatMessage(c.nextId, Role.Assistant, streaming = true)
            c = c.copy(messages = c.messages + reply, target = reply.id, nextId = c.nextId + 1)
        }
        c = c.written(event)
        if (event is AgentEvent.Result) c = c.settled().copy(target = null, rebuild = null, turnCompacted = false)
        return c
    }

    /** The event's part in the reply being written, or in its rebuilding. */
    private fun written(event: AgentEvent): Conversation {
        val i = messages.indexOfFirst { it.id == target }
        if (i < 0) return this
        val r = rebuild ?: return replaceAt(i, messages[i].with(event, turnCompacted))
        val scratch = r.scratch.with(event, turnCompacted)
        val caughtUp = scratch.text.length >= r.floor.text.length && scratch.toolCount >= r.floor.toolCount
        return when {
            caughtUp -> replaceAt(i, scratch).copy(rebuild = null)
            // The turn ended and the replay never reached what the row shows:
            // the row stays, and takes only how the turn ended.
            event is AgentEvent.Result -> replaceAt(i, messages[i].copy(isError = scratch.isError, costUsd = scratch.costUsd))
            else -> copy(rebuild = Rebuild(r.floor, scratch))
        }
    }

    /** The computer took a message into the run. Shown at once unless it already is. */
    private fun noteSent(words: String, announced: Boolean): Conversation {
        val i = userRow(words) { true }
        if (i != null) {
            val waiting = messages[i].delivery == Delivery.Sending && announced
            val moved = if (waiting) replaceAt(i, messages[i].copy(delivery = Delivery.Awaiting)) else this
            // The saved conversation already holds the words, above the reply
            // being rebuilt: what the replay brought so far is what the rows
            // above them show, and the reply starts over from here.
            val t = messages.indexOfFirst { it.id == target }
            val r = rebuild
            return if (r != null && !announced && i < t) moved.copy(rebuild = Rebuild(r.floor, ChatMessage(r.floor.id, Role.Assistant, streaming = true)))
            else moved
        }
        val user = ChatMessage(nextId, Role.User, words,
            delivery = if (announced) Delivery.Awaiting else null, interjected = !announced)
        return copy(messages = messages + user, nextId = nextId + 1)
    }

    /** The agent made a fed message part of the turn: its row stops waiting and the rest of the reply lands right below it. */
    private fun noteTaken(words: String): Conversation {
        val i = userRow(words) { it.delivery == Delivery.Awaiting }
        if (i == null) {
            val said = userRow(words) { true }
            val t = messages.indexOfFirst { it.id == target }
            val r = rebuild
            return if (r != null && said != null && said < t) copy(rebuild = Rebuild(r.floor, ChatMessage(r.floor.id, Role.Assistant, streaming = true)))
            else this
        }
        return replaceAt(i, messages[i].copy(delivery = null, interjected = true)).replyBelow(i)
    }

    /** Close the reply being written and open a new one right under row [i]. */
    private fun replyBelow(i: Int): Conversation {
        val closed = settled()
        val reply = ChatMessage(nextId, Role.Assistant, streaming = true)
        return closed.copy(messages = closed.messages.subList(0, i + 1) + reply + closed.messages.subList(i + 1, closed.messages.size),
            target = reply.id, rebuild = null, nextId = nextId + 1)
    }

    /** The row holding these words, among the latest. */
    private fun userRow(words: String, ok: (ChatMessage) -> Boolean): Int? {
        val want = words.trim()
        for (i in messages.indices.reversed().take(40)) {
            val m = messages[i]
            if (m.role == Role.User && ok(m) && m.sent.trim() == want) return i
        }
        return null
    }

    /** The reply being written, no longer marked as being written. */
    private fun settled(): Conversation {
        val i = messages.indexOfFirst { it.id == target }
        if (i < 0 || !messages[i].streaming) return this
        return replaceAt(i, messages[i].copy(streaming = false))
    }

    private fun replaceAt(i: Int, m: ChatMessage): Conversation =
        copy(messages = messages.toMutableList().also { it[i] = m })

    companion object {
        /** After an answer, only something to show starts a new reply. */
        fun opensNewReply(e: AgentEvent): Boolean = when (e) {
            is AgentEvent.TextDelta, is AgentEvent.ThinkingDelta, is AgentEvent.ToolUse,
            is AgentEvent.PermissionRequest, is AgentEvent.StreamError -> true
            is AgentEvent.Result -> e.text.isNotEmpty() || e.isError
            else -> false
        }

        /**
         * What a saved reply shows: its parts in order when the computer sent any, and otherwise its
         * words with what came apart from them — the iOS app's rule (ChatView.assistantBody: the
         * segments if there are some, else thinking, tool rows, text).
         *
         * "Otherwise" is not only a computer with older scripts, which sends no list at all. A saved
         * Codex reply always comes with an EMPTY list and its words in `text` alone
         * (pervio-sessions' _codex_transcript). This used to take any list, empty or not, as the
         * whole reply: every Codex conversation opened again from the list showed the person's
         * messages and none of the answers (a tester's report, 2026-12-01).
         */
        private fun segmentsOf(turn: TranscriptTurn): List<Segment> {
            val ordered = turn.blocks.orEmpty().mapNotNull { b ->
                when (b.t) {
                    "text" -> Segment.Text(b.v)
                    "thinking" -> Segment.Thinking(b.v)
                    "tool" -> Segment.Tool(b.toolCall)
                    else -> null
                }
            }
            if (ordered.isNotEmpty()) return ordered
            val out = mutableListOf<Segment>()
            turn.thinking?.takeIf { it.isNotEmpty() }?.let { out += Segment.Thinking(it) }
            turn.tools.forEach { label -> out += Segment.Tool(ToolCall(name = label.substringBefore("  "), label = label)) }
            if (turn.text.isNotEmpty()) out += Segment.Text(turn.text)
            return out
        }
    }
}

/** This reply with one more event written into it. */
private fun ChatMessage.with(event: AgentEvent, turnCompacted: Boolean): ChatMessage = when (event) {
    is AgentEvent.TextDelta -> plusText(event.text)
    is AgentEvent.ThinkingDelta -> {
        val last = segments.lastOrNull()
        if (last is Segment.Thinking) copy(segments = segments.dropLast(1) + Segment.Thinking(last.text + event.text))
        else copy(segments = segments + Segment.Thinking(event.text))
    }
    is AgentEvent.ToolUse -> copy(segments = segments + Segment.Tool(event.call))
    is AgentEvent.StreamError -> copy(segments = segments + Segment.Problem(event.message), isError = true)
    is AgentEvent.Result -> {
        // A turn that wrote nothing as it went carries its whole answer here.
        val withText = if (text.isEmpty() && event.text.isNotEmpty()) plusText(event.text) else this
        withText.copy(
            isError = event.isError,
            costUsd = event.costUsd,
            compacted = turnCompacted && !event.isError && withText.text.isEmpty(),
        )
    }
    else -> this
}

private fun ChatMessage.plusText(more: String): ChatMessage {
    val last = segments.lastOrNull()
    val next = if (last is Segment.Text) segments.dropLast(1) + Segment.Text(last.text + more) else segments + Segment.Text(more)
    return copy(text = text + more, segments = next)
}
