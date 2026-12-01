package com.sportpro.app.core.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// =====================================================================================
// Modo manos libres EN VIVO (Gemini Live): mensajes que van y vienen por el WebSocket.
// Aquí no hay red ni Android: se prueba con JUnit. La conexión está en ui/voice/LiveSession.kt.
// =====================================================================================

/** Respuesta de la Edge Function «voice-live-token»: permiso de un solo uso, o el motivo del rechazo. */
@Serializable
data class VoiceLiveToken(val token: String? = null, val model: String? = null, val error: String? = null)

/** Algo que el asistente pide hacer. */
data class LiveCall(val id: String, val name: String, val args: JsonObject)

/** Lo que llega del servidor de voz, ya entendido. */
sealed interface LiveEvent {
    data object Ready : LiveEvent
    /** Voz del asistente: PCM de 16 bits, 24 kHz, mono (en base64). */
    data class Audio(val base64: String) : LiveEvent
    /** Trozo de lo que dijo la persona / el asistente (llega por partes). */
    data class Heard(val text: String) : LiveEvent
    data class Said(val text: String) : LiveEvent
    /** La persona habló encima: hay que callar al asistente al instante. */
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class Calls(val calls: List<LiveCall>) : LiveEvent
    /** Se cortó (red, permiso vencido…): la conversación sigue con el modo normal. */
    data class Closed(val reason: String) : LiveEvent
}

object LiveProtocol {

    /** Dirección del servicio con el permiso temporal (nunca con la clave de Gemini). */
    fun url(token: String): String =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService." +
            "BidiGenerateContentConstrained?access_token=" + java.net.URLEncoder.encode(token, "UTF-8")

    /** Primer mensaje. Las instrucciones y acciones ya van fijadas dentro del permiso. */
    fun setup(model: String): String =
        buildJsonObject { put("setup", buildJsonObject { put("model", "models/$model") }) }.toString()

    fun audio(base64: String): String = realtime(
        "audio",
        buildJsonObject {
            put("data", base64)
            put("mimeType", "audio/pcm;rate=16000")
        },
    )

    fun text(text: String): String = realtime("text", JsonPrimitive(text))

    /** Se silenció el micrófono: el servidor procesa lo que tenía sin esperar más. */
    fun audioEnd(): String = realtime("audioStreamEnd", JsonPrimitive(true))

    private fun realtime(key: String, value: kotlinx.serialization.json.JsonElement): String =
        buildJsonObject { put("realtimeInput", buildJsonObject { put(key, value) }) }.toString()

    /** Resultado de una acción. Siempre lleva «status» y «decir»: nunca va vacío. */
    fun toolResponse(call: LiveCall, response: JsonObject): String = buildJsonObject {
        put("toolResponse", buildJsonObject {
            put("functionResponses", buildJsonArray {
                add(buildJsonObject {
                    put("id", call.id)
                    put("name", call.name)
                    put("response", response)
                })
            })
        })
    }.toString()

    fun result(status: String, say: String, options: List<String> = emptyList(), readyToCreate: Boolean = false, known: String = ""): JsonObject = buildJsonObject {
        put("status", status)
        put("retryable", false)
        put("decir", say)
        if (options.isNotEmpty()) put("opciones", JsonArray(options.mapIndexed { i, o -> JsonPrimitive("${i + 1}) $o") }))
        if (readyToCreate) put("listo_para_crear", true)
        if (known.isNotBlank()) put("ya_guardado", known)
    }

    /** Traduce un mensaje del servidor (puede traer varias cosas a la vez). Lo desconocido se ignora. */
    fun parse(raw: String): List<LiveEvent> {
        val m = runCatching { AppJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val out = mutableListOf<LiveEvent>()
        if ("setupComplete" in m) out += LiveEvent.Ready
        (m["serverContent"] as? JsonObject)?.let { sc ->
            // La interrupción va primero: lo que venga después ya es la respuesta nueva
            if (sc.flag("interrupted")) out += LiveEvent.Interrupted
            sc.text("inputTranscription")?.let { out += LiveEvent.Heard(it) }
            ((sc["modelTurn"] as? JsonObject)?.get("parts") as? JsonArray)?.forEach { p ->
                val inline = (p as? JsonObject)?.get("inlineData") as? JsonObject
                (inline?.get("data") as? JsonPrimitive)?.contentOrNull?.let { out += LiveEvent.Audio(it) }
            }
            sc.text("outputTranscription")?.let { out += LiveEvent.Said(it) }
            if (sc.flag("turnComplete")) out += LiveEvent.TurnComplete
        }
        ((m["toolCall"] as? JsonObject)?.get("functionCalls") as? JsonArray)?.let { list ->
            val calls = list.mapNotNull { c ->
                val o = c as? JsonObject ?: return@mapNotNull null
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                LiveCall((o["id"] as? JsonPrimitive)?.contentOrNull.orEmpty(), name, o["args"] as? JsonObject ?: JsonObject(emptyMap()))
            }
            if (calls.isNotEmpty()) out += LiveEvent.Calls(calls)
        }
        return out
    }

    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull == "true"
    private fun JsonObject.text(key: String) =
        ((this[key] as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

    /** Argumentos de «actualizar_partido» → los mismos datos que entiende [VoiceBrain]. Tolera formatos raros. */
    fun toParse(args: JsonObject): VoiceParse {
        fun str(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        fun int(key: String) = (args[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }?.toInt()
        return VoiceParse(
            intent = "answer",
            date = str("date")?.let(::isoDate), time = str("time")?.let(::isoTime), inMinutes = int("in_minutes"),
            homeTeam = str("home_team"), homeCoach = str("home_coach"), homeCategory = int("home_category"),
            awayTeam = str("away_team"), awayCoach = str("away_coach"), awayAcademy = str("away_academy"), awayCategory = int("away_category"),
            formatPlayers = int("format_players"), halfMinutes = int("half_minutes"),
            venue = str("venue"), optionIndex = int("option_index"),
        )
    }

    private fun isoDate(s: String): String? =
        runCatching { LocalDate.parse(s.take(10)).toString() }.getOrNull()
            ?: runCatching { LocalDate.parse(s, DateTimeFormatter.ofPattern("d/M/yyyy")).toString() }.getOrNull()

    private fun isoTime(s: String): String? =
        Regex("^(\\d{1,2}):(\\d{2})").find(s)?.destructured?.let { (h, m) -> "${h.padStart(2, '0')}:$m" }

    /** Nombres reales que ayudan a reconocer lo que se oye (equipos que gestiono y academias). */
    fun context(w: VoiceWorld): String {
        val teams = w.myTeams.take(30).joinToString(", ") { t ->
            listOfNotNull(t.name, t.category).joinToString(" ") + (t.coach?.let { " (DT $it)" } ?: "")
        }
        return "Mis equipos: $teams. Academias: ${w.academies.take(60).joinToString(", ") { it.name }}."
    }
}
