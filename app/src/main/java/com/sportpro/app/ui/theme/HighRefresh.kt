package com.sportpro.app.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.Display

/** Un modo de pantalla: resolución y cuántas veces por segundo se actualiza. */
data class RefreshMode(val id: Int, val width: Int, val height: Int, val hz: Float)

/**
 * El modo más fluido SIN cambiar la resolución actual (cambiarla haría parpadear la pantalla).
 * Se pide aunque la pantalla ya esté en él: sin pedirlo, el sistema puede bajarla a 60 Hz.
 * null = la pantalla no pasa de 60 Hz, no hay nada que pedir.
 */
fun bestRefreshMode(current: RefreshMode, all: List<RefreshMode>): RefreshMode? =
    all.filter { it.width == current.width && it.height == current.height }
        .maxByOrNull { it.hz }
        ?.takeIf { it.hz > 61f }

/**
 * Pide la máxima fluidez del celular (90, 120 o 144 Hz). Muchos equipos dejan las apps en 60 Hz si
 * no lo piden. Las animaciones de la app se calculan cuadro a cuadro según el reloj de la pantalla,
 * así que a 120 Hz se dibujan el doble de cuadros sin cambiar su duración.
 *
 * Con el ahorro de batería encendido no se pide nada: ahí manda el sistema. El sistema también puede
 * bajarla si el celular se calienta o si la persona fijó 60 Hz en Ajustes.
 */
fun Activity.requestHighRefreshRate() {
    val saving = (getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
    val screen: Display = (if (Build.VERSION.SDK_INT >= 30) display else @Suppress("DEPRECATION") windowManager.defaultDisplay) ?: return
    fun Display.Mode.simple() = RefreshMode(modeId, physicalWidth, physicalHeight, refreshRate)
    val attrs = window.attributes
    val wanted = when {
        saving -> 0   // 0 = sin preferencia
        else -> bestRefreshMode(screen.mode.simple(), screen.supportedModes.map { it.simple() })?.id ?: 0
    }
    if (attrs.preferredDisplayModeId != wanted) {
        attrs.preferredDisplayModeId = wanted
        window.attributes = attrs
    }
    if (Build.VERSION.SDK_INT >= 35) {
        // Pantallas de fluidez variable (Android 15+): no recortarla para ahorrar
        window.isFrameRatePowerSavingsBalanced = saving
    }
}
