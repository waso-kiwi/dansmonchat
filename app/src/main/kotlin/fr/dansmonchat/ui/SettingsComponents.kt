package fr.dansmonchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import fr.dansmonchat.R

@Composable
internal fun SettingsSection(title: String) {
    Text(title.uppercase(), style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 1.3.em),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp).semantics { heading() })
}

@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RectangleShape, color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder)) {
        Column(content = content)
    }
}

@Composable
internal fun SettingsRow(label: String, icon: Int, modifier: Modifier = Modifier, detail: String? = null,
    trailing: String? = null, 
    danger: Boolean = false, enabled: Boolean = true, onClick: (() -> Unit)? = null) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val action = if (onClick == null) modifier else modifier.clickable(enabled = enabled, role = Role.Button,
        onClick = onClick)
    Row(action.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (enabled) color else color.copy(alpha = .38f))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium,
                color = if (enabled) color else color.copy(alpha = .38f))
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) {
            val unavailable = stringResource(R.string.account_count_unavailable)
            Text(trailing, style = MaterialTheme.typography.labelLarge,
                modifier = if (trailing == "—") Modifier.semantics { contentDescription = unavailable } else Modifier)
        }
        if (onClick != null && !danger) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp))
    }
}

@Composable
internal fun SettingsBack(onBack: () -> Unit, enabled: Boolean = true) {
    val chrome = LocalReaderChrome.current
    Surface(
        modifier = Modifier.padding(start = 18.dp).size(48.dp),
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, chrome.tileBorder),
    ) {
        IconButton(shape = RectangleShape, onClick = onBack, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
        }
    }
}

@Composable
internal fun SettingsTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.headlineLarge.copy(
            platformStyle = PlatformTextStyle(includeFontPadding = true),
        ),
        modifier = Modifier.padding(top = 6.dp).semantics { heading() },
    )
}
