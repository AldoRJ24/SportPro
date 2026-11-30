package com.sportpro.app.ui.theme

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Microvibraciones de la app, todas con el mismo criterio:
 *
 *  - [select]: cambiar de sección, elegir un filtro o una opción. Un «tic» apenas perceptible.
 *  - [tap]: botón importante.
 *  - [toggle]: encender o apagar algo (interruptor, favorito, me gusta).
 *  - [confirm] / [reject]: salió bien / no se pudo.
 *
 * Usa los efectos propios del celular (View.performHapticFeedback): suenan como el resto del sistema
 * y respetan el ajuste «Vibración al tocar»; si la persona lo apagó, la app no vibra.
 */
class Haptics(private val view: View) {
    fun select() = play(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK)

    fun tap() = play(HapticFeedbackConstants.CONTEXT_CLICK)

    fun toggle(on: Boolean) = play(
        when {
            Build.VERSION.SDK_INT < 34 -> HapticFeedbackConstants.CONTEXT_CLICK
            on -> HapticFeedbackConstants.TOGGLE_ON
            else -> HapticFeedbackConstants.TOGGLE_OFF
        },
    )

    fun confirm() = play(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK)

    fun reject() = play(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)

    private fun play(effect: Int) {
        view.performHapticFeedback(effect)
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
