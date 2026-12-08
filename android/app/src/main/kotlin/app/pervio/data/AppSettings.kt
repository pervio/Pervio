package app.pervio.data

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * The app's own settings (the Settings page): which language it speaks and
 * how large its text is. Both default to the phone's own.
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** "" follows the phone; otherwise "zh" or "en". */
    var language: String
        get() = prefs.getString(LANGUAGE, "") ?: ""
        set(value) { prefs.edit().putString(LANGUAGE, value).apply() }

    /**
     * While a conversation's turn is going, the app keeps its connection to the
     * computer when it is put away (a foreground service, with a line in the
     * notification shade): the answer is not cut off. On unless switched off.
     */
    var keepConnected: Boolean
        get() = prefs.getBoolean("keepConnected", true)
        set(value) = prefs.edit().putBoolean("keepConnected", value).apply()

    var textSize: TextSize
        get() = TextSize.entries.firstOrNull { it.key == prefs.getString(TEXT_SIZE, "") } ?: TextSize.System
        set(value) { prefs.edit().putString(TEXT_SIZE, value.key).apply() }

    /** The iOS app's four sizes. [scale] multiplies every text size in the app; null leaves the phone's own setting alone. */
    enum class TextSize(val key: String, val scale: Float?) {
        System("system", null), Small("small", 0.88f), Medium("medium", 1f), Large("large", 1.15f),
    }

    companion object {
        private const val FILE = "pervio.settings"
        private const val LANGUAGE = "language"
        private const val TEXT_SIZE = "textSize"

        /**
         * [base] speaking the chosen language. Used where the app's contexts
         * are made (the Application and the Activity), so that every string —
         * a page's and a line a view model writes into a conversation alike —
         * is in the one language.
         */
        fun localized(base: Context): Context {
            val chosen = base.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(LANGUAGE, "") ?: ""
            if (chosen.isEmpty()) return base
            val locale = if (chosen == "zh") Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
            val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
            return base.createConfigurationContext(config)
        }
    }
}
