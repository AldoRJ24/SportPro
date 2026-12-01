package com.sportpro.app.ui.profile

import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.core.data.BlockedPerson
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.items
import com.sportpro.app.ui.feed.BlockDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.Icons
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.ProfilePerson
import com.sportpro.app.core.data.ProfileRole
import com.sportpro.app.core.data.PublicProfile
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.GroupedSection
import com.sportpro.app.ui.components.LivePill
import com.sportpro.app.ui.components.LoadingBox
import com.sportpro.app.ui.components.PhotoButtons
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.components.SkeletonKind
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.components.roleLabel
import com.sportpro.app.ui.feed.FeedViewModel
import com.sportpro.app.ui.navigation.LocalGuestGate
import com.sportpro.app.ui.feed.postGrid
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.LiveRed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PublicProfileUi(
    val loading: Boolean = true,
    val error: String? = null,
    val profile: PublicProfile? = null,
    /** 0 = no puedo escribirle · 1 = como solicitud · 2 = directo. */
    val canMessage: Int = 0,
    /** Puedo cambiar la foto: del club, su administrador; del equipo, también su DT. Lo dice el servidor. */
    val canEditPhoto: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

class PublicProfileViewModel(private val container: AppContainer, private val kind: String, private val id: String) : ViewModel() {
    private val _ui = MutableStateFlow(PublicProfileUi())
    val ui: StateFlow<PublicProfileUi> = _ui.asStateFlow()

    fun load() {
        viewModelScope.launch {
            try {
                val p = container.profiles.profile(kind, id)
                _ui.update { it.copy(loading = false, error = null, profile = p) }
                // Los invitados no tienen permiso ni de preguntarlo: can_edit ya les llega en falso
                val canPhoto = when {
                    !p.canEdit -> false
                    kind == "academy" -> true // can_edit del club = su administrador, la misma regla que la foto
                    kind == "team" -> runCatching { container.account.canEditTeamPhoto(id) }.getOrDefault(_ui.value.canEditPhoto)
                    else -> false
                }
                _ui.update { it.copy(canEditPhoto = canPhoto) }
                if (kind == "user" && !p.isMe) runCatching { container.chat.canMessage(id) }.onSuccess { can -> _ui.update { it.copy(canMessage = can) } }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    /** Se pinta al instante y se corrige con la respuesta del servidor. */
    fun toggleFollow() {
        val p = _ui.value.profile ?: return
        _ui.update { it.copy(profile = p.copy(iFollow = !p.iFollow, followers = (p.followers + if (p.iFollow) -1 else 1).coerceAtLeast(0))) }
        viewModelScope.launch {
            try {
                val r = container.profiles.toggleFollow(kind, id)
                _ui.update { s -> s.copy(profile = s.profile?.copy(iFollow = r.following, followers = r.followers)) }
            } catch (e: Exception) {
                _ui.update { it.copy(profile = p, message = e.friendlyMessage()) }
            }
        }
    }

    fun saveBio(bio: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try {
                container.profiles.setBio(kind, id, bio)
                _ui.update { it.copy(busy = false, profile = it.profile?.copy(bio = bio.trim().ifBlank { null }), message = AppText.get(R.string.bio_saved)) }
                onDone()
            } catch (e: Exception) {
                _ui.update { it.copy(busy = false, message = e.friendlyMessage()) }
            }
        }
    }

    /** Sube ([jpeg]) o quita (null) la foto del club o del equipo. El servidor vuelve a comprobar el permiso. */
    fun changePhoto(jpeg: ByteArray?, onChanged: () -> Unit, onDone: () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try {
                val team = kind == "team"
                when {
                    team && jpeg != null -> container.account.uploadTeamPhoto(id, jpeg)
                    team -> container.account.removeTeamPhoto(id)
                    jpeg != null -> container.account.uploadAcademyLogo(id, jpeg)
                    else -> container.account.removeAcademyLogo(id)
                }
                val done = when {
                    team -> if (jpeg != null) R.string.team_photo_updated else R.string.team_photo_removed
                    else -> if (jpeg != null) R.string.academy_teams_foto_de_la_academia_actualizada else R.string.academy_teams_foto_de_la_academia_quitada
                }
                _ui.update { it.copy(message = AppText.get(done)) }
                // Se vuelve a pedir el perfil: el servidor decide qué foto se ve (la propia o la del club)
                load()
                onChanged()
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            } finally {
                _ui.update { it.copy(busy = false) }
                onDone()
            }
        }
    }

    fun say(message: String) = _ui.update { it.copy(message = message) }

    fun openChat(onReady: (String) -> Unit) {
        viewModelScope.launch {
            try {
                onReady(container.chat.open(id))
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }

    /** Bloquear o desbloquear, y volver a pedir el perfil tal como queda. */
    fun toggleBlock() {
        viewModelScope.launch {
            try {
                val on = container.profiles.toggleBlock(id)
                _ui.update { it.copy(message = AppText.get(if (on) R.string.block_done else R.string.block_undone)) }
                load()
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}

/**
 * Perfil público de una persona, un club o un equipo: foto, descripción, contadores, a qué club
 * pertenece, quién lo administra, sus entrenadores y equipos, y sus publicaciones.
 */
@Composable
fun PublicProfileScreen(
    kind: String,
    id: String,
    onBack: () -> Unit,
    onOpenProfile: (String, String) -> Unit,
    onOpenPlayer: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenPost: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onPhotoChanged: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: PublicProfileViewModel = viewModel(key = "public-$kind-$id") { PublicProfileViewModel(container, kind, id) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val feedVm: FeedViewModel = viewModel(key = "posts-$kind-$id") { FeedViewModel(container, FeedScope.of(kind, id)) }
    val feed by feedVm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editingPhoto by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    LifecycleResumeEffect(vm) {
        vm.load()
        feedVm.load()
        onPauseOrDispose { }
    }
    val p = ui.profile
    val gate = LocalGuestGate.current
    var blocking by rememberSaveable { mutableStateOf(false) }
    SpScaffold(
        title = p?.username ?: p?.name ?: stringResource(R.string.public_profile), onBack = onBack, snackbarHostState = snack,
        actions = {
            if (p?.canBlock == true) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.profile_options)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (p.iBlocked) R.string.block_undo else R.string.block_yes), color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; if (p.iBlocked) vm.toggleBlock() else blocking = true },
                        )
                    }
                }
            }
        },
    ) { pad ->
        when {
            p == null && ui.loading -> LoadingBox(Modifier.padding(pad), SkeletonKind.PROFILE)
            p == null -> ErrorBox(ui.error.orEmpty(), onRetry = vm::load, modifier = Modifier.padding(pad))
            else -> LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 32.dp)) {
                item {
                    ProfileHeader(
                        p, onFollow = { if (gate != null) gate(null) else vm.toggleFollow() }, onEditBio = { editing = true }, onOpenPlayer = onOpenPlayer, onOpenMatch = onOpenMatch,
                        onMessage = if (ui.canMessage > 0 && !p.iBlocked) ({ vm.openChat(onOpenChat) }) else null,
                        onEditPhoto = if (ui.canEditPhoto) ({ editingPhoto = true }) else null,
                    )
                }
                if (p.roles.isNotEmpty()) {
                    item { ProfileSection(stringResource(if (p.roles.size == 1) R.string.profile_club else R.string.profile_clubs)) }
                    item { ClubRows(p.roles, onOpenProfile) }
                }
                if (p.admins.isNotEmpty()) {
                    item { ProfileSection(stringResource(R.string.profile_admins)) }
                    item { PersonRows(p.admins, showDetail = p.kind != "academy", onOpenProfile) }
                }
                if (p.coaches.isNotEmpty()) {
                    item { ProfileSection(stringResource(R.string.profile_coaches)) }
                    item { PersonRows(p.coaches, showDetail = p.kind == "academy", onOpenProfile) }
                }
                if (p.teams.isNotEmpty()) {
                    item { ProfileSection(stringResource(R.string.explore_equipos)) }
                    item {
                        GroupedSection {
                            p.teams.forEachIndexed { i, t ->
                                LinkRow(t.name, t.category, goldId = t.id, divider = i < p.teams.lastIndex, leading = { TeamCrest(t.name, t.crest, 40.dp) }) {
                                    onOpenProfile("team", t.id)
                                }
                            }
                        }
                    }
                }
                item { ProfileSection(stringResource(R.string.profile_posts)) }
                postGrid(feed, emptyText = AppText.get(R.string.profile_no_posts), onOpenPost = onOpenPost, onEnd = feedVm::loadMore)
            }
        }
    }
    if (blocking && p != null) BlockDialog(p.name.orEmpty(), onDismiss = { blocking = false }) { blocking = false; vm.toggleBlock() }
    if (editing && p != null) BioDialog(p.bio.orEmpty(), ui.busy, onDismiss = { editing = false }) { vm.saveBio(it) { editing = false } }
    if (editingPhoto && p != null && ui.canEditPhoto) {
        PhotoSheet(
            p, busy = ui.busy, onDismiss = { editingPhoto = false },
            onPicked = { jpeg -> vm.changePhoto(jpeg, onPhotoChanged) { editingPhoto = false } },
            onRemove = { vm.changePhoto(null, onPhotoChanged) { editingPhoto = false } },
            onReadError = { editingPhoto = false; vm.say(AppText.get(R.string.academy_teams_no_se_pudo_leer_la)) },
        )
    }
}

