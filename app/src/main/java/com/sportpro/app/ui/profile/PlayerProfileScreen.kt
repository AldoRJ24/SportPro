package com.sportpro.app.ui.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import com.sportpro.app.ui.components.Button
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.ui.components.SkeletonKind
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.data.PlayerBody
import com.sportpro.app.core.data.PlayerProfile
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.GroupedSection
import com.sportpro.app.ui.components.LoadingBox
import com.sportpro.app.ui.components.SegmentedControl
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.ErrorRed
import com.sportpro.app.ui.theme.SuccessGreen
import com.sportpro.app.ui.theme.WarnAmber
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerProfileUi(
    val loading: Boolean = true,
    val error: String? = null,
    val profile: PlayerProfile? = null,
    val bio: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

class PlayerProfileViewModel(private val container: AppContainer, private val playerId: String) : ViewModel() {
    private val _ui = MutableStateFlow(PlayerProfileUi())
    val ui: StateFlow<PlayerProfileUi> = _ui.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            try {
                val p = container.players.profile(playerId)
                _ui.update { it.copy(loading = false, error = null, profile = p) }
                runCatching { container.profiles.playerBio(playerId) }.onSuccess { b -> _ui.update { it.copy(bio = b) } }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    /** Seguir / dejar de seguir: se pinta al instante y se corrige con la respuesta del servidor. */
    fun toggleFollow() {
        val p = _ui.value.profile ?: return
        _ui.update { it.copy(profile = p.copy(iFollow = !p.iFollow, followers = p.followers + if (p.iFollow) -1 else 1)) }
        viewModelScope.launch {
            try {
                val r = container.players.toggleFollow(playerId)
                _ui.update { s -> s.copy(profile = s.profile?.copy(iFollow = r.following, followers = r.followers)) }
            } catch (e: Exception) {
                _ui.update { it.copy(profile = p, message = e.friendlyMessage()) }
            }
        }
    }

    fun saveBody(heightCm: Double?, weightKg: Double?, sex: String?, foot: String?, onDone: () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try {
                container.players.updateBody(playerId, heightCm, weightKg, sex, foot)
                _ui.update { it.copy(busy = false) }
                onDone()
                load()
            } catch (e: Exception) {
                _ui.update { it.copy(busy = false, message = e.friendlyMessage()) }
            }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}

/**
 * Perfil del jugador: lo que es público (equipos y dorsal, estadísticas, % de victorias,
 * seguidores) y, solo para su familia, su staff o él mismo, sus datos físicos.
 * Se llega tocando al jugador en la alineación de un partido, o desde «Mis hijos».
 */
@Composable
fun PlayerProfileScreen(playerId: String, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: PlayerProfileViewModel = viewModel(key = "player-$playerId") { PlayerProfileViewModel(container, playerId) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    var editing by rememberSaveable { mutableStateOf(false) }

    SpScaffold(title = ui.profile?.name ?: stringResource(R.string.pp_title), onBack = onBack, snackbarHostState = snack) { pad ->
        val p = ui.profile
        when {
            ui.loading -> LoadingBox(Modifier.padding(pad), SkeletonKind.PROFILE)
            p == null -> ErrorBox(ui.error.orEmpty(), onRetry = vm::load, modifier = Modifier.padding(pad))
            else -> LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 32.dp)) {
                item { Header(p, ui.bio, onFollow = vm::toggleFollow) }
                item { WinRateCard(p) }
                item { StatsGrid(p) }
                if (p.teams.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.pp_teams)) }
                    item {
                        GroupedSection {
                            p.teams.forEachIndexed { i, t ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TeamCrest(t.name, t.crest, 40.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        TeamName(listOfNotNull(t.name, t.category).joinToString(" · "), id = t.teamId, style = MaterialTheme.typography.titleSmall)
                                        t.academy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                    t.jersey?.let { JerseyBadge(it) }
                                }
                                if (i < p.teams.lastIndex) Spacer(Modifier.height(1.dp).fillMaxWidth().background(MaterialTheme.colorScheme.outlineVariant))
                            }
                        }
                    }
                }
                item { SectionTitle(stringResource(R.string.pp_body)) }
                item { BodyCard(p, onEdit = { editing = true }) }
            }
        }
    }

    if (editing) {
        ui.profile?.let { p ->
            BodyDialog(p.body, busy = ui.busy, onDismiss = { editing = false }) { h, w, s, f ->
                vm.saveBody(h, w, s, f) { editing = false }
            }
        }
    }
}

