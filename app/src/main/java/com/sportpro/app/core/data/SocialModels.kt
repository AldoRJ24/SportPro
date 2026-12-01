package com.sportpro.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------- Publicaciones (migraciones 006 y 031) ----------------

/** Foto o video de una publicación. [path] y [thumb] son rutas del bucket privado «post-media». */
@Serializable
data class PostMedia(
    val kind: String = "image",
    val path: String,
    val thumb: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
) {
    val isVideo: Boolean get() = kind == "video"

    /** Ancho / alto, limitado como en Instagram: ni más alto que 4:5 ni más ancho que 1.91:1. */
    val ratio: Float
        get() = if (width != null && height != null && width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.8f, 1.91f) else 1f
}

/** Publicación: un resumen de partido aprobado (kind = summary) o una libre (text, photo, video). */
@Serializable
data class FeedPost(
    @SerialName("post_id") val id: String,
    val kind: String = "text",
    @SerialName("match_id") val matchId: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val edited: Boolean = false,
    val text: String = "",
    val visibility: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    @SerialName("author_name") val authorName: String? = null,
    @SerialName("author_avatar") val authorAvatar: String? = null,
    @SerialName("author_username") val authorUsername: String? = null,
    @SerialName("academy_id") val academyId: String? = null,
    @SerialName("academy_name") val academyName: String? = null,
    @SerialName("academy_crest") val academyCrest: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("team_name") val teamName: String? = null,
    @SerialName("home_name") val homeName: String? = null,
    @SerialName("away_name") val awayName: String? = null,
    @SerialName("home_crest") val homeCrest: String? = null,
    @SerialName("away_crest") val awayCrest: String? = null,
    @SerialName("home_score") val homeScore: Int? = null,
    @SerialName("away_score") val awayScore: Int? = null,
    val likes: Int = 0,
    val liked: Boolean = false,
    val comments: Int = 0,
    @SerialName("comments_enabled") val commentsEnabled: Boolean = true,
    val saved: Boolean = false,
    /** Fecha por la que se ordena la lista (en «Guardados», cuándo la guardé). Sirve para pedir más. */
    @SerialName("sort_at") val sortAt: String? = null,
    @SerialName("is_mine") val isMine: Boolean = false,
    @SerialName("can_moderate") val canModerate: Boolean = false,
    @SerialName("can_report") val canReport: Boolean = false,
    val media: List<PostMedia> = emptyList(),
) {
    /** Para todos: es la única que se puede abrir sin cuenta y, por eso, compartir fuera de la app. */
    val isPublic: Boolean get() = visibility == PostAudience.PUBLIC.code
    val isSummary: Boolean get() = kind == "summary"
    val isVideo: Boolean get() = kind == "video"
    val canEdit: Boolean get() = isMine && !isSummary
    val canDelete: Boolean get() = canModerate && !isSummary
}

/** Qué lista de publicaciones se pide al servidor (ver get_posts). */
data class FeedScope(val scope: String, val id: String? = null, val tag: String? = null) {
    companion object {
        val Home = FeedScope("home")
        val Following = FeedScope("following")
        val SavedVideos = FeedScope("saved_video")
        val SavedOther = FeedScope("saved_other")
        fun tag(tag: String) = FeedScope("tag", tag = tag.lowercase())
        fun one(postId: String) = FeedScope("one", postId)
        fun of(kind: String, id: String) = FeedScope(if (kind == "user") "author" else kind, id)
    }
}

/** Quién puede ver una publicación. */
enum class PostAudience(val code: String) { PUBLIC("public"), FOLLOWERS("followers"), CLUB("academy"), TEAM("team") }

/**
 * Recarga de la primera página sin perder lo que ya se había cargado más abajo: la página nueva
 * manda, y detrás se conservan las más antiguas que su última fila.
 */
fun mergeFeed(fresh: List<FeedPost>, current: List<FeedPost>, pageSize: Int): List<FeedPost> {
    if (fresh.size < pageSize) return fresh   // llegó todo: no hay más antiguas
    val last = parseInstant(fresh.last().sortAt) ?: return fresh
    val ids = fresh.map { it.id }.toSet()
    return fresh + current.filter { p -> p.id !in ids && parseInstant(p.sortAt)?.isBefore(last) == true }
}

// ---------------- Video: cuánto hay que bajarle la calidad ----------------

/** Peso máximo de un archivo (el mismo límite del bucket «post-media»). */
const val MAX_MEDIA_BYTES = 20L * 1024 * 1024

/** Un intento de compresión. [height] null = dejarlo como está. */
data class VideoStep(val height: Int?, val videoBitrate: Int?)

private val VIDEO_LADDER = listOf(720 to 2_500_000, 480 to 1_200_000, 360 to 700_000)
private const val AUDIO_BITRATE = 128_000

