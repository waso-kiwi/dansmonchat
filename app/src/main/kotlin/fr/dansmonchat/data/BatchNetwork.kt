package fr.dansmonchat.data

import android.os.SystemClock
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.delay
import okhttp3.Call

internal const val BATCH_REQUEST_GAP_MILLIS = 15_000L

internal class BatchNetwork(
    private val connection: () -> Call.Factory?,
    private val gapMillis: Long = BATCH_REQUEST_GAP_MILLIS,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
    val requestSucceeded: suspend () -> Unit = {},
) : AbstractCoroutineContextElement(Key) {
    private var nextRequestAt = 0L
    var callFactory: Call.Factory? = null
        private set

    suspend fun waitForTurn() = delay((nextRequestAt - elapsedMillis()).coerceAtLeast(0))

    fun checkConnection(): Call.Factory? = connection().also { callFactory = it }

    fun requestFinished() {
        nextRequestAt = elapsedMillis() + gapMillis
    }

    companion object Key : CoroutineContext.Key<BatchNetwork>
}

internal class BatchSocketFailure(cause: IOException) : IOException(cause)
