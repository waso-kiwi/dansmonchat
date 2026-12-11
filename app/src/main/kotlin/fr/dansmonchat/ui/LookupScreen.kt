package fr.dansmonchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.dansmonchat.R
import fr.dansmonchat.data.LookupResult
import fr.dansmonchat.data.RequestProblem
import fr.dansmonchat.model.Quote

@Composable
internal fun LookupScreen(
    input: String,
    state: LookupState,
    onInputChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    onNearby: (Long) -> Unit,
    onFound: (Long) -> Unit,
    fieldAtTop: Boolean,
    featuredSuggestion: Quote?,
    suggestions: List<Quote>,
    onSuggestion: (Long) -> Unit,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = {
        focus.clearFocus()
        keyboard?.hide()
        onSubmit()
    }
    val fieldColor = MaterialTheme.colorScheme.surface
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(horizontal = 18.dp),
    ) {
        val showHeading = !fieldAtTop || maxHeight >= 360.dp
        Column(Modifier.fillMaxSize()) {
            val headingArea = if (fieldAtTop) Modifier
                else Modifier.weight(1f).verticalScroll(rememberScrollState())
            Column(headingArea, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showHeading) {
                    Text(
                        stringResource(R.string.lookup_title),
                        modifier = Modifier.padding(top = 18.dp).semantics { heading() },
                        style = MaterialTheme.typography.headlineLarge,
                    )
                }
                if (!fieldAtTop && (featuredSuggestion != null || suggestions.isNotEmpty())) {
                    Text(
                        stringResource(R.string.lookup_to_read),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    featuredSuggestion?.let { Suggestion(it, featured = true, onSuggestion) }
                    if (suggestions.isNotEmpty()) {
                        SuggestionRows(suggestions, onSuggestion)
                    }
                }
            }
            Spacer(Modifier.height(if (fieldAtTop) 14.dp else 8.dp))
            OutlinedTextField(
                value = input,
                onValueChange = onInputChanged,
                label = { Text(stringResource(R.string.lookup_input)) },
                isError = state == LookupState.Invalid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                trailingIcon = {
                    IconButton(shape = RectangleShape, onClick = submit, enabled = state != LookupState.Loading, modifier = Modifier.padding(end = 6.dp).size(48.dp).background(MaterialTheme.colorScheme.primary, RectangleShape)) {
                        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.lookup_open), tint = MaterialTheme.colorScheme.onPrimary)
                    }
                },
                shape = RectangleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = fieldColor,
                    unfocusedContainerColor = fieldColor,
                    errorContainerColor = fieldColor,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (fieldAtTop) {
                LookupStatus(state, submit, onNearby, onFound, Modifier.weight(1f).verticalScroll(rememberScrollState()))
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun LookupStatus(
    state: LookupState,
    submit: () -> Unit,
    onNearby: (Long) -> Unit,
    onFound: (Long) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (state) {
            LookupState.Idle -> Unit
            LookupState.Invalid -> Text(
                stringResource(R.string.lookup_invalid),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            LookupState.Loading -> LookupStatusCard {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PixelSpinner(Modifier.size(24.dp))
                    Text(stringResource(R.string.lookup_searching))
                }
            }
            is LookupState.Failed -> LookupStatusCard {
                if (state.problem == RequestProblem.Offline) {
                    PixelCat(Modifier.size(width = 72.dp, height = 61.dp))
                } else {
                    Icon(painterResource(R.drawable.ic_warning), null, tint = LocalReaderChrome.current.onWarning)
                }
                Text(
                    stringResource(if (state.problem == RequestProblem.Offline) R.string.lookup_offline else state.problem.messageId),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(shape = RectangleShape, onClick = submit, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.retry))
                }
            }
            is LookupState.Result -> when (val result = state.value) {
                is LookupResult.Found -> SuggestionRows(listOf(result.quote), onFound)
                is LookupResult.Missing -> {
                    LookupStatusCard {
                        PixelCat(Modifier.size(width = 72.dp, height = 61.dp))
                        Text(
                            if (result.number == null) stringResource(R.string.lookup_link_missing)
                            else stringResource(R.string.lookup_number_missing, result.number),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    if (result.nearby.isNotEmpty()) {
                        Text(stringResource(R.string.lookup_nearby), style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                        SuggestionRows(result.nearby, onNearby)
                    }
                }
            }
        }
    }
}

@Composable
private fun LookupStatusCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun SuggestionRows(quotes: List<Quote>, onSuggestion: (Long) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalReaderChrome.current.tileBorder),
    ) {
        Column {
            quotes.forEachIndexed { index, quote ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
                Suggestion(quote, featured = false, onSuggestion)
            }
        }
    }
}

@Composable
private fun Suggestion(quote: Quote, featured: Boolean, onSuggestion: (Long) -> Unit) {
    val tag = Modifier.testTag("lookup-suggestion-${quote.postId}")
    if (featured) {
        QuoteCard(quote, tag, horizontalMargin = 0.dp, previewTurns = 3) { onSuggestion(quote.postId) }
        return
    }
    Row(
        tag.fillMaxWidth().clickable(role = Role.Button) { onSuggestion(quote.postId) }
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(quote.displayTitle(), style = MaterialTheme.typography.titleMedium)
            if (quote.namedTitle != null) {
                Text(stringResource(R.string.quote_reference, quote.publicNumber),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
