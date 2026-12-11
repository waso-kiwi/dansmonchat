package fr.dansmonchat.data

import android.database.sqlite.SQLiteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

private sealed interface ReadingWrite {
    data class Save(val position: ReadingRecord, val openedQuoteId: Long?) : ReadingWrite
    data class Replace(val position: ReadingRecord, val action: suspend () -> Unit) : ReadingWrite
    data object Retry : ReadingWrite
}

internal class ReadingPositionWriter(
    applicationScope: CoroutineScope,
    persist: suspend (ReadingRecord, Long?) -> Unit,
) {
    private val positions = Channel<ReadingWrite>(Channel.UNLIMITED)
    private val mutableFailed = MutableStateFlow(false)
    private val submissions = Any()
    private var replacement: CompletableDeferred<Result<Unit>>? = null
    val failed = mutableFailed.asStateFlow()
    @Volatile
    var latest: ReadingRecord? = null
        private set

    init {
        applicationScope.launch {
            val pending = ArrayDeque<ReadingWrite.Save>()
            for (action in positions) {
                if (action is ReadingWrite.Replace) {
                    val outcome = runCatching { action.action() }
                    val done = synchronized(submissions) {
                        if (outcome.isSuccess) {
                            // A successful deletion supersedes earlier queued visits and anchors.
                            pending.clear()
                            latest = action.position
                            mutableFailed.value = false
                        }
                        replacement.also { replacement = null }
                    }
                    done?.complete(outcome)
                    continue
                }
                if (action is ReadingWrite.Save) {
                    val last = pending.lastOrNull()
                    if (action.openedQuoteId == null && last != null && last.openedQuoteId == null) {
                        pending.removeLast()
                    }
                    pending.addLast(action)
                }
                while (pending.isNotEmpty()) {
                    val next = pending.first()
                    try {
                        persist(next.position, next.openedQuoteId)
                        pending.removeFirst()
                    } catch (_: SQLiteException) {
                        break
                    }
                }
                mutableFailed.value = pending.isNotEmpty()
            }
        }
    }

    fun enqueue(position: ReadingRecord, openedQuoteId: Long? = null) {
        synchronized(submissions) {
            if (replacement != null) return
            latest = position
            positions.trySend(ReadingWrite.Save(position, openedQuoteId))
        }
    }

    suspend fun replace(position: ReadingRecord, action: suspend () -> Unit) {
        val result = CompletableDeferred<Result<Unit>>()
        synchronized(submissions) {
            check(replacement == null)
            replacement = result
            positions.trySend(ReadingWrite.Replace(position, action)).getOrThrow()
        }
        result.await().getOrThrow()
    }

    suspend fun positionForResume(): ReadingRecord? {
        synchronized(submissions) { replacement }?.await()
        return latest
    }

    fun retry() {
        positions.trySend(ReadingWrite.Retry)
    }
}

