package com.sportpro.app.core.data

import java.time.LocalDate
import java.time.LocalTime

/** Qué tipo de ayuda pidió la persona (se responde sin la IA). */
enum class VoiceHelp { HOW, MY_TEAMS, ACADEMIES }

/**
 * Intérprete LOCAL (sin internet ni IA). Es el plan B: si la IA tarda o falla, la conversación
 * sigue con esto. Entiende lo más común al crear un partido:
 *  - fechas: «hoy», «mañana», «pasado mañana», «el sábado», «el 15», «15 de diciembre»;
 *  - horas: «a las 4 de la tarde», «12 del mediodía», «11 am», «a las 3 y media»;
 *  - «sub 15», «división 15», «7 contra 7», «fútbol 9», «20 minutos por tiempo»;
 *  - quién juega contra quién: lo que va antes de «contra / vs» es mi equipo, lo de después el rival.
 * Los NOMBRES no se interpretan aquí: se pasan tal cual y VoiceBrain los busca entre los reales.
 */
object LocalVoiceParser {

    private val numberWords = linkedMapOf(
        "cuarenta y cinco" to 45, "treinta y cinco" to 35, "veinticinco" to 25, "veinte" to 20, "treinta" to 30,
        "cuarenta" to 40, "diecinueve" to 19, "dieciocho" to 18, "diecisiete" to 17, "dieciseis" to 16, "quince" to 15,
        "catorce" to 14, "trece" to 13, "doce" to 12, "once" to 11, "diez" to 10, "nueve" to 9, "ocho" to 8,
        "siete" to 7, "seis" to 6, "cinco" to 5, "cuatro" to 4, "tres" to 3, "dos" to 2, "una" to 1, "uno" to 1,
    )
    private val weekdays = listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo")
    private val months = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
        "septiembre", "octubre", "noviembre", "diciembre")
    private val categoryRegex = Regex("(?:sub|division|categoria) ?(\\d{1,2})")

    /** Números dichos con palabras → cifras («a las doce» → «a las 12»). */
    fun digits(text: String): String {
        var t = " " + VoiceBrain.normalize(text) + " "
        numberWords.forEach { (w, n) -> t = t.replace(" $w ", " $n ") }
        return t.trim().replace(Regex("\\s+"), " ")
    }

    fun parse(heard: String, pending: VoiceField?, today: LocalDate): VoiceParse {
        var t = " " + digits(heard) + " "

        // ---- «Dentro de hora y media», «en 45 minutos», «en un par de horas» (antes que la hora: «y media» también es hora)
        var inMinutes: Int? = null
        Regex(" (?:dentro de|de aqui a|en) (?:unos |unas )?(?:(media hora)|(?:(un par de|\\d{1,3}) )?(horas?|minutos|min)(?: y (media|cuarto|\\d{1,2})(?: minutos| min)?)?) ").find(t)?.let { m ->
            val (half, count, unit, extra) = m.destructured
            val n = when { count.isEmpty() -> 1; count == "un par de" -> 2; else -> count.toInt() }
            inMinutes = when {
                half.isNotEmpty() -> 30
                unit.startsWith("min") -> if (count.isEmpty()) null else n
                else -> n * 60 + when (extra) { "" -> 0; "media" -> 30; "cuarto" -> 15; else -> extra.toInt() }
            }
            if (inMinutes != null) t = t.replace(m.value, " ")
        }

        // ---- Hora (se saca primero: «de la mañana» no es «mañana»)
        var time: LocalTime? = null
        val tm = Regex(" (?:a las |a la |las |a )?(\\d{1,2})(?: ?: ?(\\d{2})| y (media|cuarto))? ?(de la manana|de la tarde|de la noche|del mediodia|am|a m|pm|p m|en punto)? ")
            .findAll(t).firstOrNull { m ->
                val h = m.groupValues[1].toInt()
                val hasCue = m.value.contains("las ") || m.groupValues[2].isNotEmpty() ||
                    m.groupValues[3].isNotEmpty() || m.groupValues[4].isNotEmpty()
                h in 0..23 && (hasCue || pending == VoiceField.TIME)
            }
        if (tm != null) {
            var h = tm.groupValues[1].toInt()
            val min = tm.groupValues[2].toIntOrNull() ?: when (tm.groupValues[3]) { "media" -> 30; "cuarto" -> 15; else -> 0 }
            when (tm.groupValues[4]) {
                "de la tarde", "de la noche", "pm", "p m" -> if (h < 12) h += 12
                "de la manana", "am", "a m" -> if (h == 12) h = 0
                "del mediodia" -> if (h != 12 && h < 12) h += 12
                else -> if (h in 1..6) h += 12   // fútbol formativo: «a las 4» es de la tarde
            }
            if (h in 0..23 && min in 0..59) time = LocalTime.of(h, min)
            t = t.replace(tm.value, " ")
        }
        if (time == null && t.contains(" mediodia ")) time = LocalTime.NOON
        t = t.replace(" mediodia ", " ")

        // ---- Fecha
        var date: LocalDate? = null
        when {
            t.contains(" pasado manana ") -> date = today.plusDays(2)
            t.contains(" manana ") -> date = today.plusDays(1)
            t.contains(" hoy ") -> date = today
        }
        if (date == null) {
            weekdays.forEachIndexed { i, w ->
                if (date == null && t.contains(" $w ")) {
                    var diff = (i + 1) - today.dayOfWeek.value
                    if (diff <= 0) diff += 7
                    date = today.plusDays(diff.toLong())
                }
            }
        }
        if (date == null) {
            Regex(" (\\d{1,2}) de (${months.joinToString("|")}) ").find(t)?.let { m ->
                val mo = months.indexOf(m.groupValues[2]) + 1
                date = runCatching { LocalDate.of(today.year, mo, m.groupValues[1].toInt()) }.getOrNull()
                    ?.let { if (it.isBefore(today)) it.plusYears(1) else it }
                t = t.replace(m.value, " ")
            }
        }
        if (date == null) {
            Regex(" el (\\d{1,2}) ").find(t)?.let { m ->
                date = dayOfMonth(today, m.groupValues[1].toInt())
                t = t.replace(m.value, " ")
            }
        }
        if (date == null && pending == VoiceField.DATE) {
            Regex(" (\\d{1,2}) ").find(t)?.let { m -> date = dayOfMonth(today, m.groupValues[1].toInt()) }
        }
        listOf(" pasado manana ", " manana ", " hoy ").forEach { t = t.replace(it, " ") }
        weekdays.forEach { t = t.replace(" $it ", " ") }

        // ---- Formato y minutos
        var format: Int? = null
        Regex(" (\\d{1,2}) (?:contra|vs|versus|x) (\\d{1,2}) ").find(t)?.let { m ->
            m.groupValues[1].toInt().takeIf { it in 5..11 }?.let { format = it }
            t = t.replace(m.value, " ")
        }
        Regex(" (?:futbol|fulbito) (\\d{1,2}) | (\\d{1,2}) (?:jugadores|por lado) ").find(t)?.let { m ->
            m.groupValues[1].ifEmpty { m.groupValues[2] }.toIntOrNull()?.takeIf { it in 5..11 }?.let { format = it }
            t = t.replace(m.value, " ")
        }
        var minutes: Int? = null
        Regex(" (\\d{1,2}) (?:minutos|min)( en total| el partido)? ").find(t)?.let { m ->
            val n = m.groupValues[1].toInt()
            minutes = if (m.groupValues[2].isNotEmpty()) n / 2 else n
            t = t.replace(m.value, " ")
        }
        val lone = Regex("^\\s*(\\d{1,2})\\s*$").find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (format == null && pending == VoiceField.FORMAT && lone != null && lone in 5..11) format = lone
        if (minutes == null && pending == VoiceField.MINUTES && lone != null && lone in 5..45) minutes = lone

        // ---- Sede (solo cuando se preguntó)
        var venue: String? = null
        if (pending == VoiceField.VENUE) {
            val v = t.trim()
            venue = if (v.isEmpty() || Regex("(sin sede|no se|ninguna|ninguno|todavia|despues|da igual)").containsMatchIn(v)) "-" else heard.trim()
        }

        // ---- Equipos: antes de «contra» = mío; después = rival
        val parts = t.split(Regex(" (?:contra|vs|versus|frente a|ante) "), limit = 2)
        val homePart = when {
            parts.size == 2 -> parts[0]
            pending == VoiceField.HOME -> t
            else -> ""
        }
        val awayPart = when {
            parts.size == 2 -> parts[1]
            pending == VoiceField.AWAY || pending == VoiceField.ACADEMY -> t
            else -> ""
        }
        val academy = Regex(" (?:academia|club) (.+)$").find(" $awayPart ")?.groupValues?.get(1)?.trim()?.ifEmpty { null }
        val awayNoAcademy = awayPart.replace(Regex(" ?(?:de la |de |del )?(?:academia|club) .+$"), " ")

        val anyData = listOf(inMinutes, date, time, format, minutes, venue, category(homePart), category(awayPart)).any { it != null } ||
            clean(homePart) != null || clean(awayPart) != null
        return VoiceParse(
            intent = if (anyData) "answer" else "other",
            date = date?.toString(),
            time = time?.let { "%02d:%02d".format(it.hour, it.minute) },
            inMinutes = inMinutes,
            homeTeam = clean(homePart),
            homeCategory = category(homePart),
            awayTeam = clean(awayNoAcademy),
            awayCoach = clean(awayNoAcademy),
            awayAcademy = academy,
            awayCategory = category(awayPart),
            formatPlayers = format,
            halfMinutes = minutes,
            venue = venue,
        )
    }

    private fun dayOfMonth(today: LocalDate, day: Int): LocalDate? =
        runCatching { today.withDayOfMonth(day) }.getOrNull()?.let { if (it.isBefore(today)) it.plusMonths(1) else it }

    private fun category(s: String): Int? = categoryRegex.find(s)?.groupValues?.get(1)?.toIntOrNull()

    // Palabras que no son parte del nombre de un equipo
    private val filler = Regex("\\b(quiero|quisiera|crea|crear|creame|programa|programar|agenda|un|una|partido|jugar|juega|juegan|jugamos|mi|mis|nuestro|nuestra|el|la|los|las|equipo|grupo|de|del|con|y|a|para)\\b")

    private fun clean(s: String): String? =
        s.replace(categoryRegex, " ").replace(filler, " ").replace(Regex("\\s+"), " ").trim().ifEmpty { null }

    /** ¿Pidió ayuda o información? («no sé qué decir», «¿qué equipos tengo?», «¿qué academias hay?»). */
    fun help(heard: String): VoiceHelp? {
        val t = " " + VoiceBrain.normalize(heard) + " "
        return when {
            Regex(" (que|cuales) (equipos|grupos) (tengo|manejo|dirijo)| mis equipos ").containsMatchIn(t) -> VoiceHelp.MY_TEAMS
            Regex(" (que|cuales) (academias|clubes|rivales)| contra quien puedo ").containsMatchIn(t) -> VoiceHelp.ACADEMIES
            Regex(" (no se|ayuda|ayudame|que digo|que puedo decir|como (funciona|se usa|lo hago|le digo)|no entiendo|explicame|que hago) ").containsMatchIn(t) -> VoiceHelp.HOW
            else -> null
        }
    }
}
