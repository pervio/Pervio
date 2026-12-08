package app.pervio.data

import android.content.Context

/**
 * Which folders the person opened on a computer's home page, kept on the
 * phone so the page comes back the way it was left. Closed is how a folder
 * starts: three conversations under every folder crowded the page.
 */
class HomeFolders(context: Context) {
    private val prefs = context.getSharedPreferences("home-folders", Context.MODE_PRIVATE)

    fun open(computer: String): Set<String> = prefs.getStringSet(computer, null)?.toSet() ?: emptySet()

    fun set(computer: String, paths: Set<String>) {
        prefs.edit().apply { if (paths.isEmpty()) remove(computer) else putStringSet(computer, paths.toSet()) }.apply()
    }
}
