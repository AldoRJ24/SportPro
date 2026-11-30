package com.sportpro.app

import com.sportpro.app.core.data.AppJson
import com.sportpro.app.core.data.ChatMessage
import com.sportpro.app.core.data.ChatRow
import com.sportpro.app.core.data.ChatPerson
import com.sportpro.app.core.data.NotificationFamily
import com.sportpro.app.core.data.NotificationTarget
import com.sportpro.app.core.data.Outgoing
import com.sportpro.app.core.data.chatItems
import com.sportpro.app.core.data.isSensitiveKind
import com.sportpro.app.core.data.notificationFamily
import com.sportpro.app.core.data.notificationTarget
import com.sportpro.app.core.data.seenMessageId
import com.sportpro.app.core.data.waveformOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reglas de la conversación: burbujas, separadores, «Visto» y onda de las notas de voz. */
class ChatTest {
    private fun m(id: String, time: String, mine: Boolean = true) = ChatMessage(id, mine = mine, body = id, createdAt = "2026-11-30T${time}Z")

    @Test
    fun `los seguidos de la misma persona se pegan y tras una hora va la fecha`() {
        val items = chatItems(listOf(m("d", "12:30:00"), m("c", "10:03:00", false), m("b", "10:01:00"), m("a", "10:00:00")), emptyList())
        assertEquals(listOf("d", "c", "b", "a"), items.map { it.message.id })
        assertEquals(listOf(true, false, false, true), items.map { it.showTime })
        assertTrue(items[2].joinedAbove && items[3].joinedBelow)     // b y a, pegados
        assertTrue(!items[1].joinedAbove && !items[2].joinedBelow)   // c es de la otra persona
        assertTrue(!items[0].joinedAbove)                            // d, tras la pausa
    }

    @Test
    fun `lo que se esta enviando va primero y no se repite al llegar`() {
        val out = listOf(Outgoing("x", "c", "text", "hola", createdAtMs = 1_796_050_000_000), Outgoing("y", "c", "text", "nuevo", createdAtMs = 1_796_050_001_000))
        val items = chatItems(listOf(m("x", "10:00:00")), out)
        assertEquals(listOf("y", "x"), items.map { it.message.id })
        assertEquals(listOf(true, false), items.map { it.outgoing != null })
    }

    @Test
    fun `visto solo bajo mi ultimo mensaje y si lo leyo despues`() {
        val list = listOf(m("b", "10:05:00"), m("a", "10:00:00", false))
        assertEquals("b", seenMessageId(list, "2026-11-30T10:05:00Z"))
        assertNull(seenMessageId(list, "2026-11-30T10:04:59Z"))
        assertNull(seenMessageId(list, null))
        assertNull(seenMessageId(listOf(m("c", "10:06:00", false)) + list, "2026-11-30T11:00:00Z"))
    }

    @Test
    fun `la onda tiene 40 barras entre 4 y 100`() {
        val wave = waveformOf(List(200) { i -> i * 100 })
        assertEquals(40, wave.size)
        assertEquals(100, wave.last())
        assertTrue(wave.all { it in 4..100 })
        assertEquals(40, waveformOf(listOf(500)).size)
        assertTrue(waveformOf(emptyList()).all { it == 4 })
        // Un susurro no se infla hasta parecer un grito
        assertTrue(waveformOf(List(50) { 60 }).max() <= 10)
    }

    @Test
    fun `se leen los datos del servidor`() {
        val row = AppJson.decodeFromString<ChatMessage>(
            """{"id":"1","sender_id":"u","mine":false,"kind":"audio","body":"","path":"c/u/1.m4a","thumb":null,"width":null,"duration_ms":3200,"waveform":[1,50,100],"created_at":"2026-11-30T10:00:00+00:00","deleted":false,"reply":{"id":"0","mine":true,"text":"Hola","thumb":null},"post":null,"reactions":[{"emoji":"❤️","mine":true}]}""",
        )
        assertEquals(listOf(1, 50, 100), row.waveform)
        assertEquals("❤️", row.myReaction)
        assertEquals("Hola", row.reply?.text)
    }

    @Test
    fun `una solicitud espera respuesta solo de quien la recibe`() {
        assertTrue(ChatRow("1", ChatPerson("u"), status = "request", iStarted = false).isRequest)
        assertTrue(!ChatRow("1", ChatPerson("u"), status = "request", iStarted = true).isRequest)
    }

    @Test
    fun `el aviso abre el chat y no se lee con el celular bloqueado`() {
        assertEquals(NotificationTarget.Chat("c"), notificationTarget("chat_message") { if (it == "conversation_id") "c" else null })
        assertEquals(NotificationFamily.MESSAGES, notificationFamily("chat_message"))
        assertTrue(isSensitiveKind("chat_message"))
    }
}
