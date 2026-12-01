package com.sportpro.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.InviteLinks
import com.sportpro.app.core.PostLinks
import com.sportpro.app.core.data.MatchRow
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.auth.AuthViewModel
import com.sportpro.app.ui.auth.LoginScreen
import com.sportpro.app.ui.auth.RegisterScreen
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.LoadingBox
import com.sportpro.app.ui.components.LocalPhotoZoom
import com.sportpro.app.ui.components.LocalVideoViewer
import com.sportpro.app.ui.components.MatchCard
import com.sportpro.app.ui.components.PhotoZoomHost
import com.sportpro.app.ui.components.SectionHeader
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.VideoViewer
import com.sportpro.app.ui.components.rememberNowMs
import com.sportpro.app.ui.components.rememberPhotoZoomState
import com.sportpro.app.ui.components.rememberVideoViewerState
import com.sportpro.app.ui.explore.ExploreScreen
import com.sportpro.app.ui.feed.LocalPostSharing
import com.sportpro.app.ui.feed.PostScreen
import com.sportpro.app.ui.feed.PostSharing
import com.sportpro.app.ui.feed.TagScreen
import com.sportpro.app.ui.feed.sharePostLink
import com.sportpro.app.ui.home.HomeScreen
import com.sportpro.app.ui.matches.MatchGroups
import com.sportpro.app.ui.profile.PublicProfileScreen
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.LocalBottomBarInset
import com.sportpro.app.ui.theme.LocalShellHaze
import com.sportpro.app.ui.theme.liquidGlassSupported
import com.sportpro.app.ui.theme.liquidSource
import com.sportpro.app.ui.theme.rememberHaptics
import com.sportpro.app.ui.theme.rememberLiquidBackdrop
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * Distinto de null solo cuando se mira SIN cuenta. Lo que necesita registrarse lo llama en vez de actuar:
 * abre la hoja «Únete a SportPro». Recibe la publicación a la que volver después de registrarse (o null).
 * Es comodidad, no seguridad: el servidor rechaza esas acciones sin sesión (migración 037).
 */
val LocalGuestGate = staticCompositionLocalOf<((postId: String?) -> Unit)?> { null }

