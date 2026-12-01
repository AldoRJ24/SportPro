package com.sportpro.app.ui.home

import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.BrandBlue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.sportpro.app.ui.navigation.LocalGuestGate
import androidx.compose.ui.res.painterResource
import com.sportpro.app.ui.feed.StoryQueue
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.StoryBubble
import com.sportpro.app.core.data.UserContext
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.LocalUnreadCount
import com.sportpro.app.ui.components.SkeletonPosts
import com.sportpro.app.ui.components.rememberNowMs
import com.sportpro.app.ui.feed.FeedCommentsSheet
import com.sportpro.app.ui.feed.FeedViewModel
import com.sportpro.app.ui.feed.PostCard
import com.sportpro.app.ui.feed.rememberPostActions
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.LocalBottomBarInset
import com.sportpro.app.ui.theme.glassHairline
import com.sportpro.app.ui.theme.glassStyle
import com.sportpro.app.ui.theme.rememberHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val HomeBarHeight = 54.dp

/**
 * Inicio, estilo Instagram: arriba «+» (solo entrenadores y administradores de club), el nombre de la
 * app y la campana; debajo, las burbujas de a quienes sigo (en rojo si juegan ahora) y las
 * publicaciones. La barra se esconde al bajar y vuelve al subir.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    ctx: UserContext?,
    canPublish: Boolean,
    onOpenMatch: (String) -> Unit,
    onOpenProfile: (String, String) -> Unit,
    onOpenPlayer: (String) -> Unit,
    onMyProfile: () -> Unit,
    onCreatePost: () -> Unit,
    onCreateStory: () -> Unit,
    onOpenStory: (String, String) -> Unit,
    onOpenTag: (String) -> Unit,
    /** null = esta cuenta no usa mensajes. */
    onMessages: (() -> Unit)?,
    unreadChats: Int,
    onBell: () -> Unit,
) {
    val container = LocalAppContainer.current
    val feedVm: FeedViewModel = viewModel { FeedViewModel(container) }
    val feed by feedVm.ui.collectAsStateWithLifecycle()
    val now = rememberNowMs(30_000)
    val snack = remember { SnackbarHostState() }
    val haptics = rememberHaptics()
    val gate = LocalGuestGate.current   // distinto de null: se mira sin cuenta
    var stories by remember { mutableStateOf<List<StoryBubble>>(emptyList()) }
    var following by rememberSaveable { mutableStateOf(false) }
    // El indicador de recarga solo se muestra cuando la persona desliza, no en la recarga automática
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(feedVm) { feedVm.messages.collect { snack.showSnackbar(it) } }
    LaunchedEffect(snack) { snapshotFlow { snack.currentSnackbarData }.collect { if (it != null) haptics.confirm() } }
    LaunchedEffect(following) { feedVm.show(if (following) FeedScope.Following else FeedScope.Home) }
    // Al volver a Inicio se recarga, y luego cada 20 s mientras esté visible
    var visible by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        visible = true
        onPauseOrDispose { visible = false }
    }
    LaunchedEffect(visible) {
        while (visible && isActive) {
            feedVm.load()
            if (gate == null) runCatching { container.feed.storyBar() }.onSuccess { stories = it }
            delay(20_000)
        }
    }
    LaunchedEffect(pulling) {
        if (pulling) {
            delay(800)
            pulling = false
        }
    }

    val list = rememberLazyListState()
    val haze = rememberHazeState()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = LocalBottomBarInset.current
    val bar = rememberHidingBar(HomeBarHeight, list)
    val playingId by rememberPlayingPost(list, feed.posts)
    // Cerca del final se pide la siguiente página
    LaunchedEffect(list, feedVm) {
        snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 4 }
            .collect { if (it) feedVm.loadMore() }
    }
    val actions = rememberPostActions(feedVm, onOpenMatch, onOpenProfile, onOpenTag)

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).nestedScroll(bar.connection)) {
        val pull = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                haptics.tap()
                feedVm.load()
            },
            state = pull,
            // El indicador baja desde debajo de la barra, no desde el borde de la pantalla
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pull, isRefreshing = pulling,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = top + HomeBarHeight),
                )
            },
            modifier = Modifier.fillMaxSize().hazeSource(haze),
        ) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(top = top + HomeBarHeight, bottom = bottom + 24.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (gate != null) item(key = "guest") { GuestBanner(onJoin = { gate(null) }) }
                else item(key = "stories") {
                    StoryRow(
                        ctx = ctx,
                        stories = stories,
                        canPublish = canPublish,
                        onMe = { mine ->
                            when {
                                mine?.hasStory == true -> { StoryQueue.items = listOf("user" to mine.id); onOpenStory("user", mine.id) }
                                canPublish -> onCreateStory()
                                else -> onMyProfile()
                            }
                        },
                        onAddStory = onCreateStory,
                        onStory = { s ->
                            when {
                                // Jugando ahora manda sobre la historia
                                s.liveMatchId != null -> onOpenMatch(s.liveMatchId)
                                s.hasStory -> {
                                    StoryQueue.items = stories.filter { it.hasStory && it.kind != "me" }.map { it.kind to it.id }
                                    onOpenStory(s.kind, s.id)
                                }
                                s.kind == "player" -> onOpenPlayer(s.id)
                                else -> onOpenProfile(s.kind, s.id)
                            }
                        },
                    )
                }
                // Primera carga: siluetas de publicaciones en lugar de una pantalla vacía
                if (feed.posts.isEmpty() && feed.loading) item { SkeletonPosts() }
                if (feed.posts.isEmpty() && !feed.loading) {
                    item {
                        EmptyState(
                            stringResource(
                                when {
                                    feed.error != null -> R.string.home_no_se_pudieron_cargar_las
                                    following -> R.string.home_following_empty
                                    else -> R.string.home_aun_no_hay_publicaciones
                                },
                            ),
                            feed.error ?: stringResource(if (following) R.string.home_following_empty_body else R.string.home_cuando_un_dt_apruebe_el),
                        )
                    }
                }
                items(feed.posts, key = { "p" + it.id }, contentType = { it.kind }) { p ->
                    PostCard(
                        post = p, nowMs = now, playing = p.id == playingId, actions = actions,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (feed.loadingMore) item { SkeletonPosts(1) }
            }
        }

        HomeBar(
            bar = bar, haze = haze, top = top, canPublish = canPublish, following = following,
            onFollowing = { if (it && gate != null) gate(null) else following = it }, guest = gate != null, onCreatePost = onCreatePost, onCreateStory = onCreateStory, onMessages = onMessages, unreadChats = unreadChats, onBell = onBell,
        )
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
    }
    FeedCommentsSheet(feedVm, feed, now, onOpenProfile, onOpenTag)
}