/** Peso aproximado de un video de [durationMs] a esa calidad, con 5 % de margen. */
fun estimatedBytes(durationMs: Long, videoBitrate: Int): Long =
    ((videoBitrate + AUDIO_BITRATE).toDouble() * durationMs / 8_000 * 1.05).toLong()

/**
 * Calidades a intentar, de mejor a peor, sin bajar de 360p. Vacío = es demasiado pesado incluso a 360p
 * (se avisa sin hacer esperar a la persona). [shortSide] es el lado corto: en un video vertical, el ancho.
 */
fun planVideo(sizeBytes: Long, durationMs: Long, shortSide: Int, limit: Long = MAX_MEDIA_BYTES): List<VideoStep> = buildList {
    if (sizeBytes in 1..limit && shortSide in 1..1080) add(VideoStep(null, null))
    for ((height, bitrate) in VIDEO_LADDER) {
        if (estimatedBytes(durationMs, bitrate) <= limit) add(VideoStep(if (shortSide > 0) minOf(height, shortSide) else height, bitrate))
    }
}

/** 75000 → «1:15». */
fun formatDuration(ms: Int?): String {
    val total = (ms ?: 0) / 1000
    return "%d:%02d".format(total / 60, total % 60)
}

// ---------------- Perfiles públicos y franja de Inicio (migración 032) ----------------

@Serializable
data class ProfileTeam(val id: String, val name: String, val category: String? = null, val crest: String? = null)

/** Cargo de una persona en un club (dt / adm). En un equipo, role = club: el club al que pertenece. */
@Serializable
data class ProfileRole(
    val role: String,
    @SerialName("academy_id") val academyId: String,
    val academy: String = "",
    val crest: String? = null,
    val teams: List<ProfileTeam> = emptyList(),
)

/** Persona que aparece en un perfil: administrador o entrenador. [academy] = su club o sus equipos. */
@Serializable
data class ProfilePerson(
    @SerialName("user_id") val userId: String,
    val name: String? = null,
    val photo: String? = null,
    val academy: String? = null,
)

/** Perfil público de una persona (user), un club (academy) o un equipo (team). Solo trae datos públicos. */
@Serializable
data class PublicProfile(
    val kind: String,
    val id: String,
    val name: String? = null,
    val photo: String? = null,
    val bio: String? = null,
    val city: String? = null,
    val category: String? = null,
    val verified: Boolean = false,
    @SerialName("is_me") val isMe: Boolean = false,
    @SerialName("is_minor") val isMinor: Boolean = false,
    val username: String? = null,
    /** La bloqueé yo (si me bloqueó esa persona, el servidor ni devuelve el perfil). */
    @SerialName("i_blocked") val iBlocked: Boolean = false,
    @SerialName("can_block") val canBlock: Boolean = false,
    @SerialName("player_id") val playerId: String? = null,
    @SerialName("can_edit") val canEdit: Boolean = false,
    @SerialName("can_follow") val canFollow: Boolean = false,
    @SerialName("i_follow") val iFollow: Boolean = false,
    val followers: Int = 0,
    val following: Int? = null,
    val posts: Int = 0,
    val likes: Int = 0,
    @SerialName("live_match_id") val liveMatchId: String? = null,
    val roles: List<ProfileRole> = emptyList(),
    val admins: List<ProfilePerson> = emptyList(),
    val coaches: List<ProfilePerson> = emptyList(),
    val teams: List<ProfileTeam> = emptyList(),
) {
    /** Tiene una foto que se pueda quitar: un equipo sin foto propia muestra la del club, y esa no es suya. */
    val hasOwnPhoto: Boolean get() = if (kind == "team") photo?.startsWith("teams/") == true else photo != null
}

/** Una fila de «Seguidores» o «Siguiendo». kind: user, player, academy o team. */
@Serializable
data class FollowEntry(
    val kind: String = "user",
    val id: String,
    val name: String = "",
    val username: String? = null,
    val photo: String? = null,
    val detail: String? = null,
    @SerialName("i_follow") val iFollow: Boolean = false,
    /** Solo se puede seguir a quien tiene cargo en un club. */
    @SerialName("can_follow") val canFollow: Boolean = false,
)

/** Burbuja de Inicio. [liveMatchId] != null: está jugando ahora. kind: me, user, academy, team o player. */
@Serializable
data class StoryBubble(
    val kind: String,
    val id: String,
    val name: String? = null,
    val photo: String? = null,
    @SerialName("live_match_id") val liveMatchId: String? = null,
    @SerialName("has_new") val hasNew: Boolean = false,
    @SerialName("has_story") val hasStory: Boolean = false,
    @SerialName("story_seen") val storySeen: Boolean = false,
)
