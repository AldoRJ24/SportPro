package com.sportpro.app.ui.feed

import com.sportpro.app.ui.components.LocalVideoViewer
import com.sportpro.app.ui.components.PhotoGallery
import com.sportpro.app.ui.components.zoomable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.sportpro.app.R
import com.sportpro.app.core.data.PostMedia
import com.sportpro.app.core.data.formatDuration
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Fotos y miniaturas de las publicaciones. Son privadas: se bajan con un enlace temporal. Se guardan en
 * memoria y en la carpeta de caché de la app (para no gastar datos cada vez) y se borran al cerrar sesión.
 */
object PostImages {
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    @Volatile private var dir: File? = null
    private const val DISK_LIMIT = 60L * 1024 * 1024

    fun install(context: Context) {
        dir = File(context.cacheDir, "post-images")
    }

    fun peek(path: String): ImageBitmap? = memory.get(path)?.asImageBitmap()

    suspend fun load(path: String, url: suspend (String) -> String?): ImageBitmap? {
        peek(path)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val file = dir?.let { File(it.apply { mkdirs() }, sha(path)) }
                if (file == null || !file.exists()) {
                    val link = url(path) ?: return@runCatching null
                    val conn = URL(link).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 20_000
                    val bytes = try {
                        if (conn.responseCode != 200) return@runCatching null
                        conn.inputStream.use { it.readBytes() }
                    } finally {
                        conn.disconnect()
                    }
                    // Primero a un temporal: si se corta, no queda una foto a medias en la caché
                    file?.let { f -> File(f.path + ".tmp").run { writeBytes(bytes); renameTo(f) }; trim() }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } else {
                    file.setLastModified(System.currentTimeMillis())
                    BitmapFactory.decodeFile(file.path)
                }
            }.getOrNull()
        }?.also { memory.put(path, it) }?.asImageBitmap()
    }

    private fun trim() {
        val files = dir?.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= DISK_LIMIT) return
            total -= f.length()
            f.delete()
        }
    }

    fun clear() {
        memory.evictAll()
        runCatching { dir?.deleteRecursively() }
        VideoCache.clear()
    }

    private fun sha(path: String): String =
        MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Caché de video (100 MB): al volver a ver uno no se descarga otra vez. */
@OptIn(UnstableApi::class)
private object VideoCache {
    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache = cache ?: SimpleCache(
        File(context.applicationContext.cacheDir, "post-videos"),
        LeastRecentlyUsedCacheEvictor(100L * 1024 * 1024),
        StandaloneDatabaseProvider(context.applicationContext),
    ).also { cache = it }

    @Synchronized
    fun clear() {
        cache?.let { c -> runCatching { c.keys.toList().forEach { c.removeResource(it) } } }
    }
}

/** Reproductor con caché (publicaciones e historias). */
@OptIn(UnstableApi::class)
internal fun newPostPlayer(context: Context): ExoPlayer {
    val source = CacheDataSource.Factory()
        .setCache(VideoCache.get(context))
        .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    return ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(source)).build()
}

/** Con o sin sonido, para todos los videos a la vez (como en Instagram: empiezan en silencio). */
private var videosMuted by mutableStateOf(true)

/** Imagen privada por su ruta. Mientras carga, un fondo liso. */
@Composable
fun PostImage(
    path: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    description: String? = null,
    background: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    /** Distinto de null: la foto se puede ampliar (pellizco o mantener presionada). */
    zoomKey: String? = null,
    onTap: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    /** Ruta de la versión grande, si [path] es una miniatura. */
    largePath: String? = null,
    onLongPress: (() -> Unit)? = null,
    /** Un toque la abre a pantalla completa (chats). */
    tapOpens: Boolean = false,
    /** Las demás fotos, para pasar de una a otra a pantalla completa. */
    gallery: PhotoGallery? = null,
    /** De dónde sale el enlace; por defecto, el bucket de publicaciones. */
    url: (suspend (String) -> String?)? = null,
) {
    val feed = LocalAppContainer.current.feed
    val link: suspend (String) -> String? = { p -> if (url != null) url(p) else feed.mediaUrl(p) }
    val image by produceState(PostImages.peek(path), path) { value = PostImages.load(path, link) }
    val img = image
    val zoom = if (zoomKey == null) Modifier else Modifier.zoomable(
        zoomKey, image, pinch = largePath == null, onTap = onTap, onDoubleTap = onDoubleTap, onLongPress = onLongPress, tapOpens = tapOpens, gallery = gallery,
        large = largePath?.let { big -> suspend { PostImages.load(big, link) } },
    )
    Box(modifier.background(background).then(zoom)) {
        if (img != null) Image(img, contentDescription = description, contentScale = contentScale, modifier = Modifier.fillMaxSize())
    }
}

