package fr.dansmonchat.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.dansmonchat.R
import fr.dansmonchat.model.OFFLINE_QUOTE_COUNT
import fr.dansmonchat.model.OfflinePhase
import fr.dansmonchat.model.OfflineStatus
import java.time.Instant
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineDownloadControls(
    status: OfflineStatus,
    showingBatch: Long?,
    onRetry: () -> Unit,
    onAllowMetered: () -> Unit,
    onOpenReady: (Long) -> Unit,
    onDismissReady: (Long) -> Unit,
    onOpenPartial: () -> Unit,
    onManageStorage: () -> Unit,
) {
    val pending = status.pending
    var confirmMetered by remember(pending?.id, pending?.phase) { mutableStateOf(false) }
    if (confirmMetered && pending?.phase == OfflinePhase.Metered && !pending.allowMetered) {
        ModalBottomSheet(onDismissRequest = { confirmMetered = false }, containerColor = MaterialTheme.colorScheme.surface,
            shape = RectangleShape, dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(shape = RectangleShape) }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.offline_metered_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.offline_metered_confirmation))
                Button(shape = RectangleShape, onClick = { confirmMetered = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.offline_wait_unmetered))
                }
                OutlinedButton(shape = RectangleShape, 
                    onClick = {
                        confirmMetered = false
                        onAllowMetered()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.offline_metered_action))
                }
            }
        }
    }
    val readyToOpen = status.readyId != null && !status.readyAcknowledged && status.readyId != showingBatch
    if (pending == null && !readyToOpen) return
    val warning = pending != null && pending.phase != OfflinePhase.Queued && pending.phase != OfflinePhase.Preparing
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ReaderTabSideMargin),
        shape = RectangleShape,
        color = if (warning) LocalReaderChrome.current.warning else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (warning) LocalReaderChrome.current.onWarning else MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (pending != null) {
                val message = when (pending.phase) {
                    OfflinePhase.Queued -> R.string.offline_queued
                    OfflinePhase.Preparing -> R.string.offline_preparing
                    OfflinePhase.NetworkRetry -> R.string.offline_network_retry
                    OfflinePhase.SocketRetryWaiting -> R.string.offline_socket_retry_waiting
                    OfflinePhase.WaitingNetwork -> R.string.offline_waiting_network
                    OfflinePhase.DataSaver -> R.string.offline_data_saver
                    OfflinePhase.Metered -> R.string.offline_metered
                    OfflinePhase.LowSpace -> R.string.offline_low_space
                    OfflinePhase.RateLimitWaiting -> R.string.offline_rate_limit_waiting
                    OfflinePhase.RateLimited -> R.string.offline_rate_limited
                    OfflinePhase.Interrupted -> R.string.offline_interrupted
                    OfflinePhase.Failed -> R.string.offline_failed
                    OfflinePhase.Ready -> R.string.offline_ready
                }
                OfflineNoticeTitle(message, R.drawable.ic_download)
                Text(
                    stringResource(R.string.offline_progress, pending.completed),
                    style = MaterialTheme.typography.bodySmall,
                )
                DownloadPixels(pending.id, pending.completed)
                when (pending.phase) {
                    OfflinePhase.Metered -> if (!pending.allowMetered) {
                        TextButton(shape = RectangleShape, onClick = { confirmMetered = true }) {
                            Text(stringResource(R.string.offline_connection_options))
                        }
                    }
                    OfflinePhase.LowSpace -> TextButton(shape = RectangleShape, onClick = onManageStorage) { Text(stringResource(R.string.offline_manage_storage)) }
                    else -> Unit
                }
                if (status.readyId == null && pending.completed > 0 && pending.id != showingBatch) {
                    TextButton(shape = RectangleShape, onClick = onOpenPartial) { Text(stringResource(R.string.offline_open_partial)) }
                }
                if (pending.phase != OfflinePhase.Preparing && pending.phase != OfflinePhase.Queued &&
                    pending.phase != OfflinePhase.RateLimitWaiting && pending.phase != OfflinePhase.SocketRetryWaiting
                ) {
                    var retryAllowed by remember(pending.retryAt) {
                        mutableStateOf((pending.retryAt ?: 0L) <= Instant.now().epochSecond)
                    }
                    LaunchedEffect(pending.retryAt) {
                        val remaining = (pending.retryAt ?: 0L) - Instant.now().epochSecond
                        if (remaining > 0) delay(remaining.coerceAtMost(Long.MAX_VALUE / 1000L) * 1000L)
                        retryAllowed = true
                    }
                    TextButton(shape = RectangleShape, onClick = onRetry, enabled = retryAllowed) { Text(stringResource(R.string.offline_retry)) }
                }
            } else if (readyToOpen) {
                OfflineNoticeTitle(R.string.offline_ready, R.drawable.ic_offline_pin)
                val actionWidth = if (LocalDensity.current.fontScale >= 1.5f) Modifier.fillMaxWidth() else Modifier
                TextButton(shape = RectangleShape, onClick = { onOpenReady(status.readyId) }, modifier = actionWidth) {
                    Text(stringResource(R.string.offline_open_ready))
                }
                TextButton(shape = RectangleShape, onClick = { onDismissReady(status.readyId) }, modifier = actionWidth) {
                    Text(stringResource(R.string.offline_dismiss_ready))
                }
            }
        }
    }
}

@Composable
private fun OfflineNoticeTitle(message: Int, icon: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (LocalDensity.current.fontScale < 1.5f) {
            Surface(shape = RectangleShape, color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
        }
        Text(stringResource(message), style = MaterialTheme.typography.titleSmall)
    }
}
