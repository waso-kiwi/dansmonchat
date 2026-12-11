package fr.dansmonchat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.dansmonchat.R
import fr.dansmonchat.data.QuoteImageLoader
import fr.dansmonchat.data.QuoteImageResult
import fr.dansmonchat.data.RequestProblem
import fr.dansmonchat.model.ContentBlock

private val maxInlineImageHeight = 1400.dp

internal val LocalQuoteImageLoader = staticCompositionLocalOf<QuoteImageLoader> {
    error("QuoteImageLoader must be provided by the reader")
}

internal data class QuoteImageActions(
    val open: (Int, ImageBitmap, String) -> Unit,
    val returnFocusTo: Int?,
    val finishFocusRestore: () -> Unit,
)

@Composable
internal fun QuoteInlineImage(
    block: ContentBlock.Image,
    index: Int,
    actions: QuoteImageActions?,
    allowRetry: Boolean = actions != null,
) {
    val loader = LocalQuoteImageLoader.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val started = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val focus = remember(block.url) { FocusRequester() }
    val description = block.description?.takeIf { it.isNotBlank() } ?: stringResource(R.string.quote_image)
    var visible by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    var attempt by remember(block.url) { mutableIntStateOf(0) }
    var result by remember(block.url) { mutableStateOf<QuoteImageResult?>(null) }
    var captureTextExpanded by rememberSaveable(block.url) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(block.url, started, visible, width, attempt) {
        if (started && visible && width > 0 && result == null) {
            result = loader.load(block.url, width, explicit = attempt > 0)
        }
    }
    val bitmap = (result as? QuoteImageResult.Ready)?.bitmap
    val restoreFocus = actions?.returnFocusTo == index && bitmap != null && windowFocused
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            focus.requestFocus()
            actions.finishFocusRestore()
        }
    }

    val colors = MaterialTheme.colorScheme
    val failed = result is QuoteImageResult.Failed
    val showCaptureText = captureTextExpanded ?: failed
    Column(Modifier.widthIn(max = if (actions == null) 250.dp else 300.dp)) {
        Surface(
            color = colors.surfaceVariant,
            shape = RectangleShape,
            border = if (failed) null else androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth()
                .then(if (failed) Modifier.dashedOutline(colors.outline) else Modifier)
                .onSizeChanged { width = it.width }
                .onVisibilityChanged(minDurationMs = 120, minFractionVisible = 0.02f) { visible = it },
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (bitmap != null) {
                    val image = remember(bitmap) { bitmap.asImageBitmap() }
                    val height = (maxWidth / (bitmap.width.toFloat() / bitmap.height)).coerceAtMost(maxInlineImageHeight)
                    val interaction = if (actions == null) Modifier else {
                        Modifier.focusRequester(focus).clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.image_open),
                            onClick = { actions.open(index, image, description) },
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(height)) {
                        Image(image, description, Modifier.matchParentSize().then(interaction))
                        if (actions != null) {
                            Icon(
                                painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp)
                                    .background(colors.surface, RectangleShape).padding(6.dp).size(18.dp),
                                tint = colors.onSurface,
                            )
                        }
                    }
                } else {
                    val current = result
                    val message = when (current) {
                        null -> R.string.image_loading
                        QuoteImageResult.ConsentRequired -> R.string.image_data_saver
                        is QuoteImageResult.Failed -> if (current.problem == RequestProblem.Offline) {
                            R.string.image_unavailable
                        } else current.problem.messageId
                        else -> R.string.image_unavailable
                    }
                    val action = when (current) {
                        QuoteImageResult.ConsentRequired -> R.string.image_load
                        is QuoteImageResult.Failed -> R.string.retry
                        else -> null
                    }
                    val reservedHeight = if (current == null) {
                        block.aspectRatio?.let { (maxWidth / it).coerceAtMost(maxInlineImageHeight) }
                    } else null
                    val fallback = block.description.takeIf { actions == null || !failed }
                    ImageNotice(fallback, message, Modifier.heightIn(min = reservedHeight ?: 72.dp)) {
                        if (action != null && allowRetry) {
                            TextButton(shape = RectangleShape, onClick = {
                                result = null
                                attempt++
                            }) { Text(stringResource(action)) }
                        }
                    }
                }
            }
        }
        if (actions != null && (bitmap != null || failed) && !block.description.isNullOrBlank()) {
            TextButton(shape = RectangleShape, onClick = { captureTextExpanded = !showCaptureText }) {
                Text(stringResource(if (showCaptureText) R.string.image_hide_capture else R.string.image_read_capture))
            }
            if (showCaptureText) {
                Text(block.description, style = MaterialTheme.typography.bodyMedium.forReading())
            }
        }
    }
}

@Composable
internal fun ImageNotice(
    description: String?,
    message: Int,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 72.dp).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(message), style = MaterialTheme.typography.bodySmall)
        description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        action()
    }
}
