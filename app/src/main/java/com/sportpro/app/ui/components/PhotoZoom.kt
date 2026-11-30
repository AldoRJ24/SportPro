package com.sportpro.app.ui.components

import com.sportpro.app.ui.theme.LocalIsDark
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.positionChanged
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.sportpro.app.R
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Zoom de fotos como en Instagram. Dos formas:
 *  - PELLIZCAR con dos dedos: la foto se agranda por encima de toda la pantalla siguiendo los dedos y,
 *    al soltarla, vuelve sola a su lugar;
 *  - MANTENER PRESIONADA: la foto sale de su lugar y se abre a pantalla completa, donde se puede
 *    pellizcar, dar doble toque, moverla, y bajarla con el dedo para cerrar. Si es parte de una [PhotoGallery],
 *    se desliza hacia los lados para ver las demás.
 * Hay un solo [PhotoZoomState] para toda la app; [PhotoZoomHost] lo dibuja encima de todo.
 */
/** Fotos que van juntas (una publicación). [onPage] avisa cuál se está viendo, para volver a ese mismo lugar. */
class PhotoGallery(val paths: List<String>, val load: suspend (String) -> ImageBitmap?, val onPage: (Int) -> Unit)

@Stable
class PhotoZoomState(private val scope: CoroutineScope) {
    internal var image by mutableStateOf<ImageBitmap?>(null)
    internal var key by mutableStateOf<String?>(null)
    internal var origin by mutableStateOf(Rect.Zero)
    internal var viewer by mutableStateOf(false)
    internal var crop by mutableStateOf(ContentScale.Crop)
    internal var gallery by mutableStateOf<PhotoGallery?>(null)
    internal val scale = Animatable(1f)
    internal val offset = Animatable(Offset.Zero, Offset.VectorConverter)

    /** Visor: 0 = en su lugar de origen, 1 = a pantalla completa. */
    internal val open = Animatable(0f)

    internal fun isShowing(k: String) = key == k

    // ---- Pellizco ----
    internal fun start(k: String, img: ImageBitmap, bounds: Rect) {
        if (viewer) return
        key = k
        image = img
        origin = bounds
        crop = ContentScale.Crop
        scope.launch { scale.snapTo(1f) }
        scope.launch { offset.snapTo(Offset.Zero) }
    }

    /** [centroid] en coordenadas de pantalla: el punto entre los dedos se queda bajo los dedos. */
    internal fun transform(zoom: Float, pan: Offset, centroid: Offset) {
        val old = scale.value
        val now = (old * zoom).coerceIn(1f, 5f)
        val center = origin.center + offset.value
        val moved = offset.value + pan + (center - centroid) * (now / old - 1f)
        scope.launch { scale.snapTo(now) }
        scope.launch { offset.snapTo(moved) }
    }

    internal fun release() {
        val k = key
        scope.launch { offset.animateTo(Offset.Zero, spring(dampingRatio = 0.85f, stiffness = 420f)) }
        scope.launch {
            scale.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 420f))
            if (key == k && !viewer) { key = null; image = null }
        }
    }

    // ---- Visor ----
    fun openViewer(k: String, img: ImageBitmap, bounds: Rect, photos: PhotoGallery? = null) {
        gallery = photos
        key = k
        image = img
        origin = bounds
        viewer = true
        scope.launch {
            scale.snapTo(1f)
            offset.snapTo(Offset.Zero)
            open.snapTo(0f)
            open.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 320f))
        }
    }

    /** Cambia la miniatura por la foto grande cuando termina de cargar. */
    fun improve(k: String, img: ImageBitmap) {
        if (viewer && key == k) image = img
    }

    internal fun close() {
        scope.launch { scale.animateTo(1f, spring(stiffness = 700f)) }
        scope.launch { offset.animateTo(Offset.Zero, spring(stiffness = 500f)) }
        scope.launch {
            open.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 420f))
            viewer = false
            key = null
            image = null
            gallery = null
        }
    }
}

val LocalPhotoZoom = staticCompositionLocalOf<PhotoZoomState?> { null }

@Composable
fun rememberPhotoZoomState(): PhotoZoomState {
    val scope = rememberCoroutineScope()
    return remember { PhotoZoomState(scope) }
}

/**
 * Hace ampliable una foto. [pinch] = también con dos dedos desde su lugar. [onTap] y [onDoubleTap] son
 * los toques normales de la foto. [large] entrega la versión grande (para abrir desde una miniatura).
 */
