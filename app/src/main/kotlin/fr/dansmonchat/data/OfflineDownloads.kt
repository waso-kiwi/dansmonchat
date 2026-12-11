package fr.dansmonchat.data

import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import fr.dansmonchat.model.OFFLINE_QUOTE_COUNT
import fr.dansmonchat.model.OfflinePhase
import fr.dansmonchat.model.OfflineStatus
import java.io.IOException
import java.time.DateTimeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random
import okhttp3.Call
import org.json.JSONException

internal interface OfflineDownloads {
    val status: Flow<OfflineStatus>
    suspend fun start(allowMetered: Boolean = false)
    suspend fun acknowledge(id: Long)
    suspend fun page(id: Long): QuotePage?
    suspend fun delete(position: ReadingRecord): QuotePage?
    fun cancelTransfer()
    suspend fun cleanup()
    suspend fun reclaimableBytes(position: ReadingRecord): Long
}

internal class OfflineWaiting(val phase: OfflinePhase) : IOException()

internal class OfflineDownloadManager(
    private val store: OfflineBatchStore,
    private val images: OfflineImageFiles,
    private val api: DansTonChatApi,
    private val scheduler: OfflineSchedule,
    private val random: Random = Random.Default,
    private val waitForCooldown: suspend (Long) -> Unit = { delay(it) },
    private val requestGapMillis: Long = BATCH_REQUEST_GAP_MILLIS,
) : OfflineDownloads {
    private val commands = Mutex()
    private val running = Mutex()

    override val status: Flow<OfflineStatus> = flow {
        commands.withLock {
            val pending = store.pending()
            if (pending != null && scheduler.scheduled() != pending.id) {
                when (pending.phase) {
                    OfflinePhase.Preparing, OfflinePhase.Queued, OfflinePhase.SocketRetryWaiting ->
                        store.setPhase(pending.id, OfflinePhase.Interrupted)
                    OfflinePhase.RateLimitWaiting -> store.setPhase(pending.id, OfflinePhase.RateLimited, pending.retryAt)
                    else -> Unit
                }
            }
        }
        emitAll(store.status)
    }

    override suspend fun start(allowMetered: Boolean) = commands.withLock {
        val previous = store.pending()
        if (previous != null && scheduler.scheduled() == previous.id && (!allowMetered || previous.allowMetered)) {
            return@withLock
        }
        val batch = store.request(allowMetered)
        val cooldown = store.retryDeadline()
        if (cooldown != null && store.secondsUntil(cooldown) > MAX_COOLDOWN_SECONDS) {
            store.setPhase(batch.id, OfflinePhase.RateLimited, cooldown)
            return@withLock
        }
        store.setPhase(batch.id, scheduler.initialPhase(batch.allowMetered))
        if (!scheduler.schedule(batch.id, batch.allowMetered)) store.setPhase(batch.id, OfflinePhase.Interrupted)
    }

    override suspend fun acknowledge(id: Long) = store.acknowledge(id)

    override suspend fun page(id: Long): QuotePage? = store.page(id)

    override suspend fun delete(position: ReadingRecord): QuotePage? = commands.withLock {
        val page = store.delete(position)
        scheduler.cancel()
        page
    }

    override fun cancelTransfer() = scheduler.cancel()

    override suspend fun cleanup() = images.prune(store::mediaNames)

    override suspend fun reclaimableBytes(position: ReadingRecord): Long =
        images.reclaimableBytes { store.mediaNamesAfterDelete(position) }

    suspend fun prepare(id: Long, connection: () -> Call.Factory?, stopped: () -> OfflinePhase): Boolean = running.withLock {
        val network = BatchNetwork(connection, gapMillis = requestGapMillis, requestSucceeded = { store.clearSocketFailures(id) })
        try {
            withContext(Dispatchers.Default + network) {
                try {
                    prepareBatch(id)
                    false
                } catch (_: BatchSocketFailure) {
                    store.recordSocketFailure(id)
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { updatePendingPhase(id, stopped()) }
            throw cancelled
        } catch (failure: Exception) {
            val phase = when (failure) {
                is OfflineWaiting -> failure.phase
                is OfflineSpaceException, is SQLiteFullException -> OfflinePhase.LowSpace
                is ReaderRequestException -> when (failure.problem) {
                    RequestProblem.Offline -> OfflinePhase.NetworkRetry
                    RequestProblem.RateLimited -> OfflinePhase.RateLimited
                    else -> OfflinePhase.Failed
                }
                is IOException, is DateTimeException, is JSONException, is SQLiteException -> OfflinePhase.Failed
                else -> throw failure
            }
            updatePendingPhase(id, phase)
            phase == OfflinePhase.WaitingNetwork || phase == OfflinePhase.Metered
        }
    }

    private suspend fun prepareBatch(id: Long) {
        store.recheckSelection(id)
        cleanup()
        images.checkFreeSpace()
        var pagesRemaining = MAX_PAGES_PER_ATTEMPT
        var cooldownsRemaining = MAX_AUTOMATIC_COOLDOWNS
        var cooldownSecondsRemaining = MAX_COOLDOWN_SECONDS
        var retryAt = store.retryDeadline()
        var rateLimited = retryAt != null
        do {
            if (rateLimited) {
                val seconds = retryAt?.let(store::secondsUntil) ?: 0L
                if (cooldownsRemaining == 0 || seconds > cooldownSecondsRemaining) {
                    store.setPhase(id, OfflinePhase.RateLimited, retryAt)
                    return
                }
                if (seconds > 0) {
                    store.setPhase(id, OfflinePhase.RateLimitWaiting, retryAt)
                    waitForCooldown(seconds * 1000L)
                }
                cooldownsRemaining--
                cooldownSecondsRemaining -= seconds
                rateLimited = false
            }
            store.setPhase(id, OfflinePhase.Preparing)
            try {
                collectQuotes(id, pagesRemaining) { pagesRemaining-- }
                completeQuotes(id)
            } catch (failure: ReaderRequestException) {
                if (failure.problem != RequestProblem.RateLimited) throw failure
                retryAt = failure.retryAt ?: store.retryDeadline()
                rateLimited = true
            }
        } while (store.readyId() != id)
        cleanup()
    }

    private suspend fun updatePendingPhase(id: Long, phase: OfflinePhase) {
        try {
            val retryAt = if (phase == OfflinePhase.RateLimited) store.retryDeadline() else null
            store.setPhase(id, phase, retryAt)
        } catch (_: CancellationException) {
            // A deleted or just-promoted batch has no pending phase to update.
        } catch (_: SQLiteException) {
            // The earlier checkpoint remains available when storage recovers.
        }
    }

    private suspend fun collectQuotes(id: Long, pagesRemaining: Int, pageSaved: () -> Unit) {
        if (store.count(id) == OFFLINE_QUOTE_COUNT) return
        if (pagesRemaining == 0) throw ReaderRequestException(RequestProblem.Incomplete)
        var batch = store.requirePending(id)
        if (batch.archivePages == 0) {
            val pages = (api.archiveCount() + QUOTES_PER_PAGE - 1) / QUOTES_PER_PAGE
            if (pages <= 0) throw ReaderRequestException(RequestProblem.Incomplete)
            store.setArchivePages(id, pages)
            batch = store.requirePending(id)
        }
        val tried = batch.triedPages.ids().map(Long::toInt).toSet()
        val available = (1..batch.archivePages).filterNot(tried::contains).shuffled(random)
        for (page in available.take(pagesRemaining)) {
            val quotes = api.quotePage(page).shuffled(random)
            store.appendCandidates(id, page, quotes)
            pageSaved()
            if (store.count(id) == OFFLINE_QUOTE_COUNT) return
        }
        throw ReaderRequestException(RequestProblem.Incomplete)
    }

    private suspend fun completeQuotes(id: Long) {
        val incomplete = store.incomplete(id)
        if (incomplete.isEmpty()) throw ReaderRequestException(RequestProblem.Incomplete)
        for (group in incomplete.chunked(14)) {
            store.requirePending(id)
            val missing = group.map(QuoteRecord::postId).filter { store.savedDiscussion(it) == null }
            val rejected = fetchDiscussions(id, missing)

            for (quote in group) {
                if (quote.postId in rejected) continue
                val comments = store.savedDiscussion(quote.postId)
                    ?: throw ReaderRequestException(RequestProblem.Incomplete)
                try {
                    for (source in requiredOfflineImages(quote, comments).values) {
                        images.save(source) { file, bytes -> store.attachImage(id, quote.postId, file, bytes) }
                    }
                } catch (failure: ReaderRequestException) {
                    if (!failure.isPermanentImageFailure()) throw failure
                    store.rejectCandidate(id, quote.postId)
                    cleanup()
                    continue
                }
                store.complete(id, quote.postId)
            }
        }
    }

    private suspend fun fetchDiscussions(id: Long, missing: List<Long>): Set<Long> {
        if (missing.size > 1) {
            try {
                store.saveDiscussions(id, api.offlineDiscussions(missing))
                return emptySet()
            } catch (failure: ReaderRequestException) {
                if (!failure.canIsolateDiscussion()) throw failure
            }
        }
        return missing.filterNot { saveDiscussion(id, it) }.toSet()
    }

    private suspend fun saveDiscussion(id: Long, postId: Long): Boolean {
        while (true) {
            try {
                store.saveDiscussions(id, listOf(api.discussion(postId)))
                return true
            } catch (failure: ReaderRequestException) {
                if (!failure.canIsolateDiscussion()) throw failure
                if (failure.httpStatus == 404 || failure.httpStatus == 410) {
                    store.rejectCandidate(id, postId)
                    return false
                }
                if (store.recordDiscussionFailure(id, postId)) return false
                // The next request still goes through the batch's request gap and cooldown.
            }
        }
    }

    private companion object {
        const val MAX_PAGES_PER_ATTEMPT = 8
        const val MAX_AUTOMATIC_COOLDOWNS = 2
        const val MAX_COOLDOWN_SECONDS = 120L
    }
}

private fun ReaderRequestException.isPermanentImageFailure(): Boolean =
    problem == RequestProblem.Incomplete || httpStatus?.let { it in 300..499 && it != 408 && it != 429 } == true

private fun ReaderRequestException.canIsolateDiscussion(): Boolean =
    problem == RequestProblem.Incomplete || problem == RequestProblem.Service &&
        (httpStatus == null || httpStatus in 300..399 || httpStatus in setOf(401, 403, 404, 410))

internal interface OfflineSchedule {
    fun schedule(id: Long, allowMetered: Boolean): Boolean
    fun scheduled(): Long?
    fun cancel()
    fun initialPhase(allowMetered: Boolean): OfflinePhase
}
