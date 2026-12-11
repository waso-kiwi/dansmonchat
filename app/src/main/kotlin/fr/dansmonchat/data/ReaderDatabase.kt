package fr.dansmonchat.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import fr.dansmonchat.model.AccountPage
import fr.dansmonchat.model.ReadingPreferences
import fr.dansmonchat.model.ReadingSize
import fr.dansmonchat.model.ReadingSpacing
import fr.dansmonchat.model.ReadingTheme
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "quotes")
internal data class QuoteRecord(
    @PrimaryKey val postId: Long,
    val legacyNumber: Long?,
    val canonicalUrl: String?,
    val title: String?,
    val markup: String,
    val author: String?,
    val commentCount: Int?,
    val publishedOn: String?,
)

internal data class CachedQuoteLink(val postId: Long, val canonicalUrl: String)

@Entity(tableName = "discussions")
internal data class DiscussionRecord(
    @PrimaryKey val postId: Long,
    val count: Int,
    val payload: String,
    val cachedAt: Long,
)

@Entity(tableName = "request_cooldown")
internal data class RequestCooldown(@PrimaryKey val singleton: Int = 0, val retryAt: Long)

@Entity(tableName = "random_feed")
internal data class FeedRecord(
    @PrimaryKey val revision: Long,
    val orderedIds: String,
    val archivePages: Int,
    val usedPages: String,
    val offlineBatchId: Long? = null,
)

@Entity(tableName = "latest_feed")
internal data class LatestFeedRecord(
    @PrimaryKey val revision: Long,
    val orderedIds: String,
    val oldestPublishedAt: String?,
    val oldestIds: String,
    val hasMore: Boolean,
)

@Entity(tableName = "quote_lookups")
internal data class QuoteLookupRecord(
    @PrimaryKey val reference: String,
    val postId: Long?,
    val checkedAt: Long,
)

@Entity(
    tableName = "favourites",
    foreignKeys = [ForeignKey(entity = QuoteRecord::class, parentColumns = ["postId"], childColumns = ["postId"], onDelete = ForeignKey.CASCADE)],
)
internal data class FavouriteRecord(@PrimaryKey val postId: Long, val sortOrder: Long)

@Entity(
    tableName = "recent_reads",
    foreignKeys = [ForeignKey(entity = QuoteRecord::class, parentColumns = ["postId"], childColumns = ["postId"], onDelete = ForeignKey.CASCADE)],
)
internal data class RecentReadRecord(@PrimaryKey val postId: Long, val sortOrder: Long)

@Entity(tableName = "reading_position")
internal data class ReadingRecord(
    @PrimaryKey val singleton: Int = 0,
    val feedRevision: Long? = null,
    val feedQuoteId: Long? = null,
    val feedOffset: Int = 0,
    val detailQuoteId: Long? = null,
    val detailOrder: String = "",
    val detailItem: String = "",
    val detailOffset: Int = 0,
    @ColumnInfo(defaultValue = "0") val latestSelected: Boolean = false,
    val latestRevision: Long? = null,
    val latestQuoteId: Long? = null,
    @ColumnInfo(defaultValue = "0") val latestOffset: Int = 0,
    @ColumnInfo(defaultValue = "0") val lookupSelected: Boolean = false,
    @ColumnInfo(defaultValue = "''") val lookupInput: String = "",
    @ColumnInfo(defaultValue = "0") val lookupSubmitted: Boolean = false,
    val accountRoute: String? = null,
    val favouriteQuoteId: Long? = null,
    @ColumnInfo(defaultValue = "0") val favouriteOffset: Int = 0,
    val recentQuoteId: Long? = null,
    @ColumnInfo(defaultValue = "0") val recentOffset: Int = 0,
    @ColumnInfo(defaultValue = "'System'") val theme: ReadingTheme = ReadingTheme.System,
    @ColumnInfo(defaultValue = "'System'") val textSize: ReadingSize = ReadingSize.System,
    @ColumnInfo(defaultValue = "'Standard'") val lineSpacing: ReadingSpacing = ReadingSpacing.Standard,
) {
    val activeFeed: FeedKind get() = if (latestSelected) FeedKind.Latest else FeedKind.Random
    val accountPage: AccountPage? get() = AccountPage.entries.firstOrNull { it.name == accountRoute }
    val preferences: ReadingPreferences get() = ReadingPreferences(theme, textSize, lineSpacing)

    fun feedPosition(feed: FeedKind): FeedPosition = when (feed) {
        FeedKind.Random -> FeedPosition(feedRevision, feedQuoteId, feedOffset)
        FeedKind.Latest -> FeedPosition(latestRevision, latestQuoteId, latestOffset)
    }

    fun withFeedPosition(feed: FeedKind, anchor: FeedPosition): ReadingRecord = when (feed) {
        FeedKind.Random -> copy(feedRevision = anchor.revision, feedQuoteId = anchor.quoteId, feedOffset = anchor.offset)
        FeedKind.Latest -> copy(latestRevision = anchor.revision, latestQuoteId = anchor.quoteId, latestOffset = anchor.offset)
    }
}