/** La app para quien entra sin cuenta: las mismas pantallas, solo para mirar. */
@Composable
fun GuestShell(container: AppContainer) {
    val nav = rememberNavController()
    val authVm: AuthViewModel = viewModel { AuthViewModel(container) }
    val context = LocalContext.current
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val showBar = tabs.any { t -> destination?.hierarchy?.any { t.isCurrent(it) } == true }
    var asking by rememberSaveable { mutableStateOf(false) }
    var returnTo by rememberSaveable { mutableStateOf<String?>(null) }
    val gate: (String?) -> Unit = remember { { post -> returnTo = post; asking = true } }
    val login: () -> Unit = { nav.navigate(LoginRoute) { launchSingleTop = true } }
    val register: () -> Unit = { nav.navigate(RegisterRoute) { launchSingleTop = true } }

    // Enlace de una publicación compartida
    val pendingPost by PostLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingPost) { PostLinks.consume()?.let { nav.navigate(PostRoute(it)) { launchSingleTop = true } } }
    // QR de invitación: abre el registro con el código ya validado
    val pendingInvite by InviteLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingInvite) {
        InviteLinks.consume()?.let {
            authVm.applyInvite(it)
            register()
        }
    }

    val photoZoom = rememberPhotoZoomState()
    val videoViewer = rememberVideoViewerState()
    val haze = rememberHazeState()
    val liquid = rememberLiquidBackdrop()
    val barInset = if (showBar) TabBarHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
    val openPost: (String) -> Unit = { nav.navigate(PostRoute(it)) }
    val openProfile: (String, String) -> Unit = { kind, id -> nav.navigate(PublicProfileRoute(kind, id)) }
    val openTag: (String) -> Unit = { nav.navigate(TagRoute(it)) }
    val ask: () -> Unit = { gate(null) }

    CompositionLocalProvider(
        LocalGuestGate provides gate,
        LocalShellHaze provides haze,
        LocalBottomBarInset provides barInset,
        LocalPhotoZoom provides photoZoom,
        LocalVideoViewer provides videoViewer,
        LocalPostSharing provides remember { PostSharing(canMessage = false) { sharePostLink(context, it) } },
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Box(
                Modifier.fillMaxSize().then(
                    when {
                        !showBar -> Modifier
                        liquidGlassSupported -> Modifier.liquidSource(liquid)
                        else -> Modifier.hazeSource(haze)
                    },
                ),
            ) {
                NavHost(
                    nav, startDestination = HomeRoute,
                    enterTransition = { if (betweenTabs(initialState.destination, targetState.destination)) ScreenMotion.tabEnter else ScreenMotion.pushEnter },
                    exitTransition = { if (betweenTabs(initialState.destination, targetState.destination)) ScreenMotion.tabExit else ScreenMotion.pushExit },
                    popEnterTransition = { if (betweenTabs(initialState.destination, targetState.destination)) ScreenMotion.tabEnter else ScreenMotion.popEnter },
                    popExitTransition = { if (betweenTabs(initialState.destination, targetState.destination)) ScreenMotion.tabExit else ScreenMotion.popExit },
                    predictivePopEnterTransition = { edge -> if (betweenTabs(initialState.destination, targetState.destination)) ScreenMotion.tabEnter else ScreenMotion.gestureEnter(edge) },
                    predictivePopExitTransition = { edge -> if (betweenTabs(initialState.destination, targetState.destination)) ScreenMotion.tabExit else ScreenMotion.gestureExit(edge) },
                ) {
                    composable<HomeRoute> {
                        HomeScreen(
                            ctx = null, canPublish = false,
                            onOpenMatch = { ask() }, onOpenProfile = openProfile, onOpenPlayer = { ask() }, onMyProfile = ask,
                            onCreatePost = ask, onCreateStory = ask, onOpenStory = { _, _ -> ask() }, onOpenTag = openTag,
                            onMessages = null, unreadChats = 0, onBell = login,
                        )
                    }
                    composable<MatchesRoute> { GuestMatchesScreen(container, onOpen = ask) }
                    composable<ExploreRoute> { ExploreScreen(onBell = login, onFollowChanged = {}, onOpenProfile = openProfile, onOpenTag = openTag) }
                    composable<ProfileRoute> { GuestProfileScreen(onRegister = register, onLogin = login) }
                    composable<PostRoute> { entry ->
                        PostScreen(entry.toRoute<PostRoute>().postId, onBack = { nav.popBackStack() }, onOpenMatch = { ask() }, onOpenProfile = openProfile, onOpenTag = openTag)
                    }
                    composable<TagRoute> { entry -> TagScreen(entry.toRoute<TagRoute>().tag, onBack = { nav.popBackStack() }, onOpenPost = openPost) }
                    composable<PublicProfileRoute> { entry ->
                        val r = entry.toRoute<PublicProfileRoute>()
                        PublicProfileScreen(
                            r.kind, r.id, onBack = { nav.popBackStack() },
                            onOpenProfile = openProfile, onOpenPlayer = { ask() }, onOpenMatch = { ask() }, onOpenPost = openPost, onOpenChat = { ask() },
                        )
                    }
                    composable<LoginRoute> {
                        WithBack({ nav.popBackStack() }) { LoginScreen(authVm, onRegister = { nav.navigate(RegisterRoute) { popUpTo<LoginRoute> { inclusive = true } } }) }
                    }
                    composable<RegisterRoute> {
                        WithBack({ nav.popBackStack() }) {
                            RegisterScreen(authVm, onBackToLogin = { nav.navigate(LoginRoute) { popUpTo<RegisterRoute> { inclusive = true } } })
                        }
                    }
                }
            }
            if (showBar) {
                GlassTabBar(
                    items = tabs.map { t ->
                        val (on, off) = tabIcons(t.route)
                        TabBarItem(
                            label = t.label, selected = destination?.hierarchy?.any { t.isCurrent(it) } == true,
                            iconSelected = on, iconIdle = off, onClick = { nav.navigateToTab(t.route) },
                        )
                    },
                    haze = haze, backdrop = liquid, onCreate = null, createLabel = "",
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            PhotoZoomHost(photoZoom)
            VideoViewer(videoViewer)
        }
        if (asking) {
            // Al registrarse o entrar, se vuelve a la publicación donde estaba
            val go = { open: () -> Unit ->
                asking = false
                pendingReturn = returnTo
                open()
            }
            GuestGateSheet(onDismiss = { asking = false }, onRegister = { go(register) }, onLogin = { go(login) })
        }
    }
}

