package com.sportpro.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Duration

// ---------------- Mensajes directos (migración 036) ----------------

/** Persona de un chat. [role]: adm, dt o pad. [detail]: sus clubes (los que puedo saber). */
@Serializable
data class ChatPerson(
    @SerialName("user_id") val userId: String,
    val name: String = "",
    val photo: String? = null,
    val username: String? = null,
    val role: String? = null,
    val detail: String? = null,
)

/** Resultado del buscador: [direct] = de mi club (si no, el primer mensaje va como solicitud). */
@Serializable
data class ChatPersonHit(val person: ChatPerson, val direct: Boolean = true)

/** Un renglón de la bandeja. */
@Serializable
data class ChatRow(
    val id: String,
    val person: ChatPerson,
    val status: String = "active",
    @SerialName("i_started") val iStarted: Boolean = false,
    val muted: Boolean = false,
    val unread: Int = 0,
    @SerialName("last_text") val lastText: String? = null,
    @SerialName("last_mine") val lastMine: Boolean = false,
    @SerialName("last_at") val lastAt: String? = null,
    @SerialName("other_read_at") val otherReadAt: String? = null,
) {
    /** Solicitud que espera MI respuesta. */
    val isRequest: Boolean get() = status == "request" && !iStarted
}

@Serializable
data class ChatInfo(
    val id: String,
    val person: ChatPerson,
    val status: String = "active",
    @SerialName("i_started") val iStarted: Boolean = false,
    @SerialName("can_send") val canSend: Boolean = true,
    @SerialName("can_attach") val canAttach: Boolean = true,
    /** Envié la solicitud y espero que la acepte. */
    val waiting: Boolean = false,
    val muted: Boolean = false,
    @SerialName("other_read_at") val otherReadAt: String? = null,
) {
    val isRequest: Boolean get() = status == "request" && !iStarted
}

@Serializable
data class ChatReply(val id: String, val mine: Boolean = false, val text: String? = null, val thumb: String? = null)

/** Publicación compartida. [id] null = ya no está o no puedo verla. */
@Serializable
data class ChatPost(val id: String? = null, val author: String? = null, val photo: String? = null, val text: String? = null, val video: Boolean = false, val thumb: String? = null)

@Serializable
data class ChatReaction(val emoji: String, val mine: Boolean = false)

@Serializable
data class ChatMessage(
    val id: String,
    @SerialName("sender_id") val senderId: String = "",
    val mine: Boolean = false,
    val kind: String = "text",
    val body: String = "",
    val path: String? = null,
    val thumb: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
    val waveform: List<Int>? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val deleted: Boolean = false,
    val reply: ChatReply? = null,
    val post: ChatPost? = null,
    val reactions: List<ChatReaction>? = null,
) {
    val ratio: Float get() = if (width != null && height != null && width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.6f, 1.8f) else 1f
    val myReaction: String? get() = reactions?.firstOrNull { it.mine }?.emoji
}

/** Mensaje que todavía se está enviando (o falló). Se dibuja al instante, antes de llegar al servidor. */
data class Outgoing(
    val id: String,
    val conversationId: String,
    val kind: String,
    val body: String = "",
    /** Foto o video elegido, o la grabación de voz. */
    val source: String? = null,
    val durationMs: Int? = null,
    val waveform: List<Int>? = null,
    val reply: ChatReply? = null,
    val postId: String? = null,
    val createdAtMs: Long,
    val progress: Float? = null,
    val error: String? = null,
)

/** Un elemento de la conversación, listo para dibujar (del más nuevo al más viejo). */
data class ChatItem(
    val message: ChatMessage,
    val outgoing: Outgoing? = null,
    /** El anterior / siguiente (en el tiempo) es de la misma persona y cercano: las burbujas se pegan. */
    val joinedAbove: Boolean = false,
    val joinedBelow: Boolean = false,
    /** Encima va la fecha y hora: primer mensaje tras una hora de silencio o en otro día. */
    val showTime: Boolean = false,
)

/** Une lo enviado y lo que está saliendo, y decide separadores y burbujas pegadas. Lógica pura, con tests. */
fun chatItems(messages: List<ChatMessage>, outgoing: List<Outgoing>): List<ChatItem> {
    val sent = messages.map { it.id }.toSet()
    val pending = outgoing.filter { it.id !in sent }.sortedByDescending { it.createdAtMs }.map { o ->
        ChatMessage(
            id = o.id, mine = true, kind = o.kind, body = o.body, durationMs = o.durationMs, waveform = o.waveform, reply = o.reply,
            createdAt = java.time.Instant.ofEpochMilli(o.createdAtMs).toString(),
        ) to o
    }
    val all: List<Pair<ChatMessage, Outgoing?>> = pending + messages.map { it to null }
    fun time(m: ChatMessage) = parseInstant(m.createdAt)
    fun gap(newer: ChatMessage, older: ChatMessage?): Duration? {
        val a = time(newer) ?: return null
        val b = older?.let(::time) ?: return null
        return Duration.between(b, a)
    }
    return all.mapIndexed { i, (m, o) ->
        val older = all.getOrNull(i + 1)?.first
        val newer = all.getOrNull(i - 1)?.first
        val separated = older == null || (gap(m, older)?.toMinutes() ?: 0) >= 60
        val nextSeparated = newer != null && (gap(newer, m)?.toMinutes() ?: 0) >= 60
        ChatItem(
            message = m, outgoing = o,
            joinedAbove = !separated && older.mine == m.mine && (gap(m, older)?.toMinutes() ?: 0) < 5,
            joinedBelow = newer != null && !nextSeparated && newer.mine == m.mine && (gap(newer, m)?.toMinutes() ?: 0) < 5,
            showTime = separated,
        )
    }
}

/** Último mensaje mío que la otra persona ya vio (para poner «Visto» debajo). null si el último no es mío o no lo vio. */
fun seenMessageId(messages: List<ChatMessage>, otherReadAt: String?): String? {
    val last = messages.firstOrNull() ?: return null
    if (!last.mine) return null
    val read = parseInstant(otherReadAt) ?: return null
    val at = parseInstant(last.createdAt) ?: return null
    return last.id.takeIf { !read.isBefore(at) }
}

/** Reduce los niveles del micrófono (0..32767) a [bars] barras de 4 a 100, con el pico más alto al tope. */
fun waveformOf(levels: List<Int>, bars: Int = 40): List<Int> {
    if (levels.isEmpty()) return List(bars) { 4 }
    val top = levels.max().coerceAtLeast(600)   // un susurro no se infla hasta parecer un grito
    return List(bars) { i ->
        val from = i * levels.size / bars
        val to = maxOf(from + 1, (i + 1) * levels.size / bars).coerceAtMost(levels.size)
        val peak = levels.subList(from.coerceAtMost(levels.size - 1), to).max()
        (peak * 100 / top).coerceIn(4, 100)
    }
}
