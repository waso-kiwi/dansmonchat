package fr.dansmonchat.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal fun Modifier.feedEdgeBlur(statusInset: Dp, navigationInset: Dp, background: Color) = drawWithCache {
    val viewport = IntSize(size.width.roundToInt(), size.height.roundToInt())
    if (viewport.width == 0 || viewport.height < 2) return@drawWithCache onDrawWithContent { drawContent() }

    val source = obtainGraphicsLayer()
    val radius = 4.dp.toPx()
    val blur = BlurEffect(radius, radius, TileMode.Clamp)
    val tint = background.copy(alpha = .78f)
    val topHeight = (statusInset + 100.dp).roundToPx().coerceAtMost(viewport.height / 2)
    val bottomHeight = (navigationInset + 120.dp).roundToPx().coerceAtMost(viewport.height / 2)
    val topEdge = blurredEdge(source, viewport, topHeight, blur, tint, fromTop = true)
    val bottomEdge = blurredEdge(source, viewport, bottomHeight, blur, tint, fromTop = false)

    onDrawWithContent {
        source.record {
            drawRect(background)
            this@onDrawWithContent.drawContent()
        }
        drawLayer(source)
        topEdge(this)
        bottomEdge(this)
    }
}

private fun CacheDrawScope.blurredEdge(
    source: GraphicsLayer,
    viewport: IntSize,
    height: Int,
    effect: BlurEffect,
    tint: Color,
    fromTop: Boolean,
): DrawScope.() -> Unit {
    val visibleTop = if (fromTop) 0 else viewport.height - height
    // Sample a little past the visible edge so the blur can use nearby content.
    val sampleHeight = (height + 16.dp.roundToPx()).coerceAtMost(viewport.height)
    val sampleTop = if (fromTop) 0 else viewport.height - sampleHeight
    val sampleSize = IntSize(viewport.width, sampleHeight)
    val maskSize = IntSize(viewport.width, height)
    val mask = Brush.verticalGradient(
        0f to Color.Black,
        .24f to Color.Black.copy(alpha = .96f),
        .51f to Color.Black.copy(alpha = .61f),
        .75f to Color.Black.copy(alpha = .23f),
        .92f to Color.Black.copy(alpha = .035f),
        1f to Color.Transparent,
        startY = if (fromTop) 0f else height.toFloat(),
        endY = if (fromTop) height.toFloat() else 0f,
    )
    val blurred = obtainGraphicsLayer().apply { renderEffect = effect }
    val edge = obtainGraphicsLayer().apply { compositingStrategy = CompositingStrategy.Offscreen }

    return {
        blurred.record(size = sampleSize) {
            translate(top = -sampleTop.toFloat()) { drawLayer(source) }
        }
        edge.record(size = maskSize) {
            translate(top = (sampleTop - visibleTop).toFloat()) { drawLayer(blurred) }
            drawRect(tint)
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
        translate(top = visibleTop.toFloat()) { drawLayer(edge) }
    }
}
