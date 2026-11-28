package com.sportpro.app

import com.sportpro.app.core.data.CalendarKind
import com.sportpro.app.core.data.CalendarLogic
import com.sportpro.app.core.data.TeamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** Calendario (migración 025): grilla del mes, eventos en hora de Lima y puntitos de colores. */
class CalendarLogicTest {

    @Test fun grillaEmpiezaEnLunesYTiene6Semanas() {
        val grid = CalendarLogic.grid(YearMonth.of(2026, 11))   // noviembre 2026 empieza en domingo
        assertEquals(42, grid.size)
        assertEquals(DayOfWeek.MONDAY, grid.first().dayOfWeek)
        assertEquals(LocalDate.of(2026, 10, 26), grid.first())
        assertTrue(LocalDate.of(2026, 11, 30) in grid)
    }

    private fun event(id: String, kind: String, startsAt: String, cancelled: Boolean = false) =
        TeamEvent(id, "t", "Halcones", "Sub-15", kind, "Evento $id", startsAt = startsAt, cancelled = cancelled)

    @Test fun eventosSeUbicanEnElDiaDeLima() {
        // 02:00 UTC del 29 = 21:00 del 28 en Lima
        val items = CalendarLogic.items(emptyList(), listOf(event("a", "training", "2026-11-29T02:00:00Z")))
        assertEquals(LocalDate.of(2026, 11, 28), items.single().start.toLocalDate())
        assertEquals(CalendarKind.TRAINING, items.single().kind)
    }

    @Test fun puntitosSinRepetirSinCanceladosYMaximo4() {
        val day = "2026-12-01T15:00:00Z"
        val items = CalendarLogic.items(emptyList(), listOf(
            event("1", "training", day), event("2", "training", day), event("3", "shooting", day),
            event("4", "tactics", day), event("5", "physical", day), event("6", "friendly", day),
            event("7", "meeting", day, cancelled = true),
        ))
        val dots = CalendarLogic.dots(items)
        assertEquals(4, dots.size)
        assertEquals(dots.distinct(), dots)
        assertTrue(CalendarKind.MEETING !in dots)
    }

    @Test fun catalogoSoloTieneLoQueElDtPuedePublicar() {
        assertTrue(CalendarKind.catalog.none { it.code.startsWith("match") })
        assertEquals(CalendarKind.OTHER, CalendarKind.of("desconocido"))
    }
}
