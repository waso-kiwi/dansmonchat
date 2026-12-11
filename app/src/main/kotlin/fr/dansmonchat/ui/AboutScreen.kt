package fr.dansmonchat.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import fr.dansmonchat.BuildConfig
import fr.dansmonchat.R

private val sourceLinks = listOf(
    R.string.about_site to "https://danstonchat.com/",
    R.string.about_publisher to "https://danstonchat.com/a-propos-faq",
    R.string.about_terms to "https://danstonchat.com/mentions-legales",
)

@Composable
internal fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        SettingsBack(onBack)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(start = 18.dp,
            end = 18.dp, bottom = 24.dp)) {
            SettingsTitle(stringResource(R.string.about_title))
            Box(Modifier.fillMaxWidth()) {
              AboutPixels(Modifier.matchParentSize())
              Column(Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primary, RectangleShape),
                    contentAlignment = Alignment.Center) {
                    AboutMark(Modifier.size(width = 56.dp, height = 24.dp))
                }
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
            Text(stringResource(R.string.about_credit), style = MaterialTheme.typography.bodyLarge)
            SettingsSection(stringResource(R.string.about_source))
            SettingsCard {
                sourceLinks.forEachIndexed { index, (label, url) ->
                    if (index > 0) HorizontalDivider()
                    SettingsRow(stringResource(label), R.drawable.ic_external_link,
                        detail = url.removePrefix("https://"), onClick = {
                        failed = try {
                            context.startActivity(Intent(Intent.ACTION_VIEW,
                                url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
                            false
                        } catch (_: ActivityNotFoundException) {
                            true
                        } catch (_: SecurityException) {
                            true
                        }
                    })
                }
            }
            Text(stringResource(R.string.about_luciole), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 20.dp))
            Text(stringResource(R.string.about_material_icons), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            if (failed) ReaderNotice(stringResource(R.string.about_no_browser))
        }
    }
}