/** Hoja para cambiar o quitar la foto del club o del equipo. Se cierra sola al terminar de subir. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoSheet(
    p: PublicProfile,
    busy: Boolean,
    onDismiss: () -> Unit,
    onPicked: (ByteArray) -> Unit,
    onRemove: () -> Unit,
    onReadError: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TeamCrest(p.name.orEmpty(), p.photo, 120.dp)
            Text(p.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(if (p.kind == "team") R.string.team_photo_hint else R.string.academy_photo_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            PhotoButtons(p.hasOwnPhoto, enabled = !busy, onPicked = onPicked, onRemove = onRemove, onReadError = onReadError)
        }
    }
}

@Composable
private fun ProfileHeader(
    p: PublicProfile,
    onFollow: () -> Unit,
    onEditBio: () -> Unit,
    onOpenPlayer: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    onMessage: (() -> Unit)? = null,
    onEditPhoto: (() -> Unit)? = null,
) {
    val live = p.liveMatchId
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val ring = if (live != null) Brush.linearGradient(listOf(LiveRed, LiveRed)) else Brush.linearGradient(listOf(BrandBlue, BrandBlueBright, Color(0xFF7DD3FC)))
            // Jugando ahora: tocar la foto abre el partido. Si no, y puedo editarla, abre la hoja de la foto
            val onPhoto: (() -> Unit)? = if (live != null) ({ onOpenMatch(live) }) else onEditPhoto
            Box {
                Box(
                    Modifier.size(90.dp).clip(CircleShape).background(ring).padding(3.dp)
                        .then(if (onPhoto != null) Modifier.clickable(onClick = onPhoto) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (p.kind == "user") Avatar(p.name.orEmpty(), p.photo, 84.dp) else TeamCrest(p.name.orEmpty(), p.photo, 84.dp)
                }
                // Lápiz sobre la foto: solo lo ve quien puede cambiarla (funciona también durante un partido).
                // El área tocable (40 dp) es más grande que el dibujo, para acertarle con el dedo
                if (onEditPhoto != null) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(40.dp).clip(CircleShape).clickable(onClick = onEditPhoto),
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background).padding(2.dp)
                                .clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Edit,
                                contentDescription = stringResource(if (p.hasOwnPhoto) R.string.photo_change else R.string.photo_add),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                ProfileCount(p.posts, stringResource(R.string.profile_count_posts))
                ProfileCount(p.followers, stringResource(R.string.pp_followers))
                if (p.following != null) ProfileCount(p.following, stringResource(R.string.pp_following)) else ProfileCount(p.likes, stringResource(R.string.pp_likes))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamName(p.name.orEmpty(), id = p.id, style = MaterialTheme.typography.titleMedium)
            if (p.verified) {
                Spacer(Modifier.width(6.dp))
                Pill("✓", MaterialTheme.colorScheme.primary)
            }
        }
        val detail = when (p.kind) {
            "user" -> p.roles.map { roleLabel(it.role) }.distinct().joinToString(" · ")
            else -> listOfNotNull(p.category, p.city).joinToString(" · ")
        }
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.username?.let { Text("@$it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (p.iBlocked) Text(stringResource(R.string.block_notice), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        BioText(p.bio, canEdit = p.canEdit, onEdit = onEditBio)
        if (live != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(LiveRed.copy(alpha = 0.12f)).clickable { onOpenMatch(live) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LivePill(stringResource(R.string.story_live))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.profile_live_open), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (p.canFollow || p.playerId != null || p.canEdit || onMessage != null) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.canFollow) {
                    val m = Modifier.weight(1f).height(44.dp)
                    if (p.iFollow) FilledTonalButton(onClick = onFollow, modifier = m) { Text(stringResource(R.string.pp_following_button)) }
                    else Button(onClick = onFollow, modifier = m) { Text(stringResource(R.string.pp_follow)) }
                }
                if (onMessage != null) {
                    FilledTonalButton(onClick = onMessage, modifier = Modifier.weight(1f).height(44.dp)) { Text(stringResource(R.string.chat_message_button)) }
                }
                if (p.canEdit) {
                    FilledTonalButton(onClick = onEditBio, modifier = Modifier.weight(1f).height(44.dp)) { Text(stringResource(R.string.bio_edit)) }
                }
                p.playerId?.let { player ->
                    FilledTonalButton(onClick = { onOpenPlayer(player) }, modifier = Modifier.weight(1f).height(44.dp)) { Text(stringResource(R.string.profile_player_card)) }
                }
            }
        }
    }
}

/** Descripción. Si está vacía y es mía, invita a escribirla. */
@Composable
fun BioText(bio: String?, canEdit: Boolean, onEdit: () -> Unit) {
    when {
        !bio.isNullOrBlank() -> Text(bio, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        canEdit -> Text(
            stringResource(R.string.bio_add),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable(onClick = onEdit).padding(top = 4.dp),
        )
    }
}

@Composable
fun ProfileCount(value: Int, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
fun ProfileSection(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp))

/** Club(es) de una persona con su cargo; en un entrenador, los equipos que dirige. Toca para abrirlo. */
@Composable
fun ClubRows(roles: List<ProfileRole>, onOpenProfile: (String, String) -> Unit) {
    GroupedSection {
        roles.forEachIndexed { i, r ->
            val detail = listOfNotNull(
                if (r.role == "club") null else roleLabel(r.role),
                r.teams.joinToString(", ") { it.name }.ifBlank { null },
            ).joinToString(" · ")
            LinkRow(r.academy, detail, goldId = r.academyId, divider = i < roles.lastIndex, leading = { TeamCrest(r.academy, r.crest, 40.dp) }) {
                onOpenProfile("academy", r.academyId)
            }
        }
    }
}

/** Personas (administradores o entrenadores). Toca para abrir su perfil. */
@Composable
fun PersonRows(people: List<ProfilePerson>, showDetail: Boolean, onOpenProfile: (String, String) -> Unit) {
    GroupedSection {
        people.forEachIndexed { i, person ->
            val name = person.name.orEmpty()
            LinkRow(name, person.academy.takeIf { showDetail }, divider = i < people.lastIndex, leading = { Avatar(name, person.photo, 40.dp) }) {
                onOpenProfile("user", person.userId)
            }
        }
    }
}

@Composable
private fun LinkRow(title: String, detail: String?, divider: Boolean, goldId: String? = null, leading: @Composable () -> Unit, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                TeamName(title, id = goldId, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.outline)
        }
        if (divider) Spacer(Modifier.padding(start = 66.dp).height(1.dp).fillMaxWidth().background(MaterialTheme.colorScheme.outlineVariant))
    }
}

