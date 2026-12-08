package app.pervio

import android.content.Context
import android.content.Intent

/** Nothing: the seam a test harness uses exists in debug builds only. */
object DebugBootstrap {
    fun apply(context: Context, intent: Intent?) = Unit
}
