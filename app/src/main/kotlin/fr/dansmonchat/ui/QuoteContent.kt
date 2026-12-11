package fr.dansmonchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import fr.dansmonchat.R
import fr.dansmonchat.model.ContentBlock
import fr.dansmonchat.model.Quote
import fr.dansmonchat.model.ReadingSpacing
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal val readerDateFormat: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.FRENCH)

internal val Quote.namedTitle: String?
    get() = title?.takeUnless { it.isBlank() || it.trim().removePrefix("#").toLongOrNull() == publicNumber }

@Composable
internal fun Quote.displayTitle(): String = namedTitle ?: stringResource(R.string.quote_reference, publicNumber)

@Composable
internal fun QuoteCard(
    quote: Quote,
    modifier: Modifier = Modifier,
    horizontalMargin: Dp = 18.dp,
    previewTurns: Int? = null,
    resumeLabel: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(horizontal = horizontalMargin, vertical = 7.dp)
            .semantics { role = Role.Button },
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        QuoteContents(quote, previewTurns = previewTurns, resumeLabel = resumeLabel)
    }
}

@Composable
internal fun QuoteDetailCard(quote: Quote, imageActions: QuoteImageActions) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        QuoteContents(quote, imageActions)
    }
}

@Composable
private fun QuoteContents(quote: Quote, imageActions: QuoteImageActions? = null, previewTurns: Int? = null, resumeLabel: Boolean = false) {
    val detail = imageActions != null
    val parts = remember(quote.blocks) { dialogueParts(quote.blocks) }
    val shownParts = remember(parts, previewTurns) {
        if (previewTurns == null) parts else {
            var remaining: Int = previewTurns
            val preview = buildList {
                for (part in parts) {
                    if (remaining <= 0) break
                    when (part) {
                        is DialoguePart.Run -> {
                            val turns = part.turns.take(remaining)
                            add(part.copy(turns = turns))
                            remaining -= turns.size
                        }
                        is DialoguePart.Image -> { add(part); remaining-- }
                    }
                }
            }
            val textLength = preview.filterIsInstance<DialoguePart.Run>()
                .sumOf { run -> run.turns.sumOf { it.text.length } }
            if (preview.any { it is DialoguePart.Image } || textLength > 300) emptyList() else preview
        }
    }
    val turnCount = parts.filterIsInstance<DialoguePart.Run>().filter { it.speaker != null }.sumOf { it.turns.size }
    Column(Modifier.fillMaxWidth()) {
        Text(
            quote.displayTitle(),
            style = (if (detail) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
                .forReading(),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
        )
        HorizontalDivider()
        if (shownParts.isNotEmpty()) {
            Dialogue(
                parts = shownParts,
                loadImages = previewTurns == null,
                imageActions = imageActions,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
            HorizontalDivider()
        }
        if (resumeLabel) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    listOfNotNull(
                        if (quote.namedTitle != null) stringResource(R.string.quote_reference, quote.publicNumber) else null,
                        quote.publishedOn?.format(readerDateFormat),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(stringResource(R.string.account_resume), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
            }
        } else QuoteMetadata(quote, turnCount, detail)
    }
}

@Composable
internal fun Transcript(blocks: List<ContentBlock>) {
    Dialogue(remember(blocks) { dialogueParts(blocks) })
}

@Composable
private fun Dialogue(
    parts: List<DialoguePart>,
    modifier: Modifier = Modifier,
    loadImages: Boolean = false,
    imageActions: QuoteImageActions? = null,
) {
    val palette = LocalSpeakerColors.current
    val voices = remember(parts) { dialogueVoices(parts) }
    val preferences = LocalReadingPreferences.current
    val readingStyle = MaterialTheme.typography.bodyLarge.inReadingFont().forReading().copy(
        lineHeight = if (preferences.spacing == ReadingSpacing.Relaxed) 1.7.em else 1.38.em,
    )
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wideBubbles = maxWidth < 310.dp || LocalDensity.current.fontScale * preferences.size.multiplier >= 1.5f
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (part in parts) {
                when (part) {
                    is DialoguePart.Run -> {
                        val voice = voices[part.speaker]
                        val gutter = if (wideBubbles) 0.dp else 38.dp
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (voice != null && part.speaker != null) {
                                SpeakerHeader(part.speaker, voice.monogram, palette[voice.index % palette.size], wideBubbles)
                            }
                            Column(Modifier.padding(start = gutter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                part.turns.forEach { turn ->
                                    DialogueBubble(turn, readingStyle)
                                }
                            }
                        }
                    }
                    is DialoguePart.Image -> key(part.blockIndex, part.block.url) {
                        Column(Modifier.padding(start = if (wideBubbles) 0.dp else 38.dp)) {
                            if (loadImages) QuoteInlineImage(part.block, part.blockIndex, imageActions)
                            else ImageNotice(part.block.description, R.string.image_unavailable)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeakerHeader(name: String, monogram: String, color: Color, wideBubbles: Boolean) {
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, lineHeight = 1.25.em).forReading()
    if (wideBubbles) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
        ) {
            SpeakerDisc(monogram, color, Modifier.size(40.dp))
            Text(name, modifier = Modifier.weight(1f, fill = false), style = style, color = color)
        }
    } else {
        Box(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            Text(name, modifier = Modifier.padding(start = 38.dp), style = style, color = color)
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterStart) {
                SpeakerDisc(monogram, color, Modifier.requiredSize(30.dp))
            }
        }
    }
}

@Composable
private fun SpeakerDisc(monogram: String, color: Color, modifier: Modifier) {
    val ink = if (LocalReaderDarkTheme.current) Color(0xFF16161E) else Color.White
    Box(modifier.background(color, RectangleShape), contentAlignment = Alignment.Center) {
        Text(
            monogram,
            style = MaterialTheme.typography.labelLarge,
            fontSize = if (monogram.length > 2) 9.sp else 11.sp,
            color = ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun DialogueBubble(turn: Turn, style: TextStyle) {
    Box(
        Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RectangleShape)
            .padding(horizontal = 11.dp, vertical = 6.dp)
            .clearAndSetSemantics { text = AnnotatedString(turn.source) },
    ) {
        Text(turn.text, style = style)
    }
}

@Composable
internal fun ContentBlocks(blocks: List<ContentBlock>, style: TextStyle) {
    val readingStyle = style.forReading(dialogue = true)
    blocks.forEachIndexed { index, block ->
        when (block) {
            is ContentBlock.Text -> Text(block.value, style = readingStyle)
            is ContentBlock.Image -> key(index, block.url) {
                QuoteInlineImage(block, index, actions = null, allowRetry = true)
            }
        }
    }
}

@Composable
internal fun QuoteMetadata(quote: Quote, turnCount: Int, detail: Boolean) {
    val fields = listOfNotNull(
        if (quote.namedTitle != null) stringResource(R.string.quote_reference, quote.publicNumber) else null,
        if (!detail && quote.author == "Chat-nonyme") null else
            quote.author?.let { if (detail) stringResource(R.string.quote_author, it) else it }
                ?: stringResource(R.string.quote_unknown_author),
        quote.publishedOn?.format(readerDateFormat),
        if (turnCount > 0) pluralStringResource(R.plurals.quote_turn_count, turnCount, turnCount) else null,
    )
    val style = MaterialTheme.typography.bodySmall.copy(fontSize = if (detail) 13.5.sp else 12.sp, lineHeight = 1.4.em).forReading()
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (fields.isNotEmpty()) Text(fields.joinToString(" · "), style = style, color = colors.onSurfaceVariant)
        val count = quote.commentCount
        if (!detail && count != null) {
            val label = pluralStringResource(R.plurals.quote_comment_count, count, count)
            Row(
                Modifier.clearAndSetSemantics { text = AnnotatedString(label) },
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_comment), null, Modifier.size(17.dp), tint = colors.primary)
                Text(count.toString(), style = style, color = colors.primary)
            }
        }
    }
}

internal fun Modifier.startRail(color: Color): Modifier = drawBehind {
    val stroke = 2.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) stroke / 2 else size.width - stroke / 2
    drawLine(color, start = Offset(x, 0f), end = Offset(x, size.height), strokeWidth = stroke)
}

internal fun Modifier.dashedOutline(color: Color): Modifier = drawWithCache {
    val width = 1.dp.toPx()
    val stroke = Stroke(width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    val inset = Offset(width / 2, width / 2)
    val bounds = Size(size.width - width, size.height - width)
    onDrawWithContent {
        drawContent()
        if (bounds.width > 0f && bounds.height > 0f) {
            drawRect(color, topLeft = inset, size = bounds, style = stroke)
        }
    }
}
