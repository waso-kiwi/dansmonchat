package fr.dansmonchat.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.lazy.LazyListState
import fr.dansmonchat.R
import fr.dansmonchat.data.RequestProblem
import fr.dansmonchat.model.DiscussionRow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

private data class OpenedQuoteImage(val index: Int, val bitmap: ImageBitmap, val description: String)

@Composable
internal fun QuoteDetailScreen(
    detail: QuoteDetail,
    initialAnchor: DetailAnchor?,
    onAnchorChanged: (DetailAnchor) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    showSteps: Boolean,
    favourite: Boolean,
    favouriteEnabled: Boolean,
    onFavourite: () -> Unit,
    storageNotice: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val linkError = stringResource(R.string.source_unavailable)
    val quote = detail.quote
    var awaitingSave by remember(quote.postId) { mutableStateOf(false) }
    var sawFavouritePending by remember(quote.postId) { mutableStateOf(false) }
    LaunchedEffect(favouriteEnabled, favourite, quote.postId) {
        if (awaitingSave && !favouriteEnabled) sawFavouritePending = true
        if (awaitingSave && sawFavouritePending && favouriteEnabled && !favourite) {
            awaitingSave = false
            sawFavouritePending = false
        }
    }
    val requestFavourite = {
        awaitingSave = !favourite
        sawFavouritePending = false
        onFavourite()
    }
    var openedImage by remember(quote.postId) { mutableStateOf<OpenedQuoteImage?>(null) }
    var returnImageFocus by remember(quote.postId) { mutableStateOf<Int?>(null) }
    val discussion = detail.discussion
    val rows = (discussion as? DiscussionState.Ready)?.rows.orEmpty()
    val restoreIndex = initialAnchor?.let { discussionIndex(it.item, rows) }
    val list = rememberLazyListState(restoreIndex ?: 0)
    var pendingAnchor by remember(list) {
        mutableStateOf(initialAnchor?.takeIf {
            if (restoreIndex != null) it.scrollOffset > 0 else discussion == DiscussionState.Loading
        })
    }
    LaunchedEffect(discussion, pendingAnchor) {
        val pending = pendingAnchor ?: return@LaunchedEffect
        val index = discussionIndex(pending.item, rows)
        if (index == null && discussion == DiscussionState.Loading) return@LaunchedEffect
        if (index != null) list.restoreReadingAnchor(index, pending.item, pending.scrollOffset)
        pendingAnchor = null
    }
    LaunchedEffect(list, pendingAnchor) {
        if (pendingAnchor == null) {
            snapshotFlow { if (list.isScrollInProgress) null else list.detailAnchor() }
                .filterNotNull().collect(onAnchorChanged)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (pendingAnchor == null) list.detailAnchor()?.let(onAnchorChanged)
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("detail-quote-${quote.postId}"),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    DetailAction {
                        IconButton(shape = RectangleShape, onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                        }
                    }
                    androidx.compose.runtime.key(quote.postId) {
                        QuoteFavouriteButton(favourite, favouriteEnabled, favourite && awaitingSave, requestFavourite)
                    }
                }
                storageNotice()
            }
        },
        bottomBar = {
            if (showSteps) {
                QuoteSteps(detail, onPrevious, onNext)
            }
        },
    ) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "quote") {
                if (detail.favouriteFailure) {
                    ReaderNotice(stringResource(R.string.account_favourite_failure), onRetry = requestFavourite)
                }
                QuoteDetailCard(
                    quote,
                    imageActions = QuoteImageActions(
                        open = { index, bitmap, description ->
                            openedImage = OpenedQuoteImage(index, bitmap, description)
                        },
                        returnFocusTo = returnImageFocus,
                        finishFocusRestore = { returnImageFocus = null },
                    ),
                )
                quote.canonicalUrl?.let { link ->
                    OutlinedButton(shape = RectangleShape, 
                        modifier = Modifier.padding(top = 10.dp).heightIn(min = 48.dp),
                        onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, link.toUri()))
                            } catch (_: ActivityNotFoundException) {
                                scope.launch { snackbar.showSnackbar(linkError) }
                            }
                        },
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_external_link), null,
                            Modifier.padding(end = 8.dp).size(18.dp),
                        )
                        Text(stringResource(R.string.open_source))
                    }
                }
            }
            item(key = "heading") {
                DiscussionHeading(if (discussion is DiscussionState.Ready) rows.size else quote.commentCount)
            }
            when (discussion) {
                DiscussionState.Loading -> item(key = "notice") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        PixelSpinner(Modifier.size(24.dp))
                        Text(stringResource(R.string.discussion_loading))
                    }
                }
                is DiscussionState.Failed -> item(key = "notice") {
                    val message = if (discussion.problem == RequestProblem.Offline) {
                        R.string.discussion_unavailable
                    } else discussion.problem.messageId
                    ReaderNotice(stringResource(message), onRetry)
                }
                is DiscussionState.Ready -> {
                    if (rows.isEmpty()) item(key = "notice") {
                        ReaderNotice(stringResource(R.string.discussion_empty))
                    }
                    items(rows, key = { "comment-${it.comment.id}" }) { row -> CommentRow(row) }
                }
            }
        }
    }
    openedImage?.let { image ->
        val close = {
            returnImageFocus = image.index
            openedImage = null
        }
        // Keep the detail window and its accessibility nodes intact for screen-reader focus history.
        Dialog(
            onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val view = LocalView.current
            val light = !LocalReaderDarkTheme.current
            SideEffect {
                val window = (view.parent as DialogWindowProvider).window
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            QuoteImageViewer(image.bitmap, image.description, close)
        }
    }
}

