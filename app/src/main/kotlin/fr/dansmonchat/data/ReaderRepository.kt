package fr.dansmonchat.data

import androidx.room.withTransaction
import fr.dansmonchat.model.DiscussionRow
import fr.dansmonchat.model.Quote
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random

internal data class QuotePage(
    val revision: Long,
    val quotes: List<Quote>,
    val hasMore: Boolean,
    val offlineBatchId: Long? = null,
)

internal sealed interface LookupResult {
    data class Found(val quote: Quote) : LookupResult
    data class Missing(val number: Long?, val nearby: List<Quote> = emptyList()) : LookupResult
}

internal enum class NumberDirection { Previous, Next }

internal data class ReaderResume(
    val page: QuotePage?,
    val position: ReadingRecord,
    val detailQuotes: List<Quote>,
    val latestPage: QuotePage? = null,
)

internal interface ReaderRepository {
    suspend fun resume(positionOverride: ReadingRecord? = null): ReaderResume
    suspend fun updateFeed(replace: Boolean, sourceRevision: Long?, feed: FeedKind = FeedKind.Random): QuotePage
    suspend fun lookup(reference: QuoteReference, fetch: Boolean = true): LookupResult?
    suspend fun adjacent(number: Long, direction: NumberDirection, fetch: Boolean): Quote?
    suspend fun savePosition(position: ReadingRecord, openedQuoteId: Long? = null)
    fun observeFavourites(): Flow<List<Quote>>
    fun observeRecentReads(): Flow<List<Quote>>
    suspend fun setFavourite(postId: Long, saved: Boolean)
    suspend fun clearRecentReads(position: ReadingRecord)
    suspend fun resetReadingData()
    suspend fun savedDiscussion(postId: Long): List<DiscussionRow>?
    suspend fun fetchDiscussion(postId: Long): List<DiscussionRow>
}

