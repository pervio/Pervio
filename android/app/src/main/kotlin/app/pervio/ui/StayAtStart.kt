package app.pervio.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow

/**
 * Keeps a list at its start when a row is added there. A lazy list holds on to
 * the rows it is showing, so a row added before them arrives out of sight —
 * the newest conversation above the top of the home page, the newest message
 * below the bottom of a conversation (which is laid out from its end). The
 * list is moved to it when the person was at the start; someone who has
 * scrolled away is left where they are, except for a row of their [own].
 */
@Composable
fun StayAtStart(list: LazyListState, newest: Any?, own: Any? = null) {
    var atStart by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) }
            // Only the person's own scrolling takes them off the start: a row
            // added there moves the list off it too, and that is not them.
            .collect { (moving, start) -> if (moving || start) atStart = start }
    }
    LaunchedEffect(newest) { if (atStart) list.scrollToItem(0) }
    LaunchedEffect(own) {
        if (own != null) {
            list.scrollToItem(0)
            atStart = true
        }
    }
}