/** Para quien mira sin cuenta: dónde está y cómo unirse. */
@Composable
private fun GuestBanner(onJoin: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(BrandBlue, BrandBlueBright))).clickable(onClick = onJoin).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.guest_banner_title), color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.guest_banner_body), color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.guest_join), color = BrandBlue, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

/** Barra superior: un filo fijo detrás de la hora del celular y, debajo, la franja que se esconde. */
@Composable
private fun HomeBar(
    bar: HidingBar,
    haze: HazeState,
    top: Dp,
    canPublish: Boolean,
    following: Boolean,
    onFollowing: (Boolean) -> Unit,
    /** Sin cuenta: en lugar de la campana, «Entrar» ([onBell] abre el inicio de sesión). */
    guest: Boolean,
    onCreatePost: () -> Unit,
    onCreateStory: () -> Unit,
    onMessages: (() -> Unit)?,
    unreadChats: Int,
    onBell: () -> Unit,
) {
    val glass = glassStyle()
    val hairline = glassHairline()
    val haptics = rememberHaptics()
    val unread = LocalUnreadCount.current
    // Recorte: al subir, la franja desaparece bajo la zona de la hora y no la tapa
    Box(Modifier.offset(y = top).fillMaxWidth().height(HomeBarHeight).clipToBounds()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = bar.offset.floatValue }
                .hazeEffect(haze, glass)
                .drawBehind { drawLine(hairline, Offset(0f, size.height), Offset(size.width, size.height), 1f) },
        ) {
            if (canPublish) {
                var create by remember { mutableStateOf(false) }
                Box(Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) {
                    IconButton(onClick = { haptics.tap(); create = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.home_create), modifier = Modifier.size(32.dp))
                    }
                    DropdownMenu(expanded = create, onDismissRequest = { create = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.post_title)) }, onClick = { create = false; onCreatePost() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.story_title)) }, onClick = { create = false; onCreateStory() })
                    }
                }
            }
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.Center)) {
                Row(
                    Modifier.clickable(interactionSource = null, indication = null) { haptics.select(); menu = true }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.home_sportpro), fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.8).sp)
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.home_choose_feed), modifier = Modifier.size(22.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.home_feed_all), fontWeight = if (!following) FontWeight.Bold else null) },
                        onClick = { menu = false; haptics.select(); onFollowing(false) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.home_feed_following), fontWeight = if (following) FontWeight.Bold else null) },
                        onClick = { menu = false; haptics.select(); onFollowing(true) },
                    )
                }
            }
            if (guest) TextButton(onClick = { haptics.select(); onBell() }, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) {
                Text(stringResource(R.string.auth_entrar), fontWeight = FontWeight.Bold)
            } else Row(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBell) {
                    BadgedBox(badge = { if (unread > 0) Badge { Text(if (unread > 9) "9+" else unread.toString()) } }) {
                        Icon(
                            Icons.Outlined.Notifications,
                            contentDescription = stringResource(R.string.tab_actions_notificaciones_y_avisos_x_sin, unread),
                            modifier = Modifier.size(27.dp),
                        )
                    }
                }
                if (onMessages != null) {
                    IconButton(onClick = { haptics.select(); onMessages() }) {
                        BadgedBox(badge = { if (unreadChats > 0) Badge { Text(if (unreadChats > 9) "9+" else unreadChats.toString()) } }) {
                            Icon(painterResource(R.drawable.ic_send), contentDescription = stringResource(R.string.chat_title), modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.fillMaxWidth().height(top).hazeEffect(haze, glass))
}

/** Barra que se esconde al bajar y reaparece al subir. [offset] va de 0 (visible) a -alto (escondida). */
private class HidingBar(val offset: androidx.compose.runtime.MutableFloatState, val connection: NestedScrollConnection)

@Composable
private fun rememberHidingBar(height: Dp, list: LazyListState): HidingBar {
    val max = with(LocalDensity.current) { height.toPx() }
    return remember(max, list) {
        val offset = mutableFloatStateOf(0f)
        HidingBar(
            offset,
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    offset.floatValue = (offset.floatValue + available.y).coerceIn(-max, 0f)
                    return Offset.Zero   // no le quita movimiento a la lista
                }

                // Si quedó a medias, termina de esconderse o de mostrarse
                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    val now = offset.floatValue
                    if (now == 0f || now == -max) return Velocity.Zero
                    val atTop = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < max
                    animate(now, if (atTop || now > -max / 2) 0f else -max, animationSpec = spring(stiffness = 600f)) { v, _ -> offset.floatValue = v }
                    return Velocity.Zero
                }
            },
        )
    }
}

/** La publicación con video que más ocupa la pantalla (al menos la mitad a la vista). */
@Composable
private fun rememberPlayingPost(list: LazyListState, posts: List<FeedPost>): State<String?> = remember(list, posts) {
    derivedStateOf {
        val info = list.layoutInfo
        val videos = posts.filter { it.isVideo }.associateBy { "p" + it.id }
        info.visibleItemsInfo
            .mapNotNull { item ->
                val post = videos[item.key] ?: return@mapNotNull null
                val shown = minOf(item.offset + item.size, info.viewportEndOffset) - maxOf(item.offset, info.viewportStartOffset)
                if (item.size > 0 && shown >= item.size * 0.5f) post.id to shown else null
            }
            .maxByOrNull { it.second }?.first
    }
}
