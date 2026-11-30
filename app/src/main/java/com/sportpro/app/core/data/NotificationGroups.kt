package com.sportpro.app.core.data

import com.sportpro.app.R
import com.sportpro.app.core.AppText
import java.time.LocalDate
import java.time.ZoneId

// ---------------- Avisos agrupados, como en Instagram (migración 034) ----------------
// Lógica pura (sin Compose ni red): se puede probar con tests unitarios.

/** Familia del aviso: define su color, su icono, su canal de Android y el filtro de la pantalla. */
enum class NotificationFamily { MESSAGES, SOCIAL, MATCHES, CLUB, PAYMENTS }

fun notificationFamily(kind: String): NotificationFamily = when {
    kind == "chat_message" -> NotificationFamily.MESSAGES
    isSocialKind(kind) || kind.startsWith("post_") || kind.startsWith("moderation_") -> NotificationFamily.SOCIAL
    kind == "callup" || kind.startsWith("match_") || kind.startsWith("team_event") -> NotificationFamily.MATCHES
    kind.startsWith("fee_") || kind.startsWith("subscription_") -> NotificationFamily.PAYMENTS
    else -> NotificationFamily.CLUB
}

fun isSocialKind(kind: String): Boolean =
    kind in setOf("post_comment", "post_like", "comment_like", "mention", "profile_follow", "player_follow")

/** Cosas de familia o dinero: en la pantalla bloqueada solo se ve un texto genérico. */
fun isSensitiveKind(kind: String): Boolean =
    kind == "chat_message" || kind.startsWith("guardian_") || kind.startsWith("document_") || kind.startsWith("fee_") || kind.startsWith("team_join") || kind == "callup"

/** Sección de la lista. «Nuevas» = sin leer, sin importar el día. */
enum class NotificationSection { NEW, TODAY, YESTERDAY, WEEK, MONTH, OLDER }

fun notificationSection(n: NotificationRow, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): NotificationSection {
    if (n.isUnread) return NotificationSection.NEW
    val day = notificationDay(n.createdAt, zone) ?: return NotificationSection.OLDER
    return when {
        !day.isBefore(today) -> NotificationSection.TODAY
        day == today.minusDays(1) -> NotificationSection.YESTERDAY
        day.isAfter(today.minusDays(7)) -> NotificationSection.WEEK
        day.isAfter(today.minusDays(30)) -> NotificationSection.MONTH
        else -> NotificationSection.OLDER
    }
}

/** Avisos con la misma clave se juntan: los me gusta de una publicación, los seguidores, los cobros… */
fun notificationGroupKey(n: NotificationRow): String = when {
    n.kind == "post_like" -> "like:" + n.dataString("post_id")
    n.kind == "chat_message" -> "chat:" + n.dataString("conversation_id")
    n.kind == "comment_like" -> "clike:" + n.dataString("comment_id")
    n.kind == "post_comment" -> "comment:" + (n.dataString("post_id") ?: n.dataString("match_id"))
    n.kind == "profile_follow" || n.kind == "player_follow" -> "follow"
    n.kind.startsWith("match_lineup") -> "lineup:" + n.dataString("match_id")
    n.kind.startsWith("match_challenge") -> "challenge:" + (n.dataString("challenge_id") ?: n.id)
    n.kind.startsWith("document_") -> "doc:" + n.dataString("player_id")
    n.kind == "team_join_request" -> "join"
    n.kind.startsWith("tryout_application") -> "tryout:" + n.dataString("tryout_id")
    n.kind.startsWith("fee_") -> "fee:" + n.kind
    else -> n.id
}

/** Un renglón de la lista: uno o varios avisos que cuentan lo mismo. El primero es el más reciente. */
data class NotificationGroup(val key: String, val rows: List<NotificationRow>) {
    val first: NotificationRow get() = rows.first()
    val kind: String get() = first.kind
    val unread: Boolean get() = rows.any { it.isUnread }

    /** Personas distintas, de la más reciente a la más antigua (sin nombre = cuenta que ya no existe). */
    val actors: List<NotificationRow> get() = rows.filter { it.actorName != null }.distinctBy { it.actorId ?: it.actorName }
}

/** Agrupa una lista ya filtrada, respetando el orden en que llega (de la más nueva a la más vieja). */
fun groupNotifications(rows: List<NotificationRow>): List<NotificationGroup> {
    val map = LinkedHashMap<String, MutableList<NotificationRow>>()
    for (n in rows) map.getOrPut(notificationGroupKey(n)) { mutableListOf() }.add(n)
    return map.map { (k, v) -> NotificationGroup(k, v) }
}

/** Secciones con sus grupos, listas para dibujar. */
fun sectionNotifications(
    rows: List<NotificationRow>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault(),
): List<Pair<NotificationSection, List<NotificationGroup>>> =
    NotificationSection.entries.mapNotNull { s ->
        val inside = rows.filter { notificationSection(it, today, zone) == s }
        if (inside.isEmpty()) null else s to groupNotifications(inside)
    }

/** «Ana», «Ana y Luis», «Ana, Luis y 3 más». */
fun joinNames(names: List<String>): String = when {
    names.isEmpty() -> ""
    names.size == 1 -> names[0]
    names.size == 2 -> AppText.get(R.string.notif_names_two, names[0], names[1])
    else -> AppText.get(R.string.notif_names_more, names[0], names[1], names.size - 2)
}

/**
 * Texto de un grupo social: [names] va en negrita y [rest] normal. null = se usa el título y el cuerpo
 * que mandó el servidor.
 */
data class GroupText(val names: String, val rest: String)

fun groupText(g: NotificationGroup): GroupText? {
    val actors = g.actors
    if (!isSocialKind(g.kind) || actors.isEmpty()) return null
    val names = joinNames(actors.map { it.actorName.orEmpty() })
    val many = actors.size > 1
    val rest = when (g.kind) {
        "post_like" -> AppText.get(if (many) R.string.notif_like_many else R.string.notif_like_one)
        "comment_like" -> AppText.get(if (many) R.string.notif_comment_like_many else R.string.notif_comment_like_one)
        "post_comment" ->
            if (g.rows.size == 1) AppText.get(R.string.notif_comment_one, quoted(g.first.body)) else AppText.get(if (many) R.string.notif_comment_many else R.string.notif_comment_same, g.rows.size)
        "mention" -> AppText.get(if (g.first.dataString("comment_id") != null) R.string.notif_mention_comment else R.string.notif_mention_post)
        else -> AppText.get(if (many) R.string.notif_follow_many else R.string.notif_follow_one)
    }
    return GroupText(names, rest)
}

/** El servidor manda «X comentó tu publicación: «texto»»: aquí solo interesa el texto. */
fun quoted(body: String?): String = body.orEmpty().substringAfter('«', body.orEmpty()).substringBeforeLast('»')
