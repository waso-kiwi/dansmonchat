package fr.dansmonchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.dansmonchat.R
import fr.dansmonchat.model.DataAction
import fr.dansmonchat.model.DataControlsState
import fr.dansmonchat.model.OfflineStatus
import fr.dansmonchat.model.OFFLINE_QUOTE_COUNT

@Composable
internal fun DataControlsScreen(state: DataControlsState, offline: OfflineStatus, recentCount: Int?,
    favouritesCount: Int?, 
    onRefreshUsage: () -> Unit, onConfirm: (DataAction) -> Unit, onBack: () -> Unit,
        storageNotice: @Composable () -> Unit) {
    var confirmation by remember { mutableStateOf<DataAction?>(null) }
    var returnFocus by remember { mutableStateOf<DataAction?>(null) }
    val downloadsFocus = remember { FocusRequester() }
    val historyFocus = remember { FocusRequester() }
    val resetFocus = remember { FocusRequester() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(returnFocus, windowFocused) {
        if (!windowFocused) return@LaunchedEffect
        when (returnFocus) {
            DataAction.DeleteDownloads -> downloadsFocus.requestFocus()
            DataAction.ClearHistory -> historyFocus.requestFocus()
            DataAction.Reset -> resetFocus.requestFocus()
            null -> Unit
        }
        returnFocus = null
    }
    BackHandler(enabled = state.working) {}
    val hasDownloads = offline.readyId != null || offline.pending != null
    val cache = state.cacheBytes.takeUnless { state.usageFailed }
    val measured = listOfNotNull(offline.readyBytes.takeIf { offline.readyId != null },
        offline.pendingBytes.takeIf { offline.pending != null }, cache)
    val max = measured.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        SettingsBack(onBack, enabled = !state.working)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            storageNotice()
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 24.dp)) {
                SettingsTitle(stringResource(R.string.data_title))
                SettingsSection(stringResource(R.string.data_offline))
                Text(stringResource(when {
                    offline.readyId != null -> R.string.data_ready_heading
                    offline.pending != null -> R.string.data_preparing_heading
                    else -> R.string.data_none
                }),
                    style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                SettingsCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        if (offline.readyId != null) StorageRow(stringResource(R.string.data_download_ready,
                            storageSize(offline.readyBytes)), offline.readyBytes, max)
                        offline.pending?.let { StorageRow(stringResource(
                            if (offline.readyId != null) R.string.data_download_replacement else R.string.data_download_pending,
                            it.completed, OFFLINE_QUOTE_COUNT, storageSize(offline.pendingBytes)),
                            offline.pendingBytes, max) }
                        if (state.usageFailed) ReaderNotice(stringResource(R.string.data_usage_failed), onRefreshUsage)
                        else if (cache == null) Text(stringResource(R.string.data_loading),
                            Modifier.padding(vertical = 12.dp))
                        else StorageRow(stringResource(R.string.data_cache, storageSize(cache)), cache, max)
                        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(R.string.data_total, cache?.let { storageSize(offline.readyBytes + offline.pendingBytes + it) } ?: "—"), 
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 12.dp))
                    }
                }
                SettingsSection(stringResource(R.string.settings_reading))
                SettingsCard {
                    SettingsRow(stringResource(R.string.account_recent), R.drawable.ic_history,
                        trailing = recentCount?.toString() ?: "—")
                    HorizontalDivider()
                    SettingsRow(stringResource(R.string.account_favourites), R.drawable.ic_favourited,
                        trailing = favouritesCount?.toString() ?: "—")
                }
                SettingsSection(stringResource(R.string.data_remove))
                if (hasDownloads && state.reclaimableFailed) ReaderNotice(stringResource(R.string.data_reclaimable_failed), onRefreshUsage)
                if (state.actionFailed || state.working) Text(
                    stringResource(if (state.working) R.string.data_working else R.string.data_action_failed),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                SettingsCard {
                    SettingsRow(stringResource(R.string.data_delete_downloads), R.drawable.ic_delete,
                        detail = if (hasDownloads) state.reclaimableBytes?.let { storageSize(it) } ?: "—" else null,
                        danger = true, enabled = !state.working && hasDownloads,
                            modifier = Modifier.focusRequester(downloadsFocus),
                            onClick = { confirmation = DataAction.DeleteDownloads })
                    HorizontalDivider()
                    SettingsRow(stringResource(R.string.data_clear), R.drawable.ic_history,
                        detail = recentCount?.let { pluralStringResource(R.plurals.data_citations, it, it) }, danger = true,
                        enabled = !state.working && recentCount != null && recentCount > 0,
                            modifier = Modifier.focusRequester(historyFocus),
                            onClick = { confirmation = DataAction.ClearHistory })
                    HorizontalDivider()
                    SettingsRow(stringResource(R.string.data_reset), R.drawable.ic_delete_forever, danger = true,
                        enabled = !state.working, modifier = Modifier.focusRequester(resetFocus),
                            onClick = { confirmation = DataAction.Reset })
                }
            }
        }
    }
    confirmation?.let { action ->
        val (title, message, confirm) = when (action) {
            DataAction.DeleteDownloads -> Triple(R.string.data_delete_downloads,
                R.string.data_download_delete_message, R.string.data_confirm_clear)
            DataAction.ClearHistory -> Triple(R.string.data_clear, R.string.data_clear_message,
                R.string.data_confirm_clear)
            DataAction.Reset -> Triple(R.string.data_reset, R.string.data_reset_message, R.string.data_confirm_reset)
        }
        val cancelFocus = remember { FocusRequester() }
        LaunchedEffect(action) { cancelFocus.requestFocus() }
        val dismiss = {
            confirmation = null
            returnFocus = action
        }
        AlertDialog(onDismissRequest = dismiss, shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(message), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                Button(shape = RectangleShape, onClick = {
                    confirmation = null
                    onConfirm(action)
                },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError)) {
                    Text(stringResource(confirm))
                }
            }, 
            dismissButton = {
                TextButton(shape = RectangleShape, onClick = dismiss, modifier = Modifier.focusRequester(cancelFocus)) {
                    Text(stringResource(R.string.data_cancel))
                }
            })
    }
}

@Composable
private fun StorageRow(label: String, bytes: Long, max: Long) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { (bytes.toDouble() / max).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {},
            strokeCap = StrokeCap.Butt,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            drawStopIndicator = {},
            gapSize = 0.dp)
    }
}

@Composable
private fun storageSize(bytes: Long): String {
    val size = frenchStorageSize(bytes)
    val unit = when (size.unit) {
        StorageUnit.Octets -> R.string.data_unit_bytes
        StorageUnit.Kilo -> R.string.data_unit_kilo
        StorageUnit.Mega -> R.string.data_unit_mega
        StorageUnit.Giga -> R.string.data_unit_giga
    }
    return stringResource(unit, size.number)
}
