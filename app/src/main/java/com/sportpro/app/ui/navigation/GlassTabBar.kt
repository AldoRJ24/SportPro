package com.sportpro.app.ui.navigation

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sportpro.app.ui.theme.LiquidBackdrop
import com.sportpro.app.ui.theme.LiquidMaterial
import com.sportpro.app.ui.theme.LiquidOptics
import com.sportpro.app.ui.theme.LiquidShape
import com.sportpro.app.ui.theme.LocalIsDark
import com.sportpro.app.ui.theme.drawLiquidBackdrop
import com.sportpro.app.ui.theme.glassHairline
import com.sportpro.app.ui.theme.glassStyle
import com.sportpro.app.ui.theme.liquidGlassSupported
import com.sportpro.app.ui.theme.pressScale
import com.sportpro.app.ui.theme.rememberHaptics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Alto de la cápsula de vidrio. */
private val PillHeight = 62.dp

/** Margen extra alrededor de la cápsula: la gota puede sobresalir y proyectar sombra sin cortarse. */
private val Bulge = 9.dp

/** Espacio entre el borde de la cápsula y la primera / última pestaña. */
private val RowInset = 4.dp

/** Alto total de la barra sin contar el borde del sistema (gestos / botones de Android). */
val TabBarHeight = PillHeight + Bulge * 2

/** Una pestaña de la barra: icono relleno cuando está elegida y de contorno cuando no (como iOS). */
class TabBarItem(
    val label: String,
    val selected: Boolean,
    val iconSelected: Painter,
    val iconIdle: Painter,
    val onClick: () -> Unit,
    val badge: Int = 0,
)

/**
 * Movimiento de la gota, en «celdas» de la barra (0 = primera). Son dos masas de agua: la de
 * adelante llega rápido y rebota un poco; la de atrás la sigue más lenta. El material las funde,
 * y así la gota se estira, se parte y se vuelve a juntar sola según la velocidad.
 */
@Stable
private class WaterDrop(start: Float, private val scope: CoroutineScope) {
    val lead = Animatable(start)
    val trail = Animatable(start)

    /** 0 = en reposo, 1 = con el dedo encima: la gota se hincha como si la apretaran. */
    val press = Animatable(0f)

    fun flowTo(cell: Float) {
        scope.launch { lead.animateTo(cell, spring(dampingRatio = 0.58f, stiffness = 320f)) }
        scope.launch { trail.animateTo(cell, spring(dampingRatio = 0.72f, stiffness = 130f)) }
    }

    /** Arrastre: la de adelante va pegada al dedo y la de atrás se queda un poco. */
    fun dragTo(cell: Float) {
        scope.launch { lead.animateTo(cell, spring(dampingRatio = 0.85f, stiffness = 1400f)) }
        scope.launch { trail.animateTo(cell, spring(dampingRatio = 0.8f, stiffness = 220f)) }
    }

    fun squeeze(on: Boolean) {
        scope.launch { press.animateTo(if (on) 1f else 0f, spring(dampingRatio = if (on) 0.7f else 0.42f, stiffness = 420f)) }
    }

    /** Forma del agua en este instante para una barra de [size] con [cells] celdas. */
    fun shape(size: Size, cells: Int, density: Density): LiquidShape = with(density) {
        val cell = (size.width - (Bulge + RowInset).toPx() * 2) / cells
        val left = (Bulge + RowInset).toPx()
        fun x(v: Float) = left + cell * (v + 0.5f)
        val y = size.height / 2
        val speed = abs(lead.velocity)
        // 0..1: cuánto se deforma por la velocidad. El volumen se conserva: más largo = más bajo
        val flow = 1f - exp(-speed / 14f)
        val grow = 1f + 0.13f * press.value
        val halfW = min(cell * 0.5f, 42.dp.toPx())
        val halfH = 27.dp.toPx()
        val distance = abs(x(lead.value) - x(trail.value))
        val drag = (distance / (cell * 1.7f)).coerceIn(0f, 1f)
        val tail = 1f - 0.50f * drag
        LiquidShape(
            lead = Offset(x(lead.value), y),
            trail = Offset(x(trail.value), y),
            halfLead = Size(halfW * (1f + 0.20f * flow) * grow, halfH * (1f - 0.17f * flow) * grow),
            halfTrail = Size(halfW * tail * grow, halfH * tail * (1f - 0.17f * flow) * grow),
            blend = min(distance * 0.6f, 34.dp.toPx()),
            wobble = 1.5.dp.toPx() * max(flow, abs(press.velocity) / 22f).coerceAtMost(1f),
            phase = lead.value * 5f + press.value * 4f,
        )
    }
}

