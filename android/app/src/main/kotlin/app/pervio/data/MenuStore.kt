package app.pervio.data

import android.content.Context
import app.pervio.core.chat.ModelMenu
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The model and reasoning-level menus the conversation settings offer. Asked
 * of the computer once per connection (`pervio-orchestrate models`), kept for
 * the next launch, and until any computer has answered the built-in lists.
 * A new model is then a line in the computer's own table, not an app update.
 */
class MenuStore(context: Context) {
    private val prefs = context.getSharedPreferences("pervio.menus", Context.MODE_PRIVATE)
    private val _menu = MutableStateFlow(prefs.getString(KEY, null)?.let { ModelMenu().taking(it) } ?: ModelMenu())
    val menu: StateFlow<ModelMenu> = _menu

    /** Take one answer over the menus; an answer that says nothing leaves them as they were. */
    fun take(output: String): Boolean {
        val next = ModelMenu().taking(output) ?: return false
        _menu.value = next
        prefs.edit().putString(KEY, output).apply()
        return true
    }

    private companion object { const val KEY = "paper.v1" }
}
