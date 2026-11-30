package com.sportpro.app

import com.sportpro.app.core.data.AppJson
import com.sportpro.app.core.data.LiveCall
import com.sportpro.app.core.data.LiveEvent
import com.sportpro.app.core.data.LiveProtocol
import com.sportpro.app.core.data.serverReason
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mensajes del modo manos libres en vivo (los del servidor son copias de una conversación real). */
class VoiceLiveTest {

    private fun args(json: String) = AppJson.parseToJsonElement(json).jsonObject

    @Test
    fun `la sesion lista y los mensajes desconocidos`() {
        assertEquals(listOf(LiveEvent.Ready), LiveProtocol.parse("""{"setupComplete":{}}"""))
        assertTrue(LiveProtocol.parse("""{"sessionResumptionUpdate":{"newHandle":"x","resumable":true}}""").isEmpty())
        assertTrue(LiveProtocol.parse("esto no es json").isEmpty())
    }

    @Test
    fun `voz y textos llegan por trozos`() {
        val e = LiveProtocol.parse(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAAA"}}]},"outputTranscription":{"text":"Listo: "}}}""",
        )
        assertEquals(listOf(LiveEvent.Audio("AAAA"), LiveEvent.Said("Listo: ")), e)
        assertEquals(listOf(LiveEvent.Heard("sí dale")), LiveProtocol.parse("""{"serverContent":{"inputTranscription":{"text":"sí dale"}}}"""))
    }

    @Test
    fun `la interrupcion se atiende antes que lo demas`() {
        val e = LiveProtocol.parse("""{"serverContent":{"turnComplete":true,"interrupted":true}}""")
        assertEquals(listOf(LiveEvent.Interrupted, LiveEvent.TurnComplete), e)
    }

    @Test
    fun `una accion trae su id, nombre y datos`() {
        val e = LiveProtocol.parse(
            """{"toolCall":{"functionCalls":[{"name":"actualizar_partido","args":{"date":"2026-12-05","time":"16:00","format_players":7,"home_team":"Halcones","away_academy":"Lagartos"},"id":"fc_1"}]}}""",
        )
        val call = (e.single() as LiveEvent.Calls).calls.single()
        assertEquals("fc_1", call.id)
        val p = LiveProtocol.toParse(call.args)
        assertEquals("2026-12-05", p.date)
        assertEquals("16:00", p.time)
        assertEquals(7, p.formatPlayers)
        assertEquals("Halcones", p.homeTeam)
        assertEquals("Lagartos", p.awayAcademy)
        assertTrue(p.hasData)
    }

    @Test
    fun `tolera formatos raros y descarta lo ilegible`() {
        val p = LiveProtocol.toParse(args("""{"date":"01/12/2026","time":"9:30","half_minutes":25.0,"home_category":"15","venue":" "}"""))
        assertEquals("2026-12-01", p.date)
        assertEquals("09:30", p.time)
        assertEquals(25, p.halfMinutes)
        assertEquals(15, p.homeCategory)
        assertNull(p.venue)
        assertNull(LiveProtocol.toParse(args("""{"date":"el sábado"}""")).date)
        assertFalse(LiveProtocol.toParse(JsonObject(emptyMap())).hasData)
    }

    @Test
    fun `la respuesta de una accion nunca va vacia y lleva el mismo id`() {
        val r = LiveProtocol.result("falta_un_dato", "¿A qué hora?", listOf("A", "B"))
        val json = AppJson.parseToJsonElement(LiveProtocol.toolResponse(LiveCall("fc_9", "actualizar_partido", JsonObject(emptyMap())), r)).jsonObject
        val f = json["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray.single().jsonObject
        assertEquals("fc_9", f["id"]!!.jsonPrimitive.content)
        assertEquals("¿A qué hora?", f["response"]!!.jsonObject["decir"]!!.jsonPrimitive.content)
        assertEquals("2) B", f["response"]!!.jsonObject["opciones"]!!.jsonArray[1].jsonPrimitive.content)
        assertNull(f["response"]!!.jsonObject["listo_para_crear"])
    }

    @Test
    fun `la direccion usa el permiso temporal y no una clave`() {
        val url = LiveProtocol.url("auth_tokens/abc=")
        assertTrue(url.contains("BidiGenerateContentConstrained?access_token=auth_tokens%2Fabc%3D"))
        assertFalse(url.contains("?key="))
    }

    @Test
    fun `de un error del servidor se muestra solo el motivo`() {
        assertEquals("La IA está ocupada.", serverReason("""{"error":"La IA está ocupada.","detail":"{ \"error\": { \"code\": 503 } }"}"""))
        assertEquals("Motivo", serverReason("""{"message":"Motivo"}"""))
        assertEquals("", serverReason("""{"code":"X"}"""))
        assertEquals("Texto simple", serverReason("Texto simple"))
        assertEquals(240, serverReason("x".repeat(900)).length)
    }
}