/**
 * Fotos (se deslizan) o video de una publicación. Doble toque = me gusta, con el corazón grande.
 * [playing]: esta publicación es la que manda en pantalla; su video se reproduce.
 */
@Composable
fun PostMediaBlock(media: List<PostMedia>, playing: Boolean, onDoubleTap: () -> Unit, modifier: Modifier = Modifier, controls: Boolean = false) {
    if (media.isEmpty()) return
    val heart = remember { Animatable(0f) }
    val haptics = rememberHaptics()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val like = {
        haptics.toggle(true)
        onDoubleTap()
        scope.launch {
            heart.snapTo(0.3f)
            heart.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
            delay(220)
            heart.animateTo(0f, tween(180))
        }
        Unit
    }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val first = media.first()
        if (first.isVideo) {
            PostVideo(first, playing, onDoubleTap = like, controls = controls, modifier = Modifier.fillMaxWidth().aspectRatio(first.ratio))
        } else {
            val pager = rememberPagerState { media.size }
            val feed = LocalAppContainer.current.feed
            val gallery = remember(media) {
                PhotoGallery(media.map { it.path }, load = { PostImages.load(it) { p -> feed.mediaUrl(p) } }, onPage = { i -> scope.launch { pager.scrollToPage(i) } })
            }
            HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(first.ratio), beyondViewportPageCount = 1) { i ->
                // Un toque = pantalla completa; doble toque = me gusta; dos dedos = ampliar en su sitio
                PostImage(
                    media[i].path, Modifier.fillMaxSize(),
                    description = stringResource(R.string.post_photo),
                    zoomKey = media[i].path, onDoubleTap = like, tapOpens = true, gallery = gallery,
                )
            }
            if (media.size > 1) {
                Text(
                    "${pager.currentPage + 1}/${media.size}",
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 9.dp, vertical = 4.dp),
                )
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(media.size) { i ->
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (i == pager.currentPage) Color.White else Color.White.copy(alpha = 0.45f)))
                    }
                }
            }
        }
        // Corazón del doble toque: se lee solo al dibujar
        Icon(
            Icons.Filled.Favorite, contentDescription = null, tint = Color.White,
            modifier = Modifier.size(104.dp).graphicsLayer {
                alpha = heart.value.coerceIn(0f, 1f)
                scaleX = heart.value
                scaleY = heart.value
            },
        )
    }
}

/**
 * Video de una publicación. Solo el que está en pantalla tiene reproductor (los demás muestran su
 * portada): así no se gastan datos ni memoria. Un toque lo abre a pantalla completa (con
 * sonido y en el mismo segundo), mantenerlo presionado lo pausa y el parlante activa el sonido.
 */