/**
 * Barra inferior de «vidrio líquido»: una cápsula flotante y, sobre la pestaña elegida, una GOTA DE
 * AGUA. La gota es una lente: deforma y aumenta los iconos y el contenido que pasa por debajo.
 *
 *  - Al cambiar de pestaña la gota fluye: se estira, deja una cola y se vuelve a juntar.
 *  - También se puede arrastrar con el dedo; al soltarla cae en la pestaña más cercana.
 *  - Los iconos se ven en azul solo mientras la gota está encima de ellos.
 *  - Android 13+: refracción real ([backdrop]). Antes: vidrio desenfocado ([haze]) y gota dibujada.
 *
 * Si [onCreate] no es null (solo para quien dirige equipos), en el centro aparece el botón «+».
 * Jugadores y apoderados no lo ven: sus pestañas se reparten el ancho completo.
 */
@Composable
fun GlassTabBar(
    items: List<TabBarItem>,
    haze: HazeState?,
    onCreate: (() -> Unit)?,
    createLabel: String,
    modifier: Modifier = Modifier,
    backdrop: LiquidBackdrop? = null,
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val cells = items.size + if (onCreate != null) 1 else 0
    // Con «+», la mitad de las pestañas va a cada lado para que el botón quede al centro exacto
    val half = if (onCreate != null) (items.size + 1) / 2 else items.size
    fun cellOf(index: Int) = if (index < half || onCreate == null) index else index + 1

    val selected = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    val drop = remember { WaterDrop(cellOf(selected).toFloat(), scope) }
    LaunchedEffect(selected, cells) { drop.flowTo(cellOf(selected).toFloat()) }

    val currentItems by rememberUpdatedState(items)
    val gestures = Modifier
        // El dedo apoyado hincha la gota aunque luego sea un toque normal
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                drop.squeeze(true)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
                drop.squeeze(false)
            }
        }
        .pointerInput(cells, half) {
            val inset = RowInset.toPx()
            fun toCell(x: Float) = ((x - inset) / ((size.width - inset * 2) / cells) - 0.5f).coerceIn(0f, cells - 1f)
            var at = 0f
            fun nearest(x: Float) = currentItems.indices.minByOrNull { abs(cellOf(it) - x) }
            fun finish(go: Boolean) {
                // La pestaña más cercana (el «+» no es una pestaña: la gota nunca se queda ahí)
                val now = currentItems.indexOfFirst { it.selected }.coerceAtLeast(0)
                val index = if (go) nearest(at) ?: now else now
                drop.flowTo(cellOf(index).toFloat())
                if (index != now) {
                    currentItems[index].onClick()
                }
            }
            detectHorizontalDragGestures(
                onDragStart = { at = toCell(it.x); drop.dragTo(at) },
                onDragEnd = { finish(true) },
                onDragCancel = { finish(false) },
            ) { change, _ ->
                change.consume()
                val before = nearest(at)
                at = toCell(change.position.x)
                if (nearest(at) != before) haptics.select()   // un «tic» por cada pestaña que cruza
                drop.dragTo(at)
            }
        }

    val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
    val lit = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp - Bulge)
            .height(TabBarHeight),
    ) {
        val liquid = if (liquidGlassSupported) backdrop else null
        // 1) La cápsula de vidrio
        if (liquid != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LiquidPill(liquid)
        } else {
            val shape = RoundedCornerShape(50)
            Box(
                Modifier.fillMaxSize().padding(Bulge).clip(shape)
                    .then(if (haze != null) Modifier.hazeEffect(haze, glassStyle()) else Modifier.background(MaterialTheme.colorScheme.surfaceVariant))
                    .border(1.dp, glassHairline(), shape),
            )
        }
        // 2) Los iconos de verdad: los que se tocan y los que lee el lector de pantalla
        Box(Modifier.fillMaxSize().padding(Bulge).then(gestures)) {
            TabRow(items, half, onCreate, createLabel, idle, filled = false, interactive = true)
        }
        // 3) La gota, con otra copia de los iconos (en azul) que solo se ve a través del agua
        val copy: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize().padding(Bulge).clearAndSetSemantics { }) {
                TabRow(items, half, onCreate, createLabel, lit, filled = true, interactive = false)
            }
        }
        if (liquid != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LiquidDrop(liquid, drop, cells, copy)
        } else {
            PlainDrop(drop, cells, copy)
        }
    }
}

