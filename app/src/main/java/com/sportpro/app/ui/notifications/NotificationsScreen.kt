package com.sportpro.app.ui.notifications

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.data.NotificationFamily
import com.sportpro.app.core.data.NotificationGroup
import com.sportpro.app.core.data.NotificationRow
import com.sportpro.app.core.data.NotificationSection
import com.sportpro.app.core.data.NotificationTarget
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.core.data.groupText
import com.sportpro.app.core.data.notificationFamily
import com.sportpro.app.core.data.sectionNotifications
import com.sportpro.app.core.data.target
import com.sportpro.app.core.data.timeAgo
import com.sportpro.app.core.push.NotificationArt
import com.sportpro.app.core.push.PushNotifier
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.FilterChip
import com.sportpro.app.ui.components.SectionHeader
import com.sportpro.app.ui.components.SkeletonRows
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.rememberNowMs
import com.sportpro.app.ui.family.GuardianRequestCard
import com.sportpro.app.ui.feed.PostImage
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.profile.CallupCard
import com.sportpro.app.ui.profile.FamilyViewModel
import com.sportpro.app.ui.session.SessionViewModel
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Campana de notificaciones, agrupadas como en Instagram:
 *  - arriba, lo que pide una respuesta (vínculos y convocatorias);
 *  - secciones Nuevas, Hoy, Ayer, Últimos 7 días, Últimos 30 días y Anteriores;
 *  - lo que cuenta lo mismo va en un solo renglón («Ana, Luis y 3 más»), con las fotos de las personas,
 *    una insignia de lo que hicieron y la miniatura de la publicación o el botón para seguir de vuelta;
 *  - filtros por tema. Tocar un renglón lo marca como leído y abre su destino.
 */
