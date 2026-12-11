package fr.dansmonchat.ui

import androidx.compose.foundation.lazy.LazyListState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal suspend fun LazyListState.restoreReadingAnchor(index: Int, key: Any, offset: Int) {
    coroutineScope {
        // A gesture can cancel the restore without cancelling the caller's anchor observer.
        launch {
            if (layoutInfo.visibleItemsInfo.none { it.key == key }) scrollToItem(index)
            val item = layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@launch
            val boundedOffset = offset.coerceIn(0, (item.size - 1).coerceAtLeast(0))
            if (item.index != firstVisibleItemIndex || boundedOffset != firstVisibleItemScrollOffset) {
                scrollToItem(item.index, boundedOffset)
            }
        }
    }
}
