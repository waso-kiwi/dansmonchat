package fr.dansmonchat.data

import fr.dansmonchat.model.Comment
import fr.dansmonchat.model.DiscussionRow
import fr.dansmonchat.model.Quote
import fr.dansmonchat.model.discussionRows
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup

internal fun quoteRecord(post: JSONObject): QuoteRecord {
    val id = post.getLong("id")
    if (id <= 0) throw ReaderRequestException(RequestProblem.Incomplete)
    val markup = post.getJSONObject("content").getString("rendered")
    if (markup.toByteArray().size > 32 * 1024) throw ReaderRequestException(RequestProblem.Incomplete)
    val legacyNumber = post.getString("slug").toLongOrNull()?.takeIf { it > 0 }
    val sourceTitle = Jsoup.parseBodyFragment(post.getJSONObject("title").getString("rendered")).text()
    val author = post.optJSONObject("_embedded")?.optJSONArray("author")?.optJSONObject(0)
        ?.opt("name") as? String
    return QuoteRecord(
        postId = id,
        legacyNumber = legacyNumber,
        canonicalUrl = canonicalQuoteUrl(post.getString("link")),
        title = sourceTitle.takeUnless { it.isBlank() || (legacyNumber != null && it.toLongOrNull() != null) },
        markup = markup,
        author = author?.let { Jsoup.parseBodyFragment(it).text().ifBlank { null } },
        commentCount = post.optInt("comment_count", -1).takeIf { it >= 0 },
        publishedOn = publicationDate(post.getString("date")),
    )
}

internal fun QuoteRecord.toQuote(savedCommentCount: Int? = null) = Quote(
    postId = postId,
    legacyNumber = legacyNumber,
    canonicalUrl = canonicalUrl?.let(::canonicalQuoteUrl),
    title = title,
    blocks = parseContent(markup),
    author = author,
    commentCount = savedCommentCount ?: commentCount,
    publishedOn = publishedOn?.let(LocalDate::parse),
)

internal fun validateComments(entries: List<JSONObject>, postIds: Set<Long>, count: Int) {
    if (entries.size != count) throw ReaderRequestException(RequestProblem.Incomplete)
    try {
        val ids = mutableSetOf<Long>()
        for (entry in entries) {
            val id = entry.getLong("id")
            if (id <= 0 || !ids.add(id) || entry.getLong("post") !in postIds || entry.getLong("parent") < 0 ||
                entry.get("author_name") !is String || entry.getJSONObject("content").get("rendered") !is String
            ) throw ReaderRequestException(RequestProblem.Incomplete)
            LocalDateTime.parse(entry.getString("date"))
        }
    } catch (_: JSONException) {
        throw ReaderRequestException(RequestProblem.Incomplete)
    } catch (_: DateTimeException) {
        throw ReaderRequestException(RequestProblem.Incomplete)
    }
}

internal fun DiscussionRecord.comments(): List<JSONObject> {
    if (postId <= 0 || payload.toByteArray().size > MAX_DISCUSSION_BYTES) {
        throw ReaderRequestException(RequestProblem.Incomplete)
    }
    val comments = try {
        JSONArray(payload).objects().toList()
    } catch (_: JSONException) {
        throw ReaderRequestException(RequestProblem.Incomplete)
    }
    validateComments(comments, setOf(postId), count)
    return comments
}

internal fun DiscussionRecord.rows(): List<DiscussionRow> = comments().toDiscussionRows()

// Run inside a transaction so eviction cannot race with a fresh write.
internal suspend fun ReaderDao.validDiscussion(postId: Long): List<JSONObject>? {
    val record = discussion(postId) ?: return null
    return try {
        record.comments()
    } catch (_: ReaderRequestException) {
        removeDiscussions(listOf(postId))
        null
    }
}

internal fun List<JSONObject>.toDiscussionRows(): List<DiscussionRow> = discussionRows(map(::parseComment))

internal fun JSONObject.commentMarkup(): String = getJSONObject("content").getString("rendered")

private fun parseComment(record: JSONObject) = Comment(
    id = record.getLong("id"),
    parentId = record.getLong("parent"),
    author = Jsoup.parseBodyFragment(record.getString("author_name")).text(),
    publishedAt = LocalDateTime.parse(record.getString("date")),
    blocks = parseContent(record.commentMarkup()),
)

private fun publicationDate(value: String): String? = try {
    LocalDateTime.parse(value).toLocalDate().toString()
} catch (_: DateTimeException) {
    null
}

internal const val MAX_DISCUSSION_BYTES = 192 * 1024

internal fun JSONArray.objects(): Sequence<JSONObject> = (0 until length()).asSequence().map(::getJSONObject)
