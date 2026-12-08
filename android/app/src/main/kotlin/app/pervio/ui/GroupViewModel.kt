package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.GroupRefused
import app.pervio.core.chat.Groups
import app.pervio.core.chat.TurnSettings
import app.pervio.data.DeviceId
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the group's page has an orange line under its status. */
sealed interface GroupProblem {
    /** A round is still running: a second message to everyone waits for it. */
    data object RoundBusy : GroupProblem
    /** That window is still answering the last thing it was told. */
    data object MemberBusy : GroupProblem
    /** A supervised task is going round: nothing is taken but a stop. */
    data object LoopRunning : GroupProblem
    data object NothingToCritique : GroupProblem
    /** The words did not go; they are still in the box. */
    data object NotSent : GroupProblem
    data object Unreachable : GroupProblem
    /** The computer refused, in its own words. */
    data class Said(val text: String) : GroupProblem
}

data class GroupUi(
    val group: ChatGroup? = null,
    /** What is typed in the one message field. It is cleared when the computer has taken it, not before. */
    val draft: String = "",
    val problem: GroupProblem? = null,
    val sending: Boolean = false,
    /** Moves whenever the computer's copy of the group moved: each pane then reads its conversation again. */
    val refresh: Int = 0,
    /** Disbanded from this page: there is nothing left to show. */
    val gone: Boolean = false,
) {
    val busy: Boolean get() = sending || group?.let { it.round.isBusy || it.task?.isBusy == true || it.duoActive } == true
}

/**
 * A group on the computer, as its page holds it (the iOS app's GroupStore).
 * The computer owns the round: this sends what the person says and asks where
 * things stand every 2.5 seconds while something is running, so a round ends
 * whether or not the phone is looking.
 */
class GroupViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)

    private var profile: ServerProfile? = null
    private var settings = TurnSettings()
    private var pollJob: Job? = null
    private var lastRev = -1

    private val _ui = MutableStateFlow(GroupUi())
    val ui: StateFlow<GroupUi> = _ui

    /** Show [group] of the computer [profile]. */
    fun open(profile: ServerProfile, group: ChatGroup) {
        leave()
        this.profile = profile
        settings = profile.turnSettings(deviceId)
        lastRev = group.rev ?: 0
        _ui.value = GroupUi(group = group)
        comeBack()
    }

    /** The page is in view: read the group as the computer has it now, and keep reading while it is at work. */
    fun comeBack() {
        if (_ui.value.group == null) return
        viewModelScope.launch { refreshNow(); startPolling() }
    }

    /** Stop asking. Nothing on the computer is stopped by this. */
    fun leave() { pollJob?.cancel(); pollJob = null }

    fun setDraft(text: String) = _ui.update { it.copy(draft = text) }

    /**
     * [wire] to everyone (a round; both windows) or to one member by its key
     * (a private word). [wire] is the draft with what was attached to it
     * folded in; [onTaken] runs once the computer has it, and the box is
     * emptied then — words that were refused stay where they were typed.
     * [fromDraft] false: a key's own words, which leave what is typed alone.
     */
    fun say(wire: String, to: String = "all", pervioContext: Boolean = false, fromDraft: Boolean = true, onTaken: () -> Unit = {}) {
        val g = _ui.value.group ?: return
        val words = wire.trim()
        if (words.isEmpty() || _ui.value.sending) return
        when {
            to == "all" && g.round.isBusy -> return complain(GroupProblem.RoundBusy)
            // Mid-loop nothing goes to anyone (the computer refuses too): stop it, then say it again.
            g.isWatch && g.task?.isBusy == true -> return complain(GroupProblem.LoopRunning)
            // A window still answering takes no second word; the other is free meanwhile.
            g.isDuo && (if (to == "all") g.duoActive else g.isLive(to)) -> return complain(GroupProblem.MemberBusy)
        }
        act(GroupProblem.NotSent, { if (fromDraft) _ui.update { it.copy(draft = "") }; onTaken() }) { Groups.say(it, g.id, words, to, pervioContext) }
    }

    /** Two windows: hand [by] the other's last reply to judge. What is typed goes along as the person's note. */
    fun critique(by: String, of: String) {
        val g = _ui.value.group ?: return
        if (!g.isDuo || _ui.value.sending) return
        if (g.isLive(by)) return complain(GroupProblem.MemberBusy)
        if (!g.hasReply(of)) return complain(GroupProblem.NothingToCritique)
        val note = _ui.value.draft.trim()
        act(GroupProblem.NotSent, { _ui.update { it.copy(draft = "") } }) { Groups.critique(it, g.id, by, of, note) }
    }

    /** One member's model, level, permission or sandbox, from its next run on. An empty value clears one. */
    fun setMember(key: String, fields: Map<String, String>) {
        val g = _ui.value.group ?: return
        if (fields.isEmpty()) return
        act(GroupProblem.Unreachable, poll = false) { Groups.set(it, g.id, key, fields) }
    }

    /** A supervised task going round, or a window answering: cut it short. */
    fun stop() {
        val g = _ui.value.group ?: return
        if (!((g.isWatch && g.task?.isBusy == true) || g.duoActive)) return
        act(GroupProblem.Unreachable, poll = false) { Groups.stop(it, g.id) }
    }

    /** End the group. Its conversations stay; they stop being passed between. */
    fun disband() {
        val g = _ui.value.group ?: return
        val profile = profile ?: return
        leave()
        viewModelScope.launch {
            try {
                link.run(profile, Groups.delete(settings, g.id))
                _ui.update { it.copy(gone = true) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not disband the group", t)
                _ui.update { it.copy(problem = GroupProblem.Unreachable) }
                startPolling()
            }
        }
    }

    private fun complain(problem: GroupProblem) = _ui.update { it.copy(problem = problem) }

    /** Send one verb and take the group it answers with. */
    private fun act(otherwise: GroupProblem, onTaken: () -> Unit = {}, poll: Boolean = true, command: (TurnSettings) -> String) {
        val profile = profile ?: return
        _ui.update { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                take(Groups.group(link.run(profile, command(settings))))
                onTaken()
            } catch (c: CancellationException) {
                throw c
            } catch (r: GroupRefused) {
                // The computer's own reason when it gave one the page has words for; its sentence otherwise.
                complain(when (r.why) {
                    GroupRefused.Why.RoundBusy -> GroupProblem.RoundBusy
                    GroupRefused.Why.MemberBusy -> GroupProblem.MemberBusy
                    GroupRefused.Why.NothingToCritique -> GroupProblem.NothingToCritique
                    GroupRefused.Why.Other -> if (r.said.startsWith("pervio-group:")) GroupProblem.Said(r.said.removePrefix("pervio-group:").trim()) else otherwise
                })
            } catch (t: Throwable) {
                Log.w(TAG, "the group did not answer", t)
                complain(otherwise)
            } finally {
                _ui.update { it.copy(sending = false) }
            }
            if (poll) startPolling()
        }
    }

    private suspend fun refreshNow() {
        val profile = profile ?: return
        val id = _ui.value.group?.id ?: return
        try {
            take(Groups.group(link.run(profile, Groups.tick(settings, id))))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not read the group", t)
            complain(GroupProblem.Unreachable)
        }
    }

    /** Ask again every 2.5 s for as long as something in the group is running. */
    private fun startPolling() {
        pollJob?.cancel()
        if (_ui.value.group?.isActive != true) return
        pollJob = viewModelScope.launch {
            while (_ui.value.group?.isActive == true) {
                delay(POLL_MS)
                refreshNow()
            }
        }
    }

    /** The computer's copy is the group. When its counter moved, the panes look at their conversations again. */
    private fun take(g: ChatGroup) = _ui.update {
        val moved = (g.rev ?: 0) != lastRev
        lastRev = g.rev ?: 0
        it.copy(group = g, problem = null, refresh = if (moved) it.refresh + 1 else it.refresh)
    }

    private companion object {
        const val TAG = "PervioGroup"
        const val POLL_MS = 2_500L
    }
}