fun Modifier.zoomable(
    key: String,
    image: ImageBitmap?,
    pinch: Boolean = true,
    onTap: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    /** Reemplaza a «mantener presionada = ampliar». */
    onLongPress: (() -> Unit)? = null,
    /** Un toque también la amplía. */
    tapOpens: Boolean = false,
    gallery: PhotoGallery? = null,
    large: (suspend () -> ImageBitmap?)? = null,
): Modifier = composed {
    val zoom = LocalPhotoZoom.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val img by rememberUpdatedState(image)
    val tap by rememberUpdatedState(onTap)
    val double by rememberUpdatedState(onDoubleTap)
    val big by rememberUpdatedState(large)
    val hold by rememberUpdatedState(onLongPress)
    val photos by rememberUpdatedState(gallery)
    val open = {
        val bmp = img
        if (zoom != null && bmp != null) {
            haptics.tap()
            zoom.openViewer(key, bmp, bounds, photos)
            big?.let { load -> scope.launch { load()?.let { zoom.improve(key, it) } } }
        }
    }
    this
        .onGloballyPositioned { bounds = it.boundsInRoot() }
        // Mientras está ampliada, su sitio queda vacío: es LA foto la que sale, no una copia
        .graphicsLayer { alpha = if (zoom?.isShowing(key) == true) 0f else 1f }
        .then(
            if (!pinch || zoom == null) Modifier else Modifier.pointerInput(key) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var active = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val down = event.changes.count { it.pressed }
                        if (down >= 2) {
                            val bmp = img
                            if (!active && bmp != null) {
                                active = true
                                haptics.select()
                                zoom.start(key, bmp, bounds)
                            }
                            if (active) {
                                zoom.transform(event.calculateZoom(), event.calculatePan(), bounds.topLeft + event.calculateCentroid(useCurrent = true))
                                event.changes.forEach { it.consume() }
                            }
                        } else if (active || down == 0) {
                            break
                        }
                    }
                    if (active) zoom.release()
                }
            },
        )
        .pointerInput(key) {
            detectTapGestures(
                onTap = { _ -> if (tapOpens) open() else tap?.invoke() },
                onDoubleTap = double?.let { d -> { _ -> d() } },
                onLongPress = { _ -> hold?.invoke() ?: open() },
            )
        }
}

/** Dibuja la foto ampliada por encima de toda la app. Va una sola vez, al final de la pantalla principal. */
@Composable
fun PhotoZoomHost(state: PhotoZoomState) {
    if (state.viewer) {
        PhotoViewer(state)
        return
    }
    val img = state.image ?: return
    val density = LocalDensity.current
    run {
        // Pellizco: fondo que se oscurece y la foto siguiendo los dedos
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = ((state.scale.value - 1f) * 0.6f).coerceIn(0f, 0.72f))) }) {
            Image(
                img, contentDescription = null, contentScale = state.crop,
                modifier = Modifier
                    .offset { IntOffset(state.origin.left.roundToInt(), state.origin.top.roundToInt()) }
                    .requiredSize(with(density) { state.origin.width.toDp() }, with(density) { state.origin.height.toDp() })
                    .graphicsLayer {
                        scaleX = state.scale.value
                        scaleY = state.scale.value
                        translationX = state.offset.value.x
                        translationY = state.offset.value.y
                    },
            )
        }
    }
}

