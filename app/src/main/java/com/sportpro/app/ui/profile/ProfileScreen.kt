package com.sportpro.app.ui.profile

import com.sportpro.app.ui.update.CheckUpdatesSheet
import com.sportpro.app.BuildConfig
import androidx.compose.material.icons.rounded.Refresh
import com.sportpro.app.core.AppText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.sportpro.app.ui.components.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.res.stringResource
import com.sportpro.app.R
import com.sportpro.app.core.data.Callup
import com.sportpro.app.core.data.Fees
import com.sportpro.app.core.data.PlayerRef
import com.sportpro.app.core.data.formatDayTime
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.BellAction
import com.sportpro.app.ui.components.Crest
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.teams.TeamJoinRequestsBlock
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.components.SectionHeader
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.components.roleLabel
import com.sportpro.app.ui.family.FamilyCodeCard
import com.sportpro.app.ui.family.GuardianRequestCard
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.session.SessionViewModel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.ButtonDefaults
import com.sportpro.app.ui.components.GroupedRow
import com.sportpro.app.ui.components.GroupedSection
import com.sportpro.app.ui.components.SegmentedControl
import com.sportpro.app.ui.theme.LiveRed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import com.sportpro.app.core.data.AcademySubscription
import com.sportpro.app.core.data.Plan
import com.sportpro.app.ui.components.GoldMid
import com.sportpro.app.ui.theme.ThemeMode
import com.sportpro.app.ui.theme.ThemeSettings
import com.sportpro.app.ui.theme.WarnAmber
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextAlign
import com.sportpro.app.ui.theme.BrandBlue
import kotlinx.coroutines.delay

/** Subpáginas del menú ☰ (se abren dentro de la misma pantalla, como en Instagram). */
private enum class MenuPage { MAIN, ROLES, CHILDREN, TEAMS, APPEARANCE }

// Colores de los iconos de cada sección (cuadrado de color de Ajustes de iOS)
private val TintAccount = Color(0xFF5E5CE6)
private val TintAdmin = Color(0xFFFF9F0A)
private val TintTeams = Color(0xFF30B0C7)
private val TintFamily = Color(0xFF34C759)
private val TintMoney = Color(0xFF32ADE6)
private val TintGray = Color(0xFF8E8E93)

