package com.sportpro.app.ui.explore

import kotlinx.coroutines.delay
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.core.data.TagHit
import com.sportpro.app.core.data.PersonHit
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.res.stringResource
import com.sportpro.app.ui.theme.rememberHaptics
import com.sportpro.app.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import com.sportpro.app.ui.components.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.data.AcademyRef
import com.sportpro.app.core.data.FollowRow
import com.sportpro.app.core.data.TeamRef
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.BellAction
import com.sportpro.app.ui.components.Crest
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.LoadingBox
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.tryouts.TryoutsEntryCard
import com.sportpro.app.ui.components.SectionHeader
import com.sportpro.app.ui.components.SearchField
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.FavoriteGold
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExploreUi(
    val loading: Boolean = true,
    val error: String? = null,
    val academies: List<AcademyRef> = emptyList(),
    val teams: List<TeamRef> = emptyList(),
    val follows: List<FollowRow> = emptyList(),
    /** Equipos marcados con estrella (aparte de «Seguir»; migración 019). */
    val favorites: Set<String> = emptySet(),
    val message: String? = null,
)

class ExploreViewModel(private val container: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(ExploreUi())
    val ui: StateFlow<ExploreUi> = _ui.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, error = null) }
            try {
                val academies = container.club.visibleAcademies()
                val teams = container.club.visibleTeams()
                val follows = container.club.myFollows()
                // Si los favoritos fallan, Explorar se muestra igual (solo sin estrellas marcadas)
                val favorites = runCatching { container.club.favoriteTeamIds() }.getOrDefault(emptySet())
                _ui.update { ExploreUi(loading = false, academies = academies, teams = teams, follows = follows, favorites = favorites) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    fun toggleTeam(team: TeamRef, onChanged: () -> Unit) {
        viewModelScope.launch {
            try {
                val existing = _ui.value.follows.firstOrNull { it.teamId == team.id }
                if (existing != null) container.club.unfollow(existing.id) else container.club.followTeam(team.id)
                _ui.update { it.copy(follows = container.club.myFollows()) }
                onChanged()
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }

    /**
     * Estrella de un equipo. Cambia en pantalla al instante y luego confirma con el servidor;
     * si falla, vuelve a como estaba y muestra el motivo.
     */
    fun toggleFavorite(team: TeamRef) {
        val before = _ui.value.favorites
        val wanted = team.id !in before
        _ui.update { it.copy(favorites = if (wanted) before + team.id else before - team.id) }
        viewModelScope.launch {
            try {
                val now = container.club.toggleTeamFavorite(team.id)
                _ui.update { it.copy(favorites = if (now) it.favorites + team.id else it.favorites - team.id) }
            } catch (e: Exception) {
                _ui.update { it.copy(favorites = before, message = e.friendlyMessage()) }
            }
        }
    }

    fun toggleAcademy(academy: AcademyRef, onChanged: () -> Unit) {
        viewModelScope.launch {
            try {
                val existing = _ui.value.follows.firstOrNull { it.academyId == academy.id }
                if (existing != null) container.club.unfollow(existing.id) else container.club.followAcademy(academy.id)
                _ui.update { it.copy(follows = container.club.myFollows()) }
                onChanged()
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }
}

/**
 * Explorar: entrada a los avisos de pruebas (con filtros reales) y buscador de academias y
 * equipos verificados para seguirlos.
 */
@Composable
fun ExploreScreen(onBell: () -> Unit, onFollowChanged: () -> Unit, onTryouts: () -> Unit = {}, onOpenProfile: (String, String) -> Unit = { _, _ -> }, onOpenTag: (String) -> Unit = {}) {
    val container = LocalAppContainer.current
    val vm: ExploreViewModel = viewModel { ExploreViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var people by remember { mutableStateOf<List<PersonHit>>(emptyList()) }
    var tags by remember { mutableStateOf<List<TagHit>>(emptyList()) }
    LaunchedEffect(query) {
        delay(250)   // espera a que deje de teclear
        val text = query.trim()
        people = if (text.length < 2 || text.startsWith("#")) emptyList() else runCatching { container.profiles.searchPeople(text) }.getOrDefault(emptyList())
        tags = if (text.startsWith("@")) emptyList() else runCatching { container.profiles.searchTags(text) }.getOrDefault(emptyList())
    }
    SpScaffold(title = stringResource(R.string.explore_explorar), isTab = true, actions = { BellAction(onBell) }) { pad ->
        when {
            ui.loading && ui.academies.isEmpty() -> LoadingBox(Modifier.padding(pad))
            ui.error != null && ui.academies.isEmpty() -> ErrorBox(ui.error!!, onRetry = vm::load, modifier = Modifier.padding(pad))
            else -> {
                val q = query.trim().lowercase()
                val teams = ui.teams.filter {
                    q.isEmpty() || it.name.lowercase().contains(q) || (it.category ?: "").lowercase().contains(q)
                }
                val academies = ui.academies.filter { q.isEmpty() || it.name.lowercase().contains(q) || (it.city ?: "").lowercase().contains(q) }
                // contentPadding (y no padding): la lista pasa por debajo de las barras de vidrio
                LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp)) {
                    item {
                        SearchField(
                            query, { query = it },
                            placeholder = stringResource(R.string.explore_buscar_academia_equipo_o_categoria),
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                        )
                    }
                    // Personas (al buscar) y hashtags en tendencia
                    if (people.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.explore_people)) }
                        items(people, key = { "u" + it.userId }) { p ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onOpenProfile("user", p.userId) }.padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(p.name, p.photo, 46.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, style = MaterialTheme.typography.titleSmall)
                                    Text(listOfNotNull("@" + p.username, p.detail).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                    if (tags.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.explore_tags)) }
                        item {
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                tags.forEach { t ->
                                    Text(
                                        "#${t.tag}  ${t.posts}",
                                        style = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)
                                            .clickable { onOpenTag(t.tag) }.padding(horizontal = 14.dp, vertical = 9.dp),
                                    )
                                }
                            }
                        }
                    }
                    // Avisos de pruebas: pantalla propia con filtros por categoría, posición, fecha y distrito
                    item { TryoutsEntryCard(onClick = onTryouts) }
                    ui.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) } }
                    // Mis equipos favoritos, arriba y a mano (solo sin búsqueda, para no repetirlos)
                    val favoriteTeams = ui.teams.filter { it.id in ui.favorites }
                    if (q.isEmpty() && favoriteTeams.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.explore_favorite_teams)) }
                        items(favoriteTeams, key = { "f" + it.id }) { t ->
                            TeamRowCard(t, ui, vm, onFollowChanged, onOpen = { onOpenProfile("team", t.id) })
                        }
                    }
                    item { SectionHeader(stringResource(R.string.explore_academias)) }
                    if (academies.isEmpty()) item { EmptyState(stringResource(R.string.explore_sin_resultados), stringResource(R.string.explore_prueba_con_otro_nombre)) }
                    items(academies, key = { "a" + it.id }) { a ->
                        val following = ui.follows.any { it.academyId == a.id }
                        FollowRowCard(
                            title = a.name,
                            goldId = a.id,
                            subtitle = listOfNotNull(a.city, if (a.status == "verified") stringResource(R.string.explore_verificada) else null).joinToString(" · "),
                            verified = a.status == "verified",
                            following = following,
                            onToggle = { vm.toggleAcademy(a, onFollowChanged) },
                            crestPath = a.crestPath,
                            onOpen = { onOpenProfile("academy", a.id) },
                        )
                    }
                    item { SectionHeader(stringResource(R.string.explore_equipos)) }
                    items(teams, key = { "t" + it.id }) { t ->
                        TeamRowCard(t, ui, vm, onFollowChanged, onOpen = { onOpenProfile("team", t.id) })
                    }
                }
            }
        }
    }
}