@Composable
fun NotificationsScreen(
    session: SessionViewModel,
    onBack: () -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenTarget: (NotificationTarget) -> Unit,
    onOpenUser: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val container = LocalAppContainer.current
    val ctx by session.context.collectAsStateWithLifecycle()
    val vm: FamilyViewModel = viewModel { FamilyViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val now = rememberNowMs(30_000)
    LaunchedEffect(ctx) { vm.load(ctx) }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    var filter by rememberSaveable { mutableStateOf<NotificationFamily?>(null) }
    val today = remember { LocalDate.now() }
    // Se agrupa solo cuando cambia la lista o el filtro, no en cada redibujado
    val sections = remember(ui.notifications, filter) {
        sectionNotifications(ui.notifications.filter { filter == null || notificationFamily(it.kind) == filter }, today)
    }
    var followed by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    SpScaffold(
        title = stringResource(R.string.notif_title),
        onBack = onBack,
        snackbarHostState = snack,
        actions = {
            // Solo aparece si hay algo sin leer
            if (ui.unread > 0) {
                TextButton(onClick = { vm.markAllRead() }) { Text(stringResource(R.string.notif_mark_all)) }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.notif_settings_title))
            }
        },
    ) { pad ->
        LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp)) {
            item(key = "filters") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text(stringResource(R.string.notif_filter_all)) })
                    // Los mensajes tienen su propia bandeja
                    NotificationFamily.entries.filter { it != NotificationFamily.MESSAGES }.forEach { f ->
                        val unread = ui.notifications.count { it.isUnread && notificationFamily(it.kind) == f }
                        FilterChip(
                            selected = filter == f, onClick = { filter = f },
                            label = { Text(stringResource(familyLabel(f)) + if (unread > 0) " · $unread" else "") },
                        )
                    }
                }
            }
            // Primera carga: siluetas de avisos. Si falló, se dice en vez de mostrar «Todo al día».
            if (ui.loading && ui.notifications.isEmpty()) item { SkeletonRows(7) }
            ui.error?.let { err ->
                item { Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            }
            // ---- Lo que espera una respuesta ----
            if (ui.requests.isNotEmpty() && (filter == null || filter == NotificationFamily.CLUB)) {
                item { SectionHeader(stringResource(R.string.notif_section_links)) }
                items(ui.requests, key = { "rq" + it.linkId }) { r ->
                    GuardianRequestCard(
                        r,
                        onAccept = { vm.respondLink(r, true) { session.refreshContext() } },
                        onReject = { vm.respondLink(r, false) { } },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            if (ui.pendingCallups.isNotEmpty() && (filter == null || filter == NotificationFamily.MATCHES)) {
                item { SectionHeader(stringResource(R.string.notif_section_callups)) }
                items(ui.pendingCallups, key = { "cu" + it.id }) { c ->
                    CallupCard(c, onOpenMatch = onOpenMatch, onRespond = { accept -> vm.respond(c, accept, ctx) })
                }
            }

            if (sections.isEmpty() && !ui.loading && ui.error == null) {
                item { EmptyState(stringResource(R.string.notif_empty_title), stringResource(R.string.notif_empty_body)) }
            }
            sections.forEach { (section, groups) ->
                item(key = "s-$section") { SectionHeader(stringResource(sectionLabel(section))) }
                items(groups, key = { "$section-${it.key}" }) { g ->
                    GroupRow(
                        g = g,
                        nowMs = now,
                        following = g.first.actorId?.let { followed[it] } ?: g.first.iFollow,
                        onOpen = { row ->
                            vm.markRead((if (row == null) g.rows else listOf(row)).map { it.id })
                            (row ?: g.first).target()?.let(onOpenTarget)
                        },
                        onOpenUser = onOpenUser,
                        onFollow = { id ->
                            scope.launch {
                                val before = followed[id] ?: g.first.iFollow
                                followed = followed + (id to !before)
                                try {
                                    followed = followed + (id to container.profiles.toggleFollow("user", id).following)
                                    vm.markRead(g.rows.map { it.id })
                                } catch (e: Exception) {
                                    followed = followed + (id to before)
                                    snack.showSnackbar(e.friendlyMessage())
                                }
                            }
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

private fun familyLabel(f: NotificationFamily) = when (f) {
    NotificationFamily.MESSAGES -> R.string.chat_title
    NotificationFamily.SOCIAL -> R.string.push_channel_social
    NotificationFamily.MATCHES -> R.string.push_channel_matches
    NotificationFamily.CLUB -> R.string.push_channel_club
    NotificationFamily.PAYMENTS -> R.string.push_channel_payments
}

private fun sectionLabel(s: NotificationSection) = when (s) {
    NotificationSection.NEW -> R.string.notif_section_new
    NotificationSection.TODAY -> R.string.notif_day_today
    NotificationSection.YESTERDAY -> R.string.notif_day_yesterday
    NotificationSection.WEEK -> R.string.notif_section_week
    NotificationSection.MONTH -> R.string.notif_section_month
    NotificationSection.OLDER -> R.string.notif_section_older
}

/** Un renglón: quién, qué pasó, hace cuánto y, a la derecha, la miniatura o «Seguir también». */
@Composable
private fun GroupRow(
    g: NotificationGroup,
    nowMs: Long,
    following: Boolean,
    onOpen: (NotificationRow?) -> Unit,
    onOpenUser: (String) -> Unit,
    onFollow: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val tint by animateColorAsState(
        if (g.unread) MaterialTheme.colorScheme.primary.copy(alpha = 0.07f) else Color.Transparent, label = "unread",
    )
    // Los avisos que no son sociales y vienen juntos se despliegan para ver cada uno
    val expandable = g.rows.size > 1 && groupText(g) == null
    var expanded by rememberSaveable(g.key) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().background(tint)) {
        Row(
            Modifier.fillMaxWidth().clickable { haptics.select(); if (expandable) expanded = !expanded else onOpen(null) }
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Faces(g, onOpenUser)
            Spacer(Modifier.width(12.dp))
            Text(
                buildAnnotatedString {
                    val text = groupText(g)
                    val bold = SpanStyle(fontWeight = FontWeight.SemiBold)
                    if (text != null) {
                        withStyle(bold) { append(text.names) }
                        append(" " + text.rest)
                    } else {
                        withStyle(bold) { append(g.first.title) }
                        g.first.body?.let { append("  $it") }
                        if (g.rows.size > 1) withStyle(bold) { append("  " + stringResource(R.string.notif_and_more, g.rows.size - 1)) }
                    }
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  " + timeAgo(g.first.createdAt, nowMs)) }
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val actor = g.first.actorId
            val thumb = g.first.postThumb
            when {
                thumb != null -> {
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        PostImage(thumb, Modifier.size(46.dp))
                        if (g.first.postVideo) Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
                g.first.canFollow && actor != null && g.actors.size == 1 -> {
                    Spacer(Modifier.width(10.dp))
                    val pad = PaddingValues(horizontal = 14.dp)
                    if (following) FilledTonalButton(onClick = { haptics.toggle(false); onFollow(actor) }, contentPadding = pad, modifier = Modifier.height(34.dp)) { Text(stringResource(R.string.pp_following)) }
                    else Button(onClick = { onFollow(actor) }, contentPadding = pad, modifier = Modifier.height(34.dp)) { Text(stringResource(R.string.notif_follow_back)) }
                }
                g.unread -> {
                    Spacer(Modifier.width(10.dp))
                    Spacer(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
        AnimatedVisibility(expandable && expanded) {
            Column(Modifier.padding(start = 74.dp, end = 16.dp, bottom = 8.dp)) {
                g.rows.forEach { row ->
                    Text(
                        buildAnnotatedString {
                            append(row.body ?: row.title)
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  " + timeAgo(row.createdAt, nowMs)) }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onOpen(row) }.padding(vertical = 8.dp, horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

/** Una foto, o dos encimadas si hay varias personas, con la insignia de lo que pasó. */
@Composable
private fun Faces(g: NotificationGroup, onOpenUser: (String) -> Unit) {
    val actors = g.actors
    val accent = Color(NotificationArt.badgeColorOf(g.kind, PushNotifier.color(notificationFamily(g.kind))))
    if (actors.isEmpty()) {
        KindCircle(g.kind, accent, 48.dp)
        return
    }
    val bg = MaterialTheme.colorScheme.background
    Box(Modifier.size(48.dp)) {
        if (actors.size == 1) {
            Avatar(
                actors[0].actorName.orEmpty(), actors[0].actorPhoto, 46.dp,
                Modifier.clip(CircleShape).clickable { actors[0].actorId?.let(onOpenUser) },
            )
        } else {
            Avatar(actors[1].actorName.orEmpty(), actors[1].actorPhoto, 34.dp)
            Avatar(
                actors[0].actorName.orEmpty(), actors[0].actorPhoto, 34.dp,
                Modifier.offset(12.dp, 12.dp).border(2.dp, bg, CircleShape),
            )
        }
        Box(Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).clip(CircleShape).background(bg).padding(2.dp)) {
            KindCircle(g.kind, accent, 20.dp)
        }
    }
}

/** Círculo de color con el icono del tipo de aviso. */
@Composable
fun KindCircle(kind: String, accent: Color, size: Dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(lerp(accent, Color.White, 0.28f), accent))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(NotificationArt.iconOf(kind)), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.54f))
    }
}
