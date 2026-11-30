package com.sportpro.app.ui.components

import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.sportpro.app.R
import com.sportpro.app.core.data.formatDuration
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/**
 * Video a pantalla completa. Sale de su lugar y crece, como las fotos, y usa EL MISMO reproductor que ya
 * lo estaba mostrando: sigue en el mismo segundo y no se descarga otra vez. Un toque pausa; se cierra con
 * la X, con «atrás» o bajándolo con el dedo. Hay uno solo para toda la app ([VideoViewer]).
 */
@Stable
class VideoViewerState(private val scope: CoroutineScope) {
    internal var key by mutableStateOf<String?>(null)
    internal var player by mutableStateOf<Player?>(null)
    internal var origin by mutableStateOf(Rect.Zero)
    internal var ratio by mutableFloatStateOf(1f)

    /** Último cuadro visto: tapa el instante en que el video cambia de lugar. */
    internal var cover by mutableStateOf<ImageBitmap?>(null)
    internal val open = Animatable(0f)
    var paused by mutableStateOf(false)
    var muted by mutableStateOf(false)
    private var motion: Job? = null

    fun isShowing(k: String) = key == k

    fun show(k: String, from: Rect, videoRatio: Float, lastFrame: ImageBitmap? = null) {
        key = k
        origin = from
        ratio = videoRatio
        cover = lastFrame
        paused = false
        muted = false
        motion?.cancel()
        motion = scope.launch {
            open.snapTo(0f)
            open.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 340f))
        }
    }

    /** Lo llama el dueño del reproductor mientras su video está a pantalla completa. */
    fun attach(k: String, p: Player, videoRatio: Float) {
        if (key != k) return
        player = p
        ratio = videoRatio
    }

    fun close() {
        if (key == null) return
        motion?.cancel()
        motion = scope.launch {
            open.animateTo(0f, spring(dampingRatio = 1f, stiffness = 480f))
            clear()
        }
    }

    /** El dueño desapareció (la publicación salió de la lista): no queda nada que mostrar. */
    fun dismiss(k: String) {
        if (key != k) return
        motion?.cancel()
        clear()
    }

    private fun clear() {
        key = null
        player = null
        cover = null
    }
}

val LocalVideoViewer = staticCompositionLocalOf<VideoViewerState?> { null }

@Composable
fun rememberVideoViewerState(): VideoViewerState {
    val scope = rememberCoroutineScope()
    return remember { VideoViewerState(scope) }
}

