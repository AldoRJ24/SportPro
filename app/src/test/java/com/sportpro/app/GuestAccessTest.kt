package com.sportpro.app

import com.sportpro.app.core.PostLinks
import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.FollowEntry
import com.sportpro.app.ui.profile.filterFollows
import com.sportpro.app.ui.feed.PostSharing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Enlaces de publicaciones compartidas y qué se puede compartir. */
class GuestAccessTest {
    private val id = "e0c9fe0e-19bf-47d6-911b-513e9851381e"

    @Test
    fun `el enlace se arma y se vuelve a leer`() {
        assertEquals("https://sitio.app/p/$id", PostLinks.linkFor(id, "https://sitio.app/"))
        assertEquals("sportpro://post/$id", PostLinks.linkFor(id, ""))
        assertEquals(id, PostLinks.parse("https://sitio.app/p/$id"))
        assertEquals(id, PostLinks.parse("https://sitio.app/p/$id/?utm=x#y"))
        assertEquals(id, PostLinks.parse("sportpro://post/${id.uppercase()}"))
    }

    @Test
    fun `lo que no es un enlace de publicacion se ignora`() {
        listOf(null, "", "sportpro://invite/ADM-1234", "sportpro://team/$id", "https://sitio.app/$id", "https://sitio.app/p/otra-cosa", "http://sitio.app/p/$id")
            .forEach { assertNull(PostLinks.parse(it)) }
    }

    @Test
    fun `fuera de la app solo sale lo que es para todos`() {
        val public = FeedPost(id, visibility = "public")
        val club = FeedPost(id, visibility = "academy")
        val noChats = PostSharing(canMessage = false) {}
        assertTrue(noChats.allows(public))
        assertFalse(noChats.allows(club))
        assertTrue(PostSharing(canMessage = true) {}.allows(club))
    }

    @Test
    fun `los seguidos se buscan por nombre o usuario sin tildes`() {
        val rows = listOf(FollowEntry("user", "1", "Andrés Núñez", "andres.n"), FollowEntry("team", "2", "Halcones Sub-15"))
        assertEquals(listOf("1"), filterFollows(rows, "nunez").map { it.id })
        assertEquals(listOf("1"), filterFollows(rows, "@andres").map { it.id })
        assertEquals(listOf("2"), filterFollows(rows, "HALC").map { it.id })
        assertEquals(2, filterFollows(rows, "  ").size)
    }
}
