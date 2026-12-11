package fr.dansmonchat.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.MotionDurationScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import fr.dansmonchat.model.OFFLINE_QUOTE_COUNT
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
private fun animationActive(): Boolean {
    val owner = LocalLifecycleOwner.current
    var active by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> active = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return active
}

@Composable
private fun motionEnabled(): Boolean =
    rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor != 0f

private const val SPINNER_STEP_MS = 225L
private const val FLASH_MS = 500L
private const val BLINK_INTERVAL_MS = 3000L
private const val BLINK_MS = 140L
private const val GRID_COLUMNS = 25
private const val GRID_ROWS = 4
private val spinnerPositions = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1)

@Composable
internal fun PixelSpinner(modifier: Modifier = Modifier) {
    val active = animationActive()
    val motion = motionEnabled()
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(active, motion) {
        step = 0
        if (active && motion) {
            while (true) {
                delay(SPINNER_STEP_MS)
                step = (step + 1) % spinnerPositions.size
            }
        }
    }
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.clearAndSetSemantics {}) {
        val cell = (size.minDimension - 2.dp.toPx()) / 2
        spinnerPositions.forEachIndexed { index, (x, y) ->
            drawRect(
                if (index == step) accent else track,
                Offset(x * (cell + 2.dp.toPx()), y * (cell + 2.dp.toPx())),
                Size(cell, cell),
            )
        }
    }
}

@Composable
internal fun DownloadPixels(batchId: Long, completed: Int, modifier: Modifier = Modifier) {
    val active = animationActive()
    val motion = motionEnabled()
    var previous by remember(batchId) { mutableIntStateOf(completed.coerceIn(0, OFFLINE_QUOTE_COUNT)) }
    var flashStart by remember(batchId) { mutableIntStateOf(0) }
    var flashEnd by remember(batchId) { mutableIntStateOf(0) }
    LaunchedEffect(batchId, completed, active, motion) {
        val count = completed.coerceIn(0, OFFLINE_QUOTE_COUNT)
        if (active && count > previous && motion) {
            flashStart = previous
            flashEnd = count
            previous = count
            delay(FLASH_MS)
            flashEnd = flashStart
        } else {
            previous = count
            flashEnd = flashStart
        }
    }
    val accent = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceVariant
    val flash = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.fillMaxWidth().height(42.dp).clearAndSetSemantics {}) {
        val gap = 2.dp.toPx()
        val cell = minOf(
            (size.width - gap * (GRID_COLUMNS - 1)) / GRID_COLUMNS,
            (size.height - gap * (GRID_ROWS - 1)) / GRID_ROWS,
        )
        val left = (size.width - (cell * GRID_COLUMNS + gap * (GRID_COLUMNS - 1))) / 2
        repeat(OFFLINE_QUOTE_COUNT) { i ->
            val color = when {
                i in flashStart until flashEnd -> flash
                i < completed -> accent
                else -> empty
            }
            val position = Offset(left + (i % GRID_COLUMNS) * (cell + gap), (i / GRID_COLUMNS) * (cell + gap))
            drawRect(color, position, Size(cell, cell))
        }
    }
}

private val catRows = listOf(
    ".#.........#.", ".##.......##.", ".###.....###.", ".###########.", "#############",
    "###oo###oo###", "###uu###uu###", "######n######", "#############", ".###########.", "..#########..",
)

@Composable
internal fun PixelCat(modifier: Modifier = Modifier) {
    val active = animationActive()
    val motion = motionEnabled()
    var blink by remember { mutableStateOf(false) }
    val snap = remember { Animatable(1f) }
    var assembled by remember { mutableStateOf(false) }
    LaunchedEffect(active, motion) {
        blink = false
        if (active && motion) {
            if (!assembled) {
                assembled = true
                snap.snapTo(0f)
                snap.animateTo(1f, tween(500))
            } else {
                snap.snapTo(1f)
            }
            while (true) {
                delay(BLINK_INTERVAL_MS)
                blink = true
                delay(BLINK_MS)
                blink = false
            }
        } else snap.snapTo(1f)
    }
    val body = MaterialTheme.colorScheme.outline
    val eye = MaterialTheme.colorScheme.surface
    val accent = MaterialTheme.colorScheme.primary
    val pupil = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.aspectRatio(13f / 11f).clearAndSetSemantics {}) {
        val c = size.width / 13
        catRows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch != '.') {
                    val color = when (ch) {
                        'n' -> accent
                        'o' -> if (blink) body else eye
                        'u' -> pupil
                        else -> body
                    }
                    val scatter = (1f - snap.value) * c * 2
                    val position = Offset(
                        x * c + ((x * 7 + y * 3) % 5 - 2) * scatter,
                        y * c + ((x * 3 + y * 7) % 5 - 2) * scatter,
                    )
                    drawRect(color, position, Size(c + .1f, c + .1f))
                }
            }
        }
    }
}