@OptIn(UnstableApi::class)
@Composable
private fun PostVideo(media: PostMedia, playing: Boolean, onDoubleTap: () -> Unit, controls: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val feed = LocalAppContainer.current.feed
    val haptics = rememberHaptics()
    val viewer = LocalVideoViewer.current
    val viewerKey = remember(media.path) { media.path + "#" + System.nanoTime() }
    val expanded = viewer != null && viewer.isShowing(viewerKey)
    val active = playing || expanded
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var held by remember(media.path) { mutableStateOf(false) }
    val paused = held || (expanded && viewer.paused)
    val silent = if (expanded) viewer.muted else videosMuted
    val texture = remember { arrayOfNulls<TextureView>(1) }
    var started by remember(media.path) { mutableStateOf(false) }
    val progress = remember(media.path) { mutableFloatStateOf(0f) }
    var videoRatio by remember(media.path) { mutableFloatStateOf(media.ratio) }
    val doubleTap by rememberUpdatedState(onDoubleTap)

    val player = if (!active) null else remember(media.path) {
        newPostPlayer(context).apply { repeatMode = Player.REPEAT_MODE_ONE }
    }
    if (player != null) {
        DisposableEffect(player) {
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() { started = true }
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.width > 0 && size.height > 0) videoRatio = size.width * size.pixelWidthHeightRatio / size.height
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
                viewer?.dismiss(viewerKey)
                player.release()
                started = false
            }
        }
        LaunchedEffect(player) {
            val url = feed.mediaUrl(media.path) ?: return@LaunchedEffect
            // El enlace cambia cada hora: la caché usa la ruta, que no cambia
            player.setMediaItem(MediaItem.Builder().setUri(url).setCustomCacheKey(media.path).build())
            player.prepare()
        }
        LaunchedEffect(player, paused) { player.playWhenReady = !paused }
        LaunchedEffect(player, silent) { player.volume = if (silent) 0f else 1f }
        if (expanded) SideEffect { viewer.attach(viewerKey, player, videoRatio) }
        LaunchedEffect(player) {
            while (true) {
                val total = player.duration
                progress.floatValue = if (total > 0) player.currentPosition.toFloat() / total else 0f
                delay(100)
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.playWhenReady = false }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { player.playWhenReady = !paused }
    }

    Box(
        modifier.onGloballyPositioned { bounds = it.boundsInRoot() }
            // A pantalla completa su sitio queda vacío: es EL video el que sale, no una copia
            .graphicsLayer { alpha = if (expanded) 0f else 1f }
            .background(Color.Black)
            .pointerInput(viewerKey) {
                detectTapGestures(
                    onDoubleTap = { doubleTap() },
                    onLongPress = { haptics.select(); held = true },
                    onPress = { tryAwaitRelease(); held = false },
                    onTap = {
                        haptics.tap()
                        // El último cuadro (o la portada) cubre el instante del cambio
                        val frame = if (started) texture[0]?.bitmap?.asImageBitmap() else media.thumb?.let(PostImages::peek)
                        viewer?.show(viewerKey, bounds, videoRatio, frame)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (player != null) {
            AndroidView(
                factory = { TextureView(it) },
                modifier = Modifier.aspectRatio(videoRatio, matchHeightConstraintsFirst = videoRatio < media.ratio),
                update = {
                    texture[0] = it
                    if (!expanded) player.setVideoTextureView(it)
                },
                onRelease = { player.clearVideoTextureView(it); texture[0] = null },
            )
        }
        // La portada queda hasta que sale el primer cuadro: no hay parpadeo negro
        if (!started) media.thumb?.let { PostImage(it, Modifier.fillMaxSize(), ContentScale.Fit, background = Color.Black) }
        if (player == null) {
            Icon(
                Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.post_video_play), tint = Color.White,
                modifier = Modifier.size(58.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(10.dp),
            )
        }
        if (!started) {
            Text(
                formatDuration(media.durationMs),
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        IconButton(
            onClick = { videosMuted = !videosMuted },
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
        ) {
            Icon(
                painterResource(if (videosMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_on),
                contentDescription = stringResource(if (videosMuted) R.string.post_video_sound_on else R.string.post_video_sound_off),
                tint = Color.White, modifier = Modifier.size(20.dp),
            )
        }
        if (controls && player != null && started) {
            var dragging by remember { mutableStateOf(false) }
            var at by remember { mutableFloatStateOf(0f) }
            Slider(
                value = if (dragging) at else progress.floatValue.coerceIn(0f, 1f),
                onValueChange = { dragging = true; at = it },
                onValueChangeFinished = {
                    if (player.duration > 0) player.seekTo((player.duration * at).toLong())
                    dragging = false
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 56.dp, bottom = 4.dp).height(38.dp),
            )
        } else if (started) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).drawBehind {
                    drawRect(Color.White.copy(alpha = 0.3f))
                    drawRect(Color.White, size = size.copy(width = size.width * progress.floatValue.coerceIn(0f, 1f)))
                },
            )
        }
    }
}
