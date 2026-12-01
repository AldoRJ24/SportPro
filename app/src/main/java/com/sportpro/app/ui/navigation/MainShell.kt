package com.sportpro.app.ui.navigation

import com.sportpro.app.ui.feed.LocalPostSharing
import com.sportpro.app.ui.feed.PostSharing
import com.sportpro.app.ui.feed.sharePostLink
import com.sportpro.app.core.PostLinks
import com.sportpro.app.core.data.FeedPost
import androidx.compose.ui.platform.LocalContext
import com.sportpro.app.ui.chat.SharePostSheet
import com.sportpro.app.ui.chat.ChatScreen
import com.sportpro.app.ui.chat.ChatListScreen
import com.sportpro.app.ui.chat.ChatInboxViewModel
import com.sportpro.app.core.data.NotificationRow
import com.sportpro.app.core.data.ChatRow
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.remember
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import com.sportpro.app.ui.profile.BlockedAccountsScreen
import com.sportpro.app.ui.notifications.PushPermissionPrimer
import com.sportpro.app.ui.notifications.InAppNotificationBanner
import com.sportpro.app.ui.feed.TagScreen
import com.sportpro.app.ui.feed.StoryViewerScreen
import com.sportpro.app.ui.components.rememberPhotoZoomState
import com.sportpro.app.ui.components.rememberVideoViewerState
import com.sportpro.app.ui.components.VideoViewer
import com.sportpro.app.ui.components.LocalVideoViewer
import com.sportpro.app.ui.components.PhotoZoomHost
import com.sportpro.app.ui.components.LocalPhotoZoom
import com.sportpro.app.core.data.target
import com.sportpro.app.core.push.PushLinks
import com.sportpro.app.core.push.Push
import com.sportpro.app.core.AppText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.sportpro.app.R
import com.sportpro.app.core.InviteLinks
import com.sportpro.app.core.TeamLinks
import com.sportpro.app.ui.admin.AcademyTeamsScreen
import com.sportpro.app.ui.admin.InvitesScreen
import com.sportpro.app.ui.admin.RedeemInviteDialog
import com.sportpro.app.ui.components.LocalUnreadCount
import com.sportpro.app.ui.profile.FamilyViewModel
import com.sportpro.app.ui.calendar.CalendarScreen
import com.sportpro.app.ui.challenges.ChallengesScreen
import com.sportpro.app.ui.creatematch.CreateMatchScreen
import com.sportpro.app.ui.creatematch.MatchSetupScreen
import com.sportpro.app.ui.lineup.LineupEditorScreen
import com.sportpro.app.ui.docs.PlayerDocsScreen
import com.sportpro.app.ui.docs.TeamDocsScreen
import com.sportpro.app.ui.explore.ExploreScreen
import com.sportpro.app.ui.fees.FeeStatementScreen
import com.sportpro.app.ui.fees.FeesOverviewScreen
import com.sportpro.app.ui.fees.TeamFeesScreen
import com.sportpro.app.ui.home.HomeScreen
import com.sportpro.app.ui.match.MatchDetailScreen
import com.sportpro.app.ui.matches.MatchesScreen
import com.sportpro.app.ui.matches.MatchesViewModel
import com.sportpro.app.core.data.NotificationTarget
import com.sportpro.app.ui.notifications.NotificationSettingsScreen
import com.sportpro.app.ui.notifications.NotificationsScreen
import com.sportpro.app.ui.profile.AddChildScreen
import com.sportpro.app.ui.profile.EditProfileScreen
import com.sportpro.app.ui.profile.FollowListScreen
import com.sportpro.app.ui.profile.PlayerStatsScreen
import com.sportpro.app.ui.profile.ProfileMenuScreen
import com.sportpro.app.ui.profile.ProfileScreen
import com.sportpro.app.ui.profile.TeamRosterScreen
import com.sportpro.app.ui.profile.TeamStatsScreen
import com.sportpro.app.ui.teams.JoinTeamScreen
import com.sportpro.app.ui.tryouts.CreateTryoutScreen
import com.sportpro.app.ui.tryouts.TryoutDetailScreen
import com.sportpro.app.ui.tryouts.TryoutsScreen
import com.sportpro.app.ui.tryouts.publishableAcademies
import com.sportpro.app.ui.session.SessionViewModel
import com.sportpro.app.ui.summary.SummaryScreen
import com.sportpro.app.ui.subscription.SubscriptionScreen
import com.sportpro.app.ui.voice.VoiceAssistantScreen
import com.sportpro.app.ui.profile.PlayerProfileScreen
import com.sportpro.app.ui.profile.PublicProfileScreen
import com.sportpro.app.ui.feed.CreatePostScreen
import com.sportpro.app.ui.feed.PostScreen
import com.sportpro.app.ui.components.GoldNames
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.sportpro.app.ui.theme.LocalBottomBarInset
import com.sportpro.app.ui.theme.LocalShellHaze
import com.sportpro.app.ui.theme.liquidGlassSupported
import com.sportpro.app.ui.theme.liquidSource
import com.sportpro.app.ui.theme.rememberLiquidBackdrop
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/** Pestaña del menú inferior. Los iconos se eligen dentro de la composición (necesitan pintarse). */
internal data class Tab(
    val route: Any,
    val isCurrent: (NavDestination) -> Boolean,
    val label: String,
)

