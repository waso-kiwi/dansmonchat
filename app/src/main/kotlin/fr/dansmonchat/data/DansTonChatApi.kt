package fr.dansmonchat.data

import android.database.sqlite.SQLiteException
import java.io.IOException
import java.net.ProtocolException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal enum class RequestProblem { Offline, RateLimited, Incomplete, Service }

internal class ReaderRequestException(
    val problem: RequestProblem,
    val httpStatus: Int? = null,
    val retryAt: Long? = null,
) : IOException()

internal data class PublicResponse(val status: Int, val body: String, val headers: Map<String, String> = emptyMap()) {
    fun header(name: String) = headers[name.lowercase()]
}

internal data class PublicBody(val status: Int, val bytes: ByteArray, val headers: Map<String, String>) {
    fun header(name: String) = headers[name.lowercase()]
}

internal fun interface PublicTransport {
    suspend fun get(url: HttpUrl, onCancelledRateLimit: suspend (String?) -> Unit): PublicResponse
}

internal class HttpPublicTransport(private val client: Call.Factory) : PublicTransport {
    override suspend fun get(url: HttpUrl, onCancelledRateLimit: suspend (String?) -> Unit): PublicResponse =
        getBytes(url, "application/json", MAX_RESPONSE_BYTES, onCancelledRateLimit).let {
            PublicResponse(it.status, it.bytes.toString(Charsets.UTF_8), it.headers)
        }

    suspend fun getBytes(
        url: HttpUrl,
        accept: String,
        maxBytes: Int,
        onCancelledRateLimit: suspend (String?) -> Unit,
    ): PublicBody {
        val factory = currentCoroutineContext()[BatchNetwork]?.callFactory ?: client
        val call = factory.newCall(Request.Builder().url(url).header("Accept", accept).build())
        val outcome = CompletableDeferred<Result<PublicBody>>()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                outcome.complete(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val headers = listOf("X-WP-Total", "X-WP-TotalPages", "Retry-After", "Content-Type")
                            .mapNotNull { name -> response.header(name)?.let { name.lowercase() to it } }.toMap()
                        val bytes = if (response.isSuccessful) {
                            if (response.body.contentLength() > maxBytes) {
                                throw ReaderRequestException(RequestProblem.Incomplete)
                            }
                            response.body.byteStream().readNBytes(maxBytes + 1)
                        } else {
                            byteArrayOf()
                        }
                        if (bytes.size > maxBytes) throw ReaderRequestException(RequestProblem.Incomplete)
                        PublicBody(response.code, bytes, headers)
                    }
                }
                outcome.complete(result)
            }
        })
        try {
            return outcome.await().getOrThrow()
        } catch (cancelled: CancellationException) {
            call.cancel()
            withContext(NonCancellable) {
                // The callback can already hold a 429 when the caller stops waiting.
                val response = outcome.await().getOrNull()
                if (response?.status == 429) onCancelledRateLimit(response.header("Retry-After"))
            }
            throw cancelled
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512 * 1024
    }
}

internal class ReaderRequests(
    private val online: () -> Boolean,
    val epochSeconds: () -> Long = { Instant.now().epochSecond },
    private val loadRetryDeadline: suspend () -> Long? = { null },
    private val saveRetryDeadline: suspend (Long) -> Unit = {},
) {
    private val requests = Mutex()
    private var retryAt = 0L

    suspend fun <T> request(read: suspend (suspend (String?) -> Unit) -> T): T {
        val batch = currentCoroutineContext()[BatchNetwork]
        while (true) {
            batch?.waitForTurn()
            requests.withLock {
                if (batch == null && !online()) throw ReaderRequestException(RequestProblem.Offline)
                val connection = batch?.checkConnection()
                val deadline = maxOf(retryAt, loadRetryDeadline() ?: 0L)
                if (epochSeconds() < deadline) throw ReaderRequestException(RequestProblem.RateLimited, retryAt = deadline)
                val response = try {
                    read(::recordRateLimit)
                } catch (failure: IOException) {
                    if (failure is ReaderRequestException && failure.problem == RequestProblem.RateLimited) {
                        throw ReaderRequestException(failure.problem, failure.httpStatus, retryAt)
                    }
                    if (batch == null || connection == null || failure is ReaderRequestException ||
                        failure is OfflineWaiting
                    ) throw failure
                    // A handover can surface as a TLS or protocol error on the old connection.
                    if (batch.checkConnection() !== connection) return@withLock
                    if (failure is SSLPeerUnverifiedException || failure is UnknownServiceException ||
                        failure is ProtocolException ||
                        (failure is SSLHandshakeException && failure.cause is CertificateException)
                    ) throw failure
                    throw BatchSocketFailure(failure)
                } finally {
                    batch?.requestFinished()
                }
                batch?.requestSucceeded?.invoke()
                return response
            }
        }
    }

    private suspend fun recordRateLimit(header: String?) = withContext(NonCancellable) {
        retryAt = maxOf(retryAt, retryUntil(header, epochSeconds()))
        try {
            saveRetryDeadline(retryAt)
        } catch (_: SQLiteException) {
            // The in-process guard still applies, and the batch can persist it with its waiting phase.
        }
    }
}

