package fr.dansmonchat.ui

import android.database.sqlite.SQLiteException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.dansmonchat.data.FeedKind
import fr.dansmonchat.data.FeedPosition
import fr.dansmonchat.data.LookupResult
import fr.dansmonchat.data.NumberDirection
import fr.dansmonchat.data.OfflineDownloads
import fr.dansmonchat.data.QuotePage
import fr.dansmonchat.data.QuoteImageCache
import fr.dansmonchat.data.ReaderRepository
import fr.dansmonchat.data.ReaderRequestException
import fr.dansmonchat.data.ReadingPositionWriter
import fr.dansmonchat.data.ReadingRecord
import fr.dansmonchat.data.RequestProblem
import fr.dansmonchat.data.encodeIds
import fr.dansmonchat.data.parseQuoteReference
import fr.dansmonchat.model.AccountPage
import fr.dansmonchat.model.DataAction
import fr.dansmonchat.model.DataControlsState
import fr.dansmonchat.model.DiscussionRow
import fr.dansmonchat.model.ContentBlock
import fr.dansmonchat.model.OfflineStatus
import fr.dansmonchat.model.Quote
import fr.dansmonchat.model.ReadingPreferences
import fr.dansmonchat.model.ReadingSize
import fr.dansmonchat.model.ReadingSpacing
import fr.dansmonchat.model.ReadingTheme
import java.io.IOException
import java.time.DateTimeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException

internal enum class FeedOperation { Refresh, Append }

internal data class ReadingListState(val quotes: List<Quote>? = null, val failed: Boolean = false)

internal data class ReaderState(
    val localReady: Boolean = false,
    val activeFeed: FeedKind = FeedKind.Random,
    val feeds: Map<FeedKind, FeedState> = emptyMap(),
    val detail: QuoteDetail? = null,
    val lookupSelected: Boolean = false,
    val lookupInput: String = "",
    val lookupSubmitted: Boolean = false,
    val lookup: LookupState = LookupState.Idle,
    val accountPage: AccountPage? = null,
    val accountReturnFocus: AccountPage? = null,
    val favourites: ReadingListState = ReadingListState(),
    val recentReads: ReadingListState = ReadingListState(),
    val favouritePending: Boolean = false,
    val preferences: ReadingPreferences = ReadingPreferences(),
    val dataControls: DataControlsState = DataControlsState(),
    val offline: OfflineStatus = OfflineStatus(),
    val offlineActionFailed: Boolean = false,
    val offlineAcknowledgementFailedId: Long? = null,
    val offlineOpenMessage: Int = 0,
    val cacheCleanupFailed: Boolean = false,
) {
    val feed: FeedState get() = feeds[activeFeed] ?: FeedState()

    fun withFeed(kind: FeedKind, update: (FeedState) -> FeedState): ReaderState =
        copy(feeds = feeds + (kind to update(feeds[kind] ?: FeedState())))

    fun readingList(page: AccountPage): ReadingListState = when (page) {
        AccountPage.Favourites -> favourites
        AccountPage.Recent -> recentReads
        else -> error("Expected a saved reading list")
    }

    fun withReadingList(page: AccountPage, list: ReadingListState): ReaderState = when (page) {
        AccountPage.Favourites -> copy(favourites = list)
        AccountPage.Recent -> copy(recentReads = list)
        else -> error("Expected a saved reading list")
    }
}

internal data class LookupSuggestions(val featured: Quote?, val compact: List<Quote>)

internal fun ReaderState.lookupSuggestions(): LookupSuggestions {
    val random = feeds[FeedKind.Random]?.page?.quotes.orEmpty()
    val latest = feeds[FeedKind.Latest]?.page?.quotes.orEmpty()
    val saved = (random + latest).distinctBy(Quote::postId)
    val featured = saved.firstOrNull { quote ->
        val text = quote.blocks.filterIsInstance<ContentBlock.Text>()
        if (text.size != quote.blocks.size) {
            false
        } else {
            val transcript = text.joinToString("\n", transform = ContentBlock.Text::value).trim()
            transcript.length in 1..160 && transcript.count { it == '\n' } <= 2
        }
    }
    val compact = (latest + saved).asSequence()
        .distinctBy(Quote::postId)
        .filterNot { it.postId == featured?.postId }
        .take(if (featured == null) 3 else 2)
        .toList()
    return LookupSuggestions(featured, compact)
}

internal data class FeedState(
    val page: QuotePage? = null,
    val working: FeedOperation? = null,
    val feedFailure: RequestProblem? = null,
    val retryOperation: FeedOperation = FeedOperation.Refresh,
)

internal data class QuoteDetail(
    val quote: Quote,
    val discussion: DiscussionState,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val numbered: NumberedNavigation? = null,
    val favouriteFailure: Boolean = false,
    val previousQuote: Quote? = null,
    val nextQuote: Quote? = null,
)

internal sealed interface LookupState {
    data object Idle : LookupState
    data object Invalid : LookupState
    data object Loading : LookupState
    data class Result(val value: LookupResult) : LookupState
    data class Failed(val problem: RequestProblem) : LookupState
}

