package com.sportpro.app.ui.calendar

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import com.sportpro.app.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import com.sportpro.app.ui.components.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.ui.components.SkeletonRows
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.data.CalendarItem
import com.sportpro.app.core.data.CalendarKind
import com.sportpro.app.core.data.CalendarLogic
import com.sportpro.app.core.data.TeamEvent
import com.sportpro.app.core.data.TeamRef
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.ui.components.DateField
import com.sportpro.app.ui.components.ReasonDialog
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TimeField
import com.sportpro.app.ui.matches.MatchesViewModel
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.session.SessionViewModel
import com.sportpro.app.ui.theme.LiveRed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val es = Locale.forLanguageTag("es-PE")

/** Color de cada tipo (el mismo en el puntito, la leyenda y la barra del detalle). */
fun CalendarKind.color(): Color = when (this) {
    CalendarKind.MATCH_UPCOMING -> Color(0xFFF97316)   // naranja: próximo partido
    CalendarKind.MATCH_LIVE -> LiveRed                  // rojo que parpadea: en vivo
    CalendarKind.MATCH_FINISHED -> Color(0xFF9CA3AF)    // gris: jugado
    CalendarKind.TRAINING -> Color(0xFF16A34A)          // verde
    CalendarKind.SHOOTING -> Color(0xFF8B5CF6)          // morado
    CalendarKind.TECHNIQUE -> Color(0xFF0EA5E9)         // celeste
    CalendarKind.TACTICS -> Color(0xFF4F46E5)           // índigo
    CalendarKind.PHYSICAL -> Color(0xFFEAB308)          // amarillo
    CalendarKind.GOALKEEPERS -> Color(0xFFEC4899)       // rosado
    CalendarKind.FRIENDLY -> Color(0xFF2563EB)          // azul
    CalendarKind.MEETING -> Color(0xFF78716C)           // marrón grisáceo
    CalendarKind.OTHER -> Color(0xFF64748B)             // pizarra
}

@Composable
fun CalendarKind.label(): String = stringResource(
    when (this) {
        CalendarKind.MATCH_UPCOMING -> R.string.cal_kind_match_upcoming
        CalendarKind.MATCH_LIVE -> R.string.cal_kind_match_live
        CalendarKind.MATCH_FINISHED -> R.string.cal_kind_match_finished
        CalendarKind.TRAINING -> R.string.cal_kind_training
        CalendarKind.SHOOTING -> R.string.cal_kind_shooting
        CalendarKind.TECHNIQUE -> R.string.cal_kind_technique
        CalendarKind.TACTICS -> R.string.cal_kind_tactics
        CalendarKind.PHYSICAL -> R.string.cal_kind_physical
        CalendarKind.GOALKEEPERS -> R.string.cal_kind_goalkeepers
        CalendarKind.FRIENDLY -> R.string.cal_kind_friendly
        CalendarKind.MEETING -> R.string.cal_kind_meeting
        CalendarKind.OTHER -> R.string.cal_kind_other
    },
)

// ---------------------------------------------------------------------
// ViewModel: eventos del mes visible (los partidos vienen de MatchesViewModel)
// ---------------------------------------------------------------------

data class CalendarUi(
    val month: YearMonth = YearMonth.now(CalendarLogic.zone),
    val events: List<TeamEvent> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val message: String? = null,
)