@Composable
private fun DetailAction(content: @Composable () -> Unit) {
    val chrome = LocalReaderChrome.current
    Surface(
        Modifier.size(48.dp),
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, chrome.tileBorder),
        content = content,
    )
}

@Composable
private fun detailUsesStackedContent(): Boolean {
    val density = LocalDensity.current
    val width = LocalWindowInfo.current.containerSize.width
    val readingScale = LocalReadingPreferences.current.size.multiplier
    return with(density) { width.toDp() < 345.dp || fontScale * readingScale > 1.3f }
}

@Composable
internal fun QuoteSteps(detail: QuoteDetail, onPrevious: () -> Unit, onNext: () -> Unit) {
    if (!detail.hasPrevious && !detail.hasNext) return
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val numbered = detail.numbered
    val loading = numbered?.loading == true
    val offlineStep = numbered?.offline == true &&
        (detail.hasPrevious && numbered.previousNumber == null || detail.hasNext && numbered.nextNumber == null)
    val notice = when {
        numbered?.problem == RequestProblem.Offline && offlineStep -> null
        numbered?.problem == RequestProblem.Offline -> R.string.numbered_step_offline
        numbered?.problem != null -> numbered.problem.messageId
        numbered?.noNeighbour == true -> R.string.numbered_step_missing
        loading -> R.string.lookup_searching
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().heightIn(max = windowHeight * 0.4f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (notice != null) Text(stringResource(notice), style = MaterialTheme.typography.bodyMedium)
        val buttons: @Composable (Modifier) -> Unit = { modifier ->
            if (detail.hasPrevious) QuoteStep(
                R.string.previous_quote,
                detail.previousQuote?.displayTitle(),
                numbered?.previousNumber,
                numbered?.offline == true && numbered.previousNumber == null,
                !loading,
                onPrevious,
                modifier,
            )
            if (detail.hasNext) QuoteStep(
                R.string.next_quote,
                detail.nextQuote?.displayTitle(),
                numbered?.nextNumber,
                numbered?.offline == true && numbered.nextNumber == null,
                !loading,
                onNext,
                modifier,
            )
        }
        if (detailUsesStackedContent()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { buttons(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun QuoteStep(
    @StringRes label: Int,
    destination: String?,
    number: Long?,
    connectionRequired: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val caption = stringResource(label)
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 64.dp)
            .then(if (!enabled || connectionRequired) Modifier.dashedOutline(colors.outline) else Modifier),
        shape = RectangleShape,
        border = if (enabled && !connectionRequired) BorderStroke(1.dp, colors.outline) else null,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.surface, contentColor = colors.onSurface),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (number == null) caption else stringResource(R.string.numbered_step_label, caption, number))
            (destination ?: if (connectionRequired) stringResource(R.string.numbered_step_connection_required) else null)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DiscussionHeading(count: Int?) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.discussion_heading),
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 1.2.em).forReading(),
            )
            if (count != null) {
                Surface(shape = RectangleShape, color = colors.primary, contentColor = colors.onPrimary) {
                    Text(count.toString(), Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                }
            }
        }
        HorizontalDivider(thickness = 2.dp, color = colors.onBackground)
    }
}

private fun LazyListState.detailAnchor(): DetailAnchor? {
    val visible = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }
    return (visible?.key as? String)?.let { DetailAnchor(it, firstVisibleItemScrollOffset) }
}

private fun discussionIndex(key: String, rows: List<DiscussionRow>): Int? = when (key) {
    "quote" -> 0
    "heading" -> 1
    "notice" -> 2.takeIf { rows.isEmpty() }
    else -> rows.indexOfFirst { "comment-${it.comment.id}" == key }.takeIf { it >= 0 }?.plus(2)
}

@Composable
private fun CommentRow(row: DiscussionRow) {
    val narrow = detailUsesStackedContent()
    val maxIndent = 2
    val indent = row.depth.coerceAtMost(maxIndent)
    val rail = if (indent > 0) {
        Modifier.startRail(LocalReaderChrome.current.replyRail).padding(start = if (narrow) 7.dp else 10.dp)
    } else {
        Modifier
    }
    Column(
        Modifier.fillMaxWidth().padding(start = (indent * if (narrow) 8 else 18).dp).then(rail),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (indent == 0) HorizontalDivider(Modifier.padding(bottom = 6.dp))
        Text(row.comment.author, style = MaterialTheme.typography.labelLarge.forReading())
        Text(
            row.comment.publishedAt.format(readerDateFormat),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp).forReading(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (row.depth > maxIndent && row.parentAuthor != null) {
            Text(
                stringResource(R.string.discussion_reply_to, row.parentAuthor),
                style = MaterialTheme.typography.bodySmall.forReading(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ContentBlocks(row.comment.blocks, MaterialTheme.typography.bodyMedium.inReadingFont())
    }
}
