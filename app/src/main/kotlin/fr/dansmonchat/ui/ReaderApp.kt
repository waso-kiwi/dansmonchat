package fr.dansmonchat.ui

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import fr.dansmonchat.R
import fr.dansmonchat.data.FeedKind
import fr.dansmonchat.data.QuotePage
import fr.dansmonchat.data.RequestProblem
import fr.dansmonchat.model.AccountPage
import fr.dansmonchat.model.Quote
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val ReaderTabSideMargin = 12.dp
private val ReaderTabHeight = 60.dp
private val ReaderTabInnerPadding = 6.dp
private val ReaderTabGap = 8.dp
private val FeedActionSize = 48.dp
private val FeedHeaderHeight = 68.dp
private const val RefreshFailureKey = "refresh-failure"

@Composable
internal fun ReaderApp(reader: ReaderViewModel, onDarkThemeChanged: (Boolean) -> Unit) {
    val state by reader.state.collectAsStateWithLifecycle()
    DansMonChatTheme(state.preferences) {
        val dark = LocalReaderDarkTheme.current
        SideEffect { onDarkThemeChanged(dark) }
        ReaderNavigation(reader, state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderNavigation(reader: ReaderViewModel, state: ReaderState) {
    val readingSaveFailed by reader.readingSaveFailed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(state.offlineOpenMessage) {
        if (state.offlineOpenMessage > 0) {
            reader.offlineOpenMessageShown()
            Toast.makeText(context, R.string.offline_reading, Toast.LENGTH_SHORT).show()
        }
    }
    val storageNotice: @Composable () -> Unit = {
        if (readingSaveFailed) ReaderNotice(stringResource(R.string.reading_save_failed), reader::retryReadingSave)
        if (state.cacheCleanupFailed) {
            ReaderNotice(stringResource(R.string.data_cache_cleanup_failed), reader::retryCacheCleanup)
        }
    }
    val navigation = rememberNavController()
    val savedList = state.accountPage?.takeIf { it == AccountPage.Favourites || it == AccountPage.Recent }
    val accountRoute = state.accountPage.destination()
    val accountParent = when (state.accountPage) {
        AccountPage.Data, AccountPage.About -> "parametres"
        else -> accountRoute
    }
    val detailOpen = state.detail != null
    LaunchedEffect(navigation, state.localReady) {
        if (!state.localReady) return@LaunchedEffect
        var previous = navigation.currentDestination?.route
        navigation.currentBackStackEntryFlow.collect { entry ->
            val route = entry.destination.route
            if (previous == "citation" && route != "citation") reader.closeDetail()
            val activeAccountRoute = reader.state.value.accountPage.destination()
            if (previous != null && previous == activeAccountRoute &&
                (route == "aleatoire" || (route == "parametres" && previous != route))
            ) {
                reader.closeAccountPage()
            }
            previous = route
        }
    }
    LaunchedEffect(navigation, state.localReady, accountRoute, detailOpen, state.dataControls.working) {
        if (!state.localReady) return@LaunchedEffect
        if (!detailOpen && navigation.currentDestination?.route == "citation") navigation.popBackStack()
        val child = navigation.currentDestination?.route
        if ((child == "donnees" || child == "a-propos") && child != accountRoute) {
            navigation.popBackStack()
        }
        val parent = navigation.currentDestination?.route
        if ((parent == "lectures" || parent == "parametres") && parent != accountParent) {
            navigation.popBackStack()
        }
        if (accountParent != null && navigation.currentDestination?.route == "aleatoire") {
            navigation.navigate(accountParent) { launchSingleTop = true }
        }
        if (accountRoute != null && accountRoute != accountParent &&
            navigation.currentDestination?.route == accountParent
        ) {
            navigation.navigate(accountRoute) { launchSingleTop = true }
        }
        if (detailOpen && navigation.currentDestination?.route != "citation") {
            navigation.navigate("citation") { launchSingleTop = true }
        }
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        NavHost(navigation, startDestination = "aleatoire", modifier = Modifier.fillMaxSize()) {
            composable("aleatoire") {
                val kind = state.activeFeed
                val feed = state.feed
                val feedPositions = rememberSaveableStateHolder()
                val density = LocalDensity.current
                val bottomInset = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
                val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
                val spaceAboveKeyboard = windowHeight - bottomInset - statusBarHeight()
                val hideChromeForSearch = state.lookupSelected && WindowInsets.ime.getBottom(density) > 0 &&
                    spaceAboveKeyboard < 200.dp
                val noticeMaxHeight = ((windowHeight - bottomInset).coerceAtLeast(0.dp)) * .4f
                var chromeHeightPx by remember { mutableIntStateOf(0) }
                val bottomClearance = bottomInset + if (chromeHeightPx > 0) {
                    with(density) { chromeHeightPx.toDp() }
                } else {
                    ReaderTabHeight + (ReaderTabInnerPadding + ReaderTabGap) * 2
                }
                val feedVisible = !state.lookupSelected && state.accountPage == null
                val hasQuotes = feed.page?.quotes?.isNotEmpty() == true
                val refreshFailure = feed.feedFailure?.takeIf {
                    feedVisible && hasQuotes && feed.retryOperation == FeedOperation.Refresh
                }
                var inlineRefreshFailureVisible by remember(kind, feed.page?.revision, refreshFailure) {
                    mutableStateOf<Boolean?>(null)
                }
                val downloadFailed = feedVisible && kind == FeedKind.Random && state.offlineActionFailed
                Box(Modifier.fillMaxSize().windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                )) {
                    val contentPadding = when {
                        hideChromeForSearch -> bottomInset
                        feedVisible && hasQuotes -> 0.dp
                        else -> bottomClearance
                    }
                    Box(Modifier.matchParentSize().padding(bottom = contentPadding)) {
                        val page = feed.page
                        val failure = feed.feedFailure
                        when {
                            state.accountPage != null -> AccountScreen(
                                favouritesCount = state.favourites.quotes?.takeUnless { state.favourites.failed }?.size,
                                recentCount = state.recentReads.quotes?.takeUnless { state.recentReads.failed }?.size,
                                favouritesFailed = state.favourites.failed,
                                recentFailed = state.recentReads.failed,
                                latestRead = state.recentReads.quotes?.firstOrNull(),
                                onLatestRead = { state.recentReads.quotes?.firstOrNull()?.let { reader.openSavedQuote(it.postId) } },
                                onPageSelected = reader::openAccountPage,
                                restoreFocusTo = state.accountReturnFocus,
                                onFocusRestored = reader::accountFocusRestored,
                            )
                            state.lookupSelected -> {
                                val suggestions = remember(state.feeds) { state.lookupSuggestions() }
                                LookupScreen(
                                    input = state.lookupInput,
                                    state = state.lookup,
                                    onInputChanged = reader::changeLookupInput,
                                    onSubmit = reader::submitLookup,
                                    onNearby = reader::openNearby,
                                    onFound = reader::openFoundQuote,
                                    fieldAtTop = state.lookupSubmitted,
                                    featuredSuggestion = suggestions.featured,
                                    suggestions = suggestions.compact,
                                    onSuggestion = reader::openSuggestion,
                                )
                            }
                            page != null && hasQuotes -> feedPositions.SaveableStateProvider(kind.name) {
                                key(page.revision) {
                                    QuoteFeed(
                                        kind = kind,
                                        page = page,
                                        working = feed.working,
                                        failure = failure,
                                        retryOperation = feed.retryOperation,
                                        bottomClearance = bottomClearance,
                                        initialAnchor = reader.feedAnchor(kind, page.revision),
                                        onAnchorChanged = { reader.saveFeedAnchor(kind, page.revision, it) },
                                        onReadingInteraction = reader::leaveOfflineWaitContext,
                                        onNextPage = { reader.loadNextPage(kind) },
                                        onRefresh = reader::refresh,
                                        onRetry = reader::retryFeed,
                                        inlineRefreshRetry = inlineRefreshFailureVisible == true,
                                        onRefreshFailureVisibility = { inlineRefreshFailureVisible = it },
                                        onQuoteClick = { quoteId, anchor -> reader.openQuote(quoteId, anchor) },
                                        readyBatch = state.offline.readyId,
                                        readyAt = state.offline.readyAt,
                                        onDownload = reader::startOfflineDownload,
                                        onReplay = reader::openReadyBatch,
                                    )
                                }
                            }
                            else -> Column(Modifier.fillMaxSize().padding(top = statusBarHeight())) {
                                FeedHeader(
                                    kind = kind,
                                    refreshEnabled = state.localReady && feed.working == null,
                                    onRefresh = reader::refresh,
                                    onDownload = reader::startOfflineDownload,
                                    onReplay = reader::openReadyBatch,
                                    canReplay = state.offline.readyId != null,
                                    readyAt = state.offline.readyAt,
                                )
                                val emptyRefreshState = rememberPullToRefreshState()
                                PullToRefreshBox(
                                    state = emptyRefreshState,
                                    isRefreshing = feed.working == FeedOperation.Refresh,
                                    onRefresh = reader::refresh,
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    indicator = {
                                        if (feed.working != FeedOperation.Refresh && emptyRefreshState.distanceFraction > 0f) {
                                            Surface(modifier = Modifier.align(Alignment.TopCenter), color = MaterialTheme.colorScheme.surface) {
                                                PixelSpinner(Modifier.padding(8.dp).size(16.dp))
                                            }
                                        }
                                    },
                                ) {
                                    if (failure == null && (page == null || feed.working != null)) {
                                        FeedSkeleton()
                                    } else {
                                        EmptyFeed(failure, onRetry = if (failure == null) reader::refresh else reader::retryFeed)
                                    }
                                }
                            }
                        }
                    }
                    if (!hideChromeForSearch) Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                            .onSizeChanged { chromeHeightPx = it.height },
                    ) {
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = noticeMaxHeight)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            if (refreshFailure != null && inlineRefreshFailureVisible == false) {
                                RefreshFailureNotice(refreshFailure, Modifier.testTag("feed-refresh-failure"), onRetry = reader::retryFeed)
                            }
                            if (downloadFailed) ReaderNotice(stringResource(R.string.offline_failed), reader::retryOfflineDownload)
                            if (feedVisible && kind == FeedKind.Random && state.offlineAcknowledgementFailedId != null) {
                                ReaderNotice(stringResource(R.string.offline_acknowledgement_failed), reader::retryReadyAcknowledgement)
                            }
                            storageNotice()
                            if (kind == FeedKind.Random && feedVisible) {
                                OfflineDownloadControls(
                                    status = state.offline,
                                    showingBatch = feed.page?.offlineBatchId,
                                    onRetry = reader::retryOfflineDownload,
                                    onAllowMetered = reader::allowMeteredDownload,
                                    onOpenReady = reader::openReadyBatch,
                                    onDismissReady = reader::dismissReadyBatch,
                                    onOpenPartial = reader::openPartialBatch,
                                    onManageStorage = reader::openOfflineStorage,
                                )
                            }
                        }
                        ReaderTabs(
                            kind.takeIf { feedVisible },
                            state.lookupSelected,
                            state.accountPage != null,
                            reader::selectFeed,
                            reader::selectLookup,
                            reader::selectAccount,
                        )
                    }
                }
            }
            composable("lectures") {
                if (savedList != null) {
                    key(savedList, detailOpen) {
                        SavedQuotesScreen(
                            page = savedList,
                            list = state.readingList(savedList),
                            initialAnchor = reader.readingListAnchor(savedList),
                            onAnchorChanged = { reader.saveReadingListAnchor(savedList, it) },
                            onQuoteClick = reader::openSavedQuote,
                            onBack = { navigation.popBackStack() },
                            onRetry = { reader.observeReadingList(savedList) },
                            storageNotice = storageNotice,
                        )
                    }
                }
            }
            composable("parametres") {
                ReadingSettingsScreen(
                    preferences = state.preferences,
                    offline = state.offline,
                    onTheme = reader::setReadingTheme,
                    onSize = reader::setReadingSize,
                    onSpacing = reader::setReadingSpacing,
                    onOpenData = { reader.openAccountPage(AccountPage.Data) },
                    onOpenAbout = { reader.openAccountPage(AccountPage.About) },
                    onBack = { navigation.popBackStack() },
                    storageNotice = storageNotice,
                )
            }
            composable("donnees") {
                LaunchedEffect(state.accountPage) {
                    if (state.accountPage == AccountPage.Data) reader.refreshDataUsage()
                }
                DataControlsScreen(
                    state = state.dataControls,
                    offline = state.offline,
                    recentCount = state.recentReads.quotes?.takeUnless { state.recentReads.failed }?.size,
                    favouritesCount = state.favourites.quotes?.takeUnless { state.favourites.failed }?.size,
                    onRefreshUsage = reader::refreshDataUsage,
                    onConfirm = reader::confirmDataAction,
                    onBack = {
                        if (!reader.state.value.dataControls.working) navigation.popBackStack()
                    },
                    storageNotice = storageNotice,
                )
            }
            composable("a-propos") {
                AboutScreen(onBack = { navigation.popBackStack() })
            }
            composable("citation") {
                val detail = state.detail
                if (detail != null) {
                    key(detail.quote.postId) {
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                            QuoteDetailScreen(
                                detail = detail,
                                initialAnchor = reader.detailAnchor(detail.quote.postId),
                                onAnchorChanged = { reader.saveDetailAnchor(detail.quote.postId, it) },
                                onRetry = reader::retryDiscussion,
                                onBack = { navigation.popBackStack() },
                                onPrevious = reader::previousQuote,
                                onNext = reader::nextQuote,
                                showSteps = state.accountPage == null || state.accountPage == AccountPage.Recent,
                                favourite = state.favourites.quotes.orEmpty().any { it.postId == detail.quote.postId },
                                favouriteEnabled = state.favourites.quotes != null && !state.favouritePending && !state.favourites.failed,
                                onFavourite = reader::toggleFavourite,
                                storageNotice = storageNotice,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun AccountPage?.destination(): String? = when (this) {
    AccountPage.Favourites, AccountPage.Recent -> "lectures"
    AccountPage.Settings -> "parametres"
    AccountPage.Data -> "donnees"
    AccountPage.About -> "a-propos"
    AccountPage.Home, null -> null
}

@Composable
private fun ReaderTabs(
    selected: FeedKind?,
    lookupSelected: Boolean,
    accountSelected: Boolean,
    onSelect: (FeedKind) -> Unit,
    onLookup: () -> Unit,
    onAccount: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val chrome = LocalReaderChrome.current
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ReaderTabSideMargin, vertical = ReaderTabGap)
            .testTag("reader-tabs"),
        shape = RectangleShape,
        color = chrome.glass,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, chrome.glassOutline),
    ) {
        BoxWithConstraints(Modifier.padding(ReaderTabInnerPadding)) {
            val compact = LocalDensity.current.fontScale > 1.2f || maxWidth < 304.dp
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                fun tabWidth(selected: Boolean) = when {
                    !compact -> Modifier.weight(1f)
                    selected -> Modifier.weight(1f)
                    else -> Modifier.width(48.dp)
                }
                FeedKind.entries.forEach { feed ->
                    val selectedFeed = selected == feed
                    ReaderTab(
                        selectedFeed, stringResource(feed.titleId),
                        if (feed == FeedKind.Random) R.drawable.ic_shuffle else R.drawable.ic_latest,
                        compact = compact, modifier = tabWidth(selectedFeed),
                        onClick = { onSelect(feed) },
                    )
                }
                ReaderTab(
                    lookupSelected, stringResource(R.string.lookup_title), R.drawable.ic_search,
                    compact = compact, modifier = tabWidth(lookupSelected), onClick = onLookup,
                )
                ReaderTab(
                    accountSelected, stringResource(R.string.account_title), R.drawable.ic_account,
                    compact = compact, modifier = tabWidth(accountSelected), onClick = onAccount,
                )
            }
        }
    }
}

@Composable
private fun ReaderTab(
    selected: Boolean,
    name: String,
    @DrawableRes icon: Int,
    compact: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.onPrimary else colors.onSurfaceVariant
    Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.heightIn(min = ReaderTabHeight).semantics { contentDescription = name },
    ) {
        if (compact && selected) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .background(colors.primary, RectangleShape).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
                Text(
                    name,
                    modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics {},
                    color = tint,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                Box(
                    modifier = Modifier.size(56.dp, 32.dp).background(
                        if (selected) colors.primary else Color.Transparent,
                        RectangleShape,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
                }
                if (!compact) {
                    Text(
                        name,
                        modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderBubble(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RectangleShape,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
        content = content,
    )
}

@Composable
private fun FeedAction(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ReaderBubble(Modifier.size(FeedActionSize)) {
        IconButton(shape = RectangleShape, onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxSize()) {
            Icon(painterResource(icon), stringResource(label), Modifier.size(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuoteFeed(
    kind: FeedKind,
    page: QuotePage,
    working: FeedOperation?,
    failure: RequestProblem?,
    retryOperation: FeedOperation,
    bottomClearance: Dp,
    initialAnchor: FeedAnchor?,
    onAnchorChanged: (FeedAnchor) -> Unit,
    onReadingInteraction: () -> Unit,
    onNextPage: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    inlineRefreshRetry: Boolean,
    onRefreshFailureVisibility: (Boolean) -> Unit,
    onQuoteClick: (Long, FeedAnchor) -> Unit,
    readyBatch: Long?,
    readyAt: Long?,
    onDownload: () -> Unit,
    onReplay: () -> Unit,
) {
    val refreshFailure = failure?.takeIf { retryOperation == FeedOperation.Refresh }
    val firstQuoteIndex = if (refreshFailure == null) 0 else 1
    val restoredIndex = page.quotes.indexOfFirst { it.postId == initialAnchor?.quoteId }
        .takeIf { it >= 0 }?.plus(firstQuoteIndex)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = restoredIndex ?: 0)
    var pendingAnchor by remember(list) {
        mutableStateOf(initialAnchor?.takeIf { restoredIndex != null && it.scrollOffset > 0 })
    }
    val saveAnchor by rememberUpdatedState(onAnchorChanged)
    val reportRefreshFailureVisibility by rememberUpdatedState(onRefreshFailureVisibility)
    val inlineRefreshFailureVisible by remember(list) {
        derivedStateOf { list.isRefreshFailureInView() }
    }
    SideEffect {
        // Preserve the quote key when the list is scrolled and reveal the inserted notice at its start.
        if (refreshFailure != null && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 &&
            list.layoutInfo.visibleItemsInfo.any { it.index == 0 && it.key is Long }
        ) {
            list.requestScrollToItem(0)
        }
    }
    LaunchedEffect(list, refreshFailure, inlineRefreshFailureVisible) {
        if (refreshFailure != null) reportRefreshFailureVisibility(inlineRefreshFailureVisible)
    }
    DisposableEffect(list) {
        onDispose { if (pendingAnchor == null) list.anchorIn()?.let(saveAnchor) }
    }
    LaunchedEffect(list, page.quotes, firstQuoteIndex) {
        pendingAnchor?.let { anchor ->
            if (restoredIndex != null) list.restoreReadingAnchor(restoredIndex, anchor.quoteId, anchor.scrollOffset)
            pendingAnchor = null
        }
        snapshotFlow { if (list.isScrollInProgress) null else list.anchorIn() }
            .filterNotNull().collect(onAnchorChanged)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (pendingAnchor == null) list.anchorIn()?.let(onAnchorChanged)
    }
    LaunchedEffect(list, page.quotes.size, page.hasMore, working, failure) {
        if (page.hasMore && working == null && failure == null) {
            snapshotFlow { if (pendingAnchor == null) list.layoutInfo.visibleItemsInfo.lastOrNull()?.index else null }
                .filterNotNull()
                .collect { index ->
                    if (index >= page.quotes.size - 3) onNextPage()
                }
        }
    }

    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val topInset = statusBarHeight()
    val navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val protection = MaterialTheme.colorScheme.background
    val showingReadyBatch = page.offlineBatchId != null && page.offlineBatchId == readyBatch
    val readingScroll = remember(kind, onReadingInteraction) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (kind == FeedKind.Random && source == NestedScrollSource.UserInput && available.y != 0f) {
                    onReadingInteraction()
                }
                return Offset.Zero
            }
        }
    }
    val scrollToTop: () -> Unit = {
        if (kind == FeedKind.Random) onReadingInteraction()
        scope.launch {
            if (page.quotes.isNotEmpty()) list.scrollToItem(0)
            scrollBehavior.state.heightOffset = 0f
        }
    }
    val refreshState = rememberPullToRefreshState()
    var visibleBarHeight by remember { mutableStateOf(FeedHeaderHeight) }
    Box(Modifier.fillMaxSize().nestedScroll(readingScroll).nestedScroll(scrollBehavior.nestedScrollConnection)) {
        PullToRefreshBox(
            isRefreshing = working == FeedOperation.Refresh,
            onRefresh = onRefresh,
            state = refreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                val indicatorModifier = Modifier.align(Alignment.TopCenter).padding(top = topInset + visibleBarHeight)
                if (working == FeedOperation.Refresh) {
                    FeedRefreshing(indicatorModifier.testTag("feed-refreshing"))
                } else {
                    if (refreshState.distanceFraction > 0f) {
                        Surface(modifier = indicatorModifier, color = MaterialTheme.colorScheme.surface) {
                            PixelSpinner(Modifier.padding(8.dp).size(16.dp))
                        }
                    }
                }
            },
        ) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(top = topInset + visibleBarHeight, bottom = bottomClearance),
                modifier = Modifier.fillMaxSize().testTag("feed").feedEdgeBlur(topInset, navigationInset, protection),
            ) {
                if (refreshFailure != null) {
                    item(key = RefreshFailureKey) {
                        val modifier = if (inlineRefreshRetry) {
                            Modifier.testTag("feed-refresh-failure")
                        } else Modifier
                        RefreshFailureNotice(
                            refreshFailure, modifier, retryVisible = inlineRefreshRetry, onRetry = onRetry,
                        )
                    }
                }
                items(page.quotes, key = Quote::postId) { quote ->
                    QuoteCard(quote, modifier = Modifier.testTag("feed-quote-${quote.postId}")) {
                        val anchor = list.anchorIn() ?: FeedAnchor(quote.postId, 0)
                        onQuoteClick(quote.postId, anchor)
                    }
                }
                if (showingReadyBatch) {
                    item(key = "offline-end") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(stringResource(R.string.offline_end), style = MaterialTheme.typography.titleSmall)
                            TextButton(shape = RectangleShape, onClick = scrollToTop) {
                                Text(stringResource(R.string.offline_replay))
                            }
                        }
                    }
                }
                if (working == FeedOperation.Append) {
                    item(key = "append-status") { FeedAppendProgress() }
                }
                if (failure != null && retryOperation == FeedOperation.Append) {
                    item(key = "append-status") { AppendFailureNotice(failure, onRetry) }
                }
            }
        }
        FeedHeader(
            kind = kind,
            refreshEnabled = working == null,
            onRefresh = onRefresh,
            onDownload = onDownload,
            onReplay = if (showingReadyBatch) scrollToTop else onReplay,
            canReplay = readyBatch != null,
            readyAt = readyAt,
            showingOffline = page.offlineBatchId != null,
            onTop = scrollToTop.takeIf { page.hasMore || page.offlineBatchId == null },
            scrollBehavior = scrollBehavior,
            modifier = Modifier.padding(top = topInset)
                .onSizeChanged { visibleBarHeight = with(density) { it.height.toDp() } }
                .clipToBounds(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedHeader(
    kind: FeedKind,
    refreshEnabled: Boolean,
    onRefresh: () -> Unit,
    onDownload: () -> Unit,
    onReplay: () -> Unit,
    canReplay: Boolean,
    readyAt: Long?,
    modifier: Modifier = Modifier,
    showingOffline: Boolean = false,
    onTop: (() -> Unit)? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val colors = MaterialTheme.colorScheme
    val title = stringResource(kind.titleId)
    val titleStyle = MaterialTheme.typography.headlineMedium.copy(lineHeight = 1.15.em)
    val density = LocalDensity.current
    // Reserve space for the app-bar insets, mark, both actions and the optional offline icon.
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val titleWidth = (windowWidth - if (showingOffline) 214.dp else 188.dp).coerceAtLeast(24.dp)
    val titleLayout = rememberTextMeasurer().measure(
        text = title,
        style = titleStyle,
        constraints = Constraints(maxWidth = with(density) { titleWidth.roundToPx() }),
    )
    val headerHeight = maxOf(FeedHeaderHeight, with(density) { titleLayout.size.height.toDp() } + 16.dp)
    TopAppBar(
        modifier = modifier.padding(end = 12.dp),
        title = {
            val offlineLabel = stringResource(R.string.offline_title_accessibility)
            val titleSemantics = if (showingOffline) Modifier.clearAndSetSemantics {
                contentDescription = offlineLabel
                heading()
            } else Modifier
            Row(titleSemantics, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_reader_mark),
                    contentDescription = null,
                    modifier = Modifier.size(26.dp, 16.dp),
                    tint = colors.primary,
                )
                Text(
                    title,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    style = titleStyle,
                )
                if (showingOffline) {
                    Icon(painterResource(R.drawable.ic_offline_pin), null, Modifier.size(18.dp), tint = colors.primary)
                }
            }
        },
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FeedAction(
                    R.drawable.ic_refresh,
                    if (kind == FeedKind.Random) R.string.refresh_feed else R.string.refresh_latest,
                    enabled = refreshEnabled,
                    onClick = onRefresh,
                )
                if (kind == FeedKind.Random || onTop != null) {
                    FeedOptions(kind, onTop, onDownload, onReplay, canReplay, readyAt)
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
        expandedHeight = headerHeight,
        windowInsets = WindowInsets(0, 0, 0, 0),
        scrollBehavior = scrollBehavior,
    )
}

@Composable
private fun statusBarHeight(): Dp {
    val density = LocalDensity.current
    return with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
}

@Composable
private fun FeedOptions(
    kind: FeedKind,
    onTop: (() -> Unit)?,
    onDownload: () -> Unit,
    onReplay: () -> Unit,
    canReplay: Boolean,
    readyAt: Long?,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FeedAction(R.drawable.ic_more, R.string.more_options) { open = true }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RectangleShape,
            shadowElevation = 0.dp,
            containerColor = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
        ) {
            if (kind == FeedKind.Random) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.offline_download)) },
                    modifier = Modifier.heightIn(min = 52.dp),
                    leadingIcon = { Icon(painterResource(R.drawable.ic_download), contentDescription = null) },
                    onClick = {
                        open = false
                        onDownload()
                    },
                )
                if (canReplay) {
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(R.string.offline_replay))
                                if (readyAt != null) {
                                    val timeZone = ZoneId.systemDefault()
                                    val date = remember(readyAt, timeZone) {
                                        DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)
                                            .format(Instant.ofEpochSecond(readyAt).atZone(timeZone))
                                    }
                                    Text(stringResource(R.string.offline_replay_date, date), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        modifier = Modifier.heightIn(min = 52.dp),
                        leadingIcon = { Icon(painterResource(R.drawable.ic_replay), contentDescription = null) },
                        onClick = {
                            open = false
                            onReplay()
                        },
                    )
                }
            }
            if (onTop != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.feed_top)) },
                    modifier = Modifier.heightIn(min = 52.dp),
                    leadingIcon = { Icon(painterResource(R.drawable.ic_feed_top), contentDescription = null) },
                    onClick = {
                        open = false
                        onTop()
                    },
                )
            }
        }
    }
}