internal enum class FeedKind { Random, Latest }

internal data class FeedPosition(val revision: Long?, val quoteId: Long? = null, val offset: Int = 0)

internal data class CachedQuote(
    @Embedded val quote: QuoteRecord,
    val savedCommentCount: Int?,
)

@Dao
internal interface ReaderDao {
    @Query("SELECT retryAt FROM request_cooldown WHERE singleton = 0")
    suspend fun retryDeadline(): Long?

    @Upsert
    suspend fun putRetryDeadline(cooldown: RequestCooldown)

    @Query("SELECT * FROM random_feed ORDER BY revision DESC LIMIT 1")
    suspend fun latestFeed(): FeedRecord?

    @Query("SELECT * FROM random_feed WHERE offlineBatchId IS NULL ORDER BY revision DESC LIMIT 1")
    suspend fun latestOnlineFeed(): FeedRecord?

    @Query("SELECT orderedIds FROM random_feed WHERE offlineBatchId IS NOT NULL")
    suspend fun offlineFeedOrders(): List<String>

    @Query("DELETE FROM random_feed WHERE offlineBatchId IS NOT NULL AND revision NOT IN (:keep)")
    suspend fun pruneOfflineFeeds(keep: List<Long>)

    @Query("SELECT * FROM random_feed WHERE revision = :revision")
    suspend fun feedAt(revision: Long): FeedRecord?

    @Query("SELECT * FROM latest_feed ORDER BY revision DESC LIMIT 1")
    suspend fun newestLatestFeed(): LatestFeedRecord?

    @Query("SELECT * FROM latest_feed WHERE revision = :revision")
    suspend fun latestFeedAt(revision: Long): LatestFeedRecord?

    @Query("SELECT quotes.*, discussions.count AS savedCommentCount FROM quotes LEFT JOIN discussions USING (postId) WHERE quotes.postId IN (:ids)")
    suspend fun quotes(ids: List<Long>): List<CachedQuote>

    @Query("""
        SELECT quotes.*, discussions.count AS savedCommentCount FROM quotes LEFT JOIN discussions USING (postId)
        WHERE legacyNumber IN (:numbers) OR (legacyNumber IS NULL AND quotes.postId IN (:numbers))
        ORDER BY legacyNumber IS NULL, quotes.postId
    """)
    suspend fun numberedQuotes(numbers: List<Long>): List<CachedQuote>

    @Query("SELECT postId, canonicalUrl FROM quotes WHERE canonicalUrl IS NOT NULL")
    suspend fun quoteLinks(): List<CachedQuoteLink>

    @Query("SELECT * FROM quote_lookups WHERE reference IN (:references)")
    suspend fun lookupChecks(references: List<String>): List<QuoteLookupRecord>

    @Query("SELECT postId FROM quote_lookups WHERE postId IS NOT NULL")
    suspend fun lookupQuoteIds(): List<Long>

    @Upsert
    suspend fun putLookups(records: List<QuoteLookupRecord>)

    @Query("""
        DELETE FROM quote_lookups WHERE reference NOT IN (
            SELECT reference FROM quote_lookups ORDER BY checkedAt DESC, reference DESC LIMIT :limit
        )
    """)
    suspend fun trimLookups(limit: Int)

    @Upsert
    suspend fun putQuotes(quotes: List<QuoteRecord>)

    @Upsert
    suspend fun putFeed(feed: FeedRecord)

    @Query("DELETE FROM random_feed WHERE revision NOT IN (:keep)")
    suspend fun pruneFeeds(keep: List<Long>)

    @Upsert
    suspend fun putLatestFeed(feed: LatestFeedRecord)

    @Query("DELETE FROM latest_feed WHERE revision NOT IN (:keep)")
    suspend fun pruneLatestFeeds(keep: List<Long>)

    @Query("SELECT orderedIds FROM random_feed WHERE offlineBatchId IS NULL UNION ALL SELECT orderedIds FROM latest_feed")
    suspend fun onlineFeedOrders(): List<String>

    @Query("SELECT orderedIds FROM random_feed UNION ALL SELECT orderedIds FROM latest_feed")
    suspend fun feedOrders(): List<String>

    @Query("SELECT postId FROM quotes")
    suspend fun quoteIds(): List<Long>

    @Query("SELECT * FROM reading_position WHERE singleton = 0")
    suspend fun readingPosition(): ReadingRecord?

    @Upsert
    suspend fun putReadingPosition(position: ReadingRecord)

