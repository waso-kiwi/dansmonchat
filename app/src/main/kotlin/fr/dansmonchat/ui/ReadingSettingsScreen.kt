package fr.dansmonchat.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import fr.dansmonchat.BuildConfig
import fr.dansmonchat.R
import fr.dansmonchat.model.ContentBlock
import fr.dansmonchat.model.OfflineStatus
import fr.dansmonchat.model.ReadingPreferences
import fr.dansmonchat.model.ReadingSize
import fr.dansmonchat.model.ReadingSpacing
import fr.dansmonchat.model.ReadingTheme
import fr.dansmonchat.model.SpeakerSpan

private val themes = listOf(ReadingTheme.System to R.string.settings_system,
    ReadingTheme.Light to R.string.settings_light, ReadingTheme.Dark to R.string.settings_dark)
private val sizes = listOf(ReadingSize.System to R.string.settings_system,
    ReadingSize.Large to R.string.settings_large, ReadingSize.ExtraLarge to R.string.settings_extra_large)
private val spacings = listOf(ReadingSpacing.Standard to R.string.settings_standard,
    ReadingSpacing.Relaxed to R.string.settings_relaxed)

@Composable
internal fun ReadingSettingsScreen(preferences: ReadingPreferences, offline: OfflineStatus,
    onTheme: (ReadingTheme) -> Unit, onSize: (ReadingSize) -> Unit, onSpacing: (ReadingSpacing) -> Unit,
    onOpenData: () -> Unit, onOpenAbout: () -> Unit, onBack: () -> Unit, storageNotice: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        SettingsBack(onBack)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            storageNotice()
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 24.dp)) {
                SettingsTitle(stringResource(R.string.settings_title))
                SettingsSection(stringResource(R.string.settings_reading))
                SettingsCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SettingGroup(R.string.settings_theme, themes, preferences.theme, onTheme)
                        SettingGroup(R.string.settings_size, sizes, preferences.size, onSize)
                        SettingGroup(R.string.settings_spacing, spacings, preferences.spacing, onSpacing)
                    }
                }
                SettingsSection(stringResource(R.string.settings_preview))
                SettingsCard {
                    val sample = stringResource(R.string.settings_sample)
                    val blocks = remember(sample) {
                        var offset = 0
                        val spans = sample.lines().map { line ->
                            val name = line.substringBefore(' ')
                            SpeakerSpan(offset, offset + name.length, name).also { offset += line.length + 1 }
                        }
                        listOf(ContentBlock.Text(sample, spans))
                    }
                    Column(Modifier.padding(16.dp)) { Transcript(blocks) }
                    HorizontalDivider()
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.settings_preview_author),
                            style = MaterialTheme.typography.labelLarge.forReading())
                        Text(stringResource(R.string.settings_preview_comment),
                            style = MaterialTheme.typography.bodyMedium.inReadingFont().forReading().copy(
                                lineHeight = if (preferences.spacing == ReadingSpacing.Relaxed) 1.8.em else 1.5.em,
                            ))
                    }
                }
                SettingsSection(stringResource(R.string.settings_data_app))
                SettingsCard {
                    SettingsRow(stringResource(R.string.data_title), R.drawable.ic_storage,
                        detail = stringResource(when {
                            offline.readyId != null -> R.string.offline_ready
                            offline.pending != null -> R.string.offline_queued
                            else -> R.string.data_none
                        }),
                            onClick = onOpenData)
                    HorizontalDivider()
                    SettingsRow(stringResource(R.string.about_title), R.drawable.ic_info,
                        detail = stringResource(R.string.about_version, BuildConfig.VERSION_NAME), onClick = onOpenAbout)
                }
            }
        }
    }
}

@Composable
private fun <T> SettingGroup(@StringRes label: Int, options: List<Pair<T, Int>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 8.dp))
        val vertical = LocalDensity.current.fontScale >= 1.3f
        val track = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant,
            RectangleShape).padding(4.dp).selectableGroup()
        @Composable fun Option(value: T, text: Int, modifier: Modifier) {
            val active = value == selected
            Surface(modifier = modifier, shape = RectangleShape,
                color = if (active) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant,
                border = if (active) BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface) else null) {
                Box(Modifier.selectable(selected = active, role = Role.RadioButton, onClick = { onSelect(value) })
                    .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center) {
                    Text(stringResource(text),
                        style = if (active) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                        
                        color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (vertical) Column(track, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (value, text) -> Option(value, text, Modifier.fillMaxWidth()) }
        } else Row(track, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (value, text) -> Option(value, text, Modifier.weight(1f)) }
        }
    }
}
