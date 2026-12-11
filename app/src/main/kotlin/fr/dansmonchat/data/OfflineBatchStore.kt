package fr.dansmonchat.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.withTransaction
import fr.dansmonchat.model.ContentBlock
import fr.dansmonchat.model.OFFLINE_QUOTE_COUNT
import fr.dansmonchat.model.OfflineDownload
import fr.dansmonchat.model.OfflinePhase
import fr.dansmonchat.model.OfflineStatus
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONObject

@Entity(tableName = "offline_batches")
internal data class OfflineBatchRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val phase: OfflinePhase = OfflinePhase.Queued,
    val allowMetered: Boolean = false,
    val archivePages: Int = 0,
    val triedPages: String = "",
    val completed: Int = 0,
    val revision: Long? = null,
    val retryAt: Long? = null,
    val readyAt: Long? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val acknowledged: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "0") val socketFailures: Int = 0,
)

@Entity(
    tableName = "offline_items",
    primaryKeys = ["batchId", "postId"],
    foreignKeys = [
        ForeignKey(entity = OfflineBatchRecord::class, parentColumns = ["id"], childColumns = ["batchId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = QuoteRecord::class, parentColumns = ["postId"], childColumns = ["postId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("postId")],
)
internal data class OfflineItemRecord(
    val batchId: Long,
    val postId: Long,
    val ordinal: Int,
    val complete: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "0") val discussionFailures: Int = 0,
)

@Entity(
    tableName = "offline_rejected_quotes",
    primaryKeys = ["batchId", "postId"],
    foreignKeys = [
        ForeignKey(entity = OfflineBatchRecord::class, parentColumns = ["id"], childColumns = ["batchId"], onDelete = ForeignKey.CASCADE),
    ],
)
internal data class OfflineRejectedQuote(val batchId: Long, val postId: Long)

@Entity(
    tableName = "offline_media",
    primaryKeys = ["postId", "fileName"],
    foreignKeys = [
        ForeignKey(entity = QuoteRecord::class, parentColumns = ["postId"], childColumns = ["postId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("fileName")],
)
internal data class OfflineMediaRecord(val postId: Long, val fileName: String, val bytes: Long)

@Dao
internal interface OfflineDao {
    @Query("SELECT * FROM offline_batches ORDER BY id DESC")
    fun observeBatches(): Flow<List<OfflineBatchRecord>>

    @Query("SELECT * FROM offline_batches WHERE phase <> 'Ready' ORDER BY id DESC LIMIT 1")
    suspend fun pending(): OfflineBatchRecord?

    @Query("SELECT * FROM offline_batches WHERE phase = 'Ready' ORDER BY id DESC LIMIT 1")
    suspend fun ready(): OfflineBatchRecord?

    @Query("SELECT * FROM offline_batches WHERE phase = 'Ready' AND id <> :id ORDER BY id DESC LIMIT 1")
    suspend fun readyOlderThan(id: Long): OfflineBatchRecord?

    @Query("SELECT * FROM offline_batches WHERE id = :id")
    suspend fun batch(id: Long): OfflineBatchRecord?

    @Insert
    suspend fun insertBatch(record: OfflineBatchRecord): Long

    @Update
    suspend fun updateBatch(record: OfflineBatchRecord)

    @Query("UPDATE offline_batches SET socketFailures = 0 WHERE id = :id AND socketFailures <> 0 AND phase <> 'Ready'")
    suspend fun clearSocketFailures(id: Long)

    @Query("UPDATE offline_batches SET acknowledged = 1 WHERE id = :id AND phase = 'Ready'")
    suspend fun acknowledge(id: Long): Int

    @Query("DELETE FROM offline_batches WHERE phase = 'Ready' AND id <> :id")
    suspend fun removeReplacedBatch(id: Long)

    @Query("DELETE FROM offline_batches")
    suspend fun deleteBatches()

    @Query("SELECT * FROM offline_items WHERE batchId = :id ORDER BY ordinal")
    suspend fun items(id: Long): List<OfflineItemRecord>

    @Insert
    suspend fun insertItems(items: List<OfflineItemRecord>)

    @Query("UPDATE offline_items SET complete = :complete WHERE batchId = :id AND postId = :postId")
    suspend fun setItemComplete(id: Long, postId: Long, complete: Boolean)

    @Query("UPDATE offline_items SET discussionFailures = discussionFailures + 1 WHERE batchId = :id AND postId = :postId AND complete = 0")
    suspend fun incrementDiscussionFailures(id: Long, postId: Long): Int

    @Query("SELECT discussionFailures FROM offline_items WHERE batchId = :id AND postId = :postId")
    suspend fun discussionFailures(id: Long, postId: Long): Int

    @Query("DELETE FROM offline_items WHERE batchId = :id AND postId IN (:postIds)")
    suspend fun removeItems(id: Long, postIds: List<Long>)

    @Query("DELETE FROM offline_items WHERE batchId = :id AND postId = :postId AND complete = 0")
    suspend fun removeIncompleteItem(id: Long, postId: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun rejectQuote(quote: OfflineRejectedQuote)

    @Query("SELECT postId FROM offline_rejected_quotes WHERE batchId = :id AND postId IN (:postIds)")
    suspend fun rejectedQuotes(id: Long, postIds: List<Long>): List<Long>

    @Query("SELECT DISTINCT postId FROM offline_items")
    suspend fun protectedQuotes(): List<Long>

    @Query("SELECT DISTINCT revision FROM offline_batches WHERE revision IS NOT NULL")
    suspend fun protectedRevisions(): List<Long>

    @Upsert
    suspend fun putMedia(record: OfflineMediaRecord)

    @Query("UPDATE offline_media SET bytes = :bytes WHERE fileName = :fileName AND bytes <> :bytes")
    suspend fun updateMediaSize(fileName: String, bytes: Long)

    @Query("SELECT * FROM offline_media")
    suspend fun media(): List<OfflineMediaRecord>

    @Query("SELECT DISTINCT fileName FROM offline_media")
    suspend fun mediaNames(): List<String>

    @Query("SELECT DISTINCT fileName FROM offline_media WHERE postId = :postId")
    suspend fun mediaNames(postId: Long): List<String>

    @Query("""
        SELECT COALESCE(SUM(length(CAST(quotes.markup AS BLOB)) +
            COALESCE(length(CAST(discussions.payload AS BLOB)), 0)), 0)
        FROM offline_items JOIN quotes USING (postId) LEFT JOIN discussions USING (postId)
        WHERE batchId = :id AND postId NOT IN (SELECT postId FROM offline_items WHERE batchId = :excluding)
    """)
    suspend fun textBytes(id: Long, excluding: Long): Long

    @Query("""
        SELECT COALESCE(SUM(bytes), 0) FROM (
            SELECT fileName, MAX(bytes) AS bytes
            FROM offline_media JOIN offline_items USING (postId)
            WHERE batchId = :id AND fileName NOT IN (
                SELECT fileName FROM offline_media JOIN offline_items USING (postId) WHERE batchId = :excluding
            )
            GROUP BY fileName
        )
    """)
    suspend fun mediaBytes(id: Long, excluding: Long): Long
}

internal class OfflineBatchStore(
    private val database: ReaderDatabase,
    private val epochSeconds: () -> Long = { Instant.now().epochSecond },
) {
    private val dao = database.offlineDao()
    private val reader = database.readerDao()

    val status: Flow<OfflineStatus> = dao.observeBatches().map {
        database.withTransaction {
            val ready = dao.ready()
            val pending = dao.pending()
            val readyId = ready?.id
            OfflineStatus(
                pending = pending?.let { OfflineDownload(it.id, it.phase, it.completed, it.allowMetered, it.retryAt) },
                readyId = readyId,
                readyAt = ready?.readyAt,
                readyAcknowledged = ready?.acknowledged ?: false,
                readyBytes = readyId?.let { batchBytes(it, 0) } ?: 0L,
                pendingBytes = pending?.let { batchBytes(it.id, readyId ?: 0) } ?: 0L,
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    suspend fun request(allowMetered: Boolean): OfflineBatchRecord = database.withTransaction {
        val current = dao.pending()
        if (current == null) {
            val batch = OfflineBatchRecord(allowMetered = allowMetered)
            batch.copy(id = dao.insertBatch(batch))
        } else {
            current.copy(allowMetered = current.allowMetered || allowMetered, socketFailures = 0)
                .also { dao.updateBatch(it) }
        }
    }

    suspend fun pending(): OfflineBatchRecord? = dao.pending()

    suspend fun readyId(): Long? = dao.ready()?.id

    suspend fun acknowledge(id: Long) { dao.acknowledge(id) }

    suspend fun page(id: Long): QuotePage? = database.withTransaction {
        val revision = dao.batch(id)?.revision ?: return@withTransaction null
        val record = reader.feedAt(revision) ?: return@withTransaction null
        val ids = record.orderedIds.ids()
        val quotes = reader.quotes(ids).associateBy { it.quote.postId }
        QuotePage(revision, ids.mapNotNull { quotes[it]?.let { row -> row.quote.toQuote(row.savedCommentCount) } }, false, id)
    }

    suspend fun setPhase(id: Long, phase: OfflinePhase, retryAt: Long? = null) = database.withTransaction {
        val batch = requirePending(id)
        dao.updateBatch(batch.copy(phase = phase, retryAt = retryAt))
        if (retryAt != null && retryAt > (reader.retryDeadline() ?: 0L)) {
            reader.putRetryDeadline(RequestCooldown(retryAt = retryAt))
        }
    }

    suspend fun recordSocketFailure(id: Long): Boolean = database.withTransaction {
        val batch = requirePending(id)
        val failures = (batch.socketFailures + 1).coerceAtMost(MAX_CONSECUTIVE_SOCKET_FAILURES)
        val retry = failures < MAX_CONSECUTIVE_SOCKET_FAILURES
        dao.updateBatch(batch.copy(
            socketFailures = failures,
            phase = if (retry) OfflinePhase.SocketRetryWaiting else OfflinePhase.Failed,
            retryAt = null,
        ))
        retry
    }

    suspend fun clearSocketFailures(id: Long) = dao.clearSocketFailures(id)

    suspend fun requirePending(id: Long): OfflineBatchRecord =
        dao.batch(id)?.takeUnless { it.phase == OfflinePhase.Ready }
            ?: throw CancellationException("Download no longer exists")

    suspend fun setArchivePages(id: Long, pages: Int) = database.withTransaction {
        val batch = requirePending(id)
        dao.updateBatch(batch.copy(archivePages = pages))
    }

    suspend fun appendCandidates(id: Long, page: Int, quotes: List<QuoteRecord>) = database.withTransaction {
        val batch = requirePending(id)
        val items = dao.items(id)
        val existing = items.mapTo(mutableSetOf(), OfflineItemRecord::postId)
        existing.addAll(dao.rejectedQuotes(id, quotes.map(QuoteRecord::postId)))
        val pinned = reader.pinnedQuoteIds(dao)
        val incoming = quotes.filter { existing.add(it.postId) }
        val pinnedIds = incoming.map(QuoteRecord::postId).filter { it in pinned }
        val stored = if (pinnedIds.isEmpty()) emptyMap()
            else reader.quotes(pinnedIds).associate { it.quote.postId to it.quote }
        val eligible = incoming.filter { (stored[it.postId] ?: it).canPrepareOffline() }
        val additions = eligible.take(OFFLINE_QUOTE_COUNT - items.size)
        reader.putQuotes(additions.filterNot { it.postId in pinned })
        val nextOrdinal = (items.lastOrNull()?.ordinal ?: -1) + 1
        dao.insertItems(additions.mapIndexed { i, quote -> OfflineItemRecord(id, quote.postId, nextOrdinal + i) })
        checkTextBudget(id)
        // Leave a partially used page available to fill gaps if a quote is rejected later.
        val triedPages = if (eligible.size == additions.size) {
            (batch.triedPages.ids() + page.toLong()).distinct().encodeIds()
        } else batch.triedPages
        dao.updateBatch(batch.copy(triedPages = triedPages))
    }

    suspend fun rejectCandidate(id: Long, postId: Long) = database.withTransaction {
        rejectCandidate(requirePending(id), postId)
    }

    suspend fun recordDiscussionFailure(id: Long, postId: Long): Boolean = database.withTransaction {
        val batch = requirePending(id)
        if (dao.incrementDiscussionFailures(id, postId) == 0) {
            throw CancellationException("Quote no longer pending")
        }
        if (dao.discussionFailures(id, postId) < MAX_DISCUSSION_FAILURES) return@withTransaction false
        rejectCandidate(batch, postId)
        true
    }

    private suspend fun rejectCandidate(batch: OfflineBatchRecord, postId: Long) {
        if (dao.removeIncompleteItem(batch.id, postId) == 0) return
        dao.rejectQuote(OfflineRejectedQuote(batch.id, postId))
        reader.pruneUnreferencedQuotes(dao, reader.readingPosition())
        dao.updateBatch(batch)
    }

    suspend fun recheckSelection(id: Long) = database.withTransaction {
        val batch = requirePending(id)
        val items = dao.items(id)
        if (items.isEmpty()) return@withTransaction
        val quotes = reader.quotes(items.map(OfflineItemRecord::postId)).associate { it.quote.postId to it.quote }
        val unsupported = mutableListOf<Long>()
        val complete = mutableListOf<Long>()
        // Older checkpoints could include unsupported images or omit required comment images.
        for (item in items) {
            val quote = quotes.getValue(item.postId)
            if (!quote.canPrepareOffline()) {
                unsupported.add(item.postId)
            } else if (item.complete) {
                val comments = reader.validDiscussion(item.postId)
                if (comments != null && hasRequiredImages(quote, comments)) {
                    complete.add(item.postId)
                } else {
                    dao.setItemComplete(id, item.postId, false)
                }
            }
        }
        if (unsupported.isNotEmpty()) dao.removeItems(id, unsupported)
        if (complete.size != batch.completed) {
            batch.revision?.let { reader.putFeed(FeedRecord(it, complete.encodeIds(), 0, "", id)) }
            dao.updateBatch(batch.copy(completed = complete.size))
        }
        if (unsupported.isNotEmpty()) reader.pruneUnreferencedQuotes(dao, reader.readingPosition())
    }

    suspend fun incomplete(id: Long): List<QuoteRecord> = database.withTransaction {
        requirePending(id)
        val ids = dao.items(id).filterNot(OfflineItemRecord::complete).map(OfflineItemRecord::postId)
        val quotes = reader.quotes(ids).associateBy { it.quote.postId }
        ids.map { quotes.getValue(it).quote }
    }

    suspend fun count(id: Long): Int = dao.items(id).size

    suspend fun savedDiscussion(id: Long) = database.withTransaction { reader.validDiscussion(id) }

    suspend fun saveDiscussions(batchId: Long, records: List<DiscussionRecord>) = database.withTransaction {
        val batch = requirePending(batchId)
        for (record in records) {
            record.comments()
            if (reader.validDiscussion(record.postId) == null) reader.putDiscussion(record)
        }
        checkTextBudget(batchId)
        // Keep the progress and storage observer current even during the first download.
        dao.updateBatch(batch)
    }

    suspend fun attachImage(id: Long, postId: Long, fileName: String, bytes: Long) = database.withTransaction {
        requirePending(id)
        dao.putMedia(OfflineMediaRecord(postId, fileName, bytes))
        dao.updateMediaSize(fileName, bytes)
    }

    suspend fun complete(id: Long, postId: Long) {
        val completed = database.withTransaction {
            val batch = requirePending(id)
            checkTextBudget(id)
            val quote = reader.quotes(listOf(postId)).singleOrNull()?.quote
            val comments = reader.validDiscussion(postId)
            if (quote == null || comments == null || !quote.canPrepareOffline() || !hasRequiredImages(quote, comments)) {
                return@withTransaction false
            }
            dao.setItemComplete(id, postId, true)
            val complete = dao.items(id).filter(OfflineItemRecord::complete)
            val revision = batch.revision ?: ((reader.latestFeed()?.revision ?: 0) + 1)
            val ready = complete.size == OFFLINE_QUOTE_COUNT
            reader.putFeed(FeedRecord(revision, complete.map(OfflineItemRecord::postId).encodeIds(), 0, "", id))
            dao.updateBatch(batch.copy(
                completed = complete.size,
                revision = revision,
                phase = if (ready) OfflinePhase.Ready else batch.phase,
                retryAt = null,
                readyAt = if (ready) epochSeconds() else null,
            ))
            if (ready) {
                val previous = dao.readyOlderThan(id)
                dao.removeReplacedBatch(id)
                val retained = listOfNotNull(revision, previous?.revision, reader.readingPosition()?.feedRevision)
                reader.pruneOfflineFeeds(retained)
                reader.pruneUnreferencedQuotes(dao, reader.readingPosition())
            }
            true
        }
        if (!completed) throw ReaderRequestException(RequestProblem.Incomplete)
    }

    private suspend fun hasRequiredImages(quote: QuoteRecord, comments: List<JSONObject>): Boolean =
        dao.mediaNames(quote.postId).containsAll(requiredOfflineImages(quote, comments).keys)

    suspend fun delete(position: ReadingRecord): QuotePage? = database.withTransaction {
        dao.deleteBatches()
        reader.pruneOfflineFeeds(emptyList())
        reader.putReadingPosition(position)
        reader.pruneUnreferencedQuotes(dao, position)
        val saved = reader.latestOnlineFeed() ?: return@withTransaction null
        val ids = saved.orderedIds.ids()
        val quotes = reader.quotes(ids).associateBy { it.quote.postId }
        QuotePage(saved.revision, ids.mapNotNull { quotes[it]?.let { row -> row.quote.toQuote(row.savedCommentCount) } }, saved.canAppend())
    }

    suspend fun mediaNames(): Set<String> = dao.mediaNames().toSet()

    suspend fun mediaNamesAfterDelete(position: ReadingRecord): Set<String> = database.withTransaction {
        val retained = reader.retainedQuoteIds(position, includeOfflineFeeds = false)
        dao.media().filter { it.postId in retained }.mapTo(mutableSetOf()) { it.fileName }
    }

    suspend fun retryDeadline(): Long? = reader.retryDeadline()?.takeIf { it > epochSeconds() }

    fun secondsUntil(deadline: Long): Long = (deadline - epochSeconds()).coerceAtLeast(0L)

    private suspend fun checkTextBudget(pending: Long) {
        val ready = dao.ready()?.id
        val readyBytes = ready?.let { dao.textBytes(it, 0) } ?: 0L
        if (readyBytes + dao.textBytes(pending, ready ?: 0) > MAX_OFFLINE_TEXT_BYTES) {
            throw OfflineSpaceException()
        }
    }

    private suspend fun batchBytes(id: Long, excluding: Long): Long =
        dao.textBytes(id, excluding) + dao.mediaBytes(id, excluding)
}

private const val MAX_OFFLINE_TEXT_BYTES = 32L * 1024 * 1024
private const val MAX_DISCUSSION_FAILURES = 2
private const val MAX_CONSECUTIVE_SOCKET_FAILURES = 3

private fun imageSources(markup: String) = parseContent(markup).filterIsInstance<ContentBlock.Image>()

private fun QuoteRecord.canPrepareOffline() = imageSources(markup).all { imageRequestUrl(it.url) != null }

internal fun requiredOfflineImages(quote: QuoteRecord, comments: List<JSONObject>): Map<String, String> = buildMap {
    for (image in imageSources(quote.markup) + comments.flatMap { imageSources(it.commentMarkup()) }) {
        val url = imageRequestUrl(image.url) ?: continue
        put(cacheKey(url), image.url)
    }
}
