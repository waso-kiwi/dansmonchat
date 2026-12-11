package fr.dansmonchat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import fr.dansmonchat.R
import kotlin.math.min

@Composable
internal fun QuoteImageViewer(
    image: ImageBitmap,
    description: String,
    onBack: () -> Unit,
) {
    var scale by remember(image) { mutableFloatStateOf(1f) }
    var offset by remember(image) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    fun updateTransform(newScale: Float, newOffset: Offset) {
        scale = newScale.coerceIn(1f, 4f)
        if (viewport.width == 0 || viewport.height == 0) {
            offset = Offset.Zero
            return
        }
        val fit = min(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
        val maxX = ((image.width * fit * scale - viewport.width) / 2f).coerceAtLeast(0f)
        val maxY = ((image.height * fit * scale - viewport.height) / 2f).coerceAtLeast(0f)
        offset = Offset(newOffset.x.coerceIn(-maxX, maxX), newOffset.y.coerceIn(-maxY, maxY))
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            TextButton(shape = RectangleShape, onClick = onBack) { Text(stringResource(R.string.image_viewer_back)) }
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()
                    .onSizeChanged {
                        viewport = it
                        updateTransform(scale, offset)
                    }
                    .pointerInput(image, viewport) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            updateTransform(scale * zoom, offset + pan)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = image,
                    contentDescription = description,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                )
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    TextButton(shape = RectangleShape, onClick = { updateTransform(scale / 1.5f, offset) }, enabled = scale > 1f) {
                        Text(stringResource(R.string.image_viewer_zoom_out))
                    }
                    TextButton(shape = RectangleShape, onClick = { updateTransform(scale * 1.5f, offset) }, enabled = scale < 4f) {
                        Text(stringResource(R.string.image_viewer_zoom_in))
                    }
                }
                TextButton(shape = RectangleShape, 
                    onClick = { updateTransform(1f, Offset.Zero) },
                    enabled = scale > 1f,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(stringResource(R.string.image_viewer_reset))
                }
            }
        }
    }
}
