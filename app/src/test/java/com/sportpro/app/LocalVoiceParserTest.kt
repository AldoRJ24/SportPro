package com.sportpro.app

import com.sportpro.app.core.data.LocalVoiceParser
import com.sportpro.app.core.data.VoiceField
import com.sportpro.app.core.data.VoiceHelp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Intérprete local (plan B sin IA) con frases reales dichas en el celular. */
class LocalVoiceParserTest {

    private val today = LocalDate.of(2026, 11, 28)   // sábado

    @Test fun fraseDeLaCaptura1() {
        val p = LocalVoiceParser.parse("mañana a las 12 del mediodía quiero mi sub 15 contra el equipo de Los Tigres", null, today)
        assertEquals("2026-11-29", p.date)
        assertEquals("12:00", p.time)
        assertEquals(15, p.homeCategory)
        assertTrue(p.awayTeam!!.contains("tigres"))
    }

    @Test fun fraseDeLaCaptura2() {
        val p = LocalVoiceParser.parse("mañana a las 12 del mediodía Quiero jugar mi división de Sub 15 contra el equipo de Los Tigres de Sub 15", null, today)
        assertEquals("2026-11-29", p.date)
        assertEquals("12:00", p.time)
        assertEquals(15, p.homeCategory)
        assertEquals(15, p.awayCategory)
        assertTrue(p.awayTeam!!.contains("tigres"))
    }

    @Test fun ejemploLargoConAcademia() {
        val p = LocalVoiceParser.parse(
            "creame un partido para mañana a las 11 de la mañana con el entrenador Fernandito y su grupo Las Águilas división 15 " +
                "contra el equipo de los lagartos división 15 del entrenador Rodolfo de la academia Virgen de Rosario",
            null, today,
        )
        assertEquals("11:00", p.time)
        assertEquals("2026-11-29", p.date)
        assertEquals(15, p.homeCategory)
        assertTrue(p.homeTeam!!.contains("aguilas"))
        assertTrue(p.homeTeam!!.contains("fernandito"))
        assertEquals("virgen rosario", p.awayAcademy?.replace(" de ", " "))
        assertTrue(p.awayTeam!!.contains("lagartos"))
    }

    @Test fun horasYDias() {
        assertEquals("16:00", LocalVoiceParser.parse("a las cuatro de la tarde", null, today).time)
        assertEquals("16:00", LocalVoiceParser.parse("a las 4", null, today).time)          // fútbol formativo: tarde
        assertEquals("10:30", LocalVoiceParser.parse("a las 10 y media", null, today).time)
        assertEquals("2026-12-05", LocalVoiceParser.parse("el sábado", null, today).date)   // hoy es sábado → el próximo
        assertEquals("2026-11-30", LocalVoiceParser.parse("el lunes", null, today).date)
        assertEquals("2026-12-15", LocalVoiceParser.parse("el 15 de diciembre", null, today).date)
        assertEquals("2026-11-30", LocalVoiceParser.parse("pasado mañana", null, today).date)
    }

    @Test fun respuestasCortasSegunLaPregunta() {
        assertEquals(7, LocalVoiceParser.parse("siete", VoiceField.FORMAT, today).formatPlayers)
        assertEquals(7, LocalVoiceParser.parse("7 contra 7", null, today).formatPlayers)
        assertEquals(20, LocalVoiceParser.parse("20 minutos", null, today).halfMinutes)
        assertEquals(20, LocalVoiceParser.parse("40 minutos en total", null, today).halfMinutes)
        assertEquals("-", LocalVoiceParser.parse("sin sede", VoiceField.VENUE, today).venue)
        assertEquals("17:00", LocalVoiceParser.parse("5", VoiceField.TIME, today).time)
        // La categoría no se confunde con la hora
        assertNull(LocalVoiceParser.parse("contra los tigres sub 15", null, today).time)
    }

    @Test fun ayuda() {
        assertEquals(VoiceHelp.HOW, LocalVoiceParser.help("no sé qué decir"))
        assertEquals(VoiceHelp.HOW, LocalVoiceParser.help("ayuda"))
        assertEquals(VoiceHelp.MY_TEAMS, LocalVoiceParser.help("¿qué equipos tengo?"))
        assertEquals(VoiceHelp.ACADEMIES, LocalVoiceParser.help("qué academias hay"))
        assertNull(LocalVoiceParser.help("mañana a las 4 contra los tigres"))
    }

    @Test
    fun `cuanto falta`() {
        val day = java.time.LocalDate.of(2026, 11, 28)
        fun m(t: String) = com.sportpro.app.core.data.LocalVoiceParser.parse(t, null, day).inMinutes
        org.junit.Assert.assertEquals(90, m("quiero un partido para dentro de una hora y media"))
        org.junit.Assert.assertEquals(90, m("dentro de hora y media"))
        org.junit.Assert.assertEquals(30, m("en media hora"))
        org.junit.Assert.assertEquals(120, m("de aquí a dos horas"))
        org.junit.Assert.assertEquals(120, m("en un par de horas"))
        org.junit.Assert.assertEquals(75, m("en una hora y cuarto"))
        org.junit.Assert.assertEquals(45, m("en 45 minutos"))
        org.junit.Assert.assertEquals(140, m("dentro de 2 horas y 20 minutos"))
        // No es «cuánto falta»
        org.junit.Assert.assertNull(m("25 minutos por tiempo"))
        org.junit.Assert.assertNull(m("a las 3 y media"))
        org.junit.Assert.assertEquals(null, com.sportpro.app.core.data.LocalVoiceParser.parse("dentro de 45 minutos", null, day).halfMinutes)
        org.junit.Assert.assertEquals("15:30", com.sportpro.app.core.data.LocalVoiceParser.parse("a las 3 y media", null, day).time)
    }
}
