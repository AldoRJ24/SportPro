package com.sportpro.app.ui.chat

import android.net.Uri
import android.util.Size as AndroidSize
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.sportpro.app.R
import com.sportpro.app.core.chat.VoiceNote
import com.sportpro.app.core.chat.VoicePlayer
import com.sportpro.app.core.chat.VoiceRecorder
import com.sportpro.app.core.data.ChatItem
import com.sportpro.app.core.data.ChatMessage
import com.sportpro.app.core.data.ChatPerson
import com.sportpro.app.core.data.ChatPost
import com.sportpro.app.core.data.formatDuration
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.VideoViewer
import com.sportpro.app.ui.components.rememberVideoViewerState
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Rect
import com.sportpro.app.ui.feed.PostImage
import com.sportpro.app.ui.feed.PostImages
import com.sportpro.app.ui.feed.newPostPlayer
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.LiveRed
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val MineBrush = Brush.linearGradient(listOf(BrandBlueBright, BrandBlue))

/** Un mensaje: cita, contenido, reacciones y estado. Deslizar a la derecha responde; doble toque reacciona. */
@Composable
internal fun MessageRow(
    item: ChatItem,
    person: ChatPerson?,
    player: VoicePlayer,
    onReply: () -> Unit,
    onReact: () -> Unit,
    onLongPress: () -> Unit,
    onFailed: () -> Unit,
    onOpenPost: (String) -> Unit,
    onOpenVideo: () -> Unit,
    onOpenAuthor: () -> Unit,
) {
    val m = item.message
    val out = item.outgoing
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val reply by rememberUpdatedState(onReply)
    val canReply = out == null && !m.deleted
    Box(
        Modifier.fillMaxWidth().padding(top = if (item.joinedAbove) 2.dp else 8.dp)
            .then(
                if (!canReply) Modifier else Modifier.pointerInput(m.id) {
                    val limit = 64.dp.toPx()
                    var armed = false
                    detectHorizontalDragGestures(
                        onDragStart = { armed = false },
                        onDragEnd = {
                            if (armed) reply()
                            scope.launch { pull.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                        },
                        onDragCancel = { scope.launch { pull.animateTo(0f) } },
                    ) { change, dx ->
                        val next = (pull.value + dx * 0.6f).coerceIn(0f, limit * 1.25f)
                        if (next > 0f) change.consume()
                        if (!armed && next >= limit) {
                            armed = true
                            haptics.tap()
                        } else if (armed && next < limit) {
                            armed = false
                        }
                        scope.launch { pull.snapTo(next) }
                    }
                },
            ),
    ) {
        // Flecha que aparece al deslizar
        Text(
            "↩", fontSize = 22.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = (pull.value / 64.dp.toPx()).coerceIn(0f, 1f) },
        )
        Row(
            Modifier.fillMaxWidth().offset { IntOffset(pull.value.roundToInt(), 0) },
            horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom,
        ) {
            if (!m.mine) {
                // La foto solo va junto al último mensaje del bloque
                if (item.joinedBelow) Spacer(Modifier.width(36.dp))
                else Avatar(person?.name.orEmpty(), person?.photo, 28.dp, Modifier.clip(CircleShape).clickable(onClick = onOpenAuthor))
                if (!item.joinedBelow) Spacer(Modifier.width(8.dp))
            }
            if (out?.error != null) {
                IconButton(onClick = onFailed, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Warning, stringResource(R.string.chat_failed_title), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp)) }
            }
            Column(horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start) {
                m.reply?.let { r ->
                    Column(Modifier.padding(bottom = 3.dp), horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start) {
                        Text(
                            stringResource(if (r.mine) R.string.chat_quoted_me else R.string.chat_quoted),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                        Row(Modifier.widthIn(max = 250.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                            Text(r.text.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                val gestures = Modifier.pointerInput(m.id, m.deleted, out != null) {
                    detectTapGestures(
                        onDoubleTap = { if (out == null && !m.deleted) onReact() },
                        onLongPress = { onLongPress() },
                    )
                }
                Box {
                    Box(Modifier.graphicsLayer { alpha = if (out != null && out.error == null) 0.72f else 1f }) {
                        Content(item, player, gestures, onOpenPost, onOpenVideo, onReact, onLongPress)
                    }
                    out?.progress?.let { p ->
                        if (m.kind == "image" || m.kind == "video") CircularProgressIndicator({ p }, Modifier.align(Alignment.Center).size(46.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.3f))
                    }
                }
                val reactions = m.reactions.orEmpty()
                if (reactions.isNotEmpty()) {
                    Row(
                        Modifier.offset(y = (-7).dp).padding(horizontal = 8.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.background).padding(2.dp)
                            .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 7.dp, vertical = 2.dp),
                    ) { Text(reactions.map { it.emoji }.distinct().joinToString("") + if (reactions.size > 1) " ${reactions.size}" else "", fontSize = 13.sp) }
                }
                if (out?.error != null) {
                    Text(stringResource(R.string.chat_not_sent), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.clickable(onClick = onFailed).padding(4.dp))
                }
            }
        }
    }
}

@Composable
private fun Content(
    item: ChatItem,
    player: VoicePlayer,
    gestures: Modifier,
    onOpenPost: (String) -> Unit,
    onOpenVideo: () -> Unit,
    onReact: () -> Unit,
    onLongPress: () -> Unit,
) {
    val m = item.message
    val chat = LocalAppContainer.current.chat
    val big = 22.dp
    val small = 6.dp
    val shape = if (m.mine) {
        RoundedCornerShape(big, if (item.joinedAbove) small else big, if (item.joinedBelow) small else big, big)
    } else {
        RoundedCornerShape(if (item.joinedAbove) small else big, big, big, if (item.joinedBelow) small else big)
    }
    val onBubble = if (m.mine) Color.White else MaterialTheme.colorScheme.onSurface
    val bubble = Modifier.clip(shape).background(if (m.mine) MineBrush else SolidColor(MaterialTheme.colorScheme.surfaceVariant))
    when {
        m.deleted -> Text(
            stringResource(R.string.chat_unsent), style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).padding(horizontal = 14.dp, vertical = 9.dp),
        )
        m.kind == "image" || m.kind == "video" -> {
            val local = item.outgoing?.source
            val frame = Modifier.width(if (m.ratio >= 1f) 250.dp else 200.dp).aspectRatio(m.ratio).clip(shape)
            when {
                local != null -> LocalPreview(local.toUri(), frame.then(gestures))
                m.kind == "image" && m.path != null ->
                    // Tocar o mantener presionada la abre en grande; doble toque reacciona
                    PostImage(
                        m.path, frame, description = stringResource(R.string.chat_kind_image), zoomKey = "chat-" + m.id,
                        onDoubleTap = onReact, onLongPress = onLongPress, tapOpens = true, url = { chat.urls.url(it) },
                    )
                else -> Box(frame.pointerInput(m.id) { detectTapGestures(onTap = { onOpenVideo() }, onDoubleTap = { onReact() }, onLongPress = { onLongPress() }) }, contentAlignment = Alignment.Center) {
                    m.thumb?.let { PostImage(it, Modifier.fillMaxSize(), url = { p -> chat.urls.url(p) }) }
                    Icon(
                        Icons.Filled.PlayArrow, stringResource(R.string.post_video_play), tint = Color.White,
                        modifier = Modifier.size(54.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(9.dp),
                    )
                    Text(
                        formatDuration(m.durationMs), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        m.kind == "audio" -> VoiceBubble(m, player, bubble.then(gestures), onBubble)
        m.kind == "post" -> SharedPost(m.post, Modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), gestures, onOpenPost)
        else -> Text(
            m.body, color = onBubble, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.widthIn(max = 280.dp).then(bubble).then(gestures).padding(horizontal = 15.dp, vertical = 9.dp),
        )
    }
}

/** Foto o video que todavía se está subiendo: se ve desde el celular. */
@Composable
private fun LocalPreview(uri: Uri, modifier: Modifier) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { context.contentResolver.loadThumbnail(uri, AndroidSize(640, 640), null).asImageBitmap() }.getOrNull() }
    }
    Box(modifier.background(MaterialTheme.colorScheme.outlineVariant)) {
        image?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
    }
}

/** Nota de voz: botón, onda que se llena al sonar y duración. Tocar la onda adelanta. */
@Composable
private fun VoiceBubble(m: ChatMessage, player: VoicePlayer, modifier: Modifier, tint: Color) {
    val chat = LocalAppContainer.current.chat
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val current = player.currentId == m.id
    val bars = m.waveform ?: List(40) { 20 }
    Row(modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { haptics.select(); m.path?.let { p -> scope.launch { player.toggle(m.id, p) { chat.urls.url(it) } } } },
            modifier = Modifier.size(42.dp),
        ) {
            if (current && player.playing) PauseIcon(tint) else Icon(Icons.Filled.PlayArrow, stringResource(R.string.post_video_play), tint = tint, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.width(4.dp))
        Canvas(
            Modifier.width(150.dp).height(34.dp).pointerInput(m.id) { detectTapGestures { at -> player.seek(m.id, at.x / size.width) } },
        ) {
            val done = if (current) player.progress.floatValue else 0f
            drawBars(bars.map { it / 100f }, done, tint)
        }
        Spacer(Modifier.width(10.dp))
        val total = m.durationMs ?: 0
        Text(formatDuration(if (current) (total * (1f - player.progress.floatValue)).toInt() else total), color = tint, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(34.dp))
    }
}

@Composable
private fun PauseIcon(tint: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width * 0.28f
        drawRoundRect(tint, Offset(size.width * 0.12f, 0f), Size(w, size.height), CornerRadius(w / 3))
        drawRoundRect(tint, Offset(size.width * 0.60f, 0f), Size(w, size.height), CornerRadius(w / 3))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBars(levels: List<Float>, done: Float, tint: Color) {
    if (levels.isEmpty()) return
    val step = size.width / levels.size
    val w = step * 0.58f
    levels.forEachIndexed { i, level ->
        val h = (size.height * level).coerceAtLeast(w)
        drawRoundRect(
            tint.copy(alpha = if ((i + 0.5f) / levels.size <= done) 1f else 0.42f),
            Offset(i * step + (step - w) / 2, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2),
        )
    }
}

/** Publicación compartida: foto, autor y texto. Si ya no se puede ver, se dice. */
@Composable
private fun SharedPost(post: ChatPost?, modifier: Modifier, gestures: Modifier, onOpenPost: (String) -> Unit) {
    val feed = LocalAppContainer.current.feed
    val id = post?.id
    Column(modifier.width(236.dp).then(if (id != null) Modifier.clickable { onOpenPost(id) } else gestures)) {
        if (id == null) {
            Text(stringResource(R.string.post_gone_title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            return@Column
        }
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(post.author.orEmpty(), post.photo, 28.dp)
            Spacer(Modifier.width(8.dp))
            Text(post.author.orEmpty(), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        post.thumb?.let { t ->
            Box(contentAlignment = Alignment.Center) {
                PostImage(t, Modifier.fillMaxWidth().aspectRatio(1f), url = { feed.mediaUrl(it) })
                if (post.video) Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(8.dp))
            }
        }
        if (!post.text.isNullOrBlank()) Text(post.text, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
        else Spacer(Modifier.height(10.dp))
    }
}

/** Tres puntos que laten: la otra persona está escribiendo. */
@Composable
internal fun TypingBubble() {
    val t = rememberInfiniteTransition(label = "typing")
    Row(
        Modifier.padding(start = 36.dp, top = 8.dp).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        repeat(3) { i ->
            val y = t.animateFloat(0f, 1f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse, StartOffset(i * 140)), label = "dot")
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Box(Modifier.size(8.dp).graphicsLayer { translationY = -5.dp.toPx() * y.value; alpha = 0.5f + 0.5f * y.value }.clip(CircleShape).background(color))
        }
    }
}

// ---------------- Grabar una nota de voz ----------------

/** Estado de la grabación: nivel del micrófono, tiempo y cuánto se deslizó para cancelar. */
@Stable
internal class VoiceRecording(private val recorder: VoiceRecorder) {
    var active by mutableStateOf(false)
    var cancelling by mutableStateOf(false)
    val elapsed = mutableLongStateOf(0L)
    val slide = mutableFloatStateOf(0f)
    val levels = mutableStateListOf<Float>()
    lateinit var onNote: (VoiceNote) -> Unit
    lateinit var onShort: () -> Unit
    lateinit var onError: () -> Unit
    lateinit var onStart: () -> Unit

    fun start(): Boolean {
        onStart()
        if (!recorder.start()) {
            onError()
            return false
        }
        levels.clear()
        elapsed.longValue = 0
        slide.floatValue = 0f
        cancelling = false
        active = true
        return true
    }

    fun sample() {
        val v = recorder.sample()
        levels += v
        if (levels.size > 46) levels.removeAt(0)
        elapsed.longValue = recorder.elapsedMs
    }

    /** Suelta el dedo: envía, o descarta si se deslizó a cancelar. */
    fun finish(cancel: Boolean) {
        if (!active) return
        active = false
        if (cancel) {
            recorder.cancel()
            return
        }
        val note = recorder.stop()
        if (note != null) onNote(note) else onShort()
    }

    fun dispose() {
        active = false
        recorder.cancel()
    }
}

@Composable
internal fun rememberVoiceRecording(onNote: (VoiceNote) -> Unit, onShort: () -> Unit, onError: () -> Unit, onStart: () -> Unit): VoiceRecording {
    val context = LocalContext.current
    val state = remember { VoiceRecording(VoiceRecorder(context.applicationContext)) }
    state.onNote = onNote
    state.onShort = onShort
    state.onError = onError
    state.onStart = onStart
    LaunchedEffect(state.active) {
        while (state.active) {
            state.sample()
            if (state.elapsed.longValue >= VoiceRecorder.MAX_MS - 1_500) state.finish(cancel = false)   // llegó al máximo: se envía
            delay(60)
        }
    }
    // Salir del chat o cambiar de app a media grabación la descarta
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { onPauseOrDispose { state.dispose() } }
    return state
}

/** Micrófono: mantener para grabar, soltar para enviar, deslizar a la izquierda para cancelar. */
@Composable
internal fun MicButton(recording: VoiceRecording, allowed: Boolean, onAsk: () -> Unit) {
    val haptics = rememberHaptics()
    val ask by rememberUpdatedState(onAsk)
    val can by rememberUpdatedState(allowed)
    val grow = remember { Animatable(1f) }
    LaunchedEffect(recording.active) { grow.animateTo(if (recording.active) 1.35f else 1f, spring(dampingRatio = 0.55f, stiffness = 500f)) }
    Box(
        // El gesto se mide en una caja quieta; lo que se mueve y crece es el dibujo de adentro
        Modifier.size(48.dp).pointerInput(Unit) {
                val limit = 96.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!can) {
                        ask()
                        return@awaitEachGesture
                    }
                    if (!recording.start()) return@awaitEachGesture
                    haptics.confirm()
                    while (true) {
                        val event = awaitPointerEvent()
                        val c = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val dx = (c.position.x - down.position.x).coerceAtMost(0f)
                        recording.slide.floatValue = dx
                        val over = dx < -limit
                        if (over != recording.cancelling) {
                            recording.cancelling = over
                            haptics.tap()
                        }
                        c.consume()
                    }
                    val cancel = recording.cancelling
                    recording.finish(cancel)
                    if (cancel) haptics.reject() else haptics.select()
                    recording.slide.floatValue = 0f
                }
            },
    ) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { scaleX = grow.value; scaleY = grow.value; translationX = recording.slide.floatValue * 0.35f }
                .clip(CircleShape)
                .background(if (recording.active) (if (recording.cancelling) MaterialTheme.colorScheme.outline else LiveRed) else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_mic), stringResource(R.string.chat_record),
                tint = if (recording.active) Color.White else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** Mientras se graba: punto rojo, tiempo, onda en vivo y «desliza para cancelar». */
@Composable
internal fun RecordingBar(recording: VoiceRecording, modifier: Modifier) {
    val blink = rememberInfiniteTransition(label = "rec").animateFloat(1f, 0.25f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "rec")
    Row(
        modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).graphicsLayer { alpha = blink.value }.clip(CircleShape).background(LiveRed))
        Spacer(Modifier.width(8.dp))
        Text(formatDuration(recording.elapsed.longValue.toInt()), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(38.dp))
        val tint = MaterialTheme.colorScheme.primary
        Canvas(Modifier.width(84.dp).height(26.dp)) { drawBars(recording.levels.takeLast(22).map { it.coerceIn(0.08f, 1f) }, 1f, tint) }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(if (recording.cancelling) R.string.chat_release_cancel else R.string.chat_slide_cancel),
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (recording.cancelling) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Video del chat a pantalla completa: el mismo visor de las publicaciones, con su propio reproductor. */
@OptIn(UnstableApi::class)
@Composable
internal fun FullscreenVideo(m: ChatMessage, onClose: () -> Unit) {
    val context = LocalContext.current
    val chat = LocalAppContainer.current.chat
    val viewer = rememberVideoViewerState()
    val player = remember(m.id) { newPostPlayer(context) }
    var ratio by remember { mutableFloatStateOf(m.ratio) }
    var shown by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    viewer.paused = true
                    player.seekTo(0)
                }
            }
        })
        onDispose { player.release() }
    }
    LaunchedEffect(player) {
        viewer.show(m.id, Rect.Zero, ratio, m.thumb?.let(PostImages::peek))
        shown = true
        val path = m.path ?: return@LaunchedEffect
        val url = chat.urls.url(path) ?: return@LaunchedEffect
        player.setMediaItem(MediaItem.Builder().setUri(url).setCustomCacheKey(path).build())
        player.prepare()
    }
    if (viewer.isShowing(m.id)) SideEffect { viewer.attach(m.id, player, ratio) }
    LaunchedEffect(player, viewer.paused) { player.playWhenReady = !viewer.paused }
    LaunchedEffect(player, viewer.muted) { player.volume = if (viewer.muted) 0f else 1f }
    LaunchedEffect(shown, viewer.isShowing(m.id)) { if (shown && !viewer.isShowing(m.id)) onClose() }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { onPauseOrDispose { viewer.paused = true } }
    VideoViewer(viewer)
}