/** Fila de un equipo: datos, estrella de favorito y «Seguir». */
@Composable
private fun TeamRowCard(t: TeamRef, ui: ExploreUi, vm: ExploreViewModel, onFollowChanged: () -> Unit, onOpen: () -> Unit) {
    FollowRowCard(
        title = t.name,
        goldId = t.id,
        subtitle = listOfNotNull(t.category, ui.academies.firstOrNull { it.id == t.academyId }?.name).joinToString(" · "),
        verified = false,
        following = ui.follows.any { it.teamId == t.id },
        onToggle = { vm.toggleTeam(t, onFollowChanged) },
        crestPath = t.crestPath,
        favorite = t.id in ui.favorites,
        onFavorite = { vm.toggleFavorite(t) },
        onOpen = onOpen,
    )
}

/**
 * Fila de una academia o equipo: escudo, nombre, datos y el botón «Seguir» / «Siguiendo».
 * Los equipos además llevan la estrella de favorito ([favorite] distinto de null).
 */
@Composable
private fun FollowRowCard(
    title: String,
    subtitle: String,
    verified: Boolean,
    following: Boolean,
    onToggle: () -> Unit,
    crestPath: String? = null,
    /** Id de la academia o equipo: si es Gold, el nombre sale dorado. */
    goldId: String? = null,
    favorite: Boolean? = null,
    onFavorite: () -> Unit = {},
    /** Abre el perfil público del club o equipo. */
    onOpen: () -> Unit = {},
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TeamCrest(title, crestPath, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TeamName(title, id = goldId, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                    if (verified) {
                        Spacer(Modifier.width(6.dp))
                        Pill("✓", MaterialTheme.colorScheme.primary)
                    }
                }
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (favorite != null) {
                val haptics = rememberHaptics()
                IconButton(onClick = { haptics.toggle(!favorite); onFavorite() }) {
                    // Misma estrella que los partidos favoritos: dorada si está marcado, gris si no
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = stringResource(if (favorite) R.string.explore_unfavorite_team else R.string.explore_favorite_team),
                        tint = if (favorite) FavoriteGold else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    )
                }
            }
            if (following) OutlinedButton(onClick = onToggle) { Text(stringResource(R.string.explore_siguiendo)) }
            else Button(onClick = onToggle) { Text(stringResource(R.string.explore_seguir)) }
        }
    }
}
