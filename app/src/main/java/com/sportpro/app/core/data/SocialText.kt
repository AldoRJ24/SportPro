package com.sportpro.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------- Menciones, hashtags e historias (migraciones 034 y 035) ----------------

/** Trozos de un texto: normal, @usuario o #hashtag. Las mismas reglas que usa el servidor. */
sealed interface TextToken {
    data class Plain(val text: String) : TextToken
    data class Mention(val username: String) : TextToken
    data class Tag(val tag: String) : TextToken
}

private val TOKEN = Regex("@([A-Za-z0-9][A-Za-z0-9._]{1,22}[A-Za-z0-9])|#([\\p{L}\\p{N}_]{2,40})")

fun splitTokens(text: String): List<TextToken> = buildList {
    var at = 0
    for (m in TOKEN.findAll(text)) {
        if (m.range.first > at) add(TextToken.Plain(text.substring(at, m.range.first)))
        add(if (m.groupValues[1].isNotEmpty()) TextToken.Mention(m.groupValues[1]) else TextToken.Tag(m.groupValues[2]))
        at = m.range.last + 1
    }
    if (at < text.length) add(TextToken.Plain(text.substring(at)))
}

/** Lo que se está escribiendo al final: «@ana» o «#sub». null si no es una mención ni un hashtag. */
fun currentToken(text: String): String? =
    text.takeLastWhile { !it.isWhitespace() }.takeIf { (it.startsWith("@") || it.startsWith("#")) && it.length >= 2 }

fun replaceCurrentToken(text: String, with: String): String =
    text.dropLast(text.takeLastWhile { !it.isWhitespace() }.length) + with + " "

@Serializable
data class PersonHit(
    @SerialName("user_id") val userId: String,
    val name: String = "",
    val username: String = "",
    val photo: String? = null,
    val detail: String? = null,
)

@Serializable
data class TagHit(val tag: String, val posts: Int = 0)

@Serializable
data class BlockedPerson(@SerialName("user_id") val userId: String, val name: String = "", val photo: String? = null)

/** Historia de 24 horas. [views] y [likes] solo llegan a su autor. */
@Serializable
data class Story(
    val id: String,
    @SerialName("author_id") val authorId: String,
    @SerialName("author_name") val authorName: String? = null,
    @SerialName("author_photo") val authorPhoto: String? = null,
    @SerialName("academy_name") val academyName: String? = null,
    val kind: String = "image",
    val path: String,
    val thumb: String? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
    val caption: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    val seen: Boolean = false,
    val liked: Boolean = false,
    @SerialName("is_mine") val isMine: Boolean = false,
    @SerialName("can_delete") val canDelete: Boolean = false,
    @SerialName("can_report") val canReport: Boolean = false,
    val views: Int? = null,
    val likes: Int? = null,
) {
    val isVideo: Boolean get() = kind == "video"

    /** Una foto se ve 5 segundos; un video, lo que dure (máx. 60 s). */
    val showMs: Long get() = if (isVideo) (durationMs ?: 15_000).toLong().coerceIn(1_000, 60_000) else 5_000
}

@Serializable
data class StoryViewer(
    @SerialName("user_id") val userId: String,
    val name: String = "",
    val photo: String? = null,
    val liked: Boolean = false,
    @SerialName("viewed_at") val viewedAt: String? = null,
)
