package app.pervio.data

import app.pervio.core.chat.Engines
import app.pervio.core.chat.ProviderInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * What each computer says it has — its agents, its third-party providers, its
 * table of vendors, whether Cursor is signed in there — as last answered
 * (`pervio-chat engines`). One answer per computer, shared by the pages: the
 * home page asks on connecting, the conversation's settings and the
 * computer's own page read it and ask again after they change something.
 * Kept for as long as the app runs; a key's value is never part of it.
 */
class EngineStore {
    private val _byComputer = MutableStateFlow<Map<String, Engines>>(emptyMap())
    val byComputer: StateFlow<Map<String, Engines>> = _byComputer

    fun of(computer: String): Engines? = _byComputer.value[computer]

    fun take(computer: String, engines: Engines) = _byComputer.update { it + (computer to engines) }

    /** The roster as a verb just answered it (an add, a refresh, a removal): the rest of what is known stands. */
    fun setProviders(computer: String, roster: List<ProviderInfo>) = _byComputer.update { all ->
        all + (computer to (all[computer]?.copy(providers = roster) ?: Engines("", "", "", "", providers = roster)))
    }
}
