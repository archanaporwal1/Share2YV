package `in`.share.yourview.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds staged files handed off from ShareBridgeActivity when the user either
 * has not paired a Desktop PIN yet or has turned off Zero-Tap Instant Send to review/ZIP.
 */
object PendingShareQueue {
    private val _pendingItems = MutableStateFlow<List<StagedFileItem>>(emptyList())
    val pendingItems: StateFlow<List<StagedFileItem>> = _pendingItems.asStateFlow()

    fun enqueue(items: List<StagedFileItem>) {
        if (items.isEmpty()) return
        _pendingItems.value = items
    }

    fun consume(): List<StagedFileItem> {
        val current = _pendingItems.value
        _pendingItems.value = emptyList()
        return current
    }
}
