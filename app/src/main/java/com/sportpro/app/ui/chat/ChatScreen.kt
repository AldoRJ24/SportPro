package com.sportpro.app.ui.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.chat.VoicePlayer
import com.sportpro.app.core.data.ChatItem
import com.sportpro.app.core.data.ChatMessage
import com.sportpro.app.core.data.chatItems
import com.sportpro.app.core.data.formatDayTime
import com.sportpro.app.core.data.seenMessageId
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.ErrorBox
import com.sportpro.app.ui.components.SkeletonRows
import com.sportpro.app.ui.feed.BlockDialog
import com.sportpro.app.ui.feed.ReportDialog
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val CHAT_EMOJIS = listOf("❤️", "😂", "😮", "😢", "👏", "🔥")

/**
 * Conversación entre dos personas, al estilo de Instagram: burbujas, fotos, videos, notas de voz y
 * publicaciones; responder deslizando, reaccionar con doble toque, anular el envío, «Visto» y
 * «escribiendo…». Un mensaje que falla se queda con un botón para reintentar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    chatId: String,
    onBack: () -> Unit,
    onOpenProfile: (String, String) -> Unit,
    onOpenPost: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val vm: ChatViewModel = viewModel(key = "chat-$chatId") { ChatViewModel(container, chatId) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val outbox by vm.outgoing.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val list = rememberLazyListState()
    val player = remember { VoicePlayer(context) }
    var acting by remember { mutableStateOf<ChatMessage?>(null) }
    var failed by remember { mutableStateOf<ChatItem?>(null) }
    var reporting by remember { mutableStateOf<ChatMessage?>(null) }
    var video by remember { mutableStateOf<ChatMessage?>(null) }
    var blocking by remember { mutableStateOf(false) }
    var hiding by remember { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.notices.collect { snack.showSnackbar(it) } }
    LifecycleResumeEffect(vm) {
        vm.onVisible(true)
        onPauseOrDispose {
            vm.onVisible(false)
            player.stop()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player.playing) {
        while (player.playing) {
            player.tick()
            delay(50)
        }
    }

    val items = remember(ui.messages, outbox) { chatItems(ui.messages, outbox.filter { it.conversationId == chatId }) }
    val seenId = remember(ui.messages, ui.info?.otherReadAt, items) { if (items.firstOrNull()?.outgoing != null) null else seenMessageId(ui.messages, ui.info?.otherReadAt) }
    // Al llegar o salir algo nuevo, baja; si la persona está leyendo lo antiguo, no la mueve
    LaunchedEffect(items.firstOrNull()?.message?.id, ui.typing) {
        if (items.isNotEmpty() && (list.firstVisibleItemIndex <= 2 || items.first().message.mine)) list.animateScrollToItem(0)
    }
    LaunchedEffect(list, vm) {
        snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 6 }.collect { if (it) vm.loadMore() }
    }
    val info = ui.info

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            // ---- Cabecera
            Row(Modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.common_volver), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                }
                if (info != null) {
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onOpenProfile("user", info.person.userId) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(info.person.name, info.person.photo, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(info.person.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (ui.typing) stringResource(R.string.chat_typing) else personDetail(info.person),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ui.typing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { haptics.select(); menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.chat_options)) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(stringResource(R.string.public_profile)) }, { menu = false; onOpenProfile("user", info.person.userId) })
                            DropdownMenuItem({ Text(stringResource(if (info.muted) R.string.chat_unmute else R.string.chat_mute)) }, { menu = false; vm.mute() })
                            DropdownMenuItem({ Text(stringResource(R.string.chat_hide), color = MaterialTheme.colorScheme.error) }, { menu = false; hiding = true })
                            DropdownMenuItem({ Text(stringResource(R.string.block_yes), color = MaterialTheme.colorScheme.error) }, { menu = false; blocking = true })
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            // ---- Mensajes (el más nuevo abajo)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    ui.loading && items.isEmpty() -> SkeletonRows(6)
                    ui.error != null && info == null -> ErrorBox(ui.error.orEmpty(), onRetry = vm::refresh)
                    else -> LazyColumn(
                        state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (ui.typing) item(key = "typing") { TypingBubble() }
                        items(items, key = { it.message.id }, contentType = { it.message.kind }) { item ->
                            Column(Modifier.fillMaxWidth().animateItem()) {
                                if (item.showTime) {
                                    Text(
                                        formatDayTime(item.message.createdAt), style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                                    )
                                }
                                MessageRow(
                                    item = item, person = info?.person, player = player,
                                    onReply = { haptics.select(); vm.replyTo(item.message) },
                                    onReact = { haptics.toggle(true); vm.react(item.message, "❤️") },
                                    onLongPress = { haptics.tap(); if (item.outgoing != null) failed = item else if (!item.message.deleted) acting = item.message },
                                    onFailed = { failed = item },
                                    onOpenPost = onOpenPost,
                                    onOpenVideo = { video = item.message },
                                    onOpenAuthor = { info?.person?.userId?.let { onOpenProfile("user", it) } },
                                )
                                if (item.message.id == seenId) {
                                    Text(
                                        stringResource(R.string.chat_seen), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().padding(end = 6.dp, top = 3.dp),
                                    )
                                }
                            }
                        }
                        if (ui.loadingMore) item(key = "more") { SkeletonRows(2) }
                        if (!ui.hasMore && info != null && !ui.loading) {
                            item(key = "head") {
                                Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Avatar(info.person.name, info.person.photo, 88.dp)
                                    Spacer(Modifier.height(4.dp))
                                    Text(info.person.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(personDetail(info.person), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                    FilledTonalButton(onClick = { onOpenProfile("user", info.person.userId) }) { Text(stringResource(R.string.chat_view_profile)) }
                                    Text(
                                        stringResource(R.string.chat_care), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 36.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ---- Abajo: solicitud, espera o caja de texto
            when {
                info == null -> Spacer(Modifier.navigationBarsPadding())
                info.isRequest -> RequestPanel(info.person.name, onAccept = { haptics.confirm(); vm.answer(true) {} }, onDecline = { vm.answer(false, onBack) }, onBlock = { blocking = true })
                !info.canSend -> BottomNote(stringResource(R.string.chat_closed))
                info.waiting -> BottomNote(stringResource(R.string.chat_waiting, info.person.name))
                else -> Composer(vm, ui, canAttach = info.canAttach, name = info.person.name, onNotice = { scope.launch { snack.showSnackbar(it) } }, onStartRecording = { player.stop() })
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
        video?.let { m -> FullscreenVideo(m, onClose = { video = null }) }
    }

    // ---- Opciones de un mensaje (mantener presionado)
    acting?.let { m ->
        ModalBottomSheet(onDismissRequest = { acting = null }) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    CHAT_EMOJIS.forEach { e ->
                        Box(
                            Modifier.size(50.dp).clip(CircleShape)
                                .background(if (m.myReaction == e) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { haptics.toggle(true); acting = null; vm.react(m, e) },
                            contentAlignment = Alignment.Center,
                        ) { Text(e, fontSize = 28.sp) }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                SheetAction(stringResource(R.string.comments_reply)) { acting = null; vm.replyTo(m) }
                if (m.kind == "text") {
                    SheetAction(stringResource(R.string.chat_copy)) {
                        acting = null
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("SportPro", m.body))
                        haptics.confirm()
                    }
                }
                if (m.mine) SheetAction(stringResource(R.string.chat_unsend), danger = true) { acting = null; vm.unsend(m) }
                else SheetAction(stringResource(R.string.chat_report), danger = true) { acting = null; reporting = m }
            }
        }
    }
    failed?.let { item ->
        val o = item.outgoing
        if (o == null) failed = null
        else AlertDialog(
            onDismissRequest = { failed = null },
            title = { Text(stringResource(if (o.error != null) R.string.chat_failed_title else R.string.chat_sending_title)) },
            text = { Text(o.error ?: stringResource(R.string.chat_sending_body)) },
            confirmButton = { if (o.error != null) TextButton(onClick = { failed = null; vm.retry(o.id) }) { Text(stringResource(R.string.common_reintentar)) } },
            dismissButton = { TextButton(onClick = { failed = null; vm.discard(o.id) }) { Text(stringResource(R.string.post_leave_yes), color = MaterialTheme.colorScheme.error) } },
        )
    }
    reporting?.let { m ->
        ReportDialog(stringResource(R.string.chat_report), previewOf(m), onDismiss = { reporting = null }) { reason -> reporting = null; vm.report(m, reason) }
    }
    if (blocking && info != null) BlockDialog(info.person.name, onDismiss = { blocking = false }) { blocking = false; vm.block(onBack) }
    if (hiding && info != null) {
        AlertDialog(
            onDismissRequest = { hiding = false },
            title = { Text(stringResource(R.string.chat_hide_title)) },
            text = { Text(stringResource(R.string.chat_hide_body, info.person.name)) },
            confirmButton = { TextButton(onClick = { hiding = false; vm.hide(onBack) }) { Text(stringResource(R.string.chat_hide), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { hiding = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun SheetAction(text: String, danger: Boolean = false, onClick: () -> Unit) =
    Text(
        text, style = MaterialTheme.typography.bodyLarge, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
    )

@Composable
private fun BottomNote(text: String) =
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 28.dp, vertical = 18.dp),
    )

/** Solicitud de alguien de otro club: aceptar, rechazar o bloquear. */
@Composable
private fun RequestPanel(name: String, onAccept: () -> Unit, onDecline: () -> Unit, onBlock: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).navigationBarsPadding().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.chat_request_title, name), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Text(stringResource(R.string.chat_request_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = onDecline, modifier = Modifier.weight(1f).height(46.dp)) { Text(stringResource(R.string.chat_decline)) }
            Button(onClick = onAccept, modifier = Modifier.weight(1f).height(46.dp)) { Text(stringResource(R.string.chat_accept)) }
        }
        TextButton(onClick = onBlock) { Text(stringResource(R.string.block_yes), color = MaterialTheme.colorScheme.error) }
    }
}