@Composable
internal fun FavouriteBurst(saved: Boolean) {
    val active = animationActive()
    val motion = motionEnabled()
    var previous by remember { mutableStateOf(saved) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(saved, active, motion) {
        if (active && saved && !previous && motion) {
            previous = saved
            progress.snapTo(0f)
            progress.animateTo(1f, tween(600))
        } else {
            previous = saved
            progress.snapTo(1f)
        }
    }
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(48.dp).clearAndSetSemantics {}) {
        if (progress.value < 1f) repeat(12) { i ->
            val angle = i * 2 * PI / 12
            val radius = 10.dp.toPx() + 24.dp.toPx() * progress.value
            val cell = 6.dp.toPx()
            val position = Offset(
                center.x + cos(angle).toFloat() * radius - cell / 2,
                center.y + sin(angle).toFloat() * radius - cell / 2,
            )
            drawRect(color.copy(alpha = 1f - progress.value), position, Size(cell, cell))
        }
    }
}

@Composable
internal fun AboutPixels(modifier: Modifier = Modifier) {
    val active = animationActive()
    val motion = motionEnabled()
    var visible by remember { mutableStateOf(false) }
    val animate = active && motion && visible
    val twinkle = if (animate) {
        rememberInfiniteTransition(label = "About field").animateFloat(
            initialValue = .22f,
            targetValue = .4f,
            animationSpec = infiniteRepeatable(tween(2400), RepeatMode.Reverse),
            label = "Cell opacity",
        )
    } else null
    val touchFade = remember { Animatable(0f) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    var touchVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(touchVersion, animate) {
        if (touch != null && animate) {
            touchFade.snapTo(1f)
            touchFade.animateTo(0f, tween(FLASH_MS.toInt()))
        } else touchFade.snapTo(0f)
        touch = null
    }
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        modifier.clearAndSetSemantics {}
            .onVisibilityChanged(minFractionVisible = 0.02f) { visible = it }
            .pointerInput(animate) {
                if (!animate) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.firstOrNull { it.pressed }?.let {
                            touch = it.position
                            touchVersion++
                        }
                    }
                }
            },
    ) {
        val cell = 11.dp.toPx()
        val pitch = 13.dp.toPx()
        val cols = (size.width / pitch).toInt()
        val rows = (size.height / pitch).toInt()
        val baseAlpha = twinkle?.value ?: .22f
        repeat(rows) { y ->
            repeat(cols) { x ->
                val edge = kotlin.math.abs((x + .5f) / cols - .5f) * 2
                val point = Offset(x * pitch, y * pitch)
                val near = animate && touchFade.value > 0f &&
                    touch?.let { (point - it).getDistance() < pitch * 2 } == true
                if (near || (edge > .45f && ((x * 37 + y * 17) % 11) < (edge * 7).toInt())) {
                    val alpha = if (near) .22f + .78f * touchFade.value else baseAlpha
                    drawRect(color.copy(alpha = alpha), point, Size(cell, cell))
                }
            }
        }
    }
}

@Composable
internal fun AboutMark(modifier: Modifier = Modifier) {
    val active = animationActive()
    val motion = motionEnabled()
    val snap = remember { Animatable(1f) }
    var assembled by remember { mutableStateOf(false) }
    LaunchedEffect(active, motion) {
        if (active && !assembled && motion) {
            assembled = true
            snap.snapTo(0f)
            snap.animateTo(1f, tween(650, easing = LinearEasing))
        } else snap.snapTo(1f)
    }
    val color = MaterialTheme.colorScheme.onPrimary
    Canvas(modifier.clearAndSetSemantics {}) {
        val cell = size.width / 14
        repeat(6) { y ->
            repeat(14) { x ->
                if ((y < 2 && x < 10) || (y >= 4 && x >= 3)) {
                    val start = ((3 * x + 5 * y) % 6) * .04f
                    val progress = FastOutSlowInEasing.transform(((snap.value - start) / .8f).coerceIn(0f, 1f))
                    val scatter = (1f - progress) * cell * 2
                    val position = Offset(
                        x * cell + ((x * 7 + y * 3) % 5 - 2) * scatter,
                        y * cell + ((x * 3 + y * 7) % 5 - 2) * scatter,
                    )
                    drawRect(color.copy(alpha = progress), position, Size(cell + .1f, cell + .1f))
                }
            }
        }
    }
}
