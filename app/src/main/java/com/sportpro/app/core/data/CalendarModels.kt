package com.sportpro.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

// ---------------- Calendario (migración 025) ----------------

/** Evento que el DT publicó para un equipo (respuesta de my_team_events). */
@Serializable
data class TeamEvent(
    val id: String,
    @SerialName("team_id") val teamId: String,
    @SerialName("team_name") val teamName: String,
    @SerialName("team_category") val teamCategory: String? = null,
    val kind: String,
    val title: String,
    val description: String? = null,
    @SerialName("starts_at") val startsAt: String,
    @SerialName("ends_at") val endsAt: String? = null,
    val location: String? = null,
    @SerialName("created_by_name") val createdByName: String? = null,
    val cancelled: Boolean = false,
    @SerialName("cancel_reason") val cancelReason: String? = null,
    @SerialName("can_manage") val canManage: Boolean = false,
)

/**
 * Tipos que se ven en el calendario. Los de entrenamiento forman el CATÁLOGO que el DT puede
 * publicar ([publishable]); los de partido salen solos de los partidos. Cada uno tiene su color.
 */
enum class CalendarKind(val code: String, val publishable: Boolean) {
    MATCH_UPCOMING("match_upcoming", false),
    MATCH_LIVE("match_live", false),
    MATCH_FINISHED("match_finished", false),
    TRAINING("training", true),
    SHOOTING("shooting", true),
    TECHNIQUE("technique", true),
    TACTICS("tactics", true),
    PHYSICAL("physical", true),
    GOALKEEPERS("goalkeepers", true),
    FRIENDLY("friendly", true),
    MEETING("meeting", true),
    OTHER("other", true);

    companion object {
        fun of(code: String): CalendarKind = entries.firstOrNull { it.code == code } ?: OTHER
        val catalog: List<CalendarKind> get() = entries.filter { it.publishable }
    }
}

/** Un elemento del calendario: un partido o un evento de equipo, ya en hora de Lima. */
data class CalendarItem(
    val key: String,
    val kind: CalendarKind,
    val start: LocalDateTime,
    val end: LocalDateTime?,
    val title: String,
    val teamLabel: String?,
    val description: String?,
    val place: String?,
    val matchId: String? = null,
    val event: TeamEvent? = null,
    val cancelled: Boolean = false,
)

/** Lógica pura del calendario (sin Android): se prueba con JUnit. */
object CalendarLogic {
    val zone: ZoneId = ZoneId.of("America/Lima")

    fun local(iso: String?): LocalDateTime? = parseInstant(iso)?.atZone(zone)?.toLocalDateTime()

    /** Junta partidos y eventos en una sola lista ordenada por hora. */
    fun items(matches: List<MatchRow>, events: List<TeamEvent>): List<CalendarItem> {
        val fromMatches = matches.mapNotNull { m ->
            val start = local(m.scheduledAt) ?: return@mapNotNull null
            CalendarItem(
                key = "m" + m.id,
                kind = when {
                    m.isLive -> CalendarKind.MATCH_LIVE
                    m.isFinished -> CalendarKind.MATCH_FINISHED
                    else -> CalendarKind.MATCH_UPCOMING
                },
                start = start,
                end = start.plusMinutes(m.halfMinutes * 2L + 10),
                title = "${m.homeName} vs ${m.awayName}",
                teamLabel = m.category,
                description = if (m.isFinished || m.isLive) "${m.homeScore} - ${m.awayScore}" else null,
                place = m.venue,
                matchId = m.id,
            )
        }
        val fromEvents = events.mapNotNull { e ->
            val start = local(e.startsAt) ?: return@mapNotNull null
            CalendarItem(
                key = "e" + e.id,
                kind = CalendarKind.of(e.kind),
                start = start,
                end = local(e.endsAt),
                title = e.title,
                teamLabel = listOfNotNull(e.teamName, e.teamCategory).joinToString(" · "),
                description = e.description,
                place = e.location,
                event = e,
                cancelled = e.cancelled,
            )
        }
        return (fromMatches + fromEvents).sortedBy { it.start }
    }

    /** Elementos agrupados por día. */
    fun byDay(items: List<CalendarItem>): Map<LocalDate, List<CalendarItem>> = items.groupBy { it.start.toLocalDate() }

    /**
     * Días de la grilla de un mes (6 semanas de lunes a domingo). Los días de los meses vecinos
     * también se incluyen para completar las filas (se dibujan apagados).
     */
    fun grid(month: YearMonth): List<LocalDate> {
        val first = month.atDay(1)
        val start = first.minusDays((first.dayOfWeek.value - 1).toLong())
        return List(42) { start.plusDays(it.toLong()) }
    }

    /** Colores (tipos) de los puntitos de un día: sin repetir, primero lo en vivo, máximo 4. */
    fun dots(items: List<CalendarItem>): List<CalendarKind> =
        items.filterNot { it.cancelled }.map { it.kind }.distinct()
            .sortedBy { if (it == CalendarKind.MATCH_LIVE) 0 else 1 }.take(4)
}
