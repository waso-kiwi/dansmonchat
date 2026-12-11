package fr.dansmonchat.model

import java.time.LocalDate
import java.time.LocalDateTime

internal enum class AccountPage { Home, Favourites, Recent, Settings, Data, About }

data class Quote(
    val postId: Long,
    val legacyNumber: Long?,
    val canonicalUrl: String?,
    val title: String?,
    val blocks: List<ContentBlock>,
    val author: String?,
    val commentCount: Int?,
    val publishedOn: LocalDate?,
) {
    val publicNumber: Long get() = legacyNumber ?: postId
}

sealed interface ContentBlock {
    data class Text(val value: String, val speakers: List<SpeakerSpan>) : ContentBlock
    data class Image(val url: String, val description: String?, val aspectRatio: Float? = null) : ContentBlock
}

data class SpeakerSpan(val start: Int, val end: Int, val name: String)

data class Comment(
    val id: Long,
    val parentId: Long,
    val author: String,
    val publishedAt: LocalDateTime,
    val blocks: List<ContentBlock>,
)

data class DiscussionRow(val comment: Comment, val depth: Int, val parentAuthor: String?)

fun discussionRows(comments: List<Comment>): List<DiscussionRow> {
    val ordered = comments.distinctBy(Comment::id)
        .sortedWith(compareBy(Comment::publishedAt, Comment::id))
    val knownIds = ordered.mapTo(mutableSetOf(), Comment::id)
    val children = ordered.groupBy { comment ->
        comment.parentId.takeIf { it != comment.id && it in knownIds }
    }
    val visited = mutableSetOf<Long>()
    val rows = mutableListOf<DiscussionRow>()
    val pending = ArrayDeque<DiscussionRow>()
    for (root in children[null].orEmpty() + ordered) {
        if (root.id in visited) continue
        pending.addLast(DiscussionRow(root, 0, null))
        while (pending.isNotEmpty()) {
            val row = pending.removeLast()
            if (!visited.add(row.comment.id)) continue
            rows.add(row)
            for (reply in children[row.comment.id].orEmpty().asReversed()) {
                pending.addLast(DiscussionRow(reply, row.depth + 1, row.comment.author))
            }
        }
    }
    return rows
}
