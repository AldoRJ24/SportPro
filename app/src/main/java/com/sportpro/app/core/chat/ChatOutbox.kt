package com.sportpro.app.core.chat

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.data.ChatReply
import com.sportpro.app.core.data.Outgoing
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.core.media.PreparedMedia
import com.sportpro.app.core.media.isVideo
import com.sportpro.app.core.media.preparePhoto
import com.sportpro.app.core.media.prepareVideo
import io.ktor.http.ContentType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Salida de mensajes: los envía aunque la persona salga del chat, en orden dentro de cada conversación,
 * y guarda los que fallaron para reintentar. El mensaje se ve al instante.
 */
class ChatOutbox(private val container: AppContainer) {
    private val _items = MutableStateFlow<List<Outgoing>>(emptyList())
    val items: StateFlow<List<Outgoing>> = _items.asStateFlow()

    /** Conversación en la que se acaba de enviar algo (para recargarla). */
    private val _sent = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val sent: SharedFlow<String> = _sent.asSharedFlow()
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun text(chatId: String, body: String, reply: ChatReply? = null) = enqueue(new(chatId, "text").copy(body = body.trim(), reply = reply))

    fun media(chatId: String, uri: Uri, reply: ChatReply? = null) =
        enqueue(new(chatId, if (isVideo(container.app, uri)) "video" else "image").copy(source = uri.toString(), reply = reply))

    fun voice(chatId: String, file: File, durationMs: Int, waveform: List<Int>, reply: ChatReply? = null) =
        enqueue(new(chatId, "audio").copy(source = file.toUri().toString(), durationMs = durationMs, waveform = waveform, reply = reply))

    fun post(chatId: String, postId: String) = enqueue(new(chatId, "post").copy(postId = postId))

    fun retry(id: String) {
        val o = _items.value.firstOrNull { it.id == id } ?: return
        change(id) { it.copy(error = null, progress = null) }
        run(o)
    }

    fun discard(id: String) {
        _items.value.firstOrNull { it.id == id }?.let(::cleanup)
        _items.update { list -> list.filterNot { it.id == id } }
    }

    /** Al cerrar sesión no queda nada por enviar de la cuenta anterior. */
    fun clear() {
        _items.value.forEach(::cleanup)
        _items.value = emptyList()
    }

    private fun new(chatId: String, kind: String) = Outgoing(UUID.randomUUID().toString(), chatId, kind, createdAtMs = System.currentTimeMillis())

    private fun enqueue(o: Outgoing) {
        _items.update { it + o }
        run(o)
    }

    private fun run(o: Outgoing) {
        container.appScope.launch {
            locks.getOrPut(o.conversationId) { Mutex() }.withLock {
                if (_items.value.none { it.id == o.id }) return@withLock   // se descartó mientras esperaba
                try {
                    deliver(o)
                    _sent.emit(o.conversationId)
                    // Se quita un instante después: para entonces ya llegó la versión del servidor
                    container.appScope.launch {
                        kotlinx.coroutines.delay(1_500)
                        _items.update { list -> list.filterNot { it.id == o.id } }
                        cleanup(o)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    change(o.id) { it.copy(error = e.friendlyMessage(), progress = null) }
                }
            }
        }
    }

    private suspend fun deliver(o: Outgoing) {
        val app: Context = container.app
        val chat = container.chat
        when (o.kind) {
            "image", "video" -> {
                val uri = checkNotNull(o.source).toUri()
                val ready: PreparedMedia =
                    if (o.kind == "video") prepareVideo(app, uri, o.id, FOLDER) { p -> change(o.id) { it.copy(progress = p * 0.5f) } }
                    else preparePhoto(app, uri, o.id, FOLDER)
                val start = if (o.kind == "video") 0.5f else 0f
                val path = chat.upload(o.conversationId, o.id + if (ready.video) ".mp4" else ".jpg", ready.file, if (ready.video) ContentType.Video.MP4 else ContentType.Image.JPEG) { p ->
                    change(o.id) { it.copy(progress = start + p * (1f - start)) }
                }
                val thumb = chat.upload(o.conversationId, o.id + "-thumb.jpg", ready.thumb, ContentType.Image.JPEG) {}
                chat.send(o.id, o.conversationId, o.kind, path = path, thumb = thumb, width = ready.width, height = ready.height, durationMs = ready.durationMs, replyTo = o.reply?.id)
            }
            "audio" -> {
                val file = File(checkNotNull(checkNotNull(o.source).toUri().path))
                val path = chat.upload(o.conversationId, o.id + ".m4a", file, ContentType("audio", "mp4")) { p -> change(o.id) { it.copy(progress = p) } }
                chat.send(o.id, o.conversationId, "audio", path = path, durationMs = o.durationMs, waveform = o.waveform, replyTo = o.reply?.id)
            }
            else -> chat.send(o.id, o.conversationId, o.kind, body = o.body, replyTo = o.reply?.id, postId = o.postId)
        }
    }

    private fun change(id: String, f: (Outgoing) -> Outgoing) = _items.update { list -> list.map { if (it.id == id) f(it) else it } }

    private fun cleanup(o: Outgoing) {
        runCatching {
            File(container.app.cacheDir, FOLDER).listFiles()?.filter { it.name.startsWith(o.id) }?.forEach { it.delete() }
            if (o.kind == "audio") o.source?.toUri()?.path?.let { File(it).delete() }
        }
    }

    companion object {
        const val FOLDER = "chat-upload"
    }
}
