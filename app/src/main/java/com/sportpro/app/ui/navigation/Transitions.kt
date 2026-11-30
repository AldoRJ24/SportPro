package com.sportpro.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset

/**
 * Cambios de pantalla. Antes se usaba el fundido por defecto (0,7 s), que se sentía lento.
 *
 *  - Entre pestañas: fundido muy corto con un leve acercamiento (no hay «adelante» ni «atrás»).
 *  - Abrir algo: entra desde la derecha y la anterior se queda un poco atrás, en paralaje.
 *  - Volver: lo contrario. Con el gesto del celular es el MISMO movimiento, pero la pantalla sigue al dedo.
 *
 * Los movimientos son RESORTES sin rebote: dependen de la posición y la velocidad, no de una lista
 * de cuadros, así que a 120 Hz se ven el doble de suaves; y si se interrumpen siguen desde donde van.
 */
internal object ScreenMotion {
    private val slide: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f, visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    val tabEnter: EnterTransition =
        fadeIn(tween(170)) + scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.985f)
    val tabExit: ExitTransition = fadeOut(tween(90))

    val pushEnter: EnterTransition = slideInHorizontally(slide) { it }
    val pushExit: ExitTransition = slideOutHorizontally(slide) { -it / 4 } + fadeOut(tween(260), targetAlpha = 0.5f)
    val popEnter: EnterTransition = slideInHorizontally(slide) { -it / 4 } + fadeIn(tween(200), initialAlpha = 0.5f)
    val popExit: ExitTransition = slideOutHorizontally(slide) { it }

    // Gesto «atrás» del celular. Sin esto, Navigation usa otra animación: encoge la pantalla y la desvanece.
    // Al inicio la curva es 1:1 (la pantalla va bajo el dedo) y al soltar acelera y frena suave al llegar.
    private val follow = Easing { x -> x + 0.9f * x * x * (1f - x) }
    private const val FOLLOW_MS = 300

    /** Desde el borde derecho la pantalla sale hacia la izquierda, con el dedo. */
    private fun side(edge: Int) = if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1

    fun gestureEnter(edge: Int): EnterTransition =
        slideInHorizontally(tween(FOLLOW_MS, easing = follow)) { -side(edge) * it / 4 } + fadeIn(tween(FOLLOW_MS, easing = follow), initialAlpha = 0.5f)

    fun gestureExit(edge: Int): ExitTransition = slideOutHorizontally(tween(FOLLOW_MS, easing = follow)) { side(edge) * it }
}
