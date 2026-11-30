package com.sportpro.app.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.formatDuration
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.SkeletonPosts
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.rememberNowMs
import com.sportpro.app.ui.navigation.LocalAppContainer

/** Cuadrícula de 3 columnas con las publicaciones de un perfil o de «Guardados». */
fun LazyListScope.postGrid(feed: FeedUi, emptyText: String, onOpenPost: (String) -> Unit, onEnd: () -> Unit, keyPrefix: String = "g") {
    if (feed.posts.isEmpty()) {
        if (feed.loading) {
            item(key = keyPrefix + "loading") { SkeletonPosts(1) }
        } else {
            item(key = keyPrefix + "empty") {
                Text(
                    feed.error ?: emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
                )
            }
        }
        return
    }
    val rows = feed.posts.chunked(3)
    items(rows, key = { keyPrefix + it.first().id }) { row ->
        if (row === rows.last()) LaunchedEffect(row.first().id) { onEnd() }
        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            row.forEach { p -> GridCell(p, Modifier.weight(1f)) { onOpenPost(p.id) } }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun GridCell(post: FeedPost, modifier: Modifier, onClick: () -> Unit) {
    val photo = post.media.firstOrNull()?.takeIf { !it.isVideo }
    Box(modifier.aspectRatio(0.8f).background(MaterialTheme.colorScheme.surfaceVariant).then(if (photo == null) Modifier.clickable(onClick = onClick) else Modifier)) {
        val cover = post.media.firstOrNull()?.let { m -> m.thumb ?: m.path.takeIf { !m.isVideo } }
        if (cover != null) {
            // Tocar abre la publicación; mantener presionada amplía la foto
            PostImage(
                cover, Modifier.fillMaxSize(), description = post.text.take(80),
                zoomKey = photo?.let { "grid-" + it.path }, onTap = onClick, largePath = photo?.path,
            )
        } else {
            Text(
                if (post.isSummary) "${post.homeName} ${post.homeScore ?: 0} - ${post.awayScore ?: 0} ${post.awayName}\n\n${post.text}" else post.text,
                style = MaterialTheme.typography.bodySmall,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxSize().padding(10.dp),
            )
        }
        val tag = when {
            post.isVideo -> "▶ " + formatDuration(post.media.firstOrNull()?.durationMs)
            post.media.size > 1 -> "1/${post.media.size}"
            else -> null
        }
        if (tag != null) {
            Text(
                tag, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** Una sola publicación (desde un perfil, guardados o una notificación). */
@Composable
fun PostScreen(postId: String, onBack: () -> Unit, onOpenMatch: (String) -> Unit, onOpenProfile: (String, String) -> Unit, onOpenTag: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: FeedViewModel = viewModel(key = "post-$postId") { FeedViewModel(container, FeedScope.one(postId)) }
    val feed by vm.ui.collectAsStateWithLifecycle()
    val now = rememberNowMs(30_000)
    val snack = remember { SnackbarHostState() }
    var resumed by remember { mutableStateOf(true) }
    LaunchedEffect(vm) { vm.messages.collect { snack.showSnackbar(it) } }
    LifecycleResumeEffect(vm) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val actions = rememberPostActions(vm, onOpenMatch, onOpenProfile, onOpenTag)
    SpScaffold(title = stringResource(R.string.post_title), onBack = onBack, snackbarHostState = snack) { pad ->
        val post = feed.posts.firstOrNull()
        when {
            post != null -> LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 32.dp)) {
                item { PostCard(post, now, playing = resumed, actions = actions, controls = true, modifier = Modifier.padding(horizontal = 12.dp)) }
            }
            feed.loading -> SkeletonPosts(1, Modifier.padding(pad))
            feed.error != null -> ErrorBox(feed.error.orEmpty(), onRetry = vm::load, modifier = Modifier.padding(pad))
            else -> EmptyState(stringResource(R.string.post_gone_title), stringResource(R.string.post_gone_body), Modifier.padding(pad))
        }
    }
    FeedCommentsSheet(vm, feed, now, onOpenProfile, onOpenTag)
}

/** Publicaciones de un hashtag. */
@Composable
fun TagScreen(tag: String, onBack: () -> Unit, onOpenPost: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: FeedViewModel = viewModel(key = "tag-$tag") { FeedViewModel(container, FeedScope.tag(tag)) }
    val feed by vm.ui.collectAsStateWithLifecycle()
    val empty = stringResource(R.string.tag_empty)
    LifecycleResumeEffect(vm) {
        vm.load()
        onPauseOrDispose { }
    }
    SpScaffold(title = "#$tag", onBack = onBack) { pad ->
        LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 24.dp)) {
            postGrid(feed, emptyText = empty, onOpenPost = onOpenPost, onEnd = vm::loadMore)
        }
    }
}