@Composable
private fun Header(p: PlayerProfile, bio: String?, onFollow: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, start = 20.dp, end = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Foto con aro degradado (en un menor de otra familia, iniciales: regla de privacidad)
        Box(
            Modifier.size(108.dp).clip(CircleShape).background(Brush.linearGradient(listOf(BrandBlue, BrandBlueBright, Color(0xFF7DD3FC)))).padding(4.dp),
            contentAlignment = Alignment.Center,
        ) { Avatar(p.name, p.photo, size = 100.dp) }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, style = MaterialTheme.typography.headlineSmall)
            p.teams.firstOrNull()?.jersey?.let {
                Spacer(Modifier.width(8.dp))
                JerseyBadge(it)
            }
        }
        Text(
            listOfNotNull(p.position, p.age?.let { stringResource(R.string.pp_age, it) }).joinToString(" · ").ifBlank { " " },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!bio.isNullOrBlank()) Text(bio, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(14.dp))
        // Contadores estilo red social
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Counter(p.followers, stringResource(R.string.pp_followers))
            Counter(p.following, stringResource(R.string.pp_following))
            Counter(p.likes, stringResource(R.string.pp_likes))
        }
        if (!p.isMe) {
            Spacer(Modifier.height(12.dp))
            if (p.iFollow) {
                FilledTonalButton(onClick = onFollow, modifier = Modifier.fillMaxWidth().height(46.dp)) { Text(stringResource(R.string.pp_following_button)) }
            } else {
                Button(onClick = onFollow, modifier = Modifier.fillMaxWidth().height(46.dp)) { Text(stringResource(R.string.pp_follow)) }
            }
        }
    }
}

@Composable
private fun Counter(value: Int?, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value?.toString() ?: "—", style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun JerseyBadge(number: Int) {
    Text(
        "#$number",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Black,
        color = Color.White,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Brush.horizontalGradient(listOf(BrandBlue, BrandBlueBright))).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Anillo con el % de victorias (se llena con una animación suave) y el récord G-E-P. */
@Composable
private fun WinRateCard(p: PlayerProfile) {
    val target = (p.winRate ?: 0) / 100f
    val anim = remember { Animatable(0f) }
    LaunchedEffect(target) { anim.animateTo(target, tween(900, easing = FastOutSlowInEasing)) }
    val track = MaterialTheme.colorScheme.outlineVariant
    GroupedSection(Modifier.padding(top = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(96.dp)) {
                    val stroke = 10.dp.toPx()
                    val arc = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(stroke / 2, stroke / 2)
                    drawArc(track, -90f, 360f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
                    drawArc(
                        Brush.sweepGradient(listOf(SuccessGreen, Color(0xFF4ADE80), SuccessGreen)),
                        -90f, 360f * anim.value, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(p.winRate?.let { "$it%" } ?: "—", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.pp_win_rate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.pp_matches_played, p.record.played), style = MaterialTheme.typography.titleSmall)
                RecordBar(stringResource(R.string.pp_wins), p.record.wins, p.record.played, SuccessGreen)
                RecordBar(stringResource(R.string.pp_draws), p.record.draws, p.record.played, WarnAmber)
                RecordBar(stringResource(R.string.pp_losses), p.record.losses, p.record.played, ErrorRed)
            }
        }
    }
}

@Composable
private fun RecordBar(label: String, value: Int, total: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(72.dp))
        Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outlineVariant)) {
            Box(Modifier.fillMaxWidth(if (total == 0) 0f else value.toFloat() / total).height(8.dp).clip(RoundedCornerShape(4.dp)).background(color))
        }
        Text("$value", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(28.dp), textAlign = TextAlign.End)
    }
}