/** Caja de texto con galería y micrófono. Mantener el micrófono graba; deslizar a la izquierda cancela. */
@Composable
private fun Composer(vm: ChatViewModel, ui: ChatUi, canAttach: Boolean, name: String, onNotice: (String) -> Unit, onStartRecording: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var text by rememberSaveable { mutableStateOf("") }
    var mic by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mic = it }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { if (it.isNotEmpty()) vm.sendMedia(it) }
    val recording = rememberVoiceRecording(
        onNote = vm::sendVoice,
        onShort = { onNotice(context.getString(R.string.chat_hold_mic)) },
        onError = { onNotice(context.getString(R.string.chat_mic_busy)) },
        onStart = onStartRecording,
    )
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        AnimatedVisibility(ui.reply != null) {
            val r = ui.reply
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(3.dp).height(34.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (r?.mine == true) stringResource(R.string.chat_reply_self) else stringResource(R.string.chat_reply_to, name),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    )
                    Text(r?.text.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { vm.replyTo(null) }) { Icon(Icons.Filled.Close, stringResource(R.string.photo_close), modifier = Modifier.size(20.dp)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
            if (recording.active) {
                RecordingBar(recording, Modifier.weight(1f))
            } else {
                if (canAttach) {
                    IconButton(
                        onClick = { haptics.select(); gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                        modifier = Modifier.size(48.dp),
                    ) { Icon(painterResource(R.drawable.ic_image), stringResource(R.string.chat_gallery), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp)) }
                }
                TextField(
                    value = text,
                    onValueChange = { text = it.take(2000); if (it.isNotBlank()) vm.onTyping() },
                    placeholder = { Text(stringResource(R.string.chat_placeholder)) },
                    maxLines = 5,
                    shape = RoundedCornerShape(24.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            if (text.isNotBlank() && !recording.active) {
                IconButton(
                    onClick = { haptics.tap(); vm.sendText(text); text = "" },
                    modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                ) { Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.chat_send), tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(23.dp)) }
            } else if (canAttach) {
                MicButton(recording, allowed = mic, onAsk = { askMic.launch(Manifest.permission.RECORD_AUDIO) })
            }
        }
    }
}