/**
 * Menú ☰ del perfil («Configuración y actividad»). Se arma por SECCIONES según los roles de la
 * persona (una persona puede tener varias: p. ej. apoderado y DT):
 *  - Tu cuenta: editar perfil, mis academias y roles.
 *  - Plataforma (superadmin): invitar administradores.
 *  - Administración · academia (ADM): plan, invitar DT, equipos y entrenadores.
 *  - Mis equipos (DT): equipos que gestiono (plantel, estadísticas, documentos) y mensualidades.
 *  - Familia (apoderado): hijos enlazados (código familiar y solicitudes), mensualidades, unirse.
 *  - Mi juego (jugador): mi perfil, mis documentos y mensualidades (si es mayor de edad), unirse.
 *  - Ajustes: calendario, notificaciones y apariencia.
 *  - Sesión: cerrar sesión y eliminar cuenta.
 * Cada fila abre su pantalla o una subpágina con lo correspondiente.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileMenuScreen(
    session: SessionViewModel,
    onBack: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onPlayerStats: (String, String) -> Unit,
    onTeamStats: (String, String) -> Unit,
    onTeamRoster: (String, String) -> Unit,
    onInvites: (String, String?, String?) -> Unit,
    onAcademyTeams: (String, String) -> Unit,
    onAddChild: () -> Unit,
    onEditProfile: () -> Unit = {},
    onJoinTeam: () -> Unit = {},
    onTeamFees: () -> Unit = {},
    onMyFees: () -> Unit = {},
    onPlayerDocs: (String, String) -> Unit = { _, _ -> },
    onTeamDocs: (String, String) -> Unit = { _, _ -> },
    onCalendar: () -> Unit = {},
    onNotificationSettings: () -> Unit = {},
    onBlocked: () -> Unit = {},
    onPlans: (academyId: String, name: String) -> Unit = { _, _ -> },
) {
    val container = LocalAppContainer.current
    val ctx by session.context.collectAsStateWithLifecycle()
    val ctxError by session.contextError.collectAsStateWithLifecycle()
    val vm: FamilyViewModel = viewModel { FamilyViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ctx) { vm.load(ctx) }
    // Al volver al menú se recargan hijos, solicitudes y equipos (p. ej. si el DT aceptó una solicitud)
    val currentCtx by rememberUpdatedState(ctx)
    LifecycleResumeEffect(vm) {
        vm.load(currentCtx)
        session.refreshContext()
        onPauseOrDispose { }
    }
    // Plan de cada academia que administro (fila «Plan de …»)
    val plans by produceState(emptyList<AcademySubscription>(), ctx?.userId) {
        value = if (ctx?.adminAcademies.orEmpty().isEmpty()) emptyList()
        else runCatching { container.subscriptions.mine() }.getOrDefault(emptyList())
    }
    LaunchedEffect(ui.message) {
        ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() }
    }

    var page by rememberSaveable { mutableStateOf(MenuPage.MAIN) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    var checkUpdates by rememberSaveable { mutableStateOf(false) }
    if (checkUpdates) CheckUpdatesSheet(onDismiss = { checkUpdates = false })
    var deleteError by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = page != MenuPage.MAIN) { page = MenuPage.MAIN }
    LaunchedEffect(deleteError) { deleteError?.let { snack.showSnackbar(it); deleteError = null } }

    val title = when (page) {
        MenuPage.MAIN -> stringResource(R.string.pm_title)
        MenuPage.ROLES -> stringResource(R.string.profile_mis_academias_y_roles)
        MenuPage.CHILDREN -> stringResource(R.string.pm_children)
        MenuPage.TEAMS -> stringResource(R.string.profile_equipos_que_gestiono)
        MenuPage.APPEARANCE -> stringResource(R.string.settings_appearance)
    }

    SpScaffold(
        title = title,
        onBack = { if (page == MenuPage.MAIN) onBack() else page = MenuPage.MAIN },
        snackbarHostState = snack,
    ) { pad ->
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                // Entrar a una subpágina desliza desde la derecha; volver, desde la izquierda
                val forward = targetState != MenuPage.MAIN
                (slideInHorizontally(tween(280)) { w -> if (forward) w / 3 else -w / 3 } + fadeIn(tween(200)))
                    .togetherWith(slideOutHorizontally(tween(280)) { w -> if (forward) -w / 3 else w / 3 } + fadeOut(tween(160)))
            },
            label = "menuPage",
        ) { current ->
            LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 32.dp)) {
                ctxError?.let { err ->
                    item {
                        Column(Modifier.padding(16.dp)) {
                            Text(err, color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { session.refreshContext() }) { Text(stringResource(R.string.profile_reintentar)) }
                        }
                    }
                }
                when (current) {
                    MenuPage.MAIN -> mainSections(
                        ctx = ctx,
                        requests = ui.requests.size,
                        plans = plans,
                        onPage = { page = it },
                        onEditProfile = onEditProfile,
                        onInvites = onInvites,
                        onAcademyTeams = onAcademyTeams,
                        onPlans = onPlans,
                        onTeamFees = onTeamFees,
                        onMyFees = onMyFees,
                        onJoinTeam = onJoinTeam,
                        onPlayerStats = onPlayerStats,
                        onPlayerDocs = onPlayerDocs,
                        onCalendar = onCalendar,
                        onNotificationSettings = onNotificationSettings,
                        onBlocked = onBlocked,
                        onUpdates = { checkUpdates = true },
                        onSignOut = { session.signOut() },
                        onDelete = { askDelete = true },
                    )
                    MenuPage.ROLES -> {
                        item {
                            FlowRow(
                                Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ctx?.memberships.orEmpty().forEach { m ->
                                    Pill("${m.academy?.name ?: "Academia"} · ${roleLabel(m.role)}", MaterialTheme.colorScheme.secondary)
                                }
                                if (ctx?.isPlatformAdmin == true) Pill(stringResource(R.string.profile_superadmin), WarnAmber)
                            }
                        }
                        if (ctx?.memberships.isNullOrEmpty() && ctx?.isPlatformAdmin != true) {
                            item { EmptyState(stringResource(R.string.pm_roles_empty), stringResource(R.string.pm_roles_empty_sub)) }
                        }
                    }
                    MenuPage.CHILDREN -> {
                        if (ctx?.isGuardianAccount == true) {
                            item { FamilyCodeCard(ui.guardianCode, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                            item {
                                Text(
                                    if (ui.requests.isEmpty()) stringResource(R.string.profile_solicitudes_pendientes_ninguna_por_ahora)
                                    else stringResource(R.string.profile_solicitudes_pendientes_x, ui.requests.size),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                                )
                            }
                            items(ui.requests, key = { "rq" + it.linkId }) { r ->
                                GuardianRequestCard(
                                    r,
                                    onAccept = { vm.respondLink(r, true) { session.refreshContext() } },
                                    onReject = { vm.respondLink(r, false) { } },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }
                        }
                        val children = ctx?.children.orEmpty()
                        item { SectionHeader(stringResource(R.string.profile_mis_hijos)) }
                        if (children.isEmpty()) {
                            item { EmptyState(stringResource(R.string.profile_aun_no_hay_perfiles), stringResource(R.string.profile_crea_el_perfil_de_tu)) }
                        }
                        items(children, key = { "ch" + it.id }) { child ->
                            val teams = ui.memberships.filter { it.playerId == child.id }
                            PlayerCard(
                                player = child,
                                teamsText = teams.joinToString { "${it.team?.name ?: "Equipo"} · #${it.jerseyNumber ?: "-"}" },
                                onStats = { onPlayerStats(child.id, child.fullName) },
                                // El apoderado sube y consulta los documentos de su hijo
                                onDocs = { onPlayerDocs(child.id, child.fullName) },
                            )
                        }
                        item {
                            OutlinedButton(onClick = onAddChild, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(stringResource(R.string.profile_agregar_hijo_menor_de_13))
                            }
                        }
                    }
                    MenuPage.TEAMS -> {
                        items(ctx?.managedTeams.orEmpty(), key = { "mt" + it.id }) { t ->
                            Card(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TeamCrest(t.name, t.crestPath, 40.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        TeamName(t.name, id = t.id, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            stringResource(R.string.profile_x_formato_x_x_por, t.category ?: "", t.defaultFormatPlayers, t.halfMinutes),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Column {
                                        TextButton(onClick = { onTeamRoster(t.id, t.name) }) { Text(stringResource(R.string.profile_plantel_e_invitar)) }
                                        TextButton(onClick = { onTeamStats(t.id, t.name) }) { Text(stringResource(R.string.profile_estadisticas)) }
                                        TextButton(onClick = { onTeamDocs(t.id, t.name) }) { Text(stringResource(R.string.docs_button)) }
                                    }
                                }
                            }
                        }
                    }
                    MenuPage.APPEARANCE -> item { AppearanceSetting() }
                }
            }
        }
    }

    if (askDelete) {
        DeleteAccountDialog(
            onDismiss = { askDelete = false },
            onConfirm = {
                session.deleteAccount(onError = { msg -> askDelete = false; deleteError = msg })
            },
        )
    }
}

/** La lista principal del menú, por secciones según los roles. */
private fun androidx.compose.foundation.lazy.LazyListScope.mainSections(
    ctx: com.sportpro.app.core.data.UserContext?,
    requests: Int,
    plans: List<AcademySubscription>,
    onPage: (MenuPage) -> Unit,
    onEditProfile: () -> Unit,
    onInvites: (String, String?, String?) -> Unit,
    onAcademyTeams: (String, String) -> Unit,
    onPlans: (String, String) -> Unit,
    onTeamFees: () -> Unit,
    onMyFees: () -> Unit,
    onJoinTeam: () -> Unit,
    onPlayerStats: (String, String) -> Unit,
    onPlayerDocs: (String, String) -> Unit,
    onCalendar: () -> Unit,
    onNotificationSettings: () -> Unit,
    onBlocked: () -> Unit,
    onUpdates: () -> Unit,
    onSignOut: () -> Unit,
    onDelete: () -> Unit,
) {
    val isGuardian = ctx?.isGuardian == true || ctx?.children?.isNotEmpty() == true
    val own = ctx?.ownPlayer
    val ownAdult = Fees.isAdult(own?.birthDate)

    // ---- Tu cuenta
    item { SectionHeader(stringResource(R.string.pm_account)) }
    item {
        GroupedSection {
            GroupedRow(Icons.Rounded.Edit, TintAccount, stringResource(R.string.profile_editar_perfil), onEditProfile)
            GroupedRow(
                Icons.Rounded.AccountBox, TintAccount, stringResource(R.string.profile_mis_academias_y_roles), { onPage(MenuPage.ROLES) },
                trailing = "${ctx?.memberships.orEmpty().count { it.status == "active" }}", divider = false,
            )
        }
    }

    // ---- Plataforma (superadmin)
    if (ctx?.isPlatformAdmin == true) {
        item { SectionHeader(stringResource(R.string.pm_platform)) }
        item {
            GroupedSection {
                GroupedRow(
                    Icons.AutoMirrored.Rounded.Send, TintAdmin, stringResource(R.string.profile_invitacion_para_ser_admin_de), { onInvites("adm", null, null) },
                    subtitle = stringResource(R.string.profile_genera_un_codigo_qr_quien), divider = false,
                )
            }
        }
    }

    // ---- Administración de cada academia (ADM)
    ctx?.adminAcademies.orEmpty().forEach { m ->
        item(key = "adm" + m.academyId) {
            val academyName = m.academy?.name ?: AppText.get(R.string.profile_mi_academia)
            SectionHeader(stringResource(R.string.profile_administracion_x, academyName))
            val sub = plans.firstOrNull { it.academyId == m.academyId }
            val plan = sub?.planOrNull
            GroupedSection {
                GroupedRow(
                    icon = Icons.Rounded.Star,
                    iconTint = when (plan) {
                        Plan.GOLD -> GoldMid
                        Plan.BLACK -> Color.Black
                        else -> MaterialTheme.colorScheme.primary
                    },
                    title = stringResource(R.string.subs_profile_card, academyName),
                    onClick = { onPlans(m.academyId, academyName) },
                    trailing = if (plan == null) stringResource(R.string.subs_profile_none)
                    else stringResource(
                        R.string.subs_profile_plan,
                        plan.name.lowercase().replaceFirstChar { it.uppercase() }.replace("Basic", "Básico"),
                        stringResource(if (sub.billing == "annual") R.string.subs_annual_word else R.string.subs_monthly_word),
                    ),
                )
                GroupedRow(
                    Icons.AutoMirrored.Rounded.Send, TintAdmin, stringResource(R.string.profile_invitar_entrenador_dt), { onInvites("dt", m.academyId, academyName) },
                    subtitle = stringResource(R.string.profile_qr_de_un_solo_uso, academyName),
                )
                GroupedRow(
                    Icons.AutoMirrored.Rounded.List, TintAdmin, stringResource(R.string.profile_equipos_y_entrenadores), { onAcademyTeams(m.academyId, academyName) },
                    subtitle = stringResource(R.string.profile_equipos_sub),
                    divider = false,
                )
            }
        }
    }

    // ---- Mis equipos (DT / staff)
    val managed = ctx?.managedTeams.orEmpty()
    if (managed.isNotEmpty()) {
        item { SectionHeader(stringResource(R.string.ph_my_teams)) }
        item {
            GroupedSection {
                GroupedRow(
                    Icons.Rounded.Home, TintTeams, stringResource(R.string.profile_equipos_que_gestiono), { onPage(MenuPage.TEAMS) },
                    subtitle = stringResource(R.string.pm_teams_sub), trailing = "${managed.size}",
                )
                GroupedRow(
                    Icons.Rounded.ShoppingCart, TintMoney, stringResource(R.string.fees_profile_staff_title), onTeamFees,
                    subtitle = stringResource(R.string.fees_profile_staff_subtitle), divider = false,
                )
            }
        }
    }

    // ---- Familia (apoderado)
    if (isGuardian) {
        item { SectionHeader(stringResource(R.string.pm_family)) }
        item {
            GroupedSection {
                GroupedRow(
                    Icons.Rounded.Face, TintFamily, stringResource(R.string.pm_children), { onPage(MenuPage.CHILDREN) },
                    subtitle = if (requests > 0) stringResource(R.string.profile_solicitudes_pendientes_x, requests) else stringResource(R.string.pm_children_sub),
                    trailing = "${ctx?.children.orEmpty().size}",
                )
                GroupedRow(
                    Icons.Rounded.ShoppingCart, TintMoney, stringResource(R.string.pm_pay_fees), onMyFees,
                    subtitle = stringResource(R.string.fees_profile_payer_subtitle),
                )
                GroupedRow(
                    Icons.Rounded.Add, TintFamily, stringResource(R.string.profile_unirme_a_un_equipo), onJoinTeam,
                    subtitle = stringResource(R.string.profile_escanea_el_qr_o_escribe), divider = false,
                )
            }
        }
    }

    // ---- Mi juego (jugador con cuenta)
    if (own != null) {
        item { SectionHeader(stringResource(R.string.pm_my_game)) }
        item {
            GroupedSection {
                // Un jugador menor no gestiona documentos ni pagos: lo hace su apoderado
                val rows = buildList<@Composable (Boolean) -> Unit> {
                    add { last -> GroupedRow(Icons.Rounded.Person, BrandBlue, stringResource(R.string.profile_mi_perfil_de_jugador), { onPlayerStats(own.id, own.fullName) }, divider = !last) }
                    if (ownAdult) add { last -> GroupedRow(Icons.Rounded.Lock, TintGray, stringResource(R.string.pm_my_docs), { onPlayerDocs(own.id, own.fullName) }, divider = !last) }
                    if (ownAdult && !isGuardian) add { last -> GroupedRow(Icons.Rounded.ShoppingCart, TintMoney, stringResource(R.string.fees_profile_payer_title), onMyFees, divider = !last) }
                    if (!isGuardian) add { last -> GroupedRow(Icons.Rounded.Add, BrandBlue, stringResource(R.string.profile_unirme_a_un_equipo), onJoinTeam, subtitle = stringResource(R.string.profile_escanea_el_qr_o_escribe), divider = !last) }
                }
                rows.forEachIndexed { i, row -> row(i == rows.lastIndex) }
            }
        }
    }

    // ---- Ajustes
    item { SectionHeader(stringResource(R.string.settings_title)) }
    item {
        GroupedSection {
            GroupedRow(Icons.Rounded.DateRange, MaterialTheme.colorScheme.primary, stringResource(R.string.calendar_calendario), onCalendar, subtitle = stringResource(R.string.settings_calendar_sub))
            GroupedRow(Icons.Rounded.Notifications, LiveRed, stringResource(R.string.notif_title), onNotificationSettings, subtitle = stringResource(R.string.settings_notifications_sub))
            GroupedRow(Icons.Rounded.Lock, TintGray, stringResource(R.string.blocks_title), onBlocked)
            GroupedRow(Icons.Rounded.Refresh, MaterialTheme.colorScheme.primary, stringResource(R.string.update_menu), onUpdates, trailing = BuildConfig.VERSION_NAME)
            val mode by ThemeSettings.mode.collectAsStateWithLifecycle()
            GroupedRow(
                Icons.Rounded.Settings, TintGray, stringResource(R.string.settings_appearance), { onPage(MenuPage.APPEARANCE) },
                trailing = stringResource(
                    when (mode) {
                        ThemeMode.LIGHT -> R.string.theme_light
                        ThemeMode.DARK -> R.string.theme_dark
                        ThemeMode.SYSTEM -> R.string.theme_system
                    },
                ),
                divider = false,
            )
        }
    }

    // ---- Sesión
    item { SectionHeader(stringResource(R.string.pm_session)) }
    item {
        GroupedSection {
            GroupedRow(Icons.AutoMirrored.Rounded.ExitToApp, TintGray, stringResource(R.string.profile_cerrar_sesion), onSignOut)
            GroupedRow(
                Icons.Rounded.Delete, MaterialTheme.colorScheme.error, stringResource(R.string.pm_delete), onDelete,
                subtitle = stringResource(R.string.pm_delete_sub), divider = false, destructive = true,
            )
        }
    }
    item {
        Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.pm_footer), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

/**
 * Confirmación para eliminar la cuenta: explica que es irreversible y el botón «Eliminar» queda
 * bloqueado 5 segundos, con la cuenta regresiva encima, para que nadie lo toque sin leer.
 */
@Composable
private fun DeleteAccountDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var left by remember { mutableIntStateOf(5) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (left > 0) { delay(1000); left-- }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { androidx.compose.material3.Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.pm_delete_title), textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.pm_delete_irreversible), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.pm_delete_body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Contador encima del botón y una barra que se llena mientras espera
                Text(
                    if (left > 0) stringResource(R.string.pm_delete_wait, left) else stringResource(R.string.pm_delete_ready),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (left > 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
                LinearProgressIndicator(
                    progress = { (5 - left) / 5f },
                    modifier = Modifier.width(150.dp),
                    color = MaterialTheme.colorScheme.error,
                )
                Button(
                    onClick = { busy = true; onConfirm() },
                    enabled = left == 0 && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onError)
                    else Text(if (left > 0) "${stringResource(R.string.pm_delete_confirm)} ($left)" else stringResource(R.string.pm_delete_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}


/**
 * Apariencia: Claro (predeterminado), Oscuro o Sistema. El cambio se ve al instante y se guarda
 * en este celular.
 */
@Composable
private fun AppearanceSetting() {
    val mode by ThemeSettings.mode.collectAsStateWithLifecycle()
    val modes = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM)
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp))
        SegmentedControl(
            options = listOf(stringResource(R.string.theme_light), stringResource(R.string.theme_dark), stringResource(R.string.theme_system)),
            selected = modes.indexOf(mode),
            onSelect = { ThemeSettings.set(modes[it]) },
        )
        Text(
            stringResource(R.string.settings_appearance_sub),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
fun CallupCard(c: Callup, onOpenMatch: (String) -> Unit, onRespond: (Boolean) -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(stringResource(R.string.profile_convocatoria), WarnAmber)
                Spacer(Modifier.width(8.dp))
                Text(c.player?.fullName ?: stringResource(R.string.profile_jugador), style = MaterialTheme.typography.titleSmall)
            }
            Text(c.match?.title ?: stringResource(R.string.profile_partido), style = MaterialTheme.typography.bodyLarge)
            Text(
                listOfNotNull(formatDayTime(c.match?.scheduledAt), c.match?.venue).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onRespond(true) }) { Text(stringResource(R.string.profile_confirmar)) }
                OutlinedButton(onClick = { onRespond(false) }) { Text(stringResource(R.string.profile_no_asistira)) }
                TextButton(onClick = { onOpenMatch(c.matchId) }) { Text(stringResource(R.string.profile_ver)) }
            }
        }
    }
}

@Composable
private fun PlayerCard(player: PlayerRef, teamsText: String, onStats: () -> Unit, onDocs: (() -> Unit)? = null) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Crest(player.fullName, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(player.fullName, style = MaterialTheme.typography.titleSmall)
                Text(
                    listOfNotNull(player.position, teamsText.ifBlank { null }).joinToString(" · ").ifBlank { stringResource(R.string.profile_sin_equipo_asignado) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column {
                TextButton(onClick = onStats) { Text(stringResource(R.string.profile_estadisticas)) }
                if (onDocs != null) TextButton(onClick = onDocs) { Text(stringResource(R.string.docs_button)) }
            }
        }
    }
}