@Composable
private fun PhotoViewer(state: PhotoZoomState) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var area by remember { mutableStateOf(Size.Zero) }
    val drag = remember { mutableFloatStateOf(0f) }   // cuánto se bajó la foto para cerrar
    val gallery = remember { state.gallery }
    val paths = remember { gallery?.paths ?: listOfNotNull(state.key) }
    val images = remember { mutableStateMapOf<String, ImageBitmap>().apply { state.key?.let { k -> state.image?.let { put(k, it) } } } }
    val pager = rememberPagerState(paths.indexOf(state.key).coerceAtLeast(0)) { paths.size }
    BackHandler { state.close() }
    LightSystemBars()

    fun photo(path: String): ImageBitmap? = (if (path == state.key) state.image else null) ?: images[path]
    fun fitted(img: ImageBitmap): Size = min(area.width / img.width, area.height / img.height).let { Size(img.width * it, img.height * it) }
    fun full(): Size = photo(paths[pager.currentPage])?.let(::fitted) ?: area
    fun limit(o: Offset, s: Float): Offset {
        val f = full()
        val x = ((f.width * s - area.width) / 2).coerceAtLeast(0f)
        val y = ((f.height * s - area.height) / 2).coerceAtLeast(0f)
        return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }
    // Al pasar de foto: la de la publicación pasa también (debajo), así al cerrar vuelve a su sitio
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.drop(1).collect { i ->
            haptics.select()
            state.key = paths[i]
            state.image = images[paths[i]]
            drag.floatValue = 0f
            state.scale.snapTo(1f)
            state.offset.snapTo(Offset.Zero)
            gallery?.onPage(i)
        }
    }
    val still by remember { derivedStateOf { state.scale.value <= 1.02f } }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { area = Size(it.width.toFloat(), it.height.toFloat()) }
            .drawBehind { drawRect(Color.Black.copy(alpha = (state.open.value * (1f - drag.floatValue / (size.height * 0.6f))).coerceIn(0f, 1f))) }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (state.scale.value <= 1.02f) state.close() },
                    onDoubleTap = { at ->
                        haptics.select()
                        scope.launch {
                            if (state.scale.value > 1.2f) {
                                launch { state.scale.animateTo(1f, spring(stiffness = 420f)) }
                                launch { state.offset.animateTo(Offset.Zero, spring(stiffness = 420f)) }
                            } else {
                                val to = 2.6f
                                val center = Offset(area.width / 2, area.height / 2)
                                launch { state.scale.animateTo(to, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                launch { state.offset.animateTo(limit((center - at) * (to - 1f), to), spring(dampingRatio = 0.85f, stiffness = 420f)) }
                            }
                        }
                    },
                )
            }
            // Antes que el paso de fotos: con dos dedos o ampliada, el dedo mueve la foto y no la página
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var vertical = false
                    var sideways = false
                    var pinched = false
                    var total = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.none { it.pressed }) break
                        val many = event.changes.count { it.pressed } >= 2
                        if (many || state.scale.value > 1.02f) {
                            pinched = true
                            val old = state.scale.value
                            val now = (old * event.calculateZoom()).coerceIn(0.85f, 6f)
                            val c = event.calculateCentroid(useCurrent = true)
                            if (c != Offset.Unspecified) {
                                val center = Offset(area.width / 2, area.height / 2) + state.offset.value
                                val moved = state.offset.value + event.calculatePan() + (center - c) * (now / old - 1f)
                                scope.launch { state.scale.snapTo(now) }
                                scope.launch { state.offset.snapTo(limit(moved, now)) }
                            }
                            // Solo lo que se movió: un toque quieto debe seguir contando como toque
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (!sideways && !pinched) {
                            val d = event.changes.first().positionChange()
                            total += d
                            if (!vertical && max(abs(total.x), abs(total.y)) > viewConfiguration.touchSlop) {
                                if (abs(total.y) > abs(total.x)) vertical = true else sideways = true
                            }
                            if (vertical) {
                                drag.floatValue = (drag.floatValue + d.y).coerceAtLeast(-40f)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                    if (vertical && drag.floatValue > 140.dp.toPx()) {
                        haptics.select()
                        state.close()
                    } else if (vertical) {
                        scope.launch { Animatable(drag.floatValue).animateTo(0f, spring(stiffness = 600f)) { drag.floatValue = value } }
                    }
                    if (state.scale.value < 1f) scope.launch { state.scale.animateTo(1f, spring(stiffness = 500f)) }
                }
            },
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, pageSpacing = 18.dp, userScrollEnabled = still && paths.size > 1) { i ->
            val path = paths[i]
            LaunchedEffect(path) {
                if (gallery != null && images[path] == null) gallery.load(path)?.let {
                    images[path] = it
                    if (state.key == path) state.image = it
                }
            }
            Box(Modifier.fillMaxSize()) {
                val img = photo(path)
                if (area != Size.Zero && img != null) {
                    val full = fitted(img)
                    Image(
                        img, contentDescription = stringResource(R.string.post_photo), contentScale = ContentScale.Crop,
                        modifier = Modifier
                            // Va del lugar donde estaba la foto al centro de la pantalla
                            .graphicsLayer {
                                val t = state.open.value
                                if (path != state.key) {
                                    alpha = t.coerceIn(0f, 1f)
                                    return@graphicsLayer
                                }
                                val from = state.origin
                                // Misma escala a lo ancho y a lo alto: la foto nunca se ve aplastada
                                val start = max(from.width / full.width, from.height / full.height)
                                val k = start + (1f - start) * t
                                val cx = from.center.x + (area.width / 2 - from.center.x) * t
                                val cy = from.center.y + (area.height / 2 - from.center.y) * t
                                val shrink = 1f - (drag.floatValue / area.height).coerceIn(0f, 0.35f)
                                scaleX = k * state.scale.value * shrink
                                scaleY = k * state.scale.value * shrink
                                translationX = cx - area.width / 2 + state.offset.value.x
                                // Al cerrar, lo que se bajó con el dedo se recoge junto con la foto
                                translationY = cy - area.height / 2 + state.offset.value.y + drag.floatValue * t.coerceIn(0f, 1f)
                            }
                            .align(Alignment.Center)
                            .requiredSize(with(density) { full.width.toDp() }, with(density) { full.height.toDp() }),
                    )
                }
            }
        }
        val chrome = Modifier.graphicsLayer { alpha = state.open.value.coerceIn(0f, 1f) }
        if (paths.size > 1) {
            Text(
                "${pager.currentPage + 1}/${paths.size}", color = Color.White, style = MaterialTheme.typography.labelLarge,
                modifier = chrome.align(Alignment.TopCenter).statusBarsPadding().padding(top = 20.dp)
                    .clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 6.dp),
            )
            Row(chrome.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 22.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(paths.size) { i -> Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White.copy(alpha = if (i == pager.currentPage) 1f else 0.4f))) }
            }
        }
        IconButton(
            onClick = { state.close() },
            modifier = chrome.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
        ) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.photo_close), tint = Color.White) }
    }
}

/** Mientras hay una pantalla negra (foto ampliada, historia), la hora y la batería se ven en blanco. */
@Composable
fun LightSystemBars() {
    val view = LocalView.current
    val dark = LocalIsDark.current
    DisposableEffect(view, dark) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            bars?.isAppearanceLightStatusBars = !dark
            bars?.isAppearanceLightNavigationBars = !dark
        }
    }
}
