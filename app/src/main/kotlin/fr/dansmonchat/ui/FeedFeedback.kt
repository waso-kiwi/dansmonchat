package fr.dansmonchat.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.dansmonchat.R
import fr.dansmonchat.data.RequestProblem

@Composable
internal fun FeedSkeleton() {
    val colors = MaterialTheme.colorScheme
    val cardShape = RectangleShape
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FeedProgress(R.string.feed_initial_progress, Modifier.align(Alignment.CenterHorizontally))
        repeat(2) {
            Column(
                Modifier.fillMaxWidth().background(colors.surface, cardShape)
                    .border(1.dp, LocalReaderChrome.current.tileBorder, cardShape).clearAndSetSemantics {},
            ) {
                Box(Modifier.padding(16.dp).fillMaxWidth(.48f).height(20.dp)
                    .background(colors.surfaceVariant, RectangleShape))
                HorizontalDivider()
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (fraction in listOf(.78f, .62f, .84f)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(30.dp).background(colors.surfaceVariant, RectangleShape))
                            Box(Modifier.fillMaxWidth(fraction).height(30.dp).background(colors.surfaceVariant, RectangleShape))
                        }
                    }
                }
                HorizontalDivider()
                Box(Modifier.padding(16.dp).fillMaxWidth(.34f).height(12.dp)
                    .background(colors.surfaceVariant, RectangleShape))
            }
        }
    }
}

@Composable
internal fun EmptyFeed(failure: RequestProblem?, onRetry: () -> Unit) {
    val title = when (failure) {
        null -> R.string.quotes_unavailable
        RequestProblem.Offline -> R.string.feed_no_connection
        else -> R.string.feed_initial_failed
    }
    val message = when (failure) {
        null -> R.string.feed_empty_guidance
        RequestProblem.Offline -> R.string.feed_initial_offline
        else -> failure.messageId
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Centre when it fits while letting very large text scroll above the tabs.
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            FeedIssueCard(
                title, message, onRetry,
                icon = if (failure != null && failure != RequestProblem.Offline) R.drawable.ic_warning else null,
                cat = failure == RequestProblem.Offline || failure == null,
            )
        }
    }
}

@Composable
internal fun FeedRefreshing(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        color = MaterialTheme.colorScheme.surface,
        shape = RectangleShape,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        FeedProgress(R.string.feed_refresh_progress, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
internal fun FeedAppendProgress() {
    Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
        FeedProgress(R.string.feed_append_progress)
    }
}

@Composable
private fun FeedProgress(@StringRes label: Int, modifier: Modifier = Modifier) {
    Row(
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PixelSpinner(Modifier.size(16.dp))
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun RefreshFailureNotice(
    failure: RequestProblem,
    modifier: Modifier = Modifier,
    retryVisible: Boolean = true,
    onRetry: () -> Unit,
) {
    FeedIssueCard(
        R.string.feed_refresh_failed,
        if (failure == RequestProblem.Offline) R.string.feed_refresh_offline else failure.messageId,
        onRetry,
        modifier.padding(horizontal = 18.dp, vertical = 6.dp),
        warning = true,
        retryVisible = retryVisible,
    )
}

@Composable
internal fun AppendFailureNotice(failure: RequestProblem, onRetry: () -> Unit) {
    FeedIssueCard(
        if (failure == RequestProblem.Offline) R.string.feed_no_connection else R.string.feed_append_failed,
        if (failure == RequestProblem.Offline) R.string.feed_append_offline else failure.messageId,
        onRetry,
        Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
        warning = true,
    )
}

@Composable
private fun FeedIssueCard(
    @StringRes title: Int,
    @StringRes message: Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    warning: Boolean = false,
    icon: Int? = null,
    retryVisible: Boolean = true,
    cat: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val chrome = LocalReaderChrome.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = if (warning) chrome.warning else colors.surface,
        contentColor = if (warning) chrome.onWarning else colors.onSurface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (cat) PixelCat(Modifier.size(width = 96.dp, height = 82.dp))
            if (icon != null) {
                Icon(painterResource(icon), null, Modifier.size(26.dp), tint = chrome.onWarning)
            }
            Column(
                if (retryVisible) Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                else Modifier.clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
            if (warning) {
                OutlinedButton(shape = RectangleShape, 
                    onClick = onRetry,
                    enabled = retryVisible,
                    modifier = Modifier.heightIn(min = 48.dp).then(
                        if (retryVisible) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = chrome.onWarning),
                    border = BorderStroke(1.dp, chrome.onWarning),
                ) { Text(stringResource(R.string.retry)) }
            } else {
                Button(shape = RectangleShape, onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}
