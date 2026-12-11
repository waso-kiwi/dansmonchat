package fr.dansmonchat.model

internal enum class DataAction { DeleteDownloads, ClearHistory, Reset }

internal data class DataControlsState(
    val cacheBytes: Long? = null,
    val reclaimableBytes: Long? = null,
    val usageFailed: Boolean = false,
    val reclaimableFailed: Boolean = false,
    val working: Boolean = false,
    val actionFailed: Boolean = false,
)
