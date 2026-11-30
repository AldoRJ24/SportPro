package com.sportpro.app

import com.sportpro.app.ui.theme.RefreshMode
import com.sportpro.app.ui.theme.bestRefreshMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Elección del modo de pantalla más fluido. */
class HighRefreshTest {
    private val hz60 = RefreshMode(1, 1080, 2340, 60f)
    private val hz120 = RefreshMode(2, 1080, 2340, 120f)
    private val qhd144 = RefreshMode(3, 1440, 3120, 144f)

    @Test
    fun `sube a 120 Hz sin cambiar la resolucion`() =
        assertEquals(hz120, bestRefreshMode(hz60, listOf(hz60, hz120, qhd144)))

    @Test
    fun `si ya esta en el mejor lo mantiene pedido`() = assertEquals(hz120, bestRefreshMode(hz120, listOf(hz60, hz120)))

    @Test
    fun `una pantalla de 60 Hz se queda igual`() = assertNull(bestRefreshMode(hz60, listOf(hz60)))
}
