package com.sportpro.app.ui.profile

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import com.sportpro.app.R
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.PlayerProfile
import com.sportpro.app.core.data.PublicProfile
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.SegmentedControl
import com.sportpro.app.ui.feed.FeedViewModel
import com.sportpro.app.ui.feed.postGrid
import com.sportpro.app.core.data.ProfileCounts
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.BellAction
import com.sportpro.app.ui.components.Crest
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.components.roleLabel
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.session.SessionViewModel
import com.sportpro.app.ui.teams.TeamJoinRequestsBlock
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright

/**
 * Perfil al estilo de una red social (Instagram): foto, contadores, nombre y rol, «Editar perfil»
 * y «Compartir perfil», y solo lo importante:
 *  - lo que espera MI respuesta (convocatorias, solicitudes para unirse a mis equipos);
 *  - mi ficha de jugador, mis hijos o mis equipos, según mi rol.
 * Todo lo demás (administración, planes, mensualidades, documentos, ajustes…) está en el menú ☰.
 */
@Composable
fun ProfileScreen(
    session: SessionViewModel,
    onBell: () -> Unit,
    onMenu: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenPlayer: (String) -> Unit,
    onTeamRoster: (String, String) -> Unit,
    onOpenProfile: (String, String) -> Unit,
    onOpenPost: (String) -> Unit,
    onCreatePost: () -> Unit,
    /** Abre «Seguidores» (false) o «Siguiendo» (true). */
    onFollows: (Boolean) -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val ctx by session.context.collectAsStateWithLifecycle()
    val vm: FamilyViewModel = viewModel(key = "profile-home") { FamilyViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ctx) { vm.load(ctx) }
    var refresh by remember { mutableIntStateOf(0) }
    val currentCtx by rememberUpdatedState(ctx)
    LifecycleResumeEffect(vm) {
        vm.load(currentCtx)
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    // Contadores (seguidores, siguiendo, me gusta) y mi ficha de jugador, si tengo
    val counts by produceState(ProfileCounts(), ctx?.userId, ui.notifications.size, refresh) {
        value = runCatching { container.players.myCounts() }.getOrDefault(value)
    }
    // Mi club: en qué clubes trabajo y quién los administra (para un DT, su administrador)
    val me by produceState<PublicProfile?>(null, ctx?.userId, refresh) {
        val id = ctx?.userId ?: return@produceState
        value = runCatching { container.profiles.profile("user", id) }.getOrDefault(value)
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }          // 0 = mis publicaciones, 1 = guardados
    var savedTab by rememberSaveable { mutableIntStateOf(0) }     // 0 = videos, 1 = fotos y textos
    val showMine = counts.canPublish || counts.posts > 0
    val mineVm: FeedViewModel? = ctx?.userId?.let { id -> viewModel(key = "mine-$id") { FeedViewModel(container, FeedScope.of("user", id)) } }
    val savedVideosVm: FeedViewModel = viewModel(key = "saved-v-${ctx?.userId}") { FeedViewModel(container, FeedScope.SavedVideos) }
    val savedOtherVm: FeedViewModel = viewModel(key = "saved-o-${ctx?.userId}") { FeedViewModel(container, FeedScope.SavedOther) }
    val savedTabOn = tab == 1 || !showMine
    val gridVm = if (!savedTabOn) mineVm else if (savedTab == 0) savedVideosVm else savedOtherVm
    val grid by (gridVm ?: savedOtherVm).ui.collectAsStateWithLifecycle()
    LaunchedEffect(gridVm, refresh) { gridVm?.load() }
    var editingBio by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var savingBio by remember { mutableStateOf(false) }
    val own = ctx?.ownPlayer
    val ownProfile by produceState<PlayerProfile?>(null, own?.id) {
        value = own?.let { runCatching { container.players.profile(it.id) }.getOrNull() }
    }

    SpScaffold(
        title = ctx?.displayName ?: stringResource(R.string.profile_perfil),
        isTab = true,
        snackbarHostState = snack,
        actions = {
            BellAction(onBell)
            IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.pm_title)) }
        },
    ) { pad ->
        LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 32.dp)) {
            // ---- Cabecera: foto + contadores
            item {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(90.dp).clip(CircleShape).background(Brush.linearGradient(listOf(BrandBlue, BrandBlueBright, Color(0xFF7DD3FC)))).padding(3.dp),
                        contentAlignment = Alignment.Center,
                    ) { Avatar(ctx?.displayName ?: "?", ctx?.profile?.avatarPath, size = 84.dp) }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                        if (showMine) Count(counts.posts, stringResource(R.string.profile_count_posts))
                        Count(counts.followers, stringResource(R.string.pp_followers)) { onFollows(false) }
                        Count(counts.following, stringResource(R.string.pp_following)) { onFollows(true) }
                        Count(counts.likes, stringResource(R.string.pp_likes))
                    }
                }
            }
            // ---- Nombre, roles y botones
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(ctx?.displayName ?: stringResource(R.string.profile_cargando), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val roles = ctx?.memberships.orEmpty().filter { it.status == "active" }
                        .map { "${roleLabel(it.role)} · ${it.academy?.name ?: ""}" }
                        .plus(listOfNotNull(if (ctx?.isPlatformAdmin == true) stringResource(R.string.profile_superadmin) else null))
                        .distinct()
                    if (roles.isNotEmpty()) {
                        Text(roles.joinToString("\n"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BioText(counts.bio, canEdit = true, onEdit = { editingBio = true })
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onEditProfile, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.profile_editar_perfil))
                        }
                        FilledTonalButton(
                            onClick = {
                                val text = context.getString(R.string.ph_share_text, ctx?.displayName.orEmpty())
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text)
                                }, null))
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.ph_share)) }
                    }
                }
            }

            // ---- Lo que espera mi respuesta
            if (ui.pendingCallups.isNotEmpty()) {
                item { Title(stringResource(R.string.profile_convocatorias_por_responder)) }
                items(ui.pendingCallups, key = { "cu" + it.id }) { c ->
                    CallupCard(c, onOpenMatch, onRespond = { accept -> vm.respond(c, accept, ctx) })
                }
            }
            if (ctx?.managedTeams.orEmpty().isNotEmpty()) {
                item { TeamJoinRequestsBlock(onChanged = { session.refreshContext() }) }
            }

            // ---- Mi club y quién lo administra (entrenadores y administradores)
            val roles = me?.roles.orEmpty()
            if (roles.isNotEmpty()) {
                item { Title(stringResource(if (roles.size == 1) R.string.profile_my_club else R.string.profile_my_clubs)) }
                item { ClubRows(roles, onOpenProfile) }
            }
            val admins = me?.admins.orEmpty()
            if (admins.isNotEmpty()) {
                item { Title(stringResource(if (admins.size == 1) R.string.profile_my_admin else R.string.profile_my_admins)) }
                item { PersonRows(admins, showDetail = true, onOpenProfile) }
            }

            // ---- Mi ficha de jugador
            ownProfile?.let { p ->
                item { Title(stringResource(R.string.ph_my_card)) }
                item { MyPlayerCard(p, onClick = { onOpenPlayer(p.id) }) }
            }

            // ---- Mis hijos (apoderado)
            val children = ctx?.children.orEmpty()
            if (children.isNotEmpty()) {
                item { Title(stringResource(R.string.profile_mis_hijos)) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(children, key = { "ch" + it.id }) { child ->
                            val team = ui.memberships.firstOrNull { it.playerId == child.id }
                            MiniCard(
                                title = child.fullName,
                                subtitle = listOfNotNull(team?.team?.name, team?.jerseyNumber?.let { "#$it" }).joinToString(" · "),
                                leading = { Crest(child.fullName, 52.dp) },
                                onClick = { onOpenPlayer(child.id) },
                            )
                        }
                    }
                }
            }

            // ---- Mis equipos (DT / administración)
            val teams = ctx?.managedTeams.orEmpty()
            if (teams.isNotEmpty()) {
                item { Title(stringResource(R.string.ph_my_teams)) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(teams, key = { "mt" + it.id }) { t ->
                            MiniCard(
                                title = t.name,
                                subtitle = t.category.orEmpty(),
                                leading = { TeamCrest(t.name, t.crestPath, 52.dp) },
                                goldId = t.id,
                                onClick = { onTeamRoster(t.id, t.name) },
                            )
                        }
                    }
                }
            }

            // ---- Mis publicaciones y mis guardados (solo yo veo los guardados)
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (showMine) {
                        SegmentedControl(listOf(stringResource(R.string.profile_posts), stringResource(R.string.profile_saved)), tab, { tab = it })
                    } else {
                        Text(stringResource(R.string.profile_saved), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    if (savedTabOn) {
                        SegmentedControl(listOf(stringResource(R.string.profile_saved_videos), stringResource(R.string.profile_saved_other)), savedTab, { savedTab = it })
                        Text(stringResource(R.string.profile_saved_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (counts.canPublish) {
                        FilledTonalButton(onClick = onCreatePost, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.post_create)) }
                    }
                }
            }
            postGrid(
                grid,
                emptyText = context.getString(if (!savedTabOn) R.string.profile_no_posts_mine else R.string.profile_no_saved),
                onOpenPost = onOpenPost,
                onEnd = { gridVm?.loadMore() },
            )

            // ---- Todo lo demás está en el menú
            item {
                Text(
                    stringResource(R.string.ph_more_in_menu),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onMenu).padding(20.dp),
                )
            }
        }
    }
    if (editingBio) {
        BioDialog(counts.bio.orEmpty(), savingBio, onDismiss = { editingBio = false }) { bio ->
            scope.launch {
                savingBio = true
                try {
                    container.profiles.setBio("user", ctx?.userId.orEmpty(), bio)
                    editingBio = false
                    refresh++
                    snack.showSnackbar(AppText.get(R.string.bio_saved))
                } catch (e: Exception) {
                    snack.showSnackbar(e.friendlyMessage())
                } finally {
                    savingBio = false
                }
            }
        }
    }
}

@Composable
private fun Count(value: Int, label: String, onClick: (() -> Unit)? = null) {
    val tap = if (onClick == null) Modifier else Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
    Column(tap.padding(horizontal = 4.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp))
}

/** Tarjeta chica para las filas que se deslizan (hijos y equipos). */
@Composable
private fun MiniCard(title: String, subtitle: String, leading: @Composable () -> Unit, onClick: () -> Unit, goldId: String? = null) {
    Column(
        Modifier.width(140.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading()
        TeamName(title, id = goldId, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Mi ficha resumida: dorsal, % de victorias y tres cifras. Tocarla abre el perfil completo. */
@Composable
private fun MyPlayerCard(p: PlayerProfile, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(p.teams.firstOrNull()?.name, p.position).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
                p.teams.firstOrNull()?.jersey?.let { Spacer(Modifier.width(8.dp)); JerseyBadge(it) }
            }
            Text(
                stringResource(R.string.ph_card_line, p.stats.goals, p.stats.assists, p.record.played),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(p.winRate?.let { "$it%" } ?: "—", style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.pp_win_rate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