@get:StringRes
private val FeedKind.titleId: Int
    get() = if (this == FeedKind.Random) R.string.random_feed else R.string.latest_feed

private fun LazyListState.anchorIn(): FeedAnchor? {
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index >= firstVisibleItemIndex && it.key is Long }
        ?: return null
    val offset = if (item.index == firstVisibleItemIndex) firstVisibleItemScrollOffset else 0
    return FeedAnchor(item.key as Long, offset)
}

private fun LazyListState.isRefreshFailureInView(): Boolean {
    val layout = layoutInfo
    val notice = layout.visibleItemsInfo.firstOrNull { it.key == RefreshFailureKey } ?: return false
    return notice.offset >= 0 && notice.offset + notice.size <= layout.viewportEndOffset - layout.afterContentPadding
}

internal val RequestProblem.messageId: Int
    get() = when (this) {
        RequestProblem.Offline -> R.string.reading_offline
        RequestProblem.RateLimited -> R.string.reading_rate_limited
        RequestProblem.Incomplete -> R.string.reading_incomplete
        RequestProblem.Service -> R.string.reading_service_error
    }

@Composable
internal fun ReaderNotice(message: String, onRetry: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val chrome = LocalReaderChrome.current
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RectangleShape,
        color = if (onRetry != null) chrome.warning else colors.surface,
        contentColor = if (onRetry != null) chrome.onWarning else colors.onSurfaceVariant,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) {
                TextButton(shape = RectangleShape, onClick = onRetry) {
                    Text(stringResource(R.string.retry), color = chrome.onWarning)
                }
            }
        }
    }
}
