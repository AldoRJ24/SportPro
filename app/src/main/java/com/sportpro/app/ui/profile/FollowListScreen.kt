package com.sportpro.app.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.data.FollowEntry
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.SearchField
import com.sportpro.app.ui.components.SegmentedControl
import com.sportpro.app.ui.components.SkeletonRows
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FollowListUi(
    val loading: Boolean = true,
    val error: String? = null,
    val followers: List<FollowEntry> = emptyList(),
    val following: List<FollowEntry> = emptyList(),
    val message: String? = null,
)

/** Mis seguidores y a quién sigo. Al dejar de seguir, la fila se queda (como en Instagram): se puede volver a tocar. */
class FollowListViewModel(private val container: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(FollowListUi())
    val ui: StateFlow<FollowListUi> = _ui.asStateFlow()

    fun load() {
        viewModelScope.launch {
            try {
                val followers = container.profiles.followList("followers")
                val following = container.profiles.followList("following")
                _ui.update { it.copy(loading = false, error = null, followers = followers, following = following) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    fun toggle(row: FollowEntry, onChanged: () -> Unit) {
        mark(row, !row.iFollow)
        viewModelScope.launch {
            try {
                val r = if (row.kind == "player") container.players.toggleFollow(row.id) else container.profiles.toggleFollow(row.kind, row.id)
                mark(row, r.following)
                onChanged()
            } catch (e: Exception) {
                mark(row, row.iFollow)
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }

    private fun mark(row: FollowEntry, on: Boolean) = _ui.update { s ->
        fun List<FollowEntry>.set() = map { if (it.kind == row.kind && it.id == row.id) it.copy(iFollow = on) else it }
        s.copy(followers = s.followers.set(), following = s.following.set())
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}

@Composable
fun FollowListScreen(
    title: String,
    startAtFollowing: Boolean,
    onBack: () -> Unit,
    onOpenProfile: (String, String) -> Unit,
    onOpenPlayer: (String) -> Unit,
    onChanged: () -> Unit,
) {
    val container = LocalAppContainer.current
    val vm: FollowListViewModel = viewModel { FollowListViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val pager = rememberPagerState(if (startAtFollowing) 1 else 0) { 2 }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var query by rememberSaveable { mutableStateOf("") }
    LifecycleResumeEffect(vm) {
        vm.load()
        onPauseOrDispose { }
    }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    SpScaffold(title = title, onBack = onBack, snackbarHostState = snack) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                SegmentedControl(
                    listOf(
                        stringResource(R.string.follow_tab, stringResource(R.string.pp_followers), ui.followers.size),
                        stringResource(R.string.follow_tab, stringResource(R.string.pp_following), ui.following.size),
                    ),
                    pager.currentPage, { page -> haptics.select(); scope.launch { pager.animateScrollToPage(page) } },
                )
                Spacer(Modifier.height(10.dp))
                SearchField(query, { query = it }, stringResource(R.string.follow_search))
            }
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                val all = if (page == 0) ui.followers else ui.following
                val rows = remember(all, query) { filterFollows(all, query) }
                val problem = ui.error
                when {
                    ui.loading && all.isEmpty() -> SkeletonRows(8)
                    problem != null && all.isEmpty() -> ErrorBox(problem, onRetry = vm::load)
                    all.isEmpty() -> EmptyState(
                        stringResource(if (page == 0) R.string.follow_none_followers else R.string.follow_none_following),
                        stringResource(if (page == 0) R.string.follow_none_followers_body else R.string.follow_none_following_body),
                    )
                    rows.isEmpty() -> EmptyState(stringResource(R.string.explore_sin_resultados), stringResource(R.string.explore_prueba_con_otro_nombre))
                    else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp)) {
                        items(rows, key = { it.kind + it.id }) { row ->
                            FollowRowItem(
                                row,
                                onOpen = { if (row.kind == "player") onOpenPlayer(row.id) else onOpenProfile(row.kind, row.id) },
                                onToggle = { haptics.toggle(!row.iFollow); vm.toggle(row, onChanged) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Busca por nombre o usuario, sin tildes ni mayúsculas. Lógica pura, con tests. */
fun filterFollows(rows: List<FollowEntry>, query: String): List<FollowEntry> {
    fun plain(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    val q = plain(query.trim().removePrefix("@"))
    return if (q.isEmpty()) rows else rows.filter { q in plain(it.name + " " + it.username.orEmpty()) }
}

@Composable
private fun FollowRowItem(row: FollowEntry, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (row.kind == "user" || row.kind == "player") Avatar(row.name, row.photo, 52.dp) else TeamCrest(row.name, row.photo, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            TeamName(row.name, id = row.id, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            val detail = listOfNotNull(row.username?.let { "@$it" }, row.detail).joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (row.canFollow || row.iFollow) {
            Spacer(Modifier.width(10.dp))
            val shape = RoundedCornerShape(10.dp)
            val pad = PaddingValues(horizontal = 14.dp)
            if (row.iFollow) FilledTonalButton(onToggle, Modifier.height(36.dp), shape = shape, contentPadding = pad) { Text(stringResource(R.string.pp_following_button)) }
            else Button(onToggle, Modifier.height(36.dp), shape = shape, contentPadding = pad) { Text(stringResource(R.string.pp_follow)) }
        }
    }
}