/** Seis cifras en grilla 3 × 2. */
@Composable
private fun StatsGrid(p: PlayerProfile) {
    val cells = listOf(
        stringResource(R.string.pp_goals) to p.stats.goals,
        stringResource(R.string.pp_assists) to p.stats.assists,
        stringResource(R.string.pp_saves) to p.stats.saves,
        stringResource(R.string.pp_played) to p.record.played,
        stringResource(R.string.pp_yellow) to p.stats.yellowCards,
        stringResource(R.string.pp_red) to p.stats.redCards,
    )
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cells.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (label, value) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("$value", style = MaterialTheme.typography.headlineSmall)
                        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
private fun BodyCard(p: PlayerProfile, onEdit: () -> Unit) {
    GroupedSection {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val b = p.body
            if (b == null) {
                Text(stringResource(R.string.pp_body_private), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BodyCell(stringResource(R.string.pp_height), b.heightCm?.let { "${it.toInt()} cm" }, Modifier.weight(1f))
                    BodyCell(stringResource(R.string.pp_weight), b.weightKg?.let { stringResource(R.string.pp_kg, it) }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BodyCell(stringResource(R.string.pp_sex), b.sex?.let { sexLabel(it) }, Modifier.weight(1f))
                    BodyCell(stringResource(R.string.pp_foot), b.foot?.let { footLabel(it) }, Modifier.weight(1f))
                }
            }
            if (p.canEdit) {
                TextButton(onClick = onEdit, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.pp_edit_body)) }
                if (p.isMinor) {
                    Text(stringResource(R.string.pp_body_minor_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun BodyCell(label: String, value: String?, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "—", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun sexLabel(code: String) = stringResource(when (code) { "M" -> R.string.pp_sex_m; "F" -> R.string.pp_sex_f; else -> R.string.pp_sex_x })

@Composable
private fun footLabel(code: String) = stringResource(when (code) { "left" -> R.string.pp_foot_left; "both" -> R.string.pp_foot_both; else -> R.string.pp_foot_right })

/** Editar talla, peso, sexo y pie hábil. El servidor valida rangos y permisos. */
@Composable
private fun BodyDialog(body: PlayerBody?, busy: Boolean, onDismiss: () -> Unit, onSave: (Double?, Double?, String?, String?) -> Unit) {
    var height by rememberSaveable { mutableStateOf(body?.heightCm?.toInt()?.toString().orEmpty()) }
    var weight by rememberSaveable { mutableStateOf(body?.weightKg?.toString().orEmpty()) }
    val sexes = listOf("M", "F", "X")
    val feet = listOf("right", "left", "both")
    var sex by rememberSaveable { mutableStateOf(body?.sex) }
    var foot by rememberSaveable { mutableStateOf(body?.foot) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pp_edit_body)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(height, { height = it.filter(Char::isDigit).take(3) }, label = { Text(stringResource(R.string.pp_height_cm)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(weight, { weight = it.replace(',', '.').filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text(stringResource(R.string.pp_weight_kg)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.pp_sex), style = MaterialTheme.typography.labelLarge)
                SegmentedControl(sexes.map { sexLabel(it) }, sexes.indexOf(sex).coerceAtLeast(-1).let { if (it < 0) 0 else it }, { sex = sexes[it] })
                Text(stringResource(R.string.pp_foot), style = MaterialTheme.typography.labelLarge)
                SegmentedControl(feet.map { footLabel(it) }, feet.indexOf(foot).let { if (it < 0) 0 else it }, { foot = feet[it] })
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(height.toDoubleOrNull(), weight.toDoubleOrNull(), sex ?: "M", foot ?: "right") }, enabled = !busy) {
                Text(stringResource(R.string.pp_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
