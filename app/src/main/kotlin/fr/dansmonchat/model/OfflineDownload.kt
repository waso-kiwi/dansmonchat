package fr.dansmonchat.model

internal const val OFFLINE_QUOTE_COUNT = 100

internal enum class OfflinePhase {
    Queued, Preparing, WaitingNetwork, NetworkRetry, SocketRetryWaiting, Metered, DataSaver, LowSpace, RateLimitWaiting, RateLimited,
    Interrupted, Failed, Ready,
}

internal data class OfflineDownload(
    val id: Long,
    val phase: OfflinePhase,
    val completed: Int,
    val allowMetered: Boolean = false,
    val retryAt: Long? = null,
)

internal data class OfflineStatus(
    val pending: OfflineDownload? = null,
    val readyId: Long? = null,
    val readyAt: Long? = null,
    val readyAcknowledged: Boolean = false,
    val readyBytes: Long = 0,
    val pendingBytes: Long = 0,
)