internal class RoomReaderRepository(
    private val database: ReaderDatabase,
    private val api: DansTonChatApi,
    private val random: Random = Random.Default,
) : ReaderRepository {
    private val dao = database.readerDao()
    private val offline = database.offlineDao()
    private val feedUpdates = Mutex()
    @Volatile
    private var storageGeneration = 0L

    override suspend fun resume(positionOverride: ReadingRecord?): ReaderResume = withContext(Dispatchers.Default) {
        database.withTransaction {
            val position = positionOverride ?: dao.readingPosition() ?: ReadingRecord()
            ReaderResume(
                page = (position.feedRevision?.let { dao.feedAt(it) } ?: dao.latestOnlineFeed())?.let { savedPage(it) },
                position = position,
                detailQuotes = savedQuotes(position.detailOrder.ids()),
                latestPage = (position.latestRevision?.let { dao.latestFeedAt(it) }
                    ?: dao.newestLatestFeed())?.let { savedLatestPage(it) },
            )
        }
    }

    override suspend fun updateFeed(replace: Boolean, sourceRevision: Long?, feed: FeedKind): QuotePage {
        val generation = storageGeneration
        return withContext(Dispatchers.Default) {
            feedUpdates.withLock {
                when (feed) {
                    FeedKind.Random -> updateRandomFeed(replace, sourceRevision, generation)
                    FeedKind.Latest -> updateLatestFeed(replace, sourceRevision, generation)
                }
            }
        }
    }

    private suspend fun updateRandomFeed(replace: Boolean, sourceRevision: Long?, generation: Long): QuotePage {
        val previous = if (sourceRevision == null) dao.latestOnlineFeed() else dao.feedAt(sourceRevision)
        if (!replace && previous == null) throw ReaderRequestException(RequestProblem.Incomplete)
        val previousIds = previous?.orderedIds.orEmpty().ids()
        if (!replace && previous != null && !previous.canAppend()) return savedPage(previous)
        val archivePages = if (replace || previous == null) {
            (api.archiveCount() + QUOTES_PER_PAGE - 1) / QUOTES_PER_PAGE
        } else {
            previous.archivePages
        }
        val order = if (replace) emptyList() else previousIds
        val page = selectRandomPage(
            fetch = api::quotePage,
            archivePages = archivePages,
            usedPages = if (replace) emptySet() else previous?.usedPages.orEmpty().ids().map(Long::toInt).toSet(),
            ignored = previousIds.toSet(),
            random = random,
        )
        val accepted = page.quotes.take(MAX_ACTIVE_QUOTES - order.size)
        if (accepted.isEmpty()) throw ReaderRequestException(RequestProblem.Incomplete)

        val newIds = order + accepted.map(QuoteRecord::postId)
        return writeForGeneration(generation) {
            val revision = if (replace || previous == null) (dao.latestFeed()?.revision ?: 0) + 1 else previous.revision
            val next = FeedRecord(revision, newIds.encodeIds(), archivePages, page.pages.joinToString(","))
            dao.putUnpinnedQuotes(accepted, offline)
            dao.putFeed(next)
            if (replace) {
                // A refresh can commit just before opening detail cancels its result delivery.
                val reading = dao.readingPosition()
                dao.pruneFeeds(listOfNotNull(next.revision, previous?.revision, reading?.feedRevision) + offline.protectedRevisions())
                dao.pruneUnreferencedQuotes(offline, reading)
            }
            savedPage(next)
        }
    }

    private suspend fun updateLatestFeed(replace: Boolean, sourceRevision: Long?, generation: Long): QuotePage {
        val latest = dao.newestLatestFeed()
        val previous = if (sourceRevision == null) latest else dao.latestFeedAt(sourceRevision)
        if (!replace && previous == null) throw ReaderRequestException(RequestProblem.Incomplete)
        if (!replace && previous != null && !previous.canAppend()) return savedLatestPage(previous)

        val previousIds = previous?.orderedIds.orEmpty().ids()
        val cursor = previous.takeUnless { replace }
        val limit = if (replace) QUOTES_PER_PAGE else minOf(QUOTES_PER_PAGE, MAX_ACTIVE_QUOTES - previousIds.size)
        val posts = api.newestPosts(limit, cursor?.oldestPublishedAt, cursor?.oldestIds.orEmpty().ids())
        val incoming = posts.quotes.map { it.record.postId }
        if (!replace && incoming.any { it in previousIds }) throw ReaderRequestException(RequestProblem.Incomplete)

        // The first page cannot establish which posts now follow it, especially when dates tie.
        val order = if (replace) incoming else previousIds + incoming
        val oldest = posts.quotes.lastOrNull()?.publishedAt
        val boundary = oldest?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        val boundaryIds = posts.quotes.filter { it.publishedAt == oldest }.map { it.record.postId }
        val sameBoundary = boundary != null && boundary == cursor?.oldestPublishedAt
        val retainedBoundaryIds = if (sameBoundary || boundary == null) cursor?.oldestIds.orEmpty().ids() else emptyList()
        val revision = if (replace || previous == null) (latest?.revision ?: 0) + 1 else previous.revision
        val next = LatestFeedRecord(
            revision = revision,
            orderedIds = order.encodeIds(),
            oldestPublishedAt = boundary ?: cursor?.oldestPublishedAt,
            oldestIds = (retainedBoundaryIds + boundaryIds).encodeIds(),
            hasMore = posts.hasMore,
        )
        return writeForGeneration(generation) {
            dao.putUnpinnedQuotes(posts.quotes.map { it.record }, offline)
            dao.putLatestFeed(next)
            if (replace) {
                val reading = dao.readingPosition()
                dao.pruneLatestFeeds(listOfNotNull(next.revision, previous?.revision, reading?.latestRevision))
                dao.pruneUnreferencedQuotes(offline, reading)
            }
            savedLatestPage(next)
        }
    }

    override suspend fun lookup(reference: QuoteReference, fetch: Boolean): LookupResult? {
        val generation = storageGeneration
        return withContext(Dispatchers.Default) {
            when (reference) {
                is QuoteReference.Number -> lookupNumber(reference.value, fetch, generation)
                is QuoteReference.Slug -> lookupSlug(reference.value, fetch, generation)
            }
        }
    }

    override suspend fun adjacent(number: Long, direction: NumberDirection, fetch: Boolean): Quote? {
        val generation = storageGeneration
        return withContext(Dispatchers.Default) {
            val numbers = nearbyNumbers(number, direction)
            val known = cachedNumbers(numbers)
            val closest = closestKnown(numbers, known)
            if (!fetch || closest != null || numbers.all { it in known }) return@withContext closest
            val resolved = known + checkNumbers(numbers.filterNot { it in known }, generation)
            closestKnown(numbers, resolved)
        }
    }

    private suspend fun lookupNumber(number: Long, fetch: Boolean, generation: Long): LookupResult? {
        val saved = writeForGeneration(generation) {
            val exact = cachedNumbers(listOf(number))[number] ?: return@writeForGeneration null
            if (fetch) cacheLookups(emptyList(), listOf(numberKey(number) to exact.postId))
            LookupResult.Found(exact)
        }
        if (saved != null) return saved
        val before = nearbyNumbers(number, NumberDirection.Previous)
        val after = nearbyNumbers(number, NumberDirection.Next)
        val numbers = listOf(number) + before + after
        val cached = cachedNumbers(numbers)
        val known = if (fetch && number !in cached) {
            cached + checkNumbers(numbers.filterNot { it in cached }, generation)
        } else cached
        known[number]?.let { return LookupResult.Found(it) }
        if (number !in known) return null
        return LookupResult.Missing(number, listOfNotNull(closestKnown(before, known), closestKnown(after, known)))
    }

    private suspend fun lookupSlug(slug: String, fetch: Boolean, generation: Long): LookupResult? {
        val key = "slug:$slug"
        val saved = writeForGeneration(generation) {
            val check = dao.lookupChecks(listOf(key)).singleOrNull()
            // Older app versions stored the source link verbatim, including alternate hostnames.
            val postId = check?.postId ?: dao.quoteLinks().firstOrNull {
                parseQuoteReference(it.canonicalUrl) == QuoteReference.Slug(slug)
            }?.postId
            val cached = savedQuotes(listOfNotNull(postId)).singleOrNull()
            if (cached != null) {
                if (fetch) cacheLookups(emptyList(), listOf(key to cached.postId))
                LookupResult.Found(cached)
            } else if (check != null && check.postId == null && check.isRecent()) {
                LookupResult.Missing(null)
            } else {
                null
            }
        }
        if (saved != null || !fetch) return saved
        val records = api.quotesBySlugs(listOf(slug))
        val found = records.singleOrNull()
        if (found != null && parseQuoteReference(found.canonicalUrl.orEmpty()) != QuoteReference.Slug(slug)) {
            throw ReaderRequestException(RequestProblem.Incomplete)
        }
        return writeForGeneration(generation) {
            cacheLookups(records, listOf(key to found?.postId))
            savedQuotes(listOfNotNull(found?.postId)).singleOrNull()?.let(LookupResult::Found) ?: LookupResult.Missing(null)
        }
    }

    private suspend fun cachedNumbers(numbers: List<Long>): Map<Long, Quote?> {
        if (numbers.isEmpty()) return emptyMap()
        val checks = dao.lookupChecks(numbers.map(::numberKey)).associateBy { it.reference }
        val positions = mutableMapOf<Long, Quote?>()
        for (number in numbers) {
            val checked = checks[numberKey(number)]
            if (checked != null && checked.postId == null && checked.isRecent()) positions[number] = null
        }
        for (cached in dao.numberedQuotes(numbers).asReversed()) {
            val record = cached.quote
            val number = record.legacyNumber ?: record.postId
            if (record.legacyNumber != null || checks[numberKey(number)]?.postId == record.postId) {
                positions[number] = record.toQuote(cached.savedCommentCount)
            } else {
                // A modern feed hit alone does not rule out a legacy slug with the same number.
                positions.remove(number)
            }
        }
        return positions
    }

    private suspend fun checkNumbers(numbers: List<Long>, generation: Long): Map<Long, Quote?> {
        if (numbers.isEmpty()) return emptyMap()
        val legacy = api.quotesBySlugs(numbers.map(Long::toString)).associateBy { checkNotNull(it.legacyNumber) }
        val modernIds = numbers.filterNot { it in legacy }
        val savedModern = dao.numberedQuotes(modernIds).map(CachedQuote::quote)
            .filter { it.legacyNumber == null }.associateBy(QuoteRecord::postId)
        val modern = savedModern + api.quotesByIds(modernIds.filterNot { it in savedModern })
            .filter { it.legacyNumber == null }.associateBy(QuoteRecord::postId)
        val found = modern + legacy
        return writeForGeneration(generation) {
            cacheLookups(found.values.toList(), numbers.map { numberKey(it) to found[it]?.postId })
            val stored = savedQuotes(found.values.map(QuoteRecord::postId)).associateBy(Quote::postId)
            numbers.associateWith { stored[found[it]?.postId] }
        }
    }

    private suspend fun cacheLookups(quotes: List<QuoteRecord>, entries: List<Pair<String, Long?>>) {
        dao.putUnpinnedQuotes(quotes, offline)
        val now = Instant.now().epochSecond
        dao.putLookups(entries.map { (key, id) -> QuoteLookupRecord(key, id, now) })
        dao.trimLookups(MAX_LOOKUP_RECORDS)
        dao.pruneUnreferencedQuotes(offline, dao.readingPosition())
    }

    override suspend fun savePosition(position: ReadingRecord, openedQuoteId: Long?) {
        if (openedQuoteId == null) {
            dao.putReadingPosition(position)
        } else {
            database.withTransaction {
                dao.putReadingPosition(position)
                if (dao.hasQuote(openedQuoteId)) {
                    dao.putRecentRead(RecentReadRecord(openedQuoteId, dao.nextRecentOrder()))
                }
            }
        }
    }

    override fun observeFavourites() = dao.observeFavourites().asQuotes()

    override fun observeRecentReads() = dao.observeRecentReads().asQuotes()

    override suspend fun setFavourite(postId: Long, saved: Boolean) {
        writeForGeneration(storageGeneration) {
            if (saved) {
                if (!dao.hasQuote(postId)) throw ReaderRequestException(RequestProblem.Incomplete)
                if (!dao.hasFavourite(postId)) dao.putFavourite(FavouriteRecord(postId, dao.nextFavouriteOrder()))
            } else {
                dao.removeFavourite(postId)
            }
        }
    }

    override suspend fun clearRecentReads(position: ReadingRecord) = database.withTransaction {
        dao.clearRecentReads()
        dao.putReadingPosition(position)
        dao.pruneUnreferencedQuotes(offline, position)
    }

    override suspend fun resetReadingData() {
        database.withTransaction {
            offline.deleteBatches()
            dao.pruneFeeds(emptyList())
            dao.pruneLatestFeeds(emptyList())
            dao.trimLookups(0)
            dao.clearDiscussions()
            dao.clearQuotes()
            dao.putReadingPosition(ReadingRecord())
            storageGeneration++
        }
    }

    private suspend fun <T> writeForGeneration(generation: Long, write: suspend () -> T): T =
        database.withTransaction {
            if (generation != storageGeneration) throw CancellationException("Reading data was reset")
            write()
        }

    private fun Flow<List<CachedQuote>>.asQuotes() = distinctUntilChanged()
        .map { rows -> rows.map { it.quote.toQuote(it.savedCommentCount) } }
        .flowOn(Dispatchers.Default)

    override suspend fun savedDiscussion(postId: Long): List<DiscussionRow>? = withContext(Dispatchers.Default) {
        database.withTransaction { dao.validDiscussion(postId) }?.toDiscussionRows()
    }

    override suspend fun fetchDiscussion(postId: Long): List<DiscussionRow> {
        val generation = storageGeneration
        return withContext(Dispatchers.Default) {
            savedDiscussion(postId)?.let { return@withContext it }
            val discussion = api.discussion(postId)
            val rows = discussion.rows()
            val existing = writeForGeneration(generation) {
                dao.validDiscussion(postId) ?: run {
                    dao.putDiscussion(discussion)
                    dao.trimDiscussions((listOf(postId) + offline.protectedQuotes() +
                        dao.offlineFeedOrders().flatMap(String::ids)).distinct())
                    null
                }
            }
            existing?.toDiscussionRows() ?: rows
        }
    }

    private suspend fun savedPage(feed: FeedRecord) =
        QuotePage(feed.revision, savedQuotes(feed.orderedIds.ids()), feed.canAppend(), feed.offlineBatchId)

    private suspend fun savedLatestPage(feed: LatestFeedRecord) =
        QuotePage(feed.revision, savedQuotes(feed.orderedIds.ids()), feed.canAppend())

    private suspend fun savedQuotes(ids: List<Long>): List<Quote> {
        if (ids.isEmpty()) return emptyList()
        val found = ids.chunked(MAX_ACTIVE_QUOTES).flatMap { dao.quotes(it) }.associateBy { it.quote.postId }
        return ids.mapNotNull { id -> found[id]?.let { it.quote.toQuote(it.savedCommentCount) } }
    }
}