    @Query("""
        SELECT quotes.*, discussions.count AS savedCommentCount FROM favourites
        JOIN quotes USING (postId) LEFT JOIN discussions USING (postId) ORDER BY favourites.sortOrder DESC
    """)
    fun observeFavourites(): Flow<List<CachedQuote>>

    @Query("""
        SELECT quotes.*, discussions.count AS savedCommentCount FROM recent_reads
        JOIN quotes USING (postId) LEFT JOIN discussions USING (postId) ORDER BY recent_reads.sortOrder DESC
    """)
    fun observeRecentReads(): Flow<List<CachedQuote>>

    @Query("SELECT postId FROM favourites UNION SELECT postId FROM recent_reads")
    suspend fun savedListQuoteIds(): List<Long>

    @Query("SELECT EXISTS(SELECT 1 FROM quotes WHERE postId = :postId)")
    suspend fun hasQuote(postId: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM favourites WHERE postId = :postId)")
    suspend fun hasFavourite(postId: Long): Boolean

    @Query("SELECT COALESCE(MAX(sortOrder), 0) + 1 FROM favourites")
    suspend fun nextFavouriteOrder(): Long

    @Query("SELECT COALESCE(MAX(sortOrder), 0) + 1 FROM recent_reads")
    suspend fun nextRecentOrder(): Long

    @Upsert
    suspend fun putFavourite(record: FavouriteRecord)

    @Upsert
    suspend fun putRecentRead(record: RecentReadRecord)

    @Query("DELETE FROM recent_reads")
    suspend fun clearRecentReads()

    @Query("DELETE FROM favourites WHERE postId = :postId")
    suspend fun removeFavourite(postId: Long)

    @Query("SELECT * FROM discussions WHERE postId = :postId")
    suspend fun discussion(postId: Long): DiscussionRecord?

    @Upsert
    suspend fun putDiscussion(discussion: DiscussionRecord)

    @Query("DELETE FROM discussions WHERE postId IN (:ids)")
    suspend fun removeDiscussions(ids: List<Long>)

    @Query("""
        DELETE FROM discussions WHERE postId NOT IN (:pinned) AND postId NOT IN (
            SELECT postId FROM discussions WHERE postId NOT IN (:pinned)
            ORDER BY cachedAt DESC, postId DESC LIMIT 63
        )
    """)
    suspend fun trimDiscussions(pinned: List<Long>)

    @Query("DELETE FROM quotes WHERE postId IN (:ids)")
    suspend fun removeQuotes(ids: List<Long>)

    @Query("DELETE FROM quotes")
    suspend fun clearQuotes()

    @Query("DELETE FROM discussions")
    suspend fun clearDiscussions()
}

@Database(
    entities = [
        QuoteRecord::class, DiscussionRecord::class, FeedRecord::class, LatestFeedRecord::class,
        ReadingRecord::class, RequestCooldown::class, QuoteLookupRecord::class,
        FavouriteRecord::class, RecentReadRecord::class,
        OfflineBatchRecord::class, OfflineItemRecord::class, OfflineMediaRecord::class, OfflineRejectedQuote::class,
    ],
    version = 13,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5, spec = PreserveLookupPlacement::class),
        AutoMigration(from = 5, to = 6, spec = SeedRecentRead::class),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10, spec = AcknowledgeExistingReady::class),
        AutoMigration(from = 10, to = 11, spec = ReopenLastCandidatePage::class),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
    ],
)
internal abstract class ReaderDatabase : RoomDatabase() {
    abstract fun readerDao(): ReaderDao
    abstract fun offlineDao(): OfflineDao
}

internal class SeedRecentRead : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("""
            INSERT INTO recent_reads (postId, sortOrder)
            SELECT quotes.postId, 1 FROM reading_position JOIN quotes ON quotes.postId = detailQuoteId
            WHERE singleton = 0
        """.trimIndent())
    }
}

internal class PreserveLookupPlacement : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("UPDATE reading_position SET lookupSubmitted = 1 WHERE trim(lookupInput) <> ''")
    }
}

internal class AcknowledgeExistingReady : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("UPDATE offline_batches SET acknowledged = 1 WHERE phase = 'Ready'")
    }
}

internal class ReopenLastCandidatePage : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        val pending = connection.prepare("SELECT id, triedPages FROM offline_batches WHERE phase <> 'Ready'").use { query ->
            buildList {
                while (query.step()) add(query.getLong(0) to query.getText(1))
            }
        }
        // Older versions marked the last page as tried even when it had unused candidates.
        connection.prepare("UPDATE offline_batches SET triedPages = ? WHERE id = ?").use { update ->
            for ((id, pages) in pending) {
                update.bindText(1, pages.substringBeforeLast(',', missingDelimiterValue = ""))
                update.bindLong(2, id)
                update.step()
                update.reset()
            }
        }
    }
}