/** Cápsula: difumina un poco lo de atrás, lo dobla en el canto y le pone un velo para poder leer. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LiquidPill(backdrop: LiquidBackdrop) {
    val material = remember { LiquidMaterial() }
    val dark = LocalIsDark.current
    val base = MaterialTheme.colorScheme.background
    val veil = if (dark) Color(0xFF17171A).copy(alpha = 0.58f) else Color.White.copy(alpha = 0.56f)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val b = Bulge.toPx()
                val h = Size(size.width / 2 - b, size.height / 2 - b)
                val c = Offset(size.width / 2, size.height / 2)
                clip = true
                renderEffect = material.effect(
                    size, density,
                    LiquidShape(c, c, h, h),
                    LiquidOptics(
                        edge = 20.dp.toPx(), refraction = 26.dp.toPx(), veil = veil,
                        gloss = if (dark) 0.34f else 0.55f, shadow = if (dark) 0.34f else 0.15f,
                    ),
                    blur = 5.dp.toPx(),
                )
            }
            .drawLiquidBackdrop(backdrop, base),
    )
}

/**
 * Gota con refracción real, en dos capas con la misma forma: el fondo SIN difuminar pasa por una
 * lente fuerte y los iconos por una suave, para que se deformen al pasar pero se lean en reposo.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LiquidDrop(backdrop: LiquidBackdrop, drop: WaterDrop, cells: Int, content: @Composable () -> Unit) {
    val material = remember { LiquidMaterial() }
    val ink = remember { LiquidMaterial() }
    val dark = LocalIsDark.current
    val base = MaterialTheme.colorScheme.background
    val veil = if (dark) Color(0xFF3A3A40).copy(alpha = 0.50f) else Color.White.copy(alpha = 0.48f)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                clip = true
                renderEffect = material.effect(
                    size, density,
                    drop.shape(size, cells, this),
                    LiquidOptics(
                        edge = 19.dp.toPx(), refraction = 30.dp.toPx(), zoom = 1.08f + 0.07f * drop.press.value,
                        chroma = 0.10f, veil = veil,
                        gloss = if (dark) 0.62f else 1f, shadow = if (dark) 0.40f else 0.20f,
                    ),
                )
            }
            .drawLiquidBackdrop(backdrop, base),
    )
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                clip = true
                renderEffect = ink.effect(
                    size, density,
                    drop.shape(size, cells, this),
                    LiquidOptics(
                        edge = 9.dp.toPx(), refraction = 5.dp.toPx(), zoom = 1.06f + 0.09f * drop.press.value,
                        veil = Color.Transparent, inkOnly = true,
                    ),
                )
            },
    ) { content() }
}

/** Gota sin shader (Android 10 a 12): mismo movimiento, con relleno claro, brillo y filo. */
@Composable
private fun PlainDrop(drop: WaterDrop, cells: Int, content: @Composable () -> Unit) {
    val dark = LocalIsDark.current
    val fill = if (dark) Color(0xFF3A3A40) else Color.White
    val edge = if (dark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.10f)
    val path = remember { Path() }
    Box(
        Modifier.fillMaxSize().drawWithContent {
            val s = drop.shape(size, cells, this)
            val left = min(s.lead.x - s.halfLead.width, s.trail.x - s.halfTrail.width)
            val right = max(s.lead.x + s.halfLead.width, s.trail.x + s.halfTrail.width)
            val h = s.halfLead.height
            path.reset()
            path.addRoundRect(RoundRect(Rect(left, s.lead.y - h, right, s.lead.y + h), h, h))
            clipPath(path) {
                drawRect(fill)
                this@drawWithContent.drawContent()
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent), s.lead.y - h, s.lead.y))
            }
            drawPath(path, edge, style = Stroke(1.dp.toPx()))
        },
    ) { content() }
}

@Composable
private fun TabRow(
    items: List<TabBarItem>,
    half: Int,
    onCreate: (() -> Unit)?,
    createLabel: String,
    tint: Color,
    filled: Boolean,
    interactive: Boolean,
) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = RowInset).then(if (interactive) Modifier.selectableGroup() else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.take(half).forEach { TabCell(it, tint, filled, interactive, Modifier.weight(1f)) }
        if (onCreate != null) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                CreateButton(if (interactive) onCreate else null, createLabel, tint)
            }
        }
        items.drop(half).forEach { TabCell(it, tint, filled, interactive, Modifier.weight(1f)) }
    }
}

@Composable
private fun TabCell(item: TabBarItem, tint: Color, filled: Boolean, interactive: Boolean, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val touch = if (interactive) {
        Modifier.selectable(
            selected = item.selected, interactionSource = interaction, indication = null,
            role = Role.Tab,
            onClick = {
                if (!item.selected) haptics.select()
                item.onClick()
            },
        )
    } else {
        Modifier
    }
    Column(
        modifier.fillMaxHeight().then(touch),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BadgedBox(badge = { if (item.badge > 0) Badge { Text(if (item.badge > 9) "9+" else item.badge.toString()) } }) {
            Icon(
                if (filled) item.iconSelected else item.iconIdle,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(25.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            item.label,
            color = tint,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium,
            letterSpacing = 0.1.sp,
            maxLines = 1,
        )
    }
}

/**
 * Botón «+» central: solo el contorno, del color de los demás iconos. Se ve azul únicamente a través de
 * la gota de agua (la copia de [TabRow] con el color encendido). [onCreate] null = esa copia: no se toca.
 */
@Composable
private fun CreateButton(onCreate: (() -> Unit)?, label: String, tint: Color) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val shape = RoundedCornerShape(13.dp)
    Box(
        Modifier
            .pressScale(interaction, pressed = 0.88f)
            .size(width = 46.dp, height = 34.dp)
            .clip(shape)
            .border(2.dp, tint, shape)
            .then(
                if (onCreate == null) Modifier else Modifier.clickable(
                    interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = label,
                ) {
                    haptics.tap()
                    onCreate()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Add, contentDescription = label, tint = tint, modifier = Modifier.size(25.dp))
    }
}