internal data class PageSelection(val quotes: List<QuoteRecord>, val pages: Set<Int>)

internal suspend fun selectRandomPage(
    fetch: suspend (Int) -> List<QuoteRecord>,
    archivePages: Int,
    usedPages: Set<Int>,
    ignored: Set<Long>,
    random: Random,
): PageSelection {
    val pages = usedPages.toMutableSet()
    val seen = ignored.toMutableSet()
    val selected = mutableListOf<QuoteRecord>()
    repeat(3) {
        if (selected.size == QUOTES_PER_PAGE || pages.size >= archivePages) {
            return PageSelection(selected, pages)
        }
        var page = random.nextInt(1, archivePages + 1)
        while (page in pages) page = if (page == archivePages) 1 else page + 1
        pages.add(page)
        val quotes = fetch(page).shuffled(random)
        selected.addAll(quotes.filter { seen.add(it.postId) }.take(QUOTES_PER_PAGE - selected.size))
    }
    return PageSelection(selected, pages)
}

internal fun FeedRecord.canAppend() = offlineBatchId == null && orderedIds.ids().size < MAX_ACTIVE_QUOTES &&
    usedPages.ids().size < archivePages

private fun LatestFeedRecord.canAppend() = hasMore && orderedIds.ids().size < MAX_ACTIVE_QUOTES

