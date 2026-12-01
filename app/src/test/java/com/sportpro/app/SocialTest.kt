package com.sportpro.app

import com.sportpro.app.core.data.FeedPost
import com.sportpro.app.core.data.FeedScope
import com.sportpro.app.core.data.MAX_MEDIA_BYTES
import com.sportpro.app.core.data.PostMedia
import com.sportpro.app.core.data.PublicProfile
import com.sportpro.app.core.data.estimatedBytes
import com.sportpro.app.core.data.formatDuration
import com.sportpro.app.core.data.mergeFeed
import com.sportpro.app.core.data.planVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reglas de las publicaciones: calidad del video, recarga de la lista y tamaños. */
class SocialTest {
    private val mb = 1024L * 1024

    @Test
    fun `un video liviano se deja como esta`() {
        val first = planVideo(sizeBytes = 8 * mb, durationMs = 20_000, shortSide = 1080).first()
        assertNull(first.height)
        assertNull(first.videoBitrate)
    }

    @Test
    fun `uno pesado y corto baja a 720p`() =
        assertEquals(listOf(720, 480, 360), planVideo(120 * mb, 30_000, 1080).map { it.height })

    @Test
    fun `uno 4K liviano tambien se reduce`() =
        assertEquals(720, planVideo(10 * mb, 10_000, 2160).first().height)

    @Test
    fun `cuanto mas largo menos calidad y nunca por debajo de 360p`() {
        assertEquals(listOf(480, 360), planVideo(200 * mb, 100_000, 1080).map { it.height })
        assertEquals(listOf(360), planVideo(300 * mb, 170_000, 1080).map { it.height })
        assertTrue(planVideo(500 * mb, 120_000, 1080).all { it.height!! >= 360 })
    }

    @Test
    fun `si ni a 360p entra no hay nada que intentar`() =
        assertTrue(planVideo(400 * mb, 300_000, 1080).isEmpty())

    @Test
    fun `no se agranda un video chico`() =
        assertEquals(listOf(320, 320, 320), planVideo(60 * mb, 30_000, 320).map { it.height })

    @Test
    fun `lo estimado respeta el limite`() =
        planVideo(300 * mb, 100_000, 1080).forEach { assertTrue(estimatedBytes(100_000, it.videoBitrate!!) <= MAX_MEDIA_BYTES) }

    private fun post(id: String, minute: Int) = FeedPost(id, sortAt = "2026-11-30T10:%02d:00+00:00".format(minute))

    @Test
    fun `al recargar se conservan las antiguas y desaparecen las eliminadas`() {
        val current = listOf(post("d", 40), post("c", 30), post("b", 20), post("a", 10))
        // «c» se eliminó y «e» es nueva; la página trae 2
        val merged = mergeFeed(listOf(post("e", 50), post("d", 40)), current, pageSize = 2)
        assertEquals(listOf("e", "d", "c", "b", "a"), merged.map { it.id })
        val merged2 = mergeFeed(listOf(post("d", 40), post("b", 20)), current, pageSize = 2)
        assertEquals(listOf("d", "b", "a"), merged2.map { it.id })
    }

    @Test
    fun `una pagina incompleta es toda la lista`() =
        assertEquals(listOf("d"), mergeFeed(listOf(post("d", 40)), listOf(post("d", 40), post("a", 10)), pageSize = 2).map { it.id })

    @Test
    fun `la proporcion se limita y la duracion se lee bien`() {
        assertEquals(0.8f, PostMedia(path = "x", width = 1080, height = 1920).ratio)
        assertEquals(1.91f, PostMedia(path = "x", width = 4000, height = 1000).ratio)
        assertEquals(1f, PostMedia(path = "x").ratio)
        assertEquals("1:15", formatDuration(75_000))
    }

    @Test
    fun `el perfil de una persona pide sus publicaciones`() {
        assertEquals(FeedScope("author", "u"), FeedScope.of("user", "u"))
        assertEquals(FeedScope("academy", "a"), FeedScope.of("academy", "a"))
    }

    @Test
    fun `la foto prestada del club no cuenta como foto del equipo`() {
        assertTrue(PublicProfile("team", "t", photo = "teams/t/photo-1.jpg").hasOwnPhoto)
        assertFalse(PublicProfile("team", "t", photo = "a/logo-1.jpg").hasOwnPhoto)
        assertFalse(PublicProfile("team", "t").hasOwnPhoto)
        assertTrue(PublicProfile("academy", "a", photo = "a/logo-1.jpg").hasOwnPhoto)
        assertFalse(PublicProfile("academy", "a").hasOwnPhoto)
    }
}
