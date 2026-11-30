package com.sportpro.app.ui.feed

import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.util.UnstableApi
import com.sportpro.app.R
import com.sportpro.app.core.data.ReportReason
import com.sportpro.app.core.data.Story
import com.sportpro.app.core.data.StoryViewer
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.core.data.timeAgo
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.LightSystemBars
import com.sportpro.app.ui.components.SkeletonRows
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.LiveRed
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.launch

/** Burbujas con historias, en el orden de Inicio: al terminar una se pasa a la siguiente. */
object StoryQueue {
    var items: List<Pair<String, String>> = emptyList()
}

/**
 * Visor de historias a pantalla completa: barras de avance arriba, tocar a la derecha o izquierda para
 * pasar, mantener presionado para pausar y deslizar hacia abajo para cerrar. El autor ve quién la vio.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryViewerScreen(kind: String, id: String, onClose: () -> Unit, onOpenProfile: (String, String) -> Unit) {
    val container = LocalAppContainer.current
    LightSystemBars()
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val queue = remember { StoryQueue.items.ifEmpty { listOf(kind to id) } }
    var group by remember { mutableIntStateOf(queue.indexOf(kind to id).coerceAtLeast(0)) }
    var stories by remember { mutableStateOf<List<Story>?>(null) }
    var index by remember { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var viewers by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var resumed by remember { mutableStateOf(true) }
    val progress = remember { mutableFloatStateOf(0f) }
    val pull = remember { Animatable(0f) }
    val close by rememberUpdatedState(onClose)
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }

    LaunchedEffect(group) {
        stories = null
        val (k, i) = queue[group]
        try {
            val list = container.feed.stories(k, i)
            if (list.isEmpty()) {
                if (group < queue.lastIndex) group++ else close()
            } else {
                index = list.indexOfFirst { !it.seen }.coerceAtLeast(0)   // sigue donde se quedó
                stories = list
            }
        } catch (e: Exception) {
            message = e.friendlyMessage()
        }
    }
    val story = stories?.getOrNull(index)
    fun next() {
        val list = stories ?: return
        when {
            index < list.lastIndex -> index++
            group < queue.lastIndex -> group++
            else -> close()
        }
    }
    fun previous() {
        when {
            index > 0 -> index--
            group > 0 -> group--
            else -> progress.floatValue = 0f
        }
    }
    val paused = held || menu || reporting || viewers || !resumed || !loaded
    LaunchedEffect(story?.id) {
        progress.floatValue = 0f
        loaded = false
        message = null
        story?.let { s -> if (!s.isMine) runCatching { container.feed.storySeen(s.id) } }
    }
    LaunchedEffect(story?.id, paused) {
        val s = story ?: return@LaunchedEffect
        if (paused) return@LaunchedEffect
        var last = withFrameMillis { it }
        while (progress.floatValue < 1f) {
            withFrameMillis { now ->
                progress.floatValue += (now - last).toFloat() / s.showMs
                last = now
            }
        }
        next()
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .graphicsLayer {
                translationY = pull.value
                val k = 1f - (pull.value / size.height).coerceIn(0f, 0.3f)
                scaleX = k
                scaleY = k
            }
            .pointerInput(stories) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = System.currentTimeMillis()
                    held = true
                    var dragged = 0f
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        dragged += c.position.y - c.previousPosition.y
                        if (dragged > viewConfiguration.touchSlop) {
                            scope.launch { pull.snapTo(dragged) }
                            c.consume()
                        }
                    }
                    held = false
                    when {
                        dragged > 120.dp.toPx() -> { haptics.select(); close() }
                        dragged > viewConfiguration.touchSlop -> scope.launch { pull.animateTo(0f, spring(stiffness = 500f)) }
                        System.currentTimeMillis() - start < 260 -> { haptics.select(); if (down.position.x < size.width * 0.32f) previous() else next() }
                    }
                }
            },
    ) {
        val s = story
        if (s != null) {
            if (s.isVideo) StoryVideo(s, play = !held && !menu && !reporting && !viewers && resumed) { loaded = true } else StoryImage(s) { loaded = true }
        } else if (message == null) {
            SkeletonRows(3, Modifier.align(Alignment.Center))
        }
        // Sombras para leer encima de cualquier foto
        Spacer(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent))))
        Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(200.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))))

        Column(Modifier.statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val count = stories?.size ?: 1
                repeat(count) { i ->
                    Spacer(
                        Modifier.weight(1f).height(3.dp).drawBehind {
                            val r = CornerRadius(size.height / 2)
                            drawRoundRect(Color.White.copy(alpha = 0.32f), cornerRadius = r)
                            val part = if (i < index) 1f else if (i == index) progress.floatValue.coerceIn(0f, 1f) else 0f
                            drawRoundRect(Color.White, size = size.copy(width = size.width * part), cornerRadius = r)
                        },
                    )
                }
            }
            if (s != null) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).clickable(interactionSource = null, indication = null) { close(); onOpenProfile("user", s.authorId) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(s.authorName.orEmpty(), s.authorPhoto, 38.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(s.authorName.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            Text(listOfNotNull(s.academyName, timeAgo(s.createdAt)).joinToString(" · "), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                    if (s.canDelete || s.canReport) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.post_options), tint = Color.White) }
                            DropdownMenu(menu, { menu = false }) {
                                if (s.canReport) DropdownMenuItem({ Text(stringResource(R.string.story_report), color = MaterialTheme.colorScheme.error) }, { menu = false; reporting = true })
                                if (s.canDelete) {
                                    DropdownMenuItem({ Text(stringResource(R.string.story_delete), color = MaterialTheme.colorScheme.error) }, {
                                        menu = false
                                        scope.launch {
                                            try {
                                                container.feed.deleteStory(s.id)
                                                val rest = stories.orEmpty().filterNot { it.id == s.id }
                                                if (rest.isEmpty()) next() else { index = index.coerceAtMost(rest.lastIndex); stories = rest }
                                            } catch (e: Exception) {
                                                message = e.friendlyMessage()
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    }
                    IconButton(onClick = { close() }) { Icon(Icons.Filled.Close, stringResource(R.string.photo_close), tint = Color.White) }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
            message?.let { Text(it, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) }
            if (s != null) {
                if (s.caption.isNotBlank()) {
                    Text(s.caption, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (s.isMine) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.16f)).clickable { haptics.select(); viewers = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(R.drawable.ic_eye), null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.story_views, s.views ?: 0, s.likes ?: 0), color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = {
                            val on = !s.liked
                            haptics.toggle(on)
                            stories = stories?.map { if (it.id == s.id) it.copy(liked = on) else it }
                            scope.launch { runCatching { container.feed.storySeen(s.id, on) } }
                        }) {
                            Icon(
                                if (s.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, stringResource(R.string.post_card_me_gusta),
                                tint = if (s.liked) LiveRed else Color.White, modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (reporting && story != null) {
        ReportDialog(stringResource(R.string.story_report), story.caption, onDismiss = { reporting = false }) { reason: ReportReason ->
            reporting = false
            scope.launch {
                message = try {
                    container.feed.reportStory(story.id, reason)
                    com.sportpro.app.core.AppText.get(R.string.comment_report_sent)
                } catch (e: Exception) {
                    e.friendlyMessage()
                }
            }
        }
    }
    if (viewers && story != null) {
        ModalBottomSheet(onDismissRequest = { viewers = false }) {
            val list by produceState<List<StoryViewer>?>(null, story.id) { value = runCatching { container.feed.storyViewers(story.id) }.getOrDefault(emptyList()) }
            Text(stringResource(R.string.story_viewers), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            val rows = list
            if (rows == null) SkeletonRows(3)
            else LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding()) {
                if (rows.isEmpty()) item { Text(stringResource(R.string.story_no_views), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(rows, key = { it.userId }) { v ->
                    Row(
                        Modifier.fillMaxWidth().clickable { viewers = false; close(); onOpenProfile("user", v.userId) }.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(v.name, v.photo, 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(v.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (v.liked) Icon(Icons.Filled.Favorite, null, tint = LiveRed, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryImage(s: Story, onReady: () -> Unit) {
    val feed = LocalAppContainer.current.feed
    val image by produceState(PostImages.peek(s.path), s.path) { value = PostImages.load(s.path) { feed.mediaUrl(it) } }
    val ready by rememberUpdatedState(onReady)
    LaunchedEffect(image, s.id) { if (image != null) ready() }
    val img = image
    if (img != null) Image(img, contentDescription = s.caption, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
}

@OptIn(UnstableApi::class)
@Composable
private fun StoryVideo(s: Story, play: Boolean, onReady: () -> Unit) {
    val context = LocalContext.current
    val feed = LocalAppContainer.current.feed
    val ready by rememberUpdatedState(onReady)
    var ratio by remember(s.id) { mutableFloatStateOf(9f / 16f) }
    val player = remember(s.id) { newPostPlayer(context) }
    DisposableEffect(player) {
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() = ready()
            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }
        })
        onDispose { player.release() }
    }
    LaunchedEffect(player) {
        val url = feed.mediaUrl(s.path) ?: return@LaunchedEffect
        player.setMediaItem(androidx.media3.common.MediaItem.Builder().setUri(url).setCustomCacheKey(s.path).build())
        player.prepare()
    }
    LaunchedEffect(player, play) { player.playWhenReady = play }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { android.view.TextureView(it) },
            modifier = Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 0.5f),
            update = { player.setVideoTextureView(it) },
        )
    }
}