private fun nearbyNumbers(number: Long, direction: NumberDirection): List<Long> =
    (1L..NEARBY_NUMBERS).mapNotNull { offset ->
        when (direction) {
            NumberDirection.Previous -> (number - offset).takeIf { it > 0 }
            NumberDirection.Next -> if (number <= Long.MAX_VALUE - offset) number + offset else null
        }
    }

private fun closestKnown(numbers: List<Long>, known: Map<Long, Quote?>): Quote? {
    for (number in numbers) {
        if (number !in known) return null
        known[number]?.let { return it }
    }
    return null
}

private fun numberKey(number: Long) = "number:$number"

private fun QuoteLookupRecord.isRecent(): Boolean =
    Instant.now().epochSecond - checkedAt in 0 until (24 * 60 * 60L)

internal fun String.ids(): List<Long> = if (isEmpty()) emptyList() else split(',').map(String::toLong)

internal fun List<Long>.encodeIds(): String = joinToString(",")

private const val MAX_ACTIVE_QUOTES = 200
private const val MAX_LOOKUP_RECORDS = 128

internal suspend fun ReaderDao.putUnpinnedQuotes(quotes: List<QuoteRecord>, offline: OfflineDao) {
    val pinned = pinnedQuoteIds(offline)
    putQuotes(quotes.filterNot { it.postId in pinned })
}

internal suspend fun ReaderDao.pinnedQuoteIds(offline: OfflineDao): Set<Long> =
    offline.protectedQuotes().toSet() + offlineFeedOrders().flatMap(String::ids)

internal suspend fun ReaderDao.pruneUnreferencedQuotes(offline: OfflineDao, reading: ReadingRecord?) {
    val retained = retainedQuoteIds(reading, includeOfflineFeeds = true)
    retained.addAll(offline.protectedQuotes())
    for (ids in quoteIds().filterNot { it in retained }.chunked(MAX_ACTIVE_QUOTES)) {
        removeDiscussions(ids)
        removeQuotes(ids)
    }
}

internal suspend fun ReaderDao.retainedQuoteIds(reading: ReadingRecord?, includeOfflineFeeds: Boolean): MutableSet<Long> {
    val retained = (if (includeOfflineFeeds) feedOrders() else onlineFeedOrders()).flatMap(String::ids).toMutableSet()
    retained.addAll(reading?.detailOrder.orEmpty().ids())
    retained.addAll(lookupQuoteIds())
    retained.addAll(savedListQuoteIds())
    return retained
}
private const val NEARBY_NUMBERS = 4L