/**
 * Cuatro pestañas (el Calendario ahora se abre desde Perfil). Con «+» en el centro quedan dos a
 * cada lado, así el botón del DT queda en el medio exacto de la barra.
 */
internal val tabs = listOf(
    Tab(HomeRoute, { it.hasRoute<HomeRoute>() }, AppText.get(R.string.main_shell_inicio)),
    Tab(MatchesRoute, { it.hasRoute<MatchesRoute>() }, AppText.get(R.string.main_shell_partidos)),
    Tab(ExploreRoute, { it.hasRoute<ExploreRoute>() }, AppText.get(R.string.main_shell_explorar)),
    Tab(ProfileRoute, { it.hasRoute<ProfileRoute>() }, AppText.get(R.string.main_shell_perfil)), // D-29: perfil abajo a la derecha
)

/** Icono relleno (pestaña elegida) y de contorno (sin elegir), como los símbolos de iOS. */
@Composable
internal fun tabIcons(route: Any): Pair<Painter, Painter> = when (route) {
    HomeRoute -> rememberVectorPainter(Icons.Filled.Home) to rememberVectorPainter(Icons.Outlined.Home)
    ExploreRoute -> rememberVectorPainter(Icons.Filled.Search) to rememberVectorPainter(Icons.Outlined.Search)
    ProfileRoute -> rememberVectorPainter(Icons.Filled.Person) to rememberVectorPainter(Icons.Outlined.Person)
    else -> painterResource(R.drawable.ic_ev_ball).let { it to it }
}

/**
 * Estructura principal: menú inferior de vidrio líquido (ver [GlassTabBar]) con el «+» del DT al centro (estilo
 * TikTok) y campana arriba a la derecha en las pestañas. El contenido ocupa toda la pantalla y
 * pasa por debajo de la barra: por eso se ve desenfocado a través de ella.
 */