internal data class NumberedNavigation(
    val previousNumber: Long? = null,
    val nextNumber: Long? = null,
    val loading: Boolean = false,
    val problem: RequestProblem? = null,
    val noNeighbour: Boolean = false,
    val offline: Boolean = false,
)

internal sealed interface DiscussionState {
    data object Loading : DiscussionState
    data class Ready(val rows: List<DiscussionRow>) : DiscussionState
    data class Failed(val problem: RequestProblem) : DiscussionState
}

internal data class FeedAnchor(val quoteId: Long, val scrollOffset: Int)

internal data class DetailAnchor(val item: String, val scrollOffset: Int)

internal class DetailSelection private constructor(val order: List<Long>, val index: Int) {
    val quoteId: Long get() = order[index]

    fun previous(): DetailSelection? = if (index > 0) DetailSelection(order, index - 1) else null
    fun next(): DetailSelection? = if (index < order.lastIndex) DetailSelection(order, index + 1) else null

    companion object {
        fun at(order: List<Long>, quoteId: Long): DetailSelection? {
            val index = order.indexOf(quoteId)
            return if (index >= 0) DetailSelection(order.toList(), index) else null
        }
    }
}

internal class ReaderViewModel(
    private val repository: ReaderRepository,
    private val positionWriter: ReadingPositionWriter,
    private val imageCache: QuoteImageCache,
    private val offlineDownloads: OfflineDownloads,
    private val isOnline: () -> Boolean = { true },
) : ViewModel() {
    private val mutableState = MutableStateFlow(ReaderState())
    val state = mutableState.asStateFlow()
    val readingSaveFailed = positionWriter.failed
    private var position = ReadingRecord()
    private var feedJob: Job? = null
    private var discussionJob: Job? = null
    private var lookupJob: Job? = null
    private var neighbourJob: Job? = null
    private var offlineCommand: Job? = null
    private var offlineObserver: Job? = null
    private val acknowledgementsInFlight = mutableSetOf<Long>()
    private var openAfterDownload = false
    private var readingContextGeneration = 0
    private var usageJob: Job? = null
    private var detailSelection: DetailSelection? = null
    private var detailQuotes = emptyMap<Long, Quote>()
    private val listObservers = mutableMapOf<AccountPage, Job>()

    init {
        viewModelScope.launch {
            val resumed = try {
                repository.resume(positionWriter.positionForResume())
            } catch (failure: Exception) {
                val problem = failure.problem()
                mutableState.update {
                    it.copy(localReady = true).withFeed(FeedKind.Random) { feed -> feed.copy(feedFailure = problem) }
                }
                return@launch
            }
            position = resumed.position
            mutableState.update {
                it.copy(
                    localReady = true,
                    activeFeed = position.activeFeed,
                    feeds = mapOf(FeedKind.Random to FeedState(resumed.page), FeedKind.Latest to FeedState(resumed.latestPage)),
                    lookupSelected = position.lookupSelected,
                    lookupInput = position.lookupInput,
                    lookupSubmitted = position.lookupSubmitted,
                    accountPage = position.accountPage,
                    preferences = position.preferences,
                )
            }
            for ((feed, state) in mutableState.value.feeds) {
                val revision = state.page?.revision ?: continue
                if (position.feedPosition(feed).revision != revision) {
                    save(position.withFeedPosition(feed, FeedPosition(revision)))
                }
            }
            val quoteId = position.detailQuoteId
            if (quoteId != null) {
                detailQuotes = resumed.detailQuotes.associateBy(Quote::postId)
                val selected = DetailSelection.at(resumed.detailQuotes.map(Quote::postId), quoteId)
                if (selected != null) select(selected, preserveAnchor = true)
            }
            acknowledgeDisplayedReady()
            restoreLookup()
            if (!position.lookupSelected && position.accountPage == null &&
                mutableState.value.feed.page == null && detailSelection == null
            ) changeFeed(FeedOperation.Refresh, userInitiated = false)
        }
        observeOffline()
        observeReadingList(AccountPage.Favourites)
        observeReadingList(AccountPage.Recent)
        retryCacheCleanup()
    }

    private fun observeOffline() {
        if (offlineObserver?.isActive == true) return
        offlineObserver = viewModelScope.launch {
            try {
                offlineDownloads.status.collect { status ->
                    val before = mutableState.value
                    mutableState.update {
                        it.copy(offline = status, offlineAcknowledgementFailedId =
                            it.offlineAcknowledgementFailedId?.takeIf { id -> id == status.readyId && !status.readyAcknowledged })
                    }
                    acknowledgeDisplayedReady()
                    if (position.accountPage == AccountPage.Data && before.offline != status && !before.dataControls.working) {
                        usageJob?.cancel()
                        refreshDataUsage()
                    }
                    if (!before.localReady || before.dataControls.working) return@collect
                    val ready = status.readyId
                    val showing = before.feeds[FeedKind.Random]?.page
                    val pending = status.pending?.takeIf { it.completed > 0 }
                    val updatedId = when {
                        openAfterDownload && ready != null && before.offline.readyId != ready -> ready
                        ready != null && before.offline.readyId != ready && showing?.offlineBatchId == ready -> ready
                        pending != null && (showing?.offlineBatchId == pending.id ||
                            (showing == null && before.isRandomVisible())) -> pending.id
                        else -> null
                    } ?: return@collect
                    val contextRevision = showing?.revision
                    val contextGeneration = readingContextGeneration
                    val page = offlineDownloads.page(updatedId) ?: return@collect
                    val current = mutableState.value
                    if (current.dataControls.working) return@collect
                    val displayed = current.feeds[FeedKind.Random]?.page
                    if (displayed != null && displayed.revision == page.revision && displayed.offlineBatchId == updatedId) {
                        mutableState.update { it.withFeed(FeedKind.Random) { feed -> feed.copy(page = page) } }
                        acknowledgeDisplayedReady()
                    } else if (contextGeneration == readingContextGeneration &&
                        displayed?.revision == contextRevision && current.isRandomVisible() &&
                        (current.feed.page == null || (openAfterDownload && updatedId == ready))
                    ) {
                        if (updatedId == ready) openAfterDownload = false
                        showOfflinePage(page)
                        acknowledgeDisplayedReady()
                    }
                }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.copy(offlineActionFailed = true) }
            }
        }
    }

    fun startOfflineDownload() {
        if (!mutableState.value.isRandomVisible() || offlineCommand?.isActive == true) return
        if (mutableState.value.offline.pending == null) openAfterDownload = true
        retryOfflineDownload()
    }

    fun leaveOfflineWaitContext() {
        openAfterDownload = false
        readingContextGeneration++
    }

    fun retryOfflineDownload() = startOfflineTransfer(allowMetered = false)

    fun allowMeteredDownload() = startOfflineTransfer(allowMetered = true)

    private fun startOfflineTransfer(allowMetered: Boolean) {
        if (!mutableState.value.isRandomVisible() || offlineCommand?.isActive == true) return
        observeOffline()
        offlineCommand = viewModelScope.launch {
            mutableState.update { it.copy(offlineActionFailed = false) }
            try {
                offlineDownloads.start(allowMetered)
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.copy(offlineActionFailed = true) }
            }
        }
    }

    fun offlineOpenMessageShown() {
        mutableState.update { it.copy(offlineOpenMessage = 0) }
    }

    fun openReadyBatch() {
        val id = mutableState.value.offline.readyId ?: return
        openOfflineBatch(id)
    }

    fun openReadyBatch(id: Long) {
        if (mutableState.value.offline.readyId == id) openOfflineBatch(id)
    }

    fun openPartialBatch() {
        val pending = mutableState.value.offline.pending ?: return
        if (pending.completed > 0) openOfflineBatch(pending.id)
    }

    private fun openOfflineBatch(id: Long) {
        if (!mutableState.value.isRandomVisible() || offlineCommand?.isActive == true) return
        openAfterDownload = false
        val originalRevision = mutableState.value.feed.page?.revision
        val context = readingContextGeneration
        offlineCommand = viewModelScope.launch {
            try {
                val page = offlineDownloads.page(id)
                val current = mutableState.value
                if (page != null && current.isRandomVisible() && current.feed.page?.revision == originalRevision &&
                    context == readingContextGeneration &&
                    (current.offline.readyId == id || current.offline.pending?.id == id)) {
                    showOfflinePage(page)
                    acknowledgeDisplayedReady()
                    mutableState.update { it.copy(offlineOpenMessage = it.offlineOpenMessage + 1) }
                }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.copy(offlineActionFailed = true) }
            }
        }
    }

    fun dismissReadyBatch(id: Long) {
        val status = mutableState.value.offline
        if (status.readyId == id && !status.readyAcknowledged) acknowledgeReady(id)
    }

    fun retryReadyAcknowledgement() {
        mutableState.value.offlineAcknowledgementFailedId?.let { acknowledgeReady(it) }
    }

    private fun acknowledgeDisplayedReady() {
        val state = mutableState.value
        val id = state.offline.readyId ?: return
        if (state.localReady && !state.dataControls.working && !state.offline.readyAcknowledged &&
            state.feeds[FeedKind.Random]?.page?.offlineBatchId == id &&
            state.offlineAcknowledgementFailedId != id
        ) acknowledgeReady(id)
    }

    private fun acknowledgeReady(id: Long) {
        if (!acknowledgementsInFlight.add(id)) return
        viewModelScope.launch {
            try {
                offlineDownloads.acknowledge(id)
                mutableState.update { state ->
                    if (state.offlineAcknowledgementFailedId == id) state.copy(offlineAcknowledgementFailedId = null) else state
                }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { state ->
                    if (state.offline.readyId == id && !state.offline.readyAcknowledged)
                        state.copy(offlineAcknowledgementFailedId = id) else state
                }
            } finally {
                acknowledgementsInFlight.remove(id)
            }
        }
    }

    private fun ReaderState.isRandomVisible() =
        localReady && activeFeed == FeedKind.Random && detail == null && accountPage == null && !lookupSelected

    private fun showOfflinePage(page: QuotePage) {
        feedJob?.cancel()
        if (position.feedRevision != page.revision) {
            save(position.withFeedPosition(FeedKind.Random, FeedPosition(page.revision)))
        }
        mutableState.update { it.withFeed(FeedKind.Random) { FeedState(page) } }
    }

    fun openOfflineStorage() {
        if (!mutableState.value.isRandomVisible()) return
        selectAccount()
        openAccountPage(AccountPage.Settings)
        openAccountPage(AccountPage.Data)
    }

    fun observeReadingList(page: AccountPage) {
        if (listObservers[page]?.isActive == true) return
        val read = when (page) {
            AccountPage.Favourites -> repository::observeFavourites
            AccountPage.Recent -> repository::observeRecentReads
            else -> return
        }
        listObservers[page] = viewModelScope.launch {
            try {
                read().collect { quotes ->
                    mutableState.update { it.withReadingList(page, ReadingListState(quotes)) }
                }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.withReadingList(page, it.readingList(page).copy(failed = true)) }
            }
        }
    }

    fun retryReadingSave() = positionWriter.retry()

    fun selectFeed(feed: FeedKind) {
        val state = mutableState.value
        if (!state.localReady || state.detail != null ||
            (!state.lookupSelected && state.accountPage == null && state.activeFeed == feed)
        ) return
        openAfterDownload = false
        readingContextGeneration++
        feedJob?.cancel()
        lookupJob?.cancel()
        save(position.copy(latestSelected = feed == FeedKind.Latest, lookupSelected = false, accountRoute = null))
        val next = state.copy(
            activeFeed = feed,
            lookupSelected = false,
            accountPage = null,
            accountReturnFocus = null,
            lookup = if (state.lookup == LookupState.Loading) LookupState.Idle else state.lookup,
        ).withFeed(state.activeFeed) { it.copy(working = null) }
        mutableState.value = next
        if (next.feed.page == null && next.feed.feedFailure == null) changeFeed(FeedOperation.Refresh, userInitiated = false)
    }

    fun selectLookup() {
        val state = mutableState.value
        if (!state.localReady || state.lookupSelected || state.detail != null) return
        openAfterDownload = false
        readingContextGeneration++
        feedJob?.cancel()
        save(position.copy(lookupSelected = true, accountRoute = null))
        mutableState.value = state.copy(lookupSelected = true, accountPage = null, accountReturnFocus = null)
            .withFeed(state.activeFeed) { it.copy(working = null) }
    }

    fun selectAccount() {
        val state = mutableState.value
        if (!state.localReady || state.accountPage != null || state.detail != null) return
        openAfterDownload = false
        readingContextGeneration++
        feedJob?.cancel()
        lookupJob?.cancel()
        save(position.copy(lookupSelected = false, accountRoute = AccountPage.Home.name))
        mutableState.value = state.copy(
            accountPage = AccountPage.Home,
            lookupSelected = false,
            lookup = if (state.lookup == LookupState.Loading) LookupState.Idle else state.lookup,
        ).withFeed(state.activeFeed) { it.copy(working = null) }
    }

    fun openAccountPage(page: AccountPage) {
        val parent = when (page) {
            AccountPage.Data, AccountPage.About -> AccountPage.Settings
            AccountPage.Home -> return
            else -> AccountPage.Home
        }
        if (mutableState.value.accountPage != parent) return
        save(position.copy(accountRoute = page.name))
        mutableState.update { it.copy(accountPage = page, accountReturnFocus = null) }
    }

    fun closeAccountPage() {
        if (mutableState.value.dataControls.working) return
        val page = position.accountPage ?: return
        val parent = when (page) {
            AccountPage.Data, AccountPage.About -> AccountPage.Settings
            AccountPage.Home -> return
            else -> AccountPage.Home
        }
        usageJob?.cancel()
        save(position.copy(accountRoute = parent.name))
        mutableState.update {
            it.copy(
                accountPage = parent,
                accountReturnFocus = page.takeIf { parent == AccountPage.Home },
                dataControls = DataControlsState(),
            )
        }
    }

    fun accountFocusRestored() {
        mutableState.update { it.copy(accountReturnFocus = null) }
    }

    fun setReadingTheme(theme: ReadingTheme) = updatePreferences(position.copy(theme = theme))

    fun setReadingSize(size: ReadingSize) = updatePreferences(position.copy(textSize = size))

    fun setReadingSpacing(spacing: ReadingSpacing) = updatePreferences(position.copy(lineSpacing = spacing))

    private fun updatePreferences(updated: ReadingRecord) {
        if (position.accountPage != AccountPage.Settings || updated == position) return
        save(updated)
        mutableState.update { it.copy(preferences = updated.preferences) }
    }

    fun refreshDataUsage() {
        if (position.accountPage != AccountPage.Data || mutableState.value.dataControls.working || usageJob?.isActive == true) return
        mutableState.update { it.copy(dataControls = it.dataControls.copy(
            cacheBytes = null, reclaimableBytes = null, usageFailed = false, reclaimableFailed = false)) }
        usageJob = viewModelScope.launch {
            try {
                val bytes = imageCache.byteCount()
                mutableState.update { it.copy(dataControls = it.dataControls.copy(cacheBytes = bytes)) }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.copy(dataControls = it.dataControls.copy(usageFailed = true)) }
            }
            try {
                val reclaimable = offlineDownloads.reclaimableBytes(position)
                mutableState.update { it.copy(dataControls = it.dataControls.copy(reclaimableBytes = reclaimable)) }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.copy(dataControls = it.dataControls.copy(reclaimableFailed = true)) }
            }
        }
    }

    fun retryCacheCleanup() {
        viewModelScope.launch {
            val cleaned = finishStorageCleanup()
            mutableState.update { it.copy(cacheCleanupFailed = !cleaned) }
            refreshDataUsage()
        }
    }

    private suspend fun finishStorageCleanup(): Boolean = try {
        val cacheCleaned = imageCache.finishReset()
        offlineDownloads.cleanup()
        cacheCleaned
    } catch (_: IOException) {
        false
    } catch (_: SQLiteException) {
        false
    }

    fun confirmDataAction(action: DataAction) {
        val state = mutableState.value
        if (position.accountPage != AccountPage.Data || state.dataControls.working) return
        val reset = action == DataAction.Reset
        val deleteDownloads = action == DataAction.DeleteDownloads
        val showingOffline = state.feeds[FeedKind.Random]?.page?.offlineBatchId != null
        val updated = when {
            reset -> ReadingRecord()
            deleteDownloads && showingOffline -> position.withFeedPosition(FeedKind.Random, FeedPosition(null))
            deleteDownloads -> position
            else -> position.copy(recentQuoteId = null, recentOffset = 0)
        }
        usageJob?.cancel()
        listObservers[AccountPage.Recent]?.cancel()
        if (reset || deleteDownloads) {
            offlineCommand?.cancel()
            openAfterDownload = false
            listObservers[AccountPage.Favourites]?.cancel()
            feedJob?.cancel()
            lookupJob?.cancel()
            discussionJob?.cancel()
            neighbourJob?.cancel()
        }
        mutableState.update {
            it.copy(
                dataControls = it.dataControls.copy(working = true, actionFailed = false),
                feeds = if (reset || deleteDownloads) it.feeds.mapValues { (_, feed) -> feed.copy(working = null) } else it.feeds,
            )
        }
        viewModelScope.launch {
            try {
                var cleaned = true
                var onlinePage: QuotePage? = null
                positionWriter.replace(updated) {
                    when (action) {
                        DataAction.Reset -> {
                            offlineDownloads.cancelTransfer()
                            cleaned = imageCache.resetWith(repository::resetReadingData)
                        }
                        DataAction.DeleteDownloads -> onlinePage = offlineDownloads.delete(updated)
                        DataAction.ClearHistory -> repository.clearRecentReads(updated)
                    }
                }
                position = updated
                val filesCleaned = finishStorageCleanup()
                cleaned = cleaned && filesCleaned
                if (reset) {
                    detailSelection = null
                    detailQuotes = emptyMap()
                    mutableState.value = ReaderState(localReady = true, cacheCleanupFailed = !cleaned)
                    changeFeed(FeedOperation.Refresh, userInitiated = false)
                } else if (deleteDownloads) {
                    mutableState.update { current ->
                        val next = current.copy(cacheCleanupFailed = !cleaned)
                        if (showingOffline) next.withFeed(FeedKind.Random) { FeedState(onlinePage) } else next
                    }
                } else {
                    mutableState.update {
                        it.copy(recentReads = ReadingListState(emptyList()), cacheCleanupFailed = !cleaned)
                    }
                }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { it.copy(dataControls = it.dataControls.copy(actionFailed = true)) }
            } finally {
                mutableState.update { it.copy(dataControls = it.dataControls.copy(working = false)) }
                acknowledgeDisplayedReady()
                observeReadingList(AccountPage.Recent)
                if (reset || deleteDownloads) observeReadingList(AccountPage.Favourites)
                refreshDataUsage()
            }
        }
    }

    fun readingListAnchor(page: AccountPage): FeedAnchor? = when (page) {
        AccountPage.Favourites -> position.favouriteQuoteId?.let { FeedAnchor(it, position.favouriteOffset) }
        AccountPage.Recent -> position.recentQuoteId?.let { FeedAnchor(it, position.recentOffset) }
        else -> null
    }

    fun saveReadingListAnchor(page: AccountPage, anchor: FeedAnchor) {
        if (position.accountPage != page || detailSelection != null) return
        val updated = when (page) {
            AccountPage.Favourites -> position.copy(favouriteQuoteId = anchor.quoteId, favouriteOffset = anchor.scrollOffset)
            AccountPage.Recent -> position.copy(recentQuoteId = anchor.quoteId, recentOffset = anchor.scrollOffset)
            else -> return
        }
        save(updated)
    }

    fun openSavedQuote(postId: Long, anchor: FeedAnchor? = null) {
        val state = mutableState.value
        if (state.detail != null) return
        val page = state.accountPage ?: return
        val quotes = when (page) {
            AccountPage.Home -> listOfNotNull(state.recentReads.quotes?.firstOrNull())
            AccountPage.Favourites -> state.favourites.quotes.orEmpty().filter { it.postId == postId }
            AccountPage.Recent -> state.recentReads.quotes.orEmpty()
            else -> return
        }
        val selected = DetailSelection.at(quotes.map(Quote::postId), postId) ?: return
        if (anchor != null) saveReadingListAnchor(page, anchor)
        detailQuotes = quotes.associateBy(Quote::postId)
        select(selected)
    }

    fun toggleFavourite() {
        val state = mutableState.value
        val detail = state.detail ?: return
        val favourites = state.favourites.quotes ?: return
        if (state.favouritePending || state.favourites.failed) return
        val postId = detail.quote.postId
        val save = favourites.none { it.postId == postId }
        mutableState.update { it.copy(favouritePending = true, detail = detail.copy(favouriteFailure = false)) }
        viewModelScope.launch {
            try {
                repository.setFavourite(postId, save)
                // Wait for the committed list before accepting another tap on the star.
                this@ReaderViewModel.state.first { current ->
                    current.favourites.failed || current.favourites.quotes?.any { it.postId == postId } == save
                }
            } catch (failure: Exception) {
                failure.problem()
                mutableState.update { current ->
                    if (current.detail?.quote?.postId == postId) {
                        current.copy(detail = current.detail.copy(favouriteFailure = true))
                    } else current
                }
            } finally {
                mutableState.update { it.copy(favouritePending = false) }
            }
        }
    }

    fun changeLookupInput(value: String) {
        lookupJob?.cancel()
        val input = value.take(1024)
        val submitted = position.lookupSubmitted && input.isNotBlank()
        save(position.copy(lookupInput = input, lookupSubmitted = submitted))
        mutableState.update { it.copy(lookupInput = input, lookupSubmitted = submitted, lookup = LookupState.Idle) }
    }

    fun submitLookup() {
        val state = mutableState.value
        if (!state.lookupSelected || state.detail != null || state.lookup == LookupState.Loading) return
        lookupJob?.cancel()
        save(position.copy(lookupSubmitted = true))
        val reference = parseQuoteReference(state.lookupInput)
        if (reference == null) {
            mutableState.update { it.copy(lookupSubmitted = true, lookup = LookupState.Invalid) }
            return
        }
        mutableState.update { it.copy(lookupSubmitted = true, lookup = LookupState.Loading) }
        lookupJob = viewModelScope.launch {
            try {
                val result = repository.lookup(reference) ?: throw ReaderRequestException(RequestProblem.Incomplete)
                mutableState.update { it.copy(lookup = LookupState.Result(result)) }
                if (result is LookupResult.Found) selectNumberedQuote(result.quote)
            } catch (failure: Exception) {
                val problem = failure.problem()
                mutableState.update { it.copy(lookup = LookupState.Failed(problem)) }
            }
        }
    }

    fun openFoundQuote(postId: Long) {
        val state = mutableState.value
        if (!state.lookupSelected || !state.lookupSubmitted || state.detail != null) return
        val result = (state.lookup as? LookupState.Result)?.value as? LookupResult.Found ?: return
        if (result.quote.postId == postId) selectNumberedQuote(result.quote)
    }

    fun openNearby(postId: Long) {
        val state = mutableState.value
        if (!state.lookupSelected || state.detail != null) return
        val result = (state.lookup as? LookupState.Result)?.value as? LookupResult.Missing ?: return
        result.nearby.firstOrNull { it.postId == postId }?.let(::selectNumberedQuote)
    }

    fun openSuggestion(postId: Long) {
        val state = mutableState.value
        if (!state.lookupSelected || state.lookupSubmitted || state.detail != null) return
        val suggestions = state.lookupSuggestions()
        val quote = suggestions.featured?.takeIf { it.postId == postId }
            ?: suggestions.compact.firstOrNull { it.postId == postId }
        if (quote != null) selectNumberedQuote(quote)
    }

    private fun restoreLookup() {
        if (!position.lookupSubmitted) return
        val reference = parseQuoteReference(position.lookupInput)
        if (reference == null) {
            mutableState.update { it.copy(lookup = LookupState.Invalid) }
            return
        }
        lookupJob = viewModelScope.launch {
            try {
                repository.lookup(reference, fetch = false)?.let { result ->
                    mutableState.update { it.copy(lookup = LookupState.Result(result)) }
                }
            } catch (failure: Exception) {
                val problem = failure.problem()
                mutableState.update { it.copy(lookup = LookupState.Failed(problem)) }
            }
        }
    }

    fun refresh() = changeFeed(FeedOperation.Refresh)

    fun loadNextPage(kind: FeedKind) {
        val current = mutableState.value
        if (kind == current.activeFeed && current.feed.page?.hasMore == true && current.feed.feedFailure == null) {
            changeFeed(FeedOperation.Append)
        }
    }

    fun retryFeed() = changeFeed(mutableState.value.feed.retryOperation)

    fun feedAnchor(feed: FeedKind, revision: Long): FeedAnchor? {
        val anchor = position.feedPosition(feed)
        return anchor.quoteId?.takeIf { anchor.revision == revision }?.let { FeedAnchor(it, anchor.offset) }
    }

    fun saveFeedAnchor(feed: FeedKind, revision: Long, anchor: FeedAnchor) {
        val current = mutableState.value
        if (current.feeds[feed]?.page?.revision != revision || current.detail != null) return
        val previous = feedAnchor(feed, revision)
        if (feed == FeedKind.Random && previous != null && previous != anchor) {
            openAfterDownload = false
            readingContextGeneration++
        }
        save(position.withFeedPosition(feed, FeedPosition(revision, anchor.quoteId, anchor.scrollOffset)))
    }

    fun detailAnchor(postId: Long): DetailAnchor? = position.detailItem
        .takeIf { position.detailQuoteId == postId && it.isNotEmpty() }
        ?.let { DetailAnchor(it, position.detailOffset) }

    fun saveDetailAnchor(postId: Long, anchor: DetailAnchor) {
        if (position.detailQuoteId == postId) save(position.copy(detailItem = anchor.item, detailOffset = anchor.scrollOffset))
    }

    fun openQuote(postId: Long, anchor: FeedAnchor): Boolean {
        val current = mutableState.value
        if (current.lookupSelected || current.accountPage != null || current.detail != null) return false
        val page = current.feed.page ?: return false
        val selected = DetailSelection.at(page.quotes.map(Quote::postId), postId) ?: return false
        readingContextGeneration++
        if (current.feed.working == FeedOperation.Refresh) {
            feedJob?.cancel()
            mutableState.update { it.withFeed(current.activeFeed) { feed -> feed.copy(working = null) } }
        }
        openAfterDownload = false
        saveFeedAnchor(current.activeFeed, page.revision, anchor)
        detailQuotes = page.quotes.associateBy(Quote::postId)
        select(selected)
        return true
    }

    fun previousQuote() {
        if (position.lookupSelected) stepNumbered(NumberDirection.Previous)
        else detailSelection?.previous()?.let(::select)
    }

    fun nextQuote() {
        if (position.lookupSelected) stepNumbered(NumberDirection.Next)
        else detailSelection?.next()?.let(::select)
    }

    fun retryDiscussion() {
        val detail = mutableState.value.detail ?: return
        if (detail.discussion is DiscussionState.Failed) requestDiscussion(detail.quote.postId)
    }

    fun closeDetail() {
        if (detailSelection == null) return
        discussionJob?.cancel()
        neighbourJob?.cancel()
        detailSelection = null
        detailQuotes = emptyMap()
        mutableState.update { it.copy(detail = null) }
        save(position.copy(detailQuoteId = null, detailOrder = "", detailItem = "", detailOffset = 0))
    }

    private fun changeFeed(operation: FeedOperation, userInitiated: Boolean = true) {
        val state = mutableState.value
        val feed = state.activeFeed
        if (!state.localReady || state.lookupSelected || state.accountPage != null ||
            state.detail != null || state.feed.working != null
        ) return
        if (userInitiated && operation == FeedOperation.Refresh && feed == FeedKind.Random && state.offline.pending == null &&
            !state.offline.readyAcknowledged && state.offline.readyId != null &&
            state.feed.page?.offlineBatchId != state.offline.readyId
        ) acknowledgeReady(state.offline.readyId)
        openAfterDownload = false
        readingContextGeneration++
        mutableState.update {
            it.withFeed(feed) { current ->
                current.copy(working = operation, feedFailure = null, retryOperation = operation)
            }
        }
        feedJob = viewModelScope.launch {
            try {
                val page = repository.updateFeed(operation == FeedOperation.Refresh, state.feed.page?.revision, feed)
                if (page.revision != state.feed.page?.revision) {
                    save(position.withFeedPosition(feed, FeedPosition(page.revision)))
                }
                mutableState.update { it.withFeed(feed) { current -> current.copy(page = page, working = null) } }
            } catch (failure: Exception) {
                val problem = failure.problem()
                mutableState.update { it.withFeed(feed) { current -> current.copy(working = null, feedFailure = problem) } }
            }
        }
    }

    private fun select(selected: DetailSelection, preserveAnchor: Boolean = false) {
        val quote = detailQuotes.getValue(selected.quoteId)
        val numbered = position.lookupSelected
        neighbourJob?.cancel()
        detailSelection = selected
        save(position.copy(
            detailQuoteId = selected.quoteId,
            detailOrder = selected.order.encodeIds(),
            detailItem = position.detailItem.takeIf { preserveAnchor }.orEmpty(),
            detailOffset = if (preserveAnchor) position.detailOffset else 0,
        ), openedQuoteId = selected.quoteId.takeUnless { preserveAnchor })
        mutableState.update {
            it.copy(detail = QuoteDetail(
                quote,
                DiscussionState.Loading,
                hasPrevious = if (numbered) quote.publicNumber > 1 else selected.index > 0,
                hasNext = if (numbered) quote.publicNumber < Long.MAX_VALUE else selected.index < selected.order.lastIndex,
                numbered = if (numbered) NumberedNavigation() else null,
                previousQuote = selected.order.getOrNull(selected.index - 1)?.let(detailQuotes::get),
                nextQuote = selected.order.getOrNull(selected.index + 1)?.let(detailQuotes::get),
            ))
        }
        requestDiscussion(quote.postId)
        if (numbered) {
            neighbourJob = viewModelScope.launch {
                try {
                    val previous = repository.adjacent(quote.publicNumber, NumberDirection.Previous, fetch = false)
                    val next = repository.adjacent(quote.publicNumber, NumberDirection.Next, fetch = false)
                    updateNumbered(quote.postId) {
                        it.copy(previousNumber = previous?.publicNumber, nextNumber = next?.publicNumber, offline = !isOnline())
                    }
                } catch (failure: Exception) {
                    val problem = failure.problem()
                    updateNumbered(quote.postId) { it.copy(problem = problem) }
                }
            }
        }
    }

    private fun selectNumberedQuote(quote: Quote) {
        detailQuotes = mapOf(quote.postId to quote)
        select(checkNotNull(DetailSelection.at(listOf(quote.postId), quote.postId)))
    }

    private fun stepNumbered(direction: NumberDirection) {
        val detail = mutableState.value.detail ?: return
        if (detail.numbered?.loading != false) return
        if (direction == NumberDirection.Previous && !detail.hasPrevious ||
            direction == NumberDirection.Next && !detail.hasNext
        ) return
        neighbourJob?.cancel()
        updateNumbered(detail.quote.postId) {
            it.copy(loading = true, problem = null, noNeighbour = false, offline = !isOnline())
        }
        neighbourJob = viewModelScope.launch {
            try {
                val neighbour = repository.adjacent(detail.quote.publicNumber, direction, fetch = true)
                if (neighbour != null) {
                    // Keep the displayed quote's new cache read when the old step job is cancelled.
                    neighbourJob = null
                    selectNumberedQuote(neighbour)
                } else {
                    updateNumbered(detail.quote.postId) { it.copy(loading = false, noNeighbour = true) }
                }
            } catch (failure: Exception) {
                val problem = failure.problem()
                updateNumbered(detail.quote.postId) {
                    it.copy(loading = false, problem = problem, offline = problem == RequestProblem.Offline || !isOnline())
                }
            }
        }
    }

    private fun updateNumbered(postId: Long, update: (NumberedNavigation) -> NumberedNavigation) {
        mutableState.update { current ->
            val detail = current.detail
            val numbered = detail?.numbered
            if (detail?.quote?.postId == postId && numbered != null) {
                current.copy(detail = detail.copy(numbered = update(numbered)))
            } else current
        }
    }

    private fun requestDiscussion(postId: Long) {
        discussionJob?.cancel()
        updateDiscussion(postId, DiscussionState.Loading)
        discussionJob = viewModelScope.launch {
            try {
                val rows = repository.savedDiscussion(postId) ?: repository.fetchDiscussion(postId)
                updateDiscussion(postId, DiscussionState.Ready(rows))
                mutableState.update { current ->
                    current.copy(feeds = current.feeds.mapValues { (_, feed) ->
                        feed.copy(page = feed.page?.let { page ->
                            page.copy(quotes = page.quotes.map {
                                if (it.postId == postId) it.copy(commentCount = rows.size) else it
                            })
                        })
                    })
                }
            } catch (failure: Exception) {
                updateDiscussion(postId, DiscussionState.Failed(failure.problem()))
            }
        }
    }

    private fun updateDiscussion(postId: Long, discussion: DiscussionState) {
        mutableState.update { current ->
            val detail = current.detail
            if (detail?.quote?.postId != postId) current else current.copy(detail = detail.copy(
                quote = if (discussion is DiscussionState.Ready) detail.quote.copy(commentCount = discussion.rows.size) else detail.quote,
                discussion = discussion,
            ))
        }
    }

    private fun save(new: ReadingRecord, openedQuoteId: Long? = null) {
        if (new == position && openedQuoteId == null) return
        position = new
        positionWriter.enqueue(new, openedQuoteId)
    }
}

private fun Exception.problem(): RequestProblem = when (this) {
    is CancellationException -> throw this
    is ReaderRequestException -> problem
    is JSONException, is DateTimeException -> RequestProblem.Incomplete
    is IOException, is SQLiteException, is SecurityException -> RequestProblem.Service
    else -> throw this
}
