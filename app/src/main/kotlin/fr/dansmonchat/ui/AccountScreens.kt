package fr.dansmonchat.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.dansmonchat.R
import fr.dansmonchat.model.AccountPage
import fr.dansmonchat.model.Quote
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

@Composable
internal fun AccountScreen(
    favouritesCount: Int?,
    recentCount: Int?,
    favouritesFailed: Boolean,
    recentFailed: Boolean,
    latestRead: Quote?,
    onLatestRead: () -> Unit,
    onPageSelected: (AccountPage) -> Unit,
    restoreFocusTo: AccountPage?,
    onFocusRestored: () -> Unit,
) {
    val favouritesFocus = remember { FocusRequester() }
    val recentFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(restoreFocusTo, lifecycle) {
        val target = when (restoreFocusTo) {
            AccountPage.Favourites -> favouritesFocus
            AccountPage.Recent -> recentFocus
            AccountPage.Settings -> settingsFocus
            else -> return@LaunchedEffect
        }
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        target.requestFocus()
        onFocusRestored()
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
    ) {
        Text(
            stringResource(R.string.account_title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(vertical = 20.dp).semantics { heading() },
        )
        if (latestRead != null) {
            Text(
                stringResource(R.string.account_latest).uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp).semantics { heading() },
            )
            QuoteCard(latestRead, horizontalMargin = 0.dp, previewTurns = 3, resumeLabel = true, onClick = onLatestRead)
        }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 24.dp),
            shape = RectangleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
        ) {
            Column {
                AccountRow(R.string.account_favourites, R.drawable.ic_favourited, favouritesCount, favouritesFailed, Modifier.focusRequester(favouritesFocus)) {
                    onPageSelected(AccountPage.Favourites)
                }
                HorizontalDivider(Modifier.padding(start = 56.dp))
                AccountRow(R.string.account_recent, R.drawable.ic_history, recentCount, recentFailed, Modifier.focusRequester(recentFocus)) {
                    onPageSelected(AccountPage.Recent)
                }
                HorizontalDivider(Modifier.padding(start = 56.dp))
                AccountRow(R.string.settings_title, R.drawable.ic_settings, null, false, Modifier.focusRequester(settingsFocus)) {
                    onPageSelected(AccountPage.Settings)
                }
            }
        }
    }
}

@Composable
private fun AccountRow(label: Int, icon: Int, count: Int?, failed: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (failed) {
            val unavailable = stringResource(R.string.account_count_unavailable)
            Text("—", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = unavailable })
        }
        if (count != null) Text(count.toString(), modifier = Modifier.background(MaterialTheme.colorScheme.primary, RectangleShape).padding(horizontal = 10.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SavedQuotesScreen(
    page: AccountPage,
    list: ReadingListState,
    initialAnchor: FeedAnchor?,
    onAnchorChanged: (FeedAnchor) -> Unit,
    onQuoteClick: (Long, FeedAnchor?) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    storageNotice: @Composable () -> Unit,
) {
    val favourites = page == AccountPage.Favourites
    val quotes = list.quotes
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val shortWindow = maxHeight < 500.dp || (LocalDensity.current.fontScale >= 1.5f && maxHeight < 700.dp)
        val noticeLimit = maxHeight * .3f
        Column(Modifier.fillMaxSize()) {
            val title = if (favourites) R.string.account_favourites else R.string.account_recent
            if (shortWindow) {
                AccountPageHeader(title, onBack)
            } else Column(Modifier.padding(horizontal = 18.dp)) {
                IconButton(shape = RectangleShape, onClick = onBack, modifier = Modifier.background(MaterialTheme.colorScheme.surface, RectangleShape)
                    .border(1.dp, LocalReaderChrome.current.tileBorder, RectangleShape)) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                }
                Text(stringResource(title), style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.padding(top = 12.dp, bottom = 14.dp).semantics { heading() })
            }
            Column(Modifier.heightIn(max = noticeLimit).verticalScroll(rememberScrollState())) {
                storageNotice()
                if (list.failed) ReaderNotice(stringResource(R.string.account_lists_unavailable), onRetry)
            }
            when {
                quotes == null && !list.failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PixelSpinner(Modifier.size(24.dp))
                        Text(stringResource(R.string.saved_loading))
                    }
                }
                quotes == null -> Unit
                quotes.isEmpty() && !list.failed -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        PixelCat(Modifier.size(width = 96.dp, height = 82.dp))
                        Text(stringResource(if (favourites) R.string.account_favourites_empty else R.string.account_recent_empty),
                            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> SavedQuoteCards(quotes, initialAnchor, onAnchorChanged, onQuoteClick)
            }
        }
    }
}

@Composable
internal fun AccountPageHeader(@StringRes title: Int, onBack: () -> Unit, backEnabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(shape = RectangleShape, onClick = onBack, enabled = backEnabled,
            modifier = Modifier.background(MaterialTheme.colorScheme.surface).border(1.dp, LocalReaderChrome.current.tileBorder)) {
            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
        }
        Text(
            stringResource(title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun SavedQuoteCards(
    quotes: List<Quote>,
    initialAnchor: FeedAnchor?,
    onAnchorChanged: (FeedAnchor) -> Unit,
    onQuoteClick: (Long, FeedAnchor?) -> Unit,
) {
    val restoredIndex = quotes.indexOfFirst { it.postId == initialAnchor?.quoteId }
    val list = remember { LazyListState(restoredIndex.coerceAtLeast(0)) }
    var pendingAnchor by remember(list) {
        mutableStateOf(initialAnchor?.takeIf { restoredIndex >= 0 && it.scrollOffset > 0 })
    }
    val saveAnchor by rememberUpdatedState(onAnchorChanged)
    LaunchedEffect(list) {
        pendingAnchor?.let { anchor ->
            list.restoreReadingAnchor(restoredIndex, anchor.quoteId, anchor.scrollOffset)
            pendingAnchor = null
        }
        snapshotFlow { if (list.isScrollInProgress) null else list.savedListAnchor() }
            .filterNotNull()
            .collect { saveAnchor(it) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (pendingAnchor == null) list.savedListAnchor()?.let(saveAnchor)
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().testTag("saved-quotes")) {
        items(quotes, key = Quote::postId) { quote ->
            QuoteCard(quote, modifier = Modifier.testTag("saved-quote-${quote.postId}")) {
                onQuoteClick(quote.postId, pendingAnchor ?: list.savedListAnchor())
            }
        }
    }
}

private fun LazyListState.savedListAnchor(): FeedAnchor? {
    val id = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.key as? Long
    return id?.let { FeedAnchor(it, firstVisibleItemScrollOffset) }
}

@Composable
internal fun QuoteFavouriteButton(saved: Boolean, enabled: Boolean, burst: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        FavouriteBurst(burst)
        Surface(Modifier.size(48.dp), shape = RectangleShape, color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder)) {
            IconToggleButton(shape = RectangleShape, checked = saved, enabled = enabled, onCheckedChange = { onClick() }) {
                Icon(
                    painterResource(if (saved) R.drawable.ic_favourited else R.drawable.ic_favourite),
                    contentDescription = stringResource(if (saved) R.string.account_remove_favourite else R.string.account_add_favourite),
                    tint = if (saved && enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
        }
    }
}