/** Editar la descripción (máx. 160 caracteres). El servidor revisa el lenguaje. */
@Composable
fun BioDialog(current: String, busy: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bio_title)) },
        text = {
            OutlinedTextField(
                text, { text = it.take(160) },
                placeholder = { Text(stringResource(R.string.bio_hint)) },
                supportingText = { Text("${text.length}/160") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 5,
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = !busy) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Cuentas que bloqueé, para desbloquearlas. */
@Composable
fun BlockedAccountsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var rows by remember { mutableStateOf<List<BlockedPerson>?>(null) }
    LaunchedEffect(Unit) {
        try {
            rows = container.profiles.blocks()
        } catch (e: Exception) {
            rows = emptyList()
            snack.showSnackbar(e.friendlyMessage())
        }
    }
    SpScaffold(title = stringResource(R.string.blocks_title), onBack = onBack, snackbarHostState = snack) { pad ->
        val list = rows
        when {
            list == null -> LoadingBox(Modifier.padding(pad))
            list.isEmpty() -> EmptyState(stringResource(R.string.blocks_empty), stringResource(R.string.blocks_empty_body), Modifier.padding(pad))
            else -> LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 24.dp)) {
                items(list, key = { it.userId }) { person ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(person.name, person.photo, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(person.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        FilledTonalButton(onClick = {
                            scope.launch {
                                try {
                                    container.profiles.toggleBlock(person.userId)
                                    rows = rows?.filterNot { it.userId == person.userId }
                                    snack.showSnackbar(AppText.get(R.string.block_undone))
                                } catch (e: Exception) {
                                    snack.showSnackbar(e.friendlyMessage())
                                }
                            }
                        }) { Text(stringResource(R.string.block_undo)) }
                    }
                }
            }
        }
    }
}