internal suspend fun requirePublicSuccess(status: Int, retryAfter: String?, onRateLimit: suspend (String?) -> Unit) {
    if (status == 429) {
        onRateLimit(retryAfter)
        throw ReaderRequestException(RequestProblem.RateLimited, status)
    }
    if (status != 200) throw ReaderRequestException(RequestProblem.Service, status)
}

internal class DansTonChatApi(
    private val transport: PublicTransport,
    private val requests: ReaderRequests,
) {
    constructor(
        transport: PublicTransport,
        online: () -> Boolean,
        epochSeconds: () -> Long = { Instant.now().epochSecond },
        loadRetryDeadline: suspend () -> Long? = { null },
        saveRetryDeadline: suspend (Long) -> Unit = {},
    ) : this(transport, ReaderRequests(online, epochSeconds, loadRetryDeadline, saveRetryDeadline))

    suspend fun archiveCount(): Int {
        val response = get("posts", "categories" to "1", "per_page" to "1", "_fields" to "id")
        return response.header("X-WP-Total")?.toIntOrNull()?.takeIf { it in 0..1_000_000 }
            ?: throw ReaderRequestException(RequestProblem.Incomplete)
    }

    suspend fun quotePage(page: Int): List<QuoteRecord> =
        parseArray(postPage("page" to page.toString(), "per_page" to QUOTES_PER_PAGE.toString()))
            .objects().map(::quoteRecord).toList()

    suspend fun offlineDiscussions(postIds: List<Long>): List<DiscussionRecord> {
        require(postIds.size <= 14 && postIds.all { it > 0 } && postIds.distinct().size == postIds.size)
        if (postIds.isEmpty()) return emptyList()
        val comments = readComments(postIds).groupBy { it.getLong("post") }
        return postIds.map { postId ->
            val rows = comments[postId].orEmpty()
            val payload = JSONArray(rows).toString()
            if (payload.toByteArray().size > MAX_DISCUSSION_BYTES) throw ReaderRequestException(RequestProblem.Incomplete)
            DiscussionRecord(postId, rows.size, payload, requests.epochSeconds())
        }
    }

    private suspend fun readComments(postIds: List<Long>): List<JSONObject> {
        val first = commentPage(postIds, 1)
        val pagination = first.commentPagination()
        if (pagination.pages > MAX_COMMENT_PAGES) throw ReaderRequestException(RequestProblem.Incomplete)
        val entries = mutableListOf<JSONObject>()
        var bytes = 0
        for (page in 1..maxOf(1, pagination.pages)) {
            val response = if (page == 1) first else commentPage(postIds, page).also {
                if (it.commentPagination() != pagination) throw ReaderRequestException(RequestProblem.Service)
            }
            bytes += response.body.toByteArray().size
            if (bytes > MAX_DISCUSSION_BYTES) throw ReaderRequestException(RequestProblem.Incomplete)
            try {
                entries.addAll(parseArray(response).objects())
            } catch (_: JSONException) {
                throw ReaderRequestException(RequestProblem.Incomplete)
            }
        }
        validateComments(entries, postIds.toSet(), pagination.total)
        return entries
    }

    private data class CommentPagination(val total: Int, val pages: Int)

    private fun PublicResponse.commentPagination(): CommentPagination {
        val total = header("X-WP-Total")?.toIntOrNull() ?: throw ReaderRequestException(RequestProblem.Incomplete)
        val pages = header("X-WP-TotalPages")?.toIntOrNull() ?: throw ReaderRequestException(RequestProblem.Incomplete)
        if (total < 0 || pages.toLong() != (total.toLong() + COMMENTS_PER_PAGE - 1) / COMMENTS_PER_PAGE
        ) throw ReaderRequestException(RequestProblem.Incomplete)
        return CommentPagination(total, pages)
    }

    suspend fun newestPosts(
        limit: Int,
        oldestPublishedAt: String?,
        oldestIds: List<Long>,
    ): LatestPosts {
        val filters = mutableListOf("per_page" to limit.toString(), "orderby" to "date", "order" to "desc")
        val boundary = oldestPublishedAt?.let(LocalDateTime::parse)
        if (boundary != null) {
            // WordPress treats "before" as exclusive. Keep same-second posts that we have not loaded yet.
            filters += "before" to boundary.plusSeconds(1).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            filters += "exclude" to oldestIds.encodeIds()
        }
        val response = postPage(*filters.toTypedArray())
        val total = response.header("X-WP-Total")?.toIntOrNull()?.takeIf { it >= 0 }
            ?: throw ReaderRequestException(RequestProblem.Incomplete)
        val posts = parseArray(response).objects().map {
            DatedQuote(quoteRecord(it), LocalDateTime.parse(it.getString("date")))
        }.toList()
        val excluded = oldestIds.toSet()
        if (posts.size != minOf(limit, total) ||
            posts.distinctBy { it.record.postId }.size != posts.size ||
            posts.any { it.record.postId in excluded || boundary != null && it.publishedAt > boundary } ||
            posts.zipWithNext().any { (newer, older) -> newer.publishedAt < older.publishedAt }
        ) throw ReaderRequestException(RequestProblem.Incomplete)
        return LatestPosts(posts, total > posts.size)
    }

    private suspend fun postPage(vararg filters: Pair<String, String>) =
        get(
            "posts",
            "categories" to "1",
            "_embed" to "author",
            "_fields" to "id,date,slug,link,title,content,comment_count,_links,_embedded",
            *filters,
        )

    suspend fun quotesBySlugs(slugs: List<String>): List<QuoteRecord> =
        lookupPosts("slug", slugs) { it.getString("slug").lowercase() in slugs }

    suspend fun quotesByIds(ids: List<Long>): List<QuoteRecord> =
        lookupPosts("include", ids.map(Long::toString)) { it.getLong("id") in ids }

    private suspend fun lookupPosts(
        filter: String,
        values: List<String>,
        matches: (org.json.JSONObject) -> Boolean,
    ): List<QuoteRecord> {
        if (values.isEmpty()) return emptyList()
        val response = postPage(filter to values.joinToString(","), "per_page" to values.size.toString())
        val rows = parseArray(response).objects().toList()
        val total = response.header("X-WP-Total")?.toIntOrNull()
        if (total != rows.size || rows.size > values.size || rows.any { !matches(it) }) {
            throw ReaderRequestException(RequestProblem.Incomplete)
        }
        return rows.map(::quoteRecord).also { quotes ->
            if (quotes.map(QuoteRecord::postId).toSet().size != quotes.size) {
                throw ReaderRequestException(RequestProblem.Incomplete)
            }
        }
    }

    suspend fun discussion(postId: Long): DiscussionRecord = offlineDiscussions(listOf(postId)).single()

    private suspend fun commentPage(postIds: List<Long>, page: Int): PublicResponse = get(
        "comments", "post" to postIds.joinToString(","), "per_page" to COMMENTS_PER_PAGE.toString(),
        "page" to page.toString(), "orderby" to "id", "order" to "asc",
        "_fields" to "id,post,parent,author_name,date,content",
    )

    private suspend fun get(path: String, vararg parameters: Pair<String, String>): PublicResponse =
        requests.request { onRateLimit ->
            val url = ROOT.newBuilder().addPathSegment(path).apply {
                for ((name, value) in parameters) addQueryParameter(name, value)
            }.build()
            val response = transport.get(url, onRateLimit)
            requirePublicSuccess(response.status, response.header("Retry-After"), onRateLimit)
            response
        }

    private fun parseArray(response: PublicResponse): JSONArray = try {
        JSONArray(response.body)
    } catch (_: JSONException) {
        throw ReaderRequestException(RequestProblem.Incomplete)
    }

    private companion object {
        val ROOT = "https://danstonchat.com/wp-json/wp/v2".toHttpUrl()
        const val COMMENTS_PER_PAGE = 100
        const val MAX_COMMENT_PAGES = 8
    }
}

internal fun retryUntil(value: String?, now: Long): Long {
    value?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let {
        return now + it.coerceAtMost(Long.MAX_VALUE - now)
    }
    val date = value?.let {
        runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrNull()
    }
    return date?.coerceAtLeast(now) ?: (now + 60)
}

internal const val QUOTES_PER_PAGE = 25

internal data class DatedQuote(val record: QuoteRecord, val publishedAt: LocalDateTime)

internal data class LatestPosts(val quotes: List<DatedQuote>, val hasMore: Boolean)

