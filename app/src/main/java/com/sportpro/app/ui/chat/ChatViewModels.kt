package com.sportpro.app.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.AppText
import com.sportpro.app.core.chat.VoiceNote
import com.sportpro.app.core.data.ChatInfo
import com.sportpro.app.core.data.ChatMessage
import com.sportpro.app.core.data.ChatReaction
import com.sportpro.app.core.data.ChatReply
import com.sportpro.app.core.data.ChatRow
import com.sportpro.app.core.data.ReportReason
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.core.data.parseInstant
import com.sportpro.app.core.data.repo.ChatRepository
import com.sportpro.app.core.push.Push
import io.github.jan.supabase.realtime.RealtimeChannel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InboxUi(
    /** null = todavía no se sabe si esta cuenta usa mensajes. */
    val canUse: Boolean? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val chats: List<ChatRow> = emptyList(),
    val message: String? = null,
) {
    val requests: List<ChatRow> get() = chats.filter { it.isRequest }
    val active: List<ChatRow> get() = chats.filterNot { it.isRequest }

    /** Chats con algo sin leer (los silenciados no cuentan) más las solicitudes: el globo del avión de papel. */
    val unread: Int get() = active.count { it.unread > 0 && !it.muted } + requests.size
}

/** Bandeja: una sola para toda la app (globo de Inicio, lista y aviso dentro de la app). */
@OptIn(FlowPreview::class)
class ChatInboxViewModel(private val container: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(InboxUi())
    val ui: StateFlow<InboxUi> = _ui.asStateFlow()
    private var watcher: Job? = null

    fun start() {
        if (watcher != null) return
        watcher = viewModelScope.launch {
            val can = runCatching { container.chat.canUse() }.getOrNull()
            if (can == null) {
                watcher = null   // sin internet: se reintenta al volver
                return@launch
            }
            _ui.update { it.copy(canUse = can) }
            if (!can) return@launch
            load()
            launch { container.outbox.sent.collect { load() } }
            container.chat.observe().debounce(250).catch { }.collect { load() }
        }
    }

    fun load() {
        viewModelScope.launch {
            try {
                val rows = container.chat.chats()
                _ui.update { it.copy(loading = false, error = null, chats = rows) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    fun mute(row: ChatRow) = act {
        container.chat.mute(row.id, !row.muted)
        _ui.update { s -> s.copy(chats = s.chats.map { if (it.id == row.id) it.copy(muted = !row.muted) else it }) }
    }

    fun hide(row: ChatRow) = act {
        container.chat.hide(row.id)
        _ui.update { s -> s.copy(chats = s.chats.filterNot { it.id == row.id }) }
    }

    /** Abre (o crea) el chat con una persona. */
    fun open(userId: String, onReady: (String) -> Unit) = act { onReady(container.chat.open(userId)) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                _ui.update { it.copy(message = e.friendlyMessage()) }
            }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}

data class ChatUi(
    val loading: Boolean = true,
    val error: String? = null,
    val info: ChatInfo? = null,
    /** Del más nuevo al más viejo. */
    val messages: List<ChatMessage> = emptyList(),
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val reply: ChatReply? = null,
    val typing: Boolean = false,
)

/** Una conversación: historial, envío, «visto», «escribiendo…», reacciones y moderación. */
@OptIn(FlowPreview::class)
class ChatViewModel(private val container: AppContainer, private val chatId: String) : ViewModel() {
    private val _ui = MutableStateFlow(ChatUi())
    val ui: StateFlow<ChatUi> = _ui.asStateFlow()
    val outgoing get() = container.outbox.items
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val notices: SharedFlow<String> = _messages.asSharedFlow()
    private var typingChannel: RealtimeChannel? = null
    private var typingOff: Job? = null
    private var lastTyping = 0L
    private var visible = false

    init {
        refresh()
        viewModelScope.launch { container.chat.observe(chatId).debounce(150).catch { }.collect { refresh() } }
        viewModelScope.launch { container.outbox.sent.filter { it == chatId }.collect { refresh() } }
        viewModelScope.launch {
            container.chat.typing(chatId) { typingChannel = it }.catch { }.collect {
                _ui.update { s -> s.copy(typing = true) }
                typingOff?.cancel()
                typingOff = viewModelScope.launch {
                    delay(3_500)
                    _ui.update { s -> s.copy(typing = false) }
                }
            }
        }
    }

    /** En pantalla: los mensajes quedan como vistos y no se anuncian. */
    fun onVisible(on: Boolean) {
        visible = on
        Push.openChat = if (on) chatId else null
        if (on) {
            refresh()
            markRead()
        }
    }

    private fun markRead() {
        viewModelScope.launch { runCatching { container.chat.read(chatId) } }
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                val info = container.chat.info(chatId)
                val fresh = container.chat.messages(chatId)
                val known = _ui.value.messages
                val hadNew = fresh.firstOrNull()?.let { f -> !f.mine && known.none { it.id == f.id } } == true
                _ui.update {
                    // Lo más nuevo manda; detrás se conserva lo antiguo ya cargado
                    val ids = fresh.map { m -> m.id }.toSet()
                    val last = fresh.lastOrNull()?.createdAt?.let(::parseInstant)
                    val old = if (fresh.size < ChatRepository.PAGE || last == null) emptyList()
                    else it.messages.filter { m -> m.id !in ids && parseInstant(m.createdAt)?.isBefore(last) == true }
                    it.copy(
                        loading = false, error = null, info = info, messages = fresh + old,
                        typing = if (hadNew) false else it.typing,
                        hasMore = if (old.isNotEmpty()) it.hasMore else fresh.size >= ChatRepository.PAGE,
                    )
                }
                if (visible && hadNew) markRead()
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.friendlyMessage()) }
            }
        }
    }

    fun loadMore() {
        val s = _ui.value
        val before = s.messages.lastOrNull()?.createdAt
        if (!s.hasMore || s.loadingMore || before == null) return
        _ui.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            try {
                val older = container.chat.messages(chatId, before)
                _ui.update { u ->
                    val known = u.messages.map { it.id }.toSet()
                    u.copy(messages = u.messages + older.filter { it.id !in known }, hasMore = older.size >= ChatRepository.PAGE, loadingMore = false)
                }
            } catch (e: Exception) {
                _ui.update { it.copy(loadingMore = false) }
            }
        }
    }

    // ---------- Enviar ----------

    fun sendText(body: String) {
        if (body.isBlank()) return
        container.outbox.text(chatId, body, takeReply())
    }

    fun sendMedia(uris: List<Uri>) {
        val reply = takeReply()
        uris.forEachIndexed { i, uri -> container.outbox.media(chatId, uri, reply.takeIf { i == 0 }) }
    }

    fun sendVoice(note: VoiceNote) = container.outbox.voice(chatId, note.file, note.durationMs, note.waveform, takeReply())

    fun retry(id: String) = container.outbox.retry(id)
    fun discard(id: String) = container.outbox.discard(id)

    fun replyTo(m: ChatMessage?) = _ui.update {
        it.copy(reply = m?.let { x -> ChatReply(x.id, x.mine, previewOf(x), x.thumb) })
    }

    private fun takeReply(): ChatReply? = _ui.value.reply.also { _ui.update { s -> s.copy(reply = null) } }

    /** Avisa «escribiendo…» como mucho cada 2 segundos. */
    fun onTyping() {
        val now = System.currentTimeMillis()
        val channel = typingChannel ?: return
        if (now - lastTyping < 2_000) return
        lastTyping = now
        viewModelScope.launch { container.chat.sendTyping(channel) }
    }

    // ---------- Sobre un mensaje ----------

    /** La misma reacción otra vez la quita. Se pinta al instante. */
    fun react(m: ChatMessage, emoji: String) {
        val next = emoji.takeIf { it != m.myReaction }
        setReactions(m.id, m.reactions.orEmpty().filterNot { it.mine } + listOfNotNull(next?.let { ChatReaction(it, true) }))
        viewModelScope.launch {
            runCatching { container.chat.react(m.id, next) }.onFailure {
                setReactions(m.id, m.reactions.orEmpty())
                _messages.tryEmit(it.friendlyMessage())
            }
        }
    }

    private fun setReactions(id: String, list: List<ChatReaction>) =
        _ui.update { s -> s.copy(messages = s.messages.map { if (it.id == id) it.copy(reactions = list.ifEmpty { null }) else it }) }

    fun unsend(m: ChatMessage) = act(null) {
        container.chat.unsend(m.id)
        refresh()
    }

    fun report(m: ChatMessage, reason: ReportReason) = act(R.string.comment_report_sent) { container.chat.report(m.id, reason) }

    fun answer(accept: Boolean, onDeclined: () -> Unit) = act(null) {
        container.chat.answer(chatId, accept)
        if (accept) refresh() else onDeclined()
    }

    fun mute() = act(null) {
        container.chat.mute(chatId, _ui.value.info?.muted != true)
        refresh()
    }

    fun hide(onDone: () -> Unit) = act(null) {
        container.chat.hide(chatId)
        onDone()
    }

    fun block(onDone: () -> Unit) = act(R.string.block_done) {
        _ui.value.info?.let { container.profiles.toggleBlock(it.person.userId) }
        onDone()
    }

    private fun act(done: Int?, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                done?.let { _messages.tryEmit(AppText.get(it)) }
            } catch (e: Exception) {
                _messages.tryEmit(e.friendlyMessage())
            }
        }
    }

    override fun onCleared() {
        if (Push.openChat == chatId) Push.openChat = null
    }
}

/** Texto corto de un mensaje (para citarlo). */
fun previewOf(m: ChatMessage): String = when {
    m.deleted -> AppText.get(R.string.chat_unsent)
    m.kind == "image" -> AppText.get(R.string.chat_kind_image)
    m.kind == "video" -> AppText.get(R.string.chat_kind_video)
    m.kind == "audio" -> AppText.get(R.string.chat_kind_audio)
    m.kind == "post" -> AppText.get(R.string.chat_kind_post)
    else -> m.body
}