class CalendarViewModel(private val container: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(CalendarUi())
    val ui: StateFlow<CalendarUi> = _ui.asStateFlow()

    init { load() }

    fun show(month: YearMonth) {
        _ui.update { it.copy(month = month) }
        load()
    }

    /** Trae los eventos de la grilla visible (incluye los días de los meses vecinos). */
    fun load() {
        val grid = CalendarLogic.grid(_ui.value.month)
        val from = grid.first().atStartOfDay(CalendarLogic.zone).toOffsetDateTime().toString()
        val to = grid.last().plusDays(1).atStartOfDay(CalendarLogic.zone).toOffsetDateTime().toString()
        viewModelScope.launch {
            _ui.update { it.copy(loading = true) }
            try {
                val events = container.calendar.events(from, to)
                _ui.update { it.copy(loading = false, events = events) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, message = e.friendlyMessage()) }
            }
        }
    }

    fun create(team: String, kind: CalendarKind, title: String, description: String, date: LocalDate, start: LocalTime, end: LocalTime?, place: String, onDone: () -> Unit) {
        if (_ui.value.saving) return
        viewModelScope.launch {
            _ui.update { it.copy(saving = true) }
            try {
                val s = LocalDateTime.of(date, start).atZone(CalendarLogic.zone).toOffsetDateTime().toString()
                val e = end?.let { LocalDateTime.of(date, it).atZone(CalendarLogic.zone).toOffsetDateTime().toString() }
                container.calendar.create(team, kind.code, title.trim(), description.trim().ifEmpty { null }, s, e, place.trim().ifEmpty { null })
                _ui.update { it.copy(saving = false, message = null) }
                onDone()
                load()
            } catch (ex: Exception) {
                _ui.update { it.copy(saving = false, message = ex.friendlyMessage()) }
            }
        }
    }

    fun cancel(event: TeamEvent, reason: String) {
        viewModelScope.launch {
            try {
                container.calendar.cancel(event.id, reason)
                load()
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}

// ---------------------------------------------------------------------
// Pantalla
// ---------------------------------------------------------------------

/**
 * Calendario: grilla del mes con puntitos de colores por tipo de evento (el rojo de «en vivo»
 * parpadea). Tocar un día abre todo lo de ese día con su hora y detalles. El DT ve un «+» para
 * publicar un evento del catálogo (entrenamiento, tiros al arco, amistoso…) a uno de sus equipos.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CalendarScreen(matchesVm: MatchesViewModel, session: SessionViewModel, onOpenMatch: (String) -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: CalendarViewModel = viewModel { CalendarViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val matches by matchesVm.ui.collectAsStateWithLifecycle()
    val ctx by session.context.collectAsStateWithLifecycle()
    val teams = ctx?.managedTeams.orEmpty()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    val items = remember(matches.all, ui.events) { CalendarLogic.items(matches.all, ui.events) }
    val byDay = remember(items) { CalendarLogic.byDay(items) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }   // fecha ISO del día abierto
    var creating by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now(CalendarLogic.zone)

    SpScaffold(
        title = stringResource(R.string.calendar_calendario),
        onBack = onBack,
        snackbarHostState = snack,
        actions = {
            if (teams.isNotEmpty()) {
                IconButton(onClick = { creating = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.cal_new_event), tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
    ) { pad ->
        LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp)) {
            item {
                MonthHeader(ui.month, onPrev = { vm.show(ui.month.minusMonths(1)) }, onNext = { vm.show(ui.month.plusMonths(1)) },
                    onToday = { vm.show(YearMonth.from(today)); selected = today.toString() })
            }
            item { MonthGrid(ui.month, today, byDay, onDay = { selected = it.toString() }) }
            item { Legend() }
            if (ui.loading && items.isEmpty()) item { SkeletonRows(3) }
            // Lo próximo (siguientes 7 días), para tenerlo a mano sin tocar días
            val upcoming = items.filter { !it.cancelled && it.start.toLocalDate() in today..today.plusDays(7) }.take(6)
            if (upcoming.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.cal_next_days),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp),
                    )
                }
                items(upcoming, key = { "u" + it.key }) { DayItem(it, showDate = true, onOpenMatch = onOpenMatch, onCancel = null) }
            }
        }
    }

    // ---- Detalle de un día (como en la captura: hora, título y detalles con barra de color)
    selected?.let { iso ->
        val day = LocalDate.parse(iso)
        var cancelling by remember { mutableStateOf<TeamEvent?>(null) }
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
            val list = byDay[day].orEmpty()
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
                Text(
                    day.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", es)).replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (list.isEmpty()) {
                    Text(stringResource(R.string.cal_day_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
                }
                LazyColumn(Modifier.heightIn(max = 560.dp)) {
                    items(list, key = { it.key }) { item ->
                        DayItem(item, showDate = false, onOpenMatch = { selected = null; onOpenMatch(it) },
                            onCancel = item.event?.takeIf { it.canManage && !it.cancelled }?.let { e -> { cancelling = e } })
                    }
                }
                if (teams.isNotEmpty() && !day.isBefore(today)) {
                    TextButton(onClick = { creating = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.cal_add_this_day))
                    }
                }
            }
        }
        cancelling?.let { e ->
            ReasonDialog(
                title = stringResource(R.string.cal_cancel_title, e.title),
                onDismiss = { cancelling = null },
                onSubmit = { reason -> vm.cancel(e, reason); cancelling = null },
            )
        }
    }

    // ---- Publicar un evento del catálogo
    if (creating) {
        NewEventSheet(
            teams = teams,
            initialDate = selected?.let { LocalDate.parse(it) }?.takeIf { !it.isBefore(today) } ?: today,
            saving = ui.saving,
            onDismiss = { creating = false },
            onCreate = { team, kind, title, desc, date, start, end, place ->
                vm.create(team, kind, title, desc, date, start, end, place) { creating = false }
            },
        )
    }
}

@Composable
private fun MonthHeader(month: YearMonth, onPrev: () -> Unit, onNext: () -> Unit, onToday: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            month.month.getDisplayName(TextStyle.FULL, es).replaceFirstChar { it.uppercase() } + " " + month.year,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onToday) { Text(stringResource(R.string.cal_today)) }
        IconButton(onClick = onPrev) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = stringResource(R.string.cal_prev)) }
        IconButton(onClick = onNext) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = stringResource(R.string.cal_next)) }
    }
}

/** Grilla de 6 semanas. Cada día: número y hasta 4 puntitos de colores. */
@Composable
private fun MonthGrid(month: YearMonth, today: LocalDate, byDay: Map<LocalDate, List<CalendarItem>>, onDay: (LocalDate) -> Unit) {
    val days = remember(month) { CalendarLogic.grid(month) }
    val blink by rememberInfiniteTransition(label = "live").animateFloat(
        1f, 0.2f, infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "liveBlink",
    )
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            listOf("L", "M", "M", "J", "V", "S", "D").forEach { d ->
                Text(d, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        days.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    val inMonth = YearMonth.from(day) == month
                    val isToday = day == today
                    val dots = CalendarLogic.dots(byDay[day].orEmpty())
                    Column(
                        Modifier.weight(1f).aspectRatio(0.92f).clip(RoundedCornerShape(12.dp)).clickable { onDay(day) }.padding(top = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape)
                                .then(if (isToday) Modifier.background(MaterialTheme.colorScheme.primary) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${day.dayOfMonth}",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isToday || dots.isNotEmpty()) FontWeight.Bold else FontWeight.Normal,
                                color = when {
                                    isToday -> Color.White
                                    !inMonth -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            dots.forEach { k ->
                                Box(
                                    Modifier.size(6.dp)
                                        .alpha(if (k == CalendarKind.MATCH_LIVE) blink else if (inMonth) 1f else 0.4f)
                                        .clip(CircleShape).background(k.color()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Leyenda: qué significa cada color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend() {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CalendarKind.entries.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(k.color()))
                Spacer(Modifier.width(5.dp))
                Text(k.label(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Un elemento del día, con el diseño de la captura: arriba la hora («14:30 - 15:15») en una
 * etiqueta gris, y debajo las filas «Tipo / Equipo / Detalle / Lugar» con la barra del color.
 */
@Composable
private fun DayItem(item: CalendarItem, showDate: Boolean, onOpenMatch: (String) -> Unit, onCancel: (() -> Unit)?) {
    val hm = DateTimeFormatter.ofPattern("HH:mm")
    val range = item.start.format(hm) + (item.end?.let { " - " + it.format(hm) } ?: "")
    val datePrefix = if (showDate) item.start.format(DateTimeFormatter.ofPattern("EEE d · ", es)).replaceFirstChar { it.uppercase() } else ""
    Column(
        Modifier.fillMaxWidth()
            .then(if (item.matchId != null) Modifier.clickable { onOpenMatch(item.matchId) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            datePrefix + range,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(item.kind.color().copy(alpha = if (item.cancelled) 0.35f else 1f)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    textDecoration = if (item.cancelled) TextDecoration.LineThrough else null,
                )
                DetailRow(stringResource(R.string.cal_row_type), item.kind.label(), item.kind.color())
                item.teamLabel?.takeIf { it.isNotBlank() }?.let { DetailRow(stringResource(R.string.cal_row_team), it, item.kind.color()) }
                item.description?.takeIf { it.isNotBlank() }?.let { DetailRow(stringResource(R.string.cal_row_detail), it, item.kind.color()) }
                item.place?.takeIf { it.isNotBlank() }?.let { DetailRow(stringResource(R.string.cal_row_place), it, item.kind.color()) }
                if (item.cancelled) {
                    DetailRow(stringResource(R.string.cal_row_cancelled), item.event?.cancelReason ?: "", MaterialTheme.colorScheme.error)
                }
                if (onCancel != null) {
                    TextButton(onClick = onCancel, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.cal_cancel_event), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, color: Color) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(78.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Publicar un evento: equipo, tipo del catálogo, título, detalle, fecha, horas y lugar. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NewEventSheet(
    teams: List<TeamRef>,
    initialDate: LocalDate,
    saving: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String, CalendarKind, String, String, LocalDate, LocalTime, LocalTime?, String) -> Unit,
) {
    var team by rememberSaveable { mutableStateOf(teams.singleOrNull()?.id) }
    var kind by rememberSaveable { mutableStateOf(CalendarKind.TRAINING) }
    val defaultTitle = kind.label()
    var title by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(initialDate.toString()) }
    var start by rememberSaveable { mutableStateOf("16:00") }
    var end by rememberSaveable { mutableStateOf("17:30") }
    var place by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.cal_new_event), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.cal_for_team), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                teams.forEach { t ->
                    FilterChip(selected = team == t.id, onClick = { team = t.id }, label = { Text(listOfNotNull(t.name, t.category).joinToString(" · ")) })
                }
            }
            Text(stringResource(R.string.cal_what), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CalendarKind.catalog.forEach { k ->
                    FilterChip(
                        selected = kind == k,
                        onClick = { kind = k },
                        leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(k.color())) },
                        label = { Text(k.label()) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = k.color().copy(alpha = 0.18f)),
                    )
                }
            }
            OutlinedTextField(title, { title = it.take(80) }, label = { Text(stringResource(R.string.cal_title_hint, defaultTitle)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(desc, { desc = it.take(500) }, label = { Text(stringResource(R.string.cal_detail_hint)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            DateField(LocalDate.parse(date), { date = it.toString() }, stringResource(R.string.create_match_fecha), Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField(LocalTime.parse(start), { start = it.toString() }, stringResource(R.string.cal_start), Modifier.weight(1f))
                TimeField(LocalTime.parse(end), { end = it.toString() }, stringResource(R.string.cal_end), Modifier.weight(1f))
            }
            OutlinedTextField(place, { place = it.take(120) }, label = { Text(stringResource(R.string.cal_place_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                onClick = {
                    val s = LocalTime.parse(start)
                    val e = LocalTime.parse(end).takeIf { it.isAfter(s) }
                    onCreate(team!!, kind, title.ifBlank { defaultTitle }, desc, LocalDate.parse(date), s, e, place)
                },
                enabled = team != null && !saving,
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) { Text(stringResource(R.string.cal_publish)) }
            Text(stringResource(R.string.cal_publish_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
