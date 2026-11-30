package com.sportpro.app

import com.sportpro.app.core.data.NotificationFamily
import com.sportpro.app.core.data.NotificationRow
import com.sportpro.app.core.data.NotificationSection
import com.sportpro.app.core.data.NotificationTarget
import com.sportpro.app.core.data.TextToken
import com.sportpro.app.core.data.currentToken
import com.sportpro.app.core.data.groupNotifications
import com.sportpro.app.core.data.isSensitiveKind
import com.sportpro.app.core.data.notificationFamily
import com.sportpro.app.core.data.notificationTarget
import com.sportpro.app.core.data.quoted
import com.sportpro.app.core.data.replaceCurrentToken
import com.sportpro.app.core.data.sectionNotifications
import com.sportpro.app.core.data.splitTokens
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Avisos agrupados como en Instagram, y menciones y hashtags dentro de un texto. */
class NotificationGroupsTest {
    private val today = LocalDate.of(2026, 11, 30)

    private fun n(id: String, kind: String, at: String, read: Boolean = true, actor: String? = null, vararg data: Pair<String, String>) = NotificationRow(
        id = id, kind = kind, title = kind, data = JsonObject(data.associate { it.first to JsonPrimitive(it.second) }),
        readAt = if (read) at else null, createdAt = at, actorId = actor, actorName = actor,
    )

    @Test
    fun `los me gusta de una publicacion van juntos y sin repetir personas`() {
        val g = groupNotifications(
            listOf(
                n("1", "post_like", "2026-11-30T10:00:00Z", actor = "Ana", data = arrayOf("post_id" to "p")),
                n("2", "post_like", "2026-11-30T09:00:00Z", actor = "Luis", data = arrayOf("post_id" to "p")),
                n("3", "post_like", "2026-11-30T08:00:00Z", actor = "Ana", data = arrayOf("post_id" to "p")),
                n("4", "post_like", "2026-11-30T07:00:00Z", actor = "Eva", data = arrayOf("post_id" to "otra")),
            ),
        )
        assertEquals(listOf(3, 1), g.map { it.rows.size })
        assertEquals(listOf("Ana", "Luis"), g[0].actors.map { it.actorName })
    }

    @Test
    fun `los seguidores van juntos y cada mencion sola`() {
        val g = groupNotifications(
            listOf(
                n("1", "profile_follow", "2026-11-30T10:00:00Z", actor = "Ana"),
                n("2", "mention", "2026-11-30T09:00:00Z", actor = "Luis", data = arrayOf("post_id" to "p")),
                n("3", "player_follow", "2026-11-30T08:00:00Z", actor = "Eva"),
                n("4", "mention", "2026-11-30T07:00:00Z", actor = "Luis", data = arrayOf("post_id" to "p")),
            ),
        )
        assertEquals(listOf(listOf("1", "3"), listOf("2"), listOf("4")), g.map { g0 -> g0.rows.map { it.id } })
    }

    @Test
    fun `las secciones van de nuevas a anteriores`() {
        val s = sectionNotifications(
            listOf(
                n("old", "fee_charge", "2026-09-01T10:00:00Z"),
                n("new", "callup", "2026-11-01T10:00:00Z", read = false),
                n("today", "callup", "2026-11-30T10:00:00Z"),
                n("yest", "callup", "2026-11-29T10:00:00Z"),
                n("week", "callup", "2026-11-25T10:00:00Z"),
                n("month", "callup", "2026-11-05T10:00:00Z"),
            ),
            today, ZoneOffset.UTC,
        )
        assertEquals(NotificationSection.entries.toList(), s.map { it.first })
        assertEquals(listOf("new", "today", "yest", "week", "month", "old"), s.map { it.second.first().first.id })
    }

    @Test
    fun `una seccion vacia no aparece y lo leido no se junta con lo nuevo`() {
        val s = sectionNotifications(
            listOf(
                n("1", "post_like", "2026-11-30T10:00:00Z", read = false, actor = "Ana", data = arrayOf("post_id" to "p")),
                n("2", "post_like", "2026-11-30T09:00:00Z", actor = "Luis", data = arrayOf("post_id" to "p")),
            ),
            today, ZoneOffset.UTC,
        )
        assertEquals(listOf(NotificationSection.NEW, NotificationSection.TODAY), s.map { it.first })
    }

    @Test
    fun `cada tipo tiene su familia y lo delicado no se ve bloqueado`() {
        assertEquals(NotificationFamily.SOCIAL, notificationFamily("post_like"))
        assertEquals(NotificationFamily.MATCHES, notificationFamily("match_live"))
        assertEquals(NotificationFamily.PAYMENTS, notificationFamily("fee_charge"))
        assertEquals(NotificationFamily.CLUB, notificationFamily("document_uploaded"))
        assertTrue(listOf("guardian_request", "document_rejected", "fee_overdue", "team_join_request", "callup").all(::isSensitiveKind))
        assertTrue(listOf("post_like", "match_live", "mention").none(::isSensitiveKind))
    }

    @Test
    fun `los avisos sociales abren la publicacion o el perfil`() {
        listOf("post_like", "comment_like", "mention").forEach {
            assertEquals(NotificationTarget.Post("p"), notificationTarget(it) { k -> if (k == "post_id") "p" else null })
        }
        assertEquals(NotificationTarget.User("u"), notificationTarget("profile_follow") { if (it == "actor_id") "u" else null })
    }

    @Test
    fun `del cuerpo del comentario queda solo lo que se dijo`() {
        assertEquals("¡Buen gol!", quoted("Ana comentó tu publicación: «¡Buen gol!»"))
        assertEquals("sin comillas", quoted("sin comillas"))
    }

    @Test
    fun `menciones y hashtags se separan del texto`() {
        assertEquals(
            listOf(TextToken.Plain("Bien "), TextToken.Mention("diego.dt"), TextToken.Plain(". Vamos "), TextToken.Tag("Sub15ñ"), TextToken.Plain("!")),
            splitTokens("Bien @diego.dt. Vamos #Sub15ñ!"),
        )
        assertEquals(listOf(TextToken.Plain("correo @ solo # nada")), splitTokens("correo @ solo # nada"))
    }

    @Test
    fun `se sugiere solo lo que se esta escribiendo al final`() {
        assertEquals("@die", currentToken("Hola @die"))
        assertEquals("#su", currentToken("#su"))
        assertNull(currentToken("Hola @diego.dt "))
        assertNull(currentToken("Hola"))
        assertEquals("Hola @diego.dt ", replaceCurrentToken("Hola @die", "@diego.dt"))
    }
}