@Composable
fun VideoViewer(state: VideoViewerState) {
    if (state.key == null) return
    val player = state.player
    val density = LocalDensity.current
    val view = LocalView.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var area by remember { mutableStateOf(Size.Zero) }
    val drag = remember { mutableFloatStateOf(0f) }
    var drawn by remember { mutableStateOf(false) }
    BackHandler { state.close() }
    LightSystemBars()
    DisposableEffect(view, state.paused) {
        view.keepScreenOn = !state.paused
        onDispose { view.keepScreenOn = false }
    }
    if (player != null) {
        DisposableEffect(player) {
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() { drawn = true }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
    }
    val ratio = state.ratio.coerceIn(0.2f, 5f)
    // Video entero, centrado
    val full = if (area == Size.Zero) Size.Zero else min(area.width, area.height * ratio).let { Size(it, it / ratio) }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { area = Size(it.width.toFloat(), it.height.toFloat()) }
            .drawBehind { drawRect(Color.Black.copy(alpha = (state.open.value * (1f - drag.floatValue / (size.height * 0.6f))).coerceIn(0f, 1f))) }
            .pointerInput(state) {
                detectTapGestures { haptics.select(); state.paused = !state.paused }
            }
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var vertical = false
                    var total = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val d = event.changes.first().positionChange()
                        total += d
                        if (!vertical && abs(total.y) > viewConfiguration.touchSlop && abs(total.y) > abs(total.x)) vertical = true
                        if (vertical) {
                            drag.floatValue = (drag.floatValue + d.y).coerceAtLeast(-40f)
                            event.changes.forEach { it.consume() }
                        }
                    }
                    if (vertical && drag.floatValue > 120.dp.toPx()) {
                        haptics.select()
                        state.close()
                    } else if (vertical) {
                        scope.launch { Animatable(drag.floatValue).animateTo(0f, spring(stiffness = 600f)) { drag.floatValue = value } }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (full != Size.Zero) {
            val box = Modifier.requiredSize(with(density) { full.width.toDp() }, with(density) { full.height.toDp() })
            Box(
                Modifier.graphicsLayer {
                    val t = state.open.value
                    val from = state.origin
                    val shrink = 1f - (drag.floatValue / area.height).coerceIn(0f, 0.35f)
                    if (from.isEmpty) {
                        // Sin lugar de origen: aparece con un leve acercamiento
                        scaleX = (0.9f + 0.1f * t) * shrink
                        scaleY = scaleX
                        alpha = t.coerceIn(0f, 1f)
                        translationY = drag.floatValue * t
                    } else {
                        // De su sitio en la publicación al centro de la pantalla, sin deformarse
                        val start = min(from.width / full.width, from.height / full.height)
                        scaleX = (start + (1f - start) * t) * shrink
                        scaleY = scaleX
                        translationX = (from.center.x - area.width / 2) * (1f - t)
                        translationY = (from.center.y - area.height / 2) * (1f - t) + drag.floatValue * t
                    }
                }.then(box).background(Color.Black),
            ) {
                if (player != null) {
                    AndroidView(
                        factory = { TextureView(it) },
                        modifier = Modifier.fillMaxSize(),
                        update = { player.setVideoTextureView(it) },
                        onRelease = { player.clearVideoTextureView(it) },
                    )
                }
                val cover = state.cover
                if (!drawn && cover != null) Image(cover, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
        val chrome = Modifier.graphicsLayer { alpha = (state.open.value * (1f - drag.floatValue / 300f)).coerceIn(0f, 1f) }
        if (state.paused) {
            Icon(
                Icons.Filled.PlayArrow, stringResource(R.string.post_video_play), tint = Color.White,
                modifier = chrome.size(76.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(12.dp),
            )
        }
        IconButton(
            onClick = { state.close() },
            modifier = chrome.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(42.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.4f)),
        ) { Icon(Icons.Filled.Close, stringResource(R.string.photo_close), tint = Color.White) }
        if (player != null) VideoControls(state, player, chrome.align(Alignment.BottomCenter))
    }
}

/** Tiempo, barra para adelantar y sonido. Aparte: es lo único que cambia diez veces por segundo. */
@Composable
private fun VideoControls(state: VideoViewerState, player: Player, modifier: Modifier) {
    var at by remember(player) { mutableLongStateOf(player.currentPosition) }
    var total by remember(player) { mutableLongStateOf(player.duration.coerceAtLeast(0)) }
    var scrub by remember { mutableFloatStateOf(-1f) }   // -1 = nadie mueve la barra
    LaunchedEffect(player) {
        while (true) {
            at = player.currentPosition
            total = player.duration.coerceAtLeast(0)
            delay(100)
        }
    }
    Row(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))   // se lee sobre cualquier video
            .navigationBarsPadding().padding(start = 18.dp, end = 12.dp, top = 48.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val shown = if (scrub >= 0f) (scrub * total).toLong() else at
        Text(formatDuration(shown.toInt()), color = Color.White, fontSize = 12.sp)
        Slider(
            value = if (scrub >= 0f) scrub else if (total > 0) (at.toFloat() / total).coerceIn(0f, 1f) else 0f,
            onValueChange = { scrub = it },
            onValueChangeFinished = {
                if (total > 0 && scrub >= 0f) {
                    at = (total * scrub).toLong()
                    player.seekTo(at)
                }
                scrub = -1f
            },
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
            modifier = Modifier.weight(1f),
        )
        Text(formatDuration(total.toInt()), color = Color.White, fontSize = 12.sp)
        IconButton(onClick = { state.muted = !state.muted }, modifier = Modifier.size(42.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.4f))) {
            Icon(
                painterResource(if (state.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_on),
                stringResource(if (state.muted) R.string.post_video_sound_on else R.string.post_video_sound_off),
                tint = Color.White, modifier = Modifier.size(21.dp),
            )
        }
    }
}
