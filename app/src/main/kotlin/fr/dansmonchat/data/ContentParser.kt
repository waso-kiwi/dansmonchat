package fr.dansmonchat.data

import fr.dansmonchat.model.ContentBlock
import fr.dansmonchat.model.SpeakerSpan
import java.net.URI
import java.net.URISyntaxException
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

internal fun parseContent(markup: String): List<ContentBlock> {
    val body = Jsoup.parseBodyFragment(markup).body()
    body.select(".remoji_bar, script, style, iframe, object, svg, [hidden]").remove()
    return ContentCollector().collect(body)
}

private const val MAX_SPEAKER_LENGTH = 80

private class ContentCollector {
    private val blocks = mutableListOf<ContentBlock>()
    private val text = StringBuilder()
    private val speakers = mutableListOf<SpeakerSpan>()
    private val htmlWhitespace = Regex("[ \\t\\r\\n\\u000C]+")

    fun collect(body: Element): List<ContentBlock> {
        body.childNodes().forEach { append(it, preserveWhitespace = false) }
        flushText()
        return blocks.toList()
    }

    private fun append(node: Node, preserveWhitespace: Boolean, insideDecoration: Boolean = false) {
        when (node) {
            is TextNode -> {
                if (preserveWhitespace) {
                    text.append(node.wholeText)
                } else {
                    val value = node.wholeText.replace(htmlWhitespace, " ")
                    text.append(if (text.isEmpty() || text.last().isWhitespace()) value.trimStart(' ') else value)
                }
            }
            is Element -> when (node.normalName()) {
                "br" -> text.append('\n')
                "img" -> addImage(node)
                else -> {
                    if (node.isBlock) separateBlock()
                    val start = text.length
                    val preserve = preserveWhitespace || node.normalName() == "pre"
                    val isDecoration = node.hasClass("decoration")
                    val blockCount = blocks.size
                    node.childNodes().forEach { append(it, preserve, insideDecoration || isDecoration) }
                    if (isDecoration && !insideDecoration && blocks.size == blockCount &&
                        text.length - start in 1..MAX_SPEAKER_LENGTH
                    ) {
                        val speaker = text.substring(start).trim()
                        if (speaker.isNotBlank()) {
                            speakers.add(SpeakerSpan(start, text.length, speaker))
                        }
                    }
                    if (node.isBlock) separateBlock()
                }
            }
        }
    }

    private fun addImage(element: Element) {
        val url = httpsUri(element.attr("src")) ?: return
        flushText()
        val description = element.attr("alt").trim().ifEmpty { null }
        val width = element.attr("width").toIntOrNull()?.takeIf { it > 0 }
        val height = element.attr("height").toIntOrNull()?.takeIf { it > 0 }
        val aspectRatio = if (width != null && height != null) width.toFloat() / height else null
        blocks.add(ContentBlock.Image(url.toASCIIString(), description, aspectRatio))
    }

    private fun separateBlock() {
        if (text.isNotEmpty() && text.last() != '\n') text.append('\n')
    }

    private fun flushText() {
        val first = text.indexOfFirst { !it.isWhitespace() }
        if (first >= 0) {
            val end = text.indexOfLast { !it.isWhitespace() } + 1
            val adjustedSpans = speakers.mapNotNull { speaker ->
                val start = speaker.start.coerceAtLeast(first)
                val stop = speaker.end.coerceAtMost(end)
                if (start < stop) SpeakerSpan(start - first, stop - first, speaker.name) else null
            }
            blocks.add(ContentBlock.Text(text.substring(first, end), adjustedSpans))
        }
        text.clear()
        speakers.clear()
    }
}

internal fun httpsUri(value: String): URI? {
    val uri = try {
        URI(value.trim())
    } catch (_: URISyntaxException) {
        return null
    }
    return uri.takeIf {
        it.scheme.equals("https", true) && it.host != null && it.userInfo == null &&
            (it.port == -1 || it.port == 443)
    }
}