@Composable
fun MainShell(session: SessionViewModel) {
    val container = LocalAppContainer.current
    val nav = rememberNavController()
    val ctx by session.context.collectAsStateWithLifecycle()
    // Una lista por cuenta: sin la clave, al cambiar de cuenta se quedaba con los partidos (o la lista vacía) de la anterior
    val matchesVm: MatchesViewModel = viewModel(key = "matches-${ctx?.userId}") { MatchesViewModel(container) }
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val showBar = tabs.any { t -> destination?.hierarchy?.any { t.isCurrent(it) } == true }
    val canCreate = ctx?.isStaff == true
    val onCreate: (() -> Unit)? = if (canCreate) ({ nav.navigate(CreateMatchRoute) }) else null
    val onBell: () -> Unit = { nav.navigate(NotificationsRoute) }
    val openMatch: (String) -> Unit = { id -> nav.navigate(MatchDetailRoute(id)) }
    val openPlayer: (String) -> Unit = { id -> nav.navigate(PlayerProfileRoute(id)) }
    val openChat: (String) -> Unit = { id -> nav.navigate(ChatRoute(id)) { launchSingleTop = true } }
    val openTag: (String) -> Unit = { tag -> nav.navigate(TagRoute(tag)) }
    val openPost: (String) -> Unit = { id -> nav.navigate(PostRoute(id)) }
    // Mi propio perfil es la pestaña; el de los demás (y el de clubes y equipos), la pantalla pública
    val openProfile: (String, String) -> Unit = { kind, id ->
        if (kind == "user" && id == ctx?.userId) nav.navigateToTab(ProfileRoute) else nav.navigate(PublicProfileRoute(kind, id))
    }
    // Destino de un aviso (lista, aviso dentro de la app o notificación de Android)
    val openTarget: (NotificationTarget) -> Unit = { target ->
        when (target) {
            is NotificationTarget.Match -> openMatch(target.matchId)
            NotificationTarget.Challenges -> nav.navigate(ChallengesRoute)
            NotificationTarget.Feed -> nav.navigateToTab(HomeRoute)
            is NotificationTarget.Post -> openPost(target.postId)
            is NotificationTarget.Chat -> openChat(target.chatId)
            is NotificationTarget.User -> openProfile("user", target.userId)
            NotificationTarget.Profile -> nav.navigateToTab(ProfileRoute)
            NotificationTarget.MyFees -> nav.navigate(FeeStatementRoute())
            is NotificationTarget.TeamFees -> nav.navigate(FeeStatementRoute(teamId = target.teamId, playerId = target.playerId))
            is NotificationTarget.PlayerDocs -> nav.navigate(PlayerDocsRoute(target.playerId))
            is NotificationTarget.Tryout -> nav.navigate(TryoutDetailRoute(target.tryoutId))
        }
    }
    // Quien tiene cargo de entrenador o administrador en un club puede publicar (el servidor lo confirma al subir)
    val canPublish = ctx?.let { c -> c.staffTeamIds.isNotEmpty() || c.roles.any { it == "adm" || it == "dt" } } == true
    // Contador de la campana (tiempo real) + invitación abierta cuando ya hay sesión iniciada
    val shellFamily: FamilyViewModel = viewModel(key = "shell-family-${ctx?.userId}") { FamilyViewModel(container) }
    val familyUi by shellFamily.ui.collectAsStateWithLifecycle()
    LaunchedEffect(ctx) { shellFamily.load(ctx) }
    val pendingInvite by InviteLinks.pending.collectAsStateWithLifecycle()

    // QR de equipo escaneado con la cámara del teléfono: abre «Unirme a un equipo».
    // Esa pantalla consume el código pendiente y busca el equipo sola.
    val pendingTeam by TeamLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingTeam) {
        if (pendingTeam != null) nav.navigate(JoinTeamRoute) { launchSingleTop = true }
    }

    // Cuando el DT responde mi solicitud llega una notificación «team_join_answer». En ese momento
    // se recarga el contexto de la sesión para que el equipo nuevo aparezca en el perfil al instante
    // (antes había que cerrar y abrir la app para verlo). La clave es el id de la notificación más
    // reciente, así solo se recarga una vez por cada aviso nuevo.
    val newest = familyUi.notifications.firstOrNull()

    // Push: este celular se registra para la cuenta abierta; y si se tocó una notificación de Android,
    // se abre su destino en cuanto los avisos están cargados
    LaunchedEffect(ctx?.userId) { if (ctx != null) Push.register(container.app) }
    // Mensualidades: si la de este mes ya toca, se crea y llega su aviso
    LaunchedEffect(ctx?.userId, ctx?.children) { if (ctx != null) runCatching { container.fees.syncMine() } }
    val pendingPush by PushLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingPush, familyUi.notifications) {
        val id = pendingPush ?: return@LaunchedEffect
        // Los avisos de chat no están en la lista: se piden por su id
        val row = familyUi.notifications.firstOrNull { it.id == id } ?: runCatching { container.account.notification(id) }.getOrNull() ?: return@LaunchedEffect
        PushLinks.clear()
        shellFamily.markRead(id)
        row.target()?.let(openTarget)
    }
    val photoZoom = rememberPhotoZoomState()
    val videoViewer = rememberVideoViewerState()

    // Mensajes: bandeja única para el globo, la lista y el aviso dentro de la app
    val inbox: ChatInboxViewModel = viewModel(key = "inbox-${ctx?.userId}") { ChatInboxViewModel(container) }
    val inboxUi by inbox.ui.collectAsStateWithLifecycle()
    LaunchedEffect(inbox, ctx?.memberships, ctx?.children) { if (ctx != null) inbox.start() }
    val newMessage = remember(inboxUi.chats) { inboxUi.chats.firstOrNull { it.unread > 0 && !it.lastMine && !it.muted && it.id != Push.openChat }?.let(::chatNotice) }
    var sharing by remember { mutableStateOf<FeedPost?>(null) }
    val context = LocalContext.current
    // Enlace de una publicación compartida
    val pendingPost by PostLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingPost) { PostLinks.consume()?.let { nav.navigate(PostRoute(it)) { launchSingleTop = true } } }
    val sharedText = stringResource(R.string.chat_shared)
    var shellNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(shellNotice) {
        if (shellNotice != null) {
            kotlinx.coroutines.delay(2_600)
            shellNotice = null
        }
    }
    LaunchedEffect(newest?.id) {
        if (newest != null && newest.isUnread && newest.kind == "team_join_answer") session.refreshContext()
    }

    // Nombres dorados (plan Gold) para toda la app, y planes de las academias que administro.
    // Si una academia mía todavía no tiene plan (las nuevas), se abre «Planes» para elegirlo.
    var plansAsked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ctx?.userId) {
        if (ctx == null) return@LaunchedEffect
        runCatching { container.subscriptions.goldNames() }.onSuccess { GoldNames.set(it.map { g -> g.id }.toSet()) }
        if (!plansAsked && ctx?.adminAcademies.orEmpty().isNotEmpty()) {
            plansAsked = true
            runCatching { container.subscriptions.mine() }.getOrNull()
                ?.firstOrNull { it.plan == null }
                ?.let { a -> nav.navigate(SubscriptionRoute(a.academyId, a.academyName, required = true)) }
        }
    }

    pendingInvite?.let { code ->
        RedeemInviteDialog(
            code = code,
            onDismiss = { InviteLinks.clear() },
            onRedeemed = {
                InviteLinks.clear()
                session.refreshContext()
            },
        )
    }

    // Vidrio de la barra inferior: el contenido de la pantalla es la fuente que se desenfoca
    val shellHaze = rememberHazeState()
    // Android 13+: además se graba el contenido para que la gota de agua de la barra lo refracte
    val liquid = rememberLiquidBackdrop()
    // Alto reservado al final de las listas de las pestañas: barra + borde de gestos del sistema
    val barInset = if (showBar) TabBarHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
    val createLabel = stringResource(R.string.tab_actions_crear_partido)

    CompositionLocalProvider(
        LocalUnreadCount provides familyUi.unread,
        LocalShellHaze provides shellHaze,
        LocalBottomBarInset provides barInset,
        LocalPhotoZoom provides photoZoom,
        LocalVideoViewer provides videoViewer,
        // Con mensajes: hoja «Enviar a…»; sin mensajes (jugadores): solo compartir el enlace de lo que es para todos
        LocalPostSharing provides remember(inboxUi.canUse) {
            val chats = inboxUi.canUse == true
            PostSharing(chats) { post -> if (chats) sharing = post else sharePostLink(context, post) }
        },
    ) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(
            Modifier.fillMaxSize().then(
                when {
                    !showBar -> Modifier
                    liquidGlassSupported -> Modifier.liquidSource(liquid)
                    else -> Modifier.hazeSource(shellHaze)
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
                        ctx, canPublish,
                        onOpenMatch = openMatch, onOpenProfile = openProfile, onOpenPlayer = openPlayer,
                        onMyProfile = { nav.navigateToTab(ProfileRoute) },
                        onCreatePost = { nav.navigate(CreatePostRoute()) },
                        onCreateStory = { nav.navigate(CreatePostRoute(story = true)) },
                        onOpenStory = { kind, id -> nav.navigate(StoryRoute(kind, id)) },
                        onOpenTag = openTag,
                        onMessages = if (inboxUi.canUse == true) ({ nav.navigate(ChatsRoute) }) else null,
                        unreadChats = inboxUi.unread,
                        onBell = onBell,
                    )
                }
                composable<StoryRoute> { entry ->
                    val r = entry.toRoute<StoryRoute>()
                    StoryViewerScreen(r.kind, r.id, onClose = { nav.popBackStack<StoryRoute>(inclusive = true) }, onOpenProfile = openProfile)
                }
                composable<TagRoute> { entry ->
                    TagScreen(entry.toRoute<TagRoute>().tag, onBack = { nav.popBackStack() }, onOpenPost = openPost)
                }
                composable<ChatsRoute> { ChatListScreen(inbox, onBack = { nav.popBackStack() }, onOpenChat = openChat) }
                composable<ChatRoute> { entry ->
                    ChatScreen(entry.toRoute<ChatRoute>().chatId, onBack = { nav.popBackStack() }, onOpenProfile = openProfile, onOpenPost = openPost)
                }
                composable<BlockedAccountsRoute> { BlockedAccountsScreen(onBack = { nav.popBackStack() }) }
                composable<CreatePostRoute> { entry ->
                    CreatePostScreen(
                        userId = ctx?.userId.orEmpty(),
                        userName = ctx?.displayName.orEmpty(),
                        userAvatar = ctx?.profile?.avatarPath,
                        adminTeams = ctx?.managedTeams.orEmpty().filter { it.academyId != null }
                            .groupBy({ it.academyId!! }, { it.id to it.name }),
                        story = entry.toRoute<CreatePostRoute>().story,
                        onBack = { nav.popBackStack() },
                        onPublished = { nav.popBackStack() },
                    )
                }
                composable<PostRoute> { entry ->
                    PostScreen(entry.toRoute<PostRoute>().postId, onBack = { nav.popBackStack() }, onOpenMatch = openMatch, onOpenProfile = openProfile, onOpenTag = openTag)
                }
                composable<PublicProfileRoute> { entry ->
                    val r = entry.toRoute<PublicProfileRoute>()
                    PublicProfileScreen(
                        r.kind, r.id,
                        onBack = { nav.popBackStack() },
                        onOpenProfile = openProfile, onOpenPlayer = openPlayer, onOpenMatch = openMatch, onOpenPost = openPost, onOpenChat = openChat,
                        // Nueva foto del club o del equipo → que las demás pantallas la muestren ya
                        onPhotoChanged = { session.refreshContext(); matchesVm.refresh(true) },
                    )
                }
                composable<MatchesRoute> {
                    MatchesScreen(
                        matchesVm, onOpenMatch = openMatch, onCreate = onCreate, onBell = onBell,
                        // Solo quien gestiona equipos puede desafiar o ser desafiado
                        onChallenges = if (canCreate) ({ nav.navigate(ChallengesRoute) }) else null,
                        onOpenSetup = { id -> nav.navigate(MatchSetupRoute(id)) },
                    )
                }
                composable<ExploreRoute> {
                    ExploreScreen(
                        onBell = onBell,
                        onFollowChanged = { matchesVm.refresh(true) },
                        onOpenProfile = openProfile,
                        onOpenTag = openTag,
                    )
                }
                // ---- Avisos de pruebas: búsqueda → detalle; publicar → detalle del aviso nuevo ----
                composable<TryoutsRoute> {
                    TryoutsScreen(
                        canPublish = ctx.publishableAcademies().isNotEmpty(),
                        onBack = { nav.popBackStack() },
                        onOpen = { id -> nav.navigate(TryoutDetailRoute(id)) },
                        onCreate = { nav.navigate(CreateTryoutRoute) },
                    )
                }
                composable<TryoutDetailRoute> { entry ->
                    TryoutDetailScreen(entry.toRoute<TryoutDetailRoute>().tryoutId, session, onBack = { nav.popBackStack() })
                }
                composable<CreateTryoutRoute> {
                    CreateTryoutScreen(
                        session = session,
                        onBack = { nav.popBackStack() },
                        onCreated = { id -> nav.navigate(TryoutDetailRoute(id)) { popUpTo<CreateTryoutRoute> { inclusive = true } } },
                    )
                }
                // El Calendario ya no es una pestaña: se abre desde Perfil y tiene flecha de volver
                composable<CalendarRoute> { CalendarScreen(matchesVm, session, onOpenMatch = openMatch, onBack = { nav.popBackStack() }) }
                composable<ProfileRoute> {
                    ProfileScreen(
                        session = session,
                        onBell = onBell,
                        onMenu = { nav.navigate(ProfileMenuRoute) },
                        onEditProfile = { nav.navigate(EditProfileRoute) },
                        onOpenMatch = openMatch,
                        onOpenPlayer = openPlayer,
                        onTeamRoster = { id, name -> nav.navigate(TeamRosterRoute(id, name)) },
                        onOpenProfile = openProfile,
                        onOpenPost = openPost,
                        onCreatePost = { nav.navigate(CreatePostRoute()) },
                        onFollows = { following -> nav.navigate(FollowListRoute(following)) },
                    )
                }
                composable<FollowListRoute> { entry ->
                    FollowListScreen(
                        title = ctx?.displayName.orEmpty(),
                        startAtFollowing = entry.toRoute<FollowListRoute>().following,
                        onBack = { nav.popBackStack() }, onOpenProfile = openProfile, onOpenPlayer = openPlayer,
                        onChanged = { matchesVm.refresh(true) },
                    )
                }
                composable<ProfileMenuRoute> {
                    ProfileMenuScreen(
                        session = session,
                        onBack = { nav.popBackStack() },
                        onEditProfile = { nav.navigate(EditProfileRoute) },
                        onOpenMatch = openMatch,
                        // El perfil nuevo reúne estadísticas, % de victorias, equipos y datos físicos
                        onPlayerStats = { id, _ -> nav.navigate(PlayerProfileRoute(id)) },
                        onTeamStats = { id, name -> nav.navigate(TeamStatsRoute(id, name)) },
                        onTeamRoster = { id, name -> nav.navigate(TeamRosterRoute(id, name)) },
                        onInvites = { kind, id, name -> nav.navigate(InvitesRoute(kind, id, name)) },
                        onAcademyTeams = { id, name -> nav.navigate(AcademyTeamsRoute(id, name)) },
                        onAddChild = { nav.navigate(AddChildRoute) },
                        onJoinTeam = { nav.navigate(JoinTeamRoute) },
                        onTeamFees = { nav.navigate(FeesOverviewRoute) },
                        onMyFees = { nav.navigate(FeeStatementRoute()) },
                        onPlayerDocs = { id, name -> nav.navigate(PlayerDocsRoute(id, name)) },
                        onTeamDocs = { id, name -> nav.navigate(TeamDocsRoute(id, name)) },
                        onCalendar = { nav.navigate(CalendarRoute) },
                        onPlans = { id, name -> nav.navigate(SubscriptionRoute(id, name)) },
                        onNotificationSettings = { nav.navigate(NotificationSettingsRoute) },
                        onBlocked = { nav.navigate(BlockedAccountsRoute) },
                        onOpenProfile = openProfile,
                    )
                }
                // ---- Documentos: plantel del equipo → documentos de un jugador ----
                composable<TeamDocsRoute> { entry ->
                    val r = entry.toRoute<TeamDocsRoute>()
                    TeamDocsScreen(
                        teamId = r.teamId,
                        name = r.name,
                        onBack = { nav.popBackStack() },
                        onOpenPlayer = { id, name -> nav.navigate(PlayerDocsRoute(id, name)) },
                    )
                }
                composable<PlayerDocsRoute> { entry ->
                    val r = entry.toRoute<PlayerDocsRoute>()
                    PlayerDocsScreen(r.playerId, r.name, onBack = { nav.popBackStack() })
                }
                // ---- Mensualidades: equipos → un equipo → movimientos ----
                composable<FeesOverviewRoute> {
                    FeesOverviewScreen(
                        onBack = { nav.popBackStack() },
                        onOpenTeam = { id, name -> nav.navigate(TeamFeesRoute(id, name)) },
                    )
                }
                composable<TeamFeesRoute> { entry ->
                    val r = entry.toRoute<TeamFeesRoute>()
                    TeamFeesScreen(
                        teamId = r.teamId,
                        name = r.name,
                        onBack = { nav.popBackStack() },
                        onOpenStatement = { playerId, title -> nav.navigate(FeeStatementRoute(r.teamId, playerId, title)) },
                    )
                }
                composable<FeeStatementRoute> { entry ->
                    val r = entry.toRoute<FeeStatementRoute>()
                    FeeStatementScreen(r.teamId, r.playerId, r.title, onBack = { nav.popBackStack() })
                }
                composable<MatchDetailRoute> { entry ->
                    val r = entry.toRoute<MatchDetailRoute>()
                    MatchDetailScreen(
                        matchId = r.matchId,
                        onBack = { nav.popBackStack() },
                        onSetup = { nav.navigate(MatchSetupRoute(r.matchId)) },
                        onSummary = { nav.navigate(SummaryRoute(r.matchId)) },
                        onOpenPlayer = { id -> nav.navigate(PlayerProfileRoute(id)) },
                    )
                }
                composable<CreateMatchRoute> {
                    CreateMatchScreen(
                        session = session,
                        onVoice = { nav.navigate(VoiceAssistantRoute) { popUpTo<CreateMatchRoute> { inclusive = true } } },
                        onBack = { nav.popBackStack() },
                        onCreated = { id ->
                            matchesVm.refresh(true)
                            nav.navigate(MatchSetupRoute(id)) { popUpTo<CreateMatchRoute> { inclusive = true } }
                        },
                        // Desafío enviado: todavía no hay partido, se muestra la lista de desafíos
                        onChallengeSent = {
                            nav.navigate(ChallengesRoute) { popUpTo<CreateMatchRoute> { inclusive = true } }
                        },
                    )
                }
                composable<ChallengesRoute> {
                    ChallengesScreen(
                        onBack = { nav.popBackStack() },
                        onOpenMatch = openMatch,
                        onAccepted = { id ->
                            matchesVm.refresh(true)
                            openMatch(id)
                        },
                        onCreate = { nav.navigate(CreateMatchRoute) },
                    )
                }
                composable<MatchSetupRoute> { entry ->
                    val r = entry.toRoute<MatchSetupRoute>()
                    MatchSetupScreen(
                        matchId = r.matchId,
                        onBack = { nav.popBackStack() },
                        onOpenEditor = { side -> nav.navigate(LineupEditorRoute(r.matchId, side)) },
                        onGoLive = {
                            nav.navigate(MatchDetailRoute(r.matchId)) { popUpTo<MatchSetupRoute> { inclusive = true } }
                        },
                    )
                }
                composable<LineupEditorRoute> { entry ->
                    val r = entry.toRoute<LineupEditorRoute>()
                    LineupEditorScreen(r.matchId, r.side, onBack = { nav.popBackStack() })
                }
                composable<NotificationsRoute> {
                    NotificationsScreen(
                        session,
                        onBack = { nav.popBackStack() },
                        onOpenMatch = openMatch,
                        // Tocar una notificación abre su pantalla. El destino lo decide la función pura
                        // notificationTarget(); aquí solo se traduce a una ruta de navegación.
                        onOpenTarget = openTarget,
                        onOpenUser = { openProfile("user", it) },
                        onSettings = { nav.navigate(NotificationSettingsRoute) },
                    )
                }
                composable<NotificationSettingsRoute> {
                    NotificationSettingsScreen(onBack = { nav.popBackStack() })
                }
                composable<InvitesRoute> { entry ->
                    val r = entry.toRoute<InvitesRoute>()
                    InvitesScreen(r.kind, r.academyId, r.academyName, onBack = { nav.popBackStack() })
                }
                composable<AcademyTeamsRoute> { entry ->
                    val r = entry.toRoute<AcademyTeamsRoute>()
                    AcademyTeamsScreen(
                        academyId = r.academyId,
                        academyName = r.name,
                        onBack = { nav.popBackStack() },
                        onInviteCoach = { nav.navigate(InvitesRoute("dt", r.academyId, r.name)) },
                        // Nueva foto → recargar el contexto y los partidos para que la muestren ya
                        onLogoChanged = { session.refreshContext(); matchesVm.refresh(true) },
                    )
                }
                composable<SummaryRoute> { entry ->
                    SummaryScreen(entry.toRoute<SummaryRoute>().matchId, onBack = { nav.popBackStack() })
                }
                composable<PlayerStatsRoute> { entry ->
                    val r = entry.toRoute<PlayerStatsRoute>()
                    PlayerStatsScreen(r.playerId, r.name, onBack = { nav.popBackStack() })
                }
                composable<TeamStatsRoute> { entry ->
                    val r = entry.toRoute<TeamStatsRoute>()
                    TeamStatsScreen(r.teamId, r.name, onBack = { nav.popBackStack() })
                }
                composable<TeamRosterRoute> { entry ->
                    val r = entry.toRoute<TeamRosterRoute>()
                    TeamRosterScreen(
                        r.teamId, r.name,
                        onBack = { nav.popBackStack() },
                        onPhotoChanged = { session.refreshContext(); matchesVm.refresh(true) },
                    )
                }
                composable<EditProfileRoute> { EditProfileScreen(session, onBack = { nav.popBackStack() }) }
                composable<JoinTeamRoute> { JoinTeamScreen(session, onBack = { nav.popBackStack() }) }
                composable<PlayerProfileRoute> { entry ->
                    PlayerProfileScreen(entry.toRoute<PlayerProfileRoute>().playerId, onBack = { nav.popBackStack() })
                }
                composable<VoiceAssistantRoute> {
                    VoiceAssistantScreen(
                        session = session,
                        onBack = { nav.popBackStack() },
                        onMatchCreated = { id ->
                            matchesVm.refresh(true)
                            nav.navigate(MatchSetupRoute(id)) { popUpTo<VoiceAssistantRoute> { inclusive = true } }
                        },
                        onSent = { nav.navigate(ChallengesRoute) { popUpTo<VoiceAssistantRoute> { inclusive = true } } },
                    )
                }
                composable<SubscriptionRoute> { entry ->
                    val r = entry.toRoute<SubscriptionRoute>()
                    SubscriptionScreen(r.academyId, r.name, r.required, onBack = { nav.popBackStack() })
                }
                composable<AddChildRoute> {
                    AddChildScreen(onBack = { nav.popBackStack() }, onCreated = { session.refreshContext() })
                }
            }
        }
        // Barra inferior flotante, encima del contenido
        if (showBar) {
            GlassTabBar(
                items = tabs.map { t ->
                    val (on, off) = tabIcons(t.route)
                    TabBarItem(
                        label = t.label,
                        selected = destination?.hierarchy?.any { t.isCurrent(it) } == true,
                        iconSelected = on,
                        iconIdle = off,
                        onClick = { nav.navigateToTab(t.route) },
                    )
                },
                haze = shellHaze,
                backdrop = liquid,
                // Solo quien dirige equipos (DT o admin de plataforma) ve el «+»
                onCreate = onCreate,
                createLabel = createLabel,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        // Encima de todo: la foto o el video a pantalla completa y el aviso que llega mientras se usa la app
        PhotoZoomHost(photoZoom)
        VideoViewer(videoViewer)
        InAppNotificationBanner(
            newest.takeIf { destination?.hasRoute<NotificationsRoute>() != true && destination?.hasRoute<StoryRoute>() != true },
            onOpen = { n ->
                shellFamily.markRead(n.id)
                n.target()?.let(openTarget)
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )
        InAppNotificationBanner(
            newMessage.takeIf { destination?.hasRoute<ChatsRoute>() != true && destination?.hasRoute<ChatRoute>() != true && destination?.hasRoute<StoryRoute>() != true },
            onOpen = { n -> n.target()?.let(openTarget) },
            modifier = Modifier.align(Alignment.TopCenter),
        )
        shellNotice?.let { text ->
            Text(
                text, color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = barInset + 24.dp).clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.inverseSurface).padding(horizontal = 18.dp, vertical = 11.dp),
            )
        }
    }
    sharing?.let { post -> SharePostSheet(post, onDismiss = { sharing = null }, onSent = { shellNotice = sharedText }, onError = { shellNotice = it }) }
    PushPermissionPrimer()
    }
}

/** Mensaje nuevo convertido en aviso, para mostrarlo con el mismo diseño. */
private fun chatNotice(c: ChatRow) = NotificationRow(
    id = "chat-${c.id}-${c.lastAt}", kind = "chat_message", title = c.person.name,
    body = if (c.isRequest) AppText.get(R.string.chat_request_title, c.person.name) else c.lastText,
    data = kotlinx.serialization.json.JsonObject(mapOf("conversation_id" to kotlinx.serialization.json.JsonPrimitive(c.id))),
    createdAt = c.lastAt, actorId = c.person.userId, actorName = c.person.name, actorPhoto = c.person.photo,
)

/** ¿El cambio es de una pestaña a otra? (no hay «adelante» ni «atrás») */
internal fun betweenTabs(from: NavDestination, to: NavDestination): Boolean =
    tabs.any { it.isCurrent(from) } && tabs.any { it.isCurrent(to) }

internal fun NavHostController.navigateToTab(route: Any) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
