package com.sportpro.app

import com.sportpro.app.core.data.AppJson
import com.sportpro.app.core.update.UpdateInfo
import com.sportpro.app.core.update.UpdateNeed
import com.sportpro.app.core.update.updateNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuándo hay que actualizar y qué datos de versión se aceptan. */
class AppUpdateTest {
    private val ok = UpdateInfo(3, "1.2", 2, "v1.2", "SportPro-1.2.apk", "a".repeat(64))

    @Test
    fun `la ultima version no pide nada`() {
        assertEquals(UpdateNeed.NONE, updateNeed(3, ok))
        assertEquals(UpdateNeed.NONE, updateNeed(4, ok))   // versión de prueba más nueva que la publicada
    }

    @Test
    fun `por debajo de la minima es obligatoria`() = assertEquals(UpdateNeed.REQUIRED, updateNeed(1, ok))

    @Test
    fun `entre la minima y la ultima es opcional`() = assertEquals(UpdateNeed.OPTIONAL, updateNeed(2, ok))

    @Test
    fun `solo se acepta un archivo del repositorio`() {
        assertTrue(ok.isValid)
        assertFalse(ok.copy(apk = "../../otro/app.apk").isValid)
        assertFalse(ok.copy(apk = "https://malo.com/x.apk").isValid)
        assertFalse(ok.copy(tag = "v1/../../x").isValid)
        assertFalse(ok.copy(apk = "programa.exe").isValid)
        assertFalse(ok.copy(sha256 = "123").isValid)
        assertFalse(ok.copy(versionCode = 0).isValid)
    }

    @Test
    fun `se lee el version json que genera el script`() {
        val json = "{\"versionCode\":2,\"versionName\":\"1.1\",\"minVersionCode\":2,\"tag\":\"v1.1\",\"apk\":\"SportPro.apk\",\"sha256\":\"" + "b".repeat(64) + "\",\"size\":14302032,\"notes\":\"Novedades\",\"otro\":1}"
        val info = AppJson.decodeFromString<UpdateInfo>(json)
        assertTrue(info.isValid)
        assertEquals(UpdateNeed.REQUIRED, updateNeed(1, info))
    }
}