/** Publicación desde la que se pidió registrarse: [SportProRoot] la abre al iniciar sesión. */
internal var pendingReturn: String? = null

/** Flecha de volver sobre las pantallas de entrar y registrarse (quien llegó aquí estaba mirando la app). */
@Composable
private fun WithBack(onBack: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.padding(top = 28.dp)) { content() }
        IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(start = 6.dp)) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.common_volver),
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp),
            )
        }
    }
}

/** «Únete a SportPro»: aparece cuando un invitado toca algo que necesita cuenta. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuestGateSheet(onDismiss: () -> Unit, onRegister: () -> Unit, onLogin: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp).navigationBarsPadding().padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GuestBadge()
            Text(stringResource(R.string.guest_gate_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(stringResource(R.string.guest_gate_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            GuestButtons(onRegister, onLogin)
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.guest_keep_looking)) }
        }
    }
}

@Composable
private fun GuestBadge() {
    Box(
        Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(listOf(BrandBlueBright, BrandBlue))),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Person, null, tint = Color.White, modifier = Modifier.size(46.dp)) }
}

@Composable
private fun GuestButtons(onRegister: () -> Unit, onLogin: () -> Unit) {
    Button(onClick = onRegister, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.guest_register)) }
    FilledTonalButton(onClick = onLogin, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.auth_iniciar_sesion)) }
}

/** Pestaña Perfil del invitado: qué gana al registrarse. */
@Composable
private fun GuestProfileScreen(onRegister: () -> Unit, onLogin: () -> Unit) {
    SpScaffold(title = stringResource(R.string.guest_profile_title), isTab = true) { pad ->
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = pad.calculateTopPadding() + 12.dp, bottom = pad.calculateBottomPadding() + 24.dp)) {
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GuestBadge()
                    Text(stringResource(R.string.guest_profile_heading), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.guest_profile_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 6.dp),
                    ) {
                        Benefit(Icons.Rounded.Favorite, Color(0xFFFF375F), R.string.guest_benefit_social)
                        Benefit(Icons.Rounded.Face, Color(0xFF34C759), R.string.guest_benefit_family)
                        Benefit(Icons.Rounded.Star, Color(0xFFFF9F0A), R.string.guest_benefit_stats)
                        Benefit(Icons.Rounded.Notifications, BrandBlue, R.string.guest_benefit_alerts)
                    }
                    GuestButtons(onRegister, onLogin)
                }
            }
        }
    }
}

@Composable
private fun Benefit(icon: ImageVector, tint: Color, text: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Partidos públicos. Ver la alineación y el minuto a minuto (datos de jugadores) pide registrarse. */
@Composable
private fun GuestMatchesScreen(container: AppContainer, onOpen: () -> Unit) {
    var list by remember { mutableStateOf<List<MatchRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var turn by remember { mutableStateOf(0) }
    val now = rememberNowMs()
    LifecycleResumeEffect(Unit) {
        turn++
        onPauseOrDispose { }
    }
    LaunchedEffect(turn) {
        try {
            list = container.matches.guestMatches()
            error = null
        } catch (e: Exception) {
            error = e.friendlyMessage()
        }
    }
    SpScaffold(title = stringResource(R.string.matches_partidos), isTab = true) { pad ->
        val rows = list
        val problem = error
        when {
            rows == null && problem != null -> ErrorBox(problem, onRetry = { turn++ }, modifier = Modifier.padding(pad))
            rows == null -> LoadingBox(Modifier.padding(pad))
            rows.isEmpty() -> EmptyState(stringResource(R.string.guest_matches_empty), stringResource(R.string.guest_matches_empty_body), Modifier.padding(pad))
            else -> {
                val groups = remember(rows) { MatchGroups(rows) }
                LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp)) {
                    listOf(R.string.matches_en_vivo to groups.live, R.string.matches_proximos to groups.upcoming, R.string.matches_finalizados to groups.finished).forEach { (title, matches) ->
                        if (matches.isNotEmpty()) {
                            item(key = title) { SectionHeader(stringResource(title)) }
                            items(matches, key = { it.id }) { m -> MatchCard(m, now, onClick = onOpen, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                        }
                    }
                }
            }
        }
    }
}
