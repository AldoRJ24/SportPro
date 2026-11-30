package com.sportpro.app.core.data.repo

import com.sportpro.app.core.data.ChatInfo
import com.sportpro.app.core.data.ChatMessage
import com.sportpro.app.core.data.ChatPersonHit
import com.sportpro.app.core.data.ChatRow
import com.sportpro.app.core.data.ReportReason
import com.sportpro.app.core.data.decodeRows
import com.sportpro.app.core.data.decodeScalar
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.UploadStatus
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.storage.uploadAsFlow
import io.ktor.http.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * MENSAJES DIRECTOS (migración 036) entre administradores, entrenadores y apoderados. Quién puede
 * escribirle a quién lo decide el servidor; los archivos van a un bucket privado que solo abren las dos
 * personas.
 */
class ChatRepository(private val client: SupabaseClient) {
    val urls = SignedUrls(client, BUCKET)

    suspend fun canUse(): Boolean = client.postgrest.rpc("can_use_chat").decodeScalar()

    /** 0 = no se puede · 1 = como solicitud · 2 = directo. */
    suspend fun canMessage(userId: String): Int =
        client.postgrest.rpc("can_message", buildJsonObject { put("p_user", userId) }).decodeScalar()

    suspend fun chats(): List<ChatRow> = client.postgrest.rpc("chat_list").decodeRows()

    /** Sin texto: la gente de mis clubes. */
    suspend fun people(query: String = ""): List<ChatPersonHit> =
        client.postgrest.rpc("chat_people", buildJsonObject { put("p_q", query) }).decodeRows()

    /** Id del chat con esa persona (lo crea si no existe). */
    suspend fun open(userId: String): String =
        client.postgrest.rpc("chat_open", buildJsonObject { put("p_user", userId) }).decodeScalar()

    suspend fun info(chatId: String): ChatInfo =
        client.postgrest.rpc("chat_info", buildJsonObject { put("p_conversation", chatId) }).decodeScalar()

    /** Del más nuevo al más viejo. */
    suspend fun messages(chatId: String, before: String? = null, limit: Int = PAGE): List<ChatMessage> {
        val rows: List<ChatMessage> = client.postgrest.rpc("chat_messages", buildJsonObject {
            put("p_conversation", chatId)
            put("p_before", before)
            put("p_limit", limit)
        }).decodeRows()
        runCatching { urls.sign(rows.flatMap { listOfNotNull(it.path, it.thumb, it.reply?.thumb) }) }
        return rows
    }

    suspend fun upload(chatId: String, fileName: String, file: File, type: ContentType, onProgress: (Float) -> Unit): String {
        val me = checkNotNull(client.auth.currentUserOrNull()).id
        val path = "$chatId/$me/$fileName"
        try {
            client.storage.from(BUCKET).uploadAsFlow(path, file) {
                contentType = type
                upsert = false
            }.collect { if (it is UploadStatus.Progress && it.contentLength > 0) onProgress(it.totalBytesSend.toFloat() / it.contentLength) }
        } catch (e: RestException) {
            // Reintento: el archivo ya había subido (su nombre es el id del mensaje, no puede ser otro)
            if (!"${e.error} ${e.description.orEmpty()}".lowercase().let { "exist" in it || "duplicate" in it }) throw e
        }
        return path
    }

    suspend fun discard(paths: List<String>) {
        if (paths.isNotEmpty()) runCatching { client.storage.from(BUCKET).delete(paths) }
    }

    /** [id] lo crea la app: si se reintenta, el servidor no lo duplica. */
    suspend fun send(
        id: String, chatId: String, kind: String, body: String = "", path: String? = null, thumb: String? = null,
        width: Int? = null, height: Int? = null, durationMs: Int? = null, waveform: List<Int>? = null,
        replyTo: String? = null, postId: String? = null,
    ) {
        client.postgrest.rpc("chat_send", buildJsonObject {
            put("p_id", id)
            put("p_conversation", chatId)
            put("p_kind", kind)
            put("p_body", body)
            put("p_path", path)
            put("p_thumb", thumb)
            put("p_width", width)
            put("p_height", height)
            put("p_duration", durationMs)
            if (waveform != null) put("p_waveform", buildJsonArray { waveform.forEach { add(it) } })
            put("p_reply", replyTo)
            put("p_post", postId)
        })
    }

    suspend fun read(chatId: String) = call("chat_read", chatId)
    suspend fun hide(chatId: String) = call("chat_hide", chatId)

    suspend fun mute(chatId: String, muted: Boolean) {
        client.postgrest.rpc("chat_mute", buildJsonObject { put("p_conversation", chatId); put("p_muted", muted) })
    }

    suspend fun answer(chatId: String, accept: Boolean) {
        client.postgrest.rpc("chat_answer", buildJsonObject { put("p_conversation", chatId); put("p_accept", accept) })
    }

    /** [emoji] null = quitar mi reacción. */
    suspend fun react(messageId: String, emoji: String?) {
        client.postgrest.rpc("chat_react", buildJsonObject { put("p_message", messageId); put("p_emoji", emoji) })
    }

    suspend fun unsend(messageId: String) {
        client.postgrest.rpc("chat_unsend", buildJsonObject { put("p_message", messageId) })
    }

    suspend fun report(messageId: String, reason: ReportReason) {
        client.postgrest.rpc("chat_report", buildJsonObject { put("p_message", messageId); put("p_reason", reason.code) })
    }

    private suspend fun call(function: String, chatId: String) {
        client.postgrest.rpc(function, buildJsonObject { put("p_conversation", chatId) })
    }

    /** Tiempo real de mis chats (RLS: solo los míos): mensajes, «visto» y reacciones. [chatId] null = todos. */
    fun observe(chatId: String? = null): Flow<Unit> = channelFlow {
        val channel = client.channel("chat-db-${UUID.randomUUID()}")
        val messages = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = "messages"
            if (chatId != null) filter("conversation_id", FilterOperator.EQ, chatId)
        }
        val members = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
            table = "conversation_members"
            if (chatId != null) filter("conversation_id", FilterOperator.EQ, chatId)
        }
        val reactions = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "message_reactions" }
        launch { merge(messages, members, reactions).collect { send(Unit) } }
        channel.subscribe()
        awaitClose { CoroutineScope(Dispatchers.IO).launch { runCatching { client.realtime.removeChannel(channel) } } }
    }

    @Serializable
    data class Typing(val by: String)

    /** «Escribiendo…»: canal privado del chat. Emite cada vez que la OTRA persona teclea. */
    fun typing(chatId: String, onChannel: (RealtimeChannel) -> Unit): Flow<Unit> = channelFlow {
        val me = client.auth.currentUserOrNull()?.id
        val channel = client.channel("chat:$chatId") { isPrivate = true }
        val flow = channel.broadcastFlow<Typing>("typing")
        launch { flow.collect { if (it.by != me) send(Unit) } }
        channel.subscribe()
        onChannel(channel)
        awaitClose { CoroutineScope(Dispatchers.IO).launch { runCatching { client.realtime.removeChannel(channel) } } }
    }

    suspend fun sendTyping(channel: RealtimeChannel) {
        val me = client.auth.currentUserOrNull()?.id ?: return
        runCatching { channel.broadcast("typing", Typing(me)) }
    }

    companion object {
        const val PAGE = 40
        private const val BUCKET = "chat-media"
    }
}
