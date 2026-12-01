package com.sportpro.app.ui.chat

import androidx.compose.material.icons.rounded.Share
import com.sportpro.app.ui.feed.sharePostLink
import androidx.compose.ui.platform.LocalContext
import com.sportpro.app.core.data.FeedPost
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sportpro.app.R
import com.sportpro.app.core.data.ChatPerson
import com.sportpro.app.core.data.ChatPersonHit
import com.sportpro.app.core.data.ChatRow
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.core.data.timeAgo
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.components.SearchField
import com.sportpro.app.ui.components.SegmentedControl
import com.sportpro.app.ui.components.SkeletonRows
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.rememberNowMs
import com.sportpro.app.ui.components.roleLabel
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/** Cargo y clubes: «Director técnico · Academia Halcones». */
@Composable
fun personDetail(p: ChatPerson): String = listOfNotNull(p.role?.let { roleLabel(it) }, p.detail?.ifBlank { null }).joinToString(" · ")

/**
 * Mensajes: mis chats y las solicitudes. Al buscar aparecen las personas a las que puedo escribirles
 * (sin texto, la gente de mis clubes). Mantener presionado un chat lo silencia o lo elimina para mí.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatListScreen(vm: ChatInboxViewModel, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val container = LocalAppContainer.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val haptics = rememberHaptics()
    val now = rememberNowMs(30_000)
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var people by remember { mutableStateOf<List<ChatPersonHit>?>(null) }
    var options by remember { mutableStateOf<ChatRow?>(null) }
    var deleting by remember { mutableStateOf<ChatRow?>(null) }
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    LifecycleResumeEffect(vm) {
        vm.start()
        vm.load()
        onPauseOrDispose { }
    }
    LaunchedEffect(query, searching) {
        if (!searching && query.isBlank()) return@LaunchedEffect
        delay(220)
        people = try {
            container.chat.people(query)
        } catch (e: Exception) {
            snack.showSnackbar(e.friendlyMessage())
            emptyList()
        }
    }
    val rows = if (tab == 1) ui.requests else ui.active

    SpScaffold(
        title = stringResource(R.string.chat_title), onBack = onBack, snackbarHostState = snack,
        actions = {
            TextButton(onClick = { haptics.select(); searching = !searching; if (!searching) query = "" }) {
                Text(stringResource(if (searching) R.string.common_cancel else R.string.chat_new))
            }
        },
    ) { pad ->
        LazyColumn(contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp)) {
            item(key = "search") {
                SearchField(query, { query = it; searching = searching || it.isNotBlank() }, stringResource(R.string.chat_search), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            if (searching) {
                val list = people
                if (list == null) item { SkeletonRows(5) }
                if (list != null && list.isEmpty()) {
                    item { EmptyState(stringResource(R.string.chat_nobody), stringResource(if (query.isBlank()) R.string.chat_nobody_club else R.string.chat_nobody_body)) }
                }
                items(list.orEmpty(), key = { "p" + it.person.userId }) { hit ->
                    PersonRow(hit) { haptics.tap(); vm.open(hit.person.userId, onOpenChat) }
                }
                return@LazyColumn
            }
            if (ui.requests.isNotEmpty() || tab == 1) {
                item(key = "tabs") {
                    SegmentedControl(
                        listOf(stringResource(R.string.chat_title), stringResource(R.string.chat_requests) + if (ui.requests.isNotEmpty()) " · ${ui.requests.size}" else ""),
                        tab, { tab = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            if (tab == 0) {
                item(key = "private") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.chat_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            when {
                ui.canUse == false -> item { EmptyState(stringResource(R.string.chat_not_allowed), stringResource(R.string.chat_not_allowed_body)) }
                ui.loading && ui.chats.isEmpty() && ui.error == null -> item { SkeletonRows(6) }
                ui.error != null && ui.chats.isEmpty() -> item { ErrorBox(ui.error.orEmpty(), onRetry = { vm.start(); vm.load() }, modifier = Modifier.heightIn(max = 320.dp)) }
                rows.isEmpty() -> item {
                    EmptyState(
                        stringResource(if (tab == 1) R.string.chat_no_requests else R.string.chat_empty),
                        stringResource(if (tab == 1) R.string.chat_no_requests_body else R.string.chat_empty_body),
                        actionLabel = stringResource(R.string.chat_new).takeIf { tab == 0 }, onAction = { searching = true },
                    )
                }
            }
            items(rows, key = { it.id }) { row ->
                val bold = row.unread > 0
                Row(
                    Modifier.fillMaxWidth().animateItem()
                        .combinedClickable(onClick = { haptics.select(); onOpenChat(row.id) }, onLongClick = { haptics.tap(); options = row })
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(row.person.name, row.person.photo, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.person.name, style = MaterialTheme.typography.titleSmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val prefix = if (row.lastMine) stringResource(R.string.chat_you) + " " else ""
                        val seen = row.lastMine && com.sportpro.app.core.data.parseInstant(row.otherReadAt)?.let { r ->
                            com.sportpro.app.core.data.parseInstant(row.lastAt)?.let { !r.isBefore(it) }
                        } == true
                        Text(
                            if (seen) stringResource(R.string.chat_seen) + " · " + timeAgo(row.lastAt, now) else prefix + row.lastText.orEmpty() + " · " + timeAgo(row.lastAt, now),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (bold) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (row.muted) {
                        Icon(painterResource(R.drawable.ic_volume_off), stringResource(R.string.chat_muted), tint = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 8.dp).size(18.dp))
                    }
                    if (bold) {
                        Box(
                            Modifier.padding(start = 10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 8.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(if (row.unread > 99) "99+" else "${row.unread}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary) }
                    }
                }
            }
        }
    }

    options?.let { row ->
        AlertDialog(
            onDismissRequest = { options = null },
            title = { Text(row.person.name) },
            text = {
                Column {
                    TextButton(onClick = { options = null; vm.mute(row) }) { Text(stringResource(if (row.muted) R.string.chat_unmute else R.string.chat_mute)) }
                    TextButton(onClick = { options = null; deleting = row }) { Text(stringResource(R.string.chat_hide), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = { options = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.chat_hide_title)) },
            text = { Text(stringResource(R.string.chat_hide_body, row.person.name)) },
            confirmButton = { TextButton(onClick = { deleting = null; vm.hide(row) }) { Text(stringResource(R.string.chat_hide), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun PersonRow(hit: ChatPersonHit, trailing: @Composable () -> Unit = {}, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(hit.person.name, hit.person.photo, 48.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(hit.person.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(personDetail(hit.person), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!hit.direct) Pill(stringResource(R.string.chat_request_tag), MaterialTheme.colorScheme.secondary)
        trailing()
    }
}

/** Enviar una publicación por mensaje: se eligen personas y se manda a todas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharePostSheet(post: FeedPost, onDismiss: () -> Unit, onSent: (Int) -> Unit, onError: (String) -> Unit) {
    val container = LocalAppContainer.current
    val haptics = rememberHaptics()
    var query by rememberSaveable { mutableStateOf("") }
    var people by remember { mutableStateOf<List<ChatPersonHit>?>(null) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sending by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        delay(if (people == null) 0 else 220)
        people = try {
            // Con una solicitud no se pueden mandar publicaciones: solo gente de mis clubes
            container.chat.people(query).filter { it.direct }
        } catch (e: Exception) {
            onError(e.friendlyMessage())
            emptyList()
        }
    }
    LaunchedEffect(sending) {
        if (!sending) return@LaunchedEffect
        try {
            chosen.forEach { container.outbox.post(container.chat.open(it), post.id) }
            onSent(chosen.size)
        } catch (e: Exception) {
            onError(e.friendlyMessage())
        }
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(stringResource(R.string.chat_share_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            if (post.isPublic) {
                val context = LocalContext.current
                Row(
                    Modifier.fillMaxWidth().clickable { haptics.select(); sharePostLink(context, post); onDismiss() }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Share, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.share_outside), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.share_outside_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            SearchField(query, { query = it }, stringResource(R.string.chat_search), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 380.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                val list = people
                if (list == null) item { SkeletonRows(4) }
                if (list != null && list.isEmpty()) item { EmptyState(stringResource(R.string.chat_nobody), stringResource(R.string.chat_nobody_club)) }
                items(list.orEmpty(), key = { it.person.userId }) { hit ->
                    val on = hit.person.userId in chosen
                    PersonRow(hit, trailing = {
                        Box(
                            Modifier.padding(start = 10.dp).size(24.dp).clip(CircleShape)
                                .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Text("✓", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium) }
                    }) {
                        haptics.toggle(!on)
                        chosen = if (on) chosen - hit.person.userId else chosen + hit.person.userId
                    }
                }
            }
            Button(
                onClick = { sending = true }, enabled = chosen.isNotEmpty() && !sending, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(16.dp).height(50.dp),
            ) { Text(stringResource(R.string.chat_share_send)) }
        }
    }
}
