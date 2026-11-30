package com.sportpro.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sportpro.app.R
import com.sportpro.app.ui.theme.LocalIsDark

/** Qué silueta mostrar mientras carga: se parece a la pantalla que está por aparecer. */
enum class SkeletonKind { LIST, FEED, MATCH, PROFILE, GRID, PITCH }

/**
 * Carga de pantalla completa: en lugar de un círculo girando, la SILUETA de lo que viene
 * (skeleton) con un brillo que la recorre. Se usa cuando todavía no hay datos.
 */
@Composable
fun LoadingBox(modifier: Modifier = Modifier, kind: SkeletonKind = SkeletonKind.LIST) {
    // Si la silueta es más alta que la pantalla se recorta: nunca se aplasta
    Box(modifier.fillMaxSize().clipToBounds()) {
        Skeleton(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)) {
            when (kind) {
                SkeletonKind.LIST -> {
                    Bar(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth(), height = 42.dp, shape = RoundedCornerShape(14.dp))
                    ListRows(8)
                }
                SkeletonKind.FEED -> repeat(3) { PostShape() }
                SkeletonKind.MATCH -> MatchShape()
                SkeletonKind.PROFILE -> ProfileShape()
                SkeletonKind.GRID -> GridShape(4)
                SkeletonKind.PITCH -> PitchShape()
            }
        }
    }
}

/** Filas de silueta para meter dentro de una lista que ya muestra otras cosas. */
@Composable
fun SkeletonRows(count: Int = 4, modifier: Modifier = Modifier) = Skeleton(modifier) { ListRows(count) }

/** Siluetas de publicaciones para la lista de Inicio. */
@Composable
fun SkeletonPosts(count: Int = 3, modifier: Modifier = Modifier) = Skeleton(modifier) { repeat(count) { PostShape() } }

/** Silueta de comentarios: foto redonda y dos líneas. */
@Composable
fun SkeletonComments(count: Int = 4, modifier: Modifier = Modifier) = Skeleton(modifier) {
    repeat(count) { i ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Dot(36.dp)
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Bar(Modifier.width(96.dp), 10.dp)
                Bar(Modifier.fillMaxWidth(if (i % 2 == 0) 0.9f else 0.6f), 12.dp)
            }
        }
    }
}

/** Dos líneas de texto por llegar (por ejemplo, dentro de un diálogo). */
@Composable
fun SkeletonText(modifier: Modifier = Modifier) = Skeleton(modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Bar(Modifier.fillMaxWidth(), 12.dp)
        Bar(Modifier.fillMaxWidth(0.6f), 12.dp)
    }
}

/**
 * Arranque de la app: silueta de Inicio completa (cabecera, portada, accesos, lista y barra
 * inferior), para que al llegar los datos todo aparezca en su sitio.
 */
@Composable
fun AppSkeleton() {
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Skeleton(Modifier.statusBarsPadding().wrapContentHeight(Alignment.Top, unbounded = true)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(42.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Bar(Modifier.width(150.dp), 13.dp)
                    Bar(Modifier.width(96.dp), 10.dp)
                }
                Dot(38.dp)
            }
            Bar(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), height = 170.dp, shape = RoundedCornerShape(22.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                repeat(4) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Dot(62.dp)
                        Bar(Modifier.width(44.dp), 9.dp)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Bar(Modifier.width(140.dp), 15.dp)
                Spacer(Modifier.weight(1f))
                Bar(Modifier.width(52.dp), 11.dp)
            }
            ListRows(7)
        }
        // La barra inferior también tiene su silueta, en el mismo sitio que la real
        Skeleton(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 9.dp)) {
            Box(
                Modifier.fillMaxWidth().height(62.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background)
                    .border(1.dp, blockColor(), CircleShape),
            ) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    repeat(4) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Bar(Modifier.width(24.dp), 24.dp, RoundedCornerShape(8.dp))
                            Bar(Modifier.width(36.dp), 7.dp)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Piezas
// ---------------------------------------------------------------------------------------------

/**
 * Contenedor de una silueta: UNA sola animación de brillo para todos sus bloques (barata) y
 * aparición suave, para que una carga muy rápida no parpadee. El lector de pantalla dice «Cargando».
 */
@Composable
private fun Skeleton(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val label = stringResource(R.string.common_loading)
    val shine = if (LocalIsDark.current) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.75f)
    val phase by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "skeletonShine",
    )
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(220, delayMillis = 60)) }
    Column(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            }
            // Capa propia: el brillo (SrcAtop) pinta solo sobre los bloques, no sobre el fondo
            .graphicsLayer {
                alpha = appear.value
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                val band = size.width * 0.55f
                val x = -band + (size.width + band * 2) * phase
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.Transparent, shine, Color.Transparent),
                        start = Offset(x - band, 0f), end = Offset(x, band * 0.35f),
                    ),
                    blendMode = BlendMode.SrcAtop,
                )
            },
        content = content,
    )
}

/** Color de los bloques: gris azulado suave, en línea con la marca. */
@Composable
private fun blockColor(): Color = if (LocalIsDark.current) Color(0xFF2C2D33) else Color(0xFFE3E6EF)

@Composable
private fun Bar(modifier: Modifier, height: Dp, shape: Shape = RoundedCornerShape(50)) {
    Box(modifier.height(height).clip(shape).background(blockColor()))
}

@Composable
private fun Dot(size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(blockColor()))
}

/** Tarjeta donde van las piezas (mismo color y radio que las tarjetas reales). */
@Composable
private fun CardShape(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(14.dp),
        content = content,
    )
}

@Composable
private fun ListRows(count: Int) {
    repeat(count) { i ->
        CardShape {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Bar(Modifier.width(44.dp), 44.dp, RoundedCornerShape(14.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Largos distintos: se parece a texto real y no a una tabla
                    Bar(Modifier.fillMaxWidth(listOf(0.72f, 0.55f, 0.82f, 0.64f)[i % 4]), 13.dp)
                    Bar(Modifier.fillMaxWidth(listOf(0.42f, 0.36f, 0.50f, 0.30f)[i % 4]), 10.dp)
                }
                Spacer(Modifier.width(12.dp))
                Bar(Modifier.width(50.dp), 12.dp)
            }
        }
    }
}

@Composable
private fun PostShape() {
    CardShape {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(40.dp)
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Bar(Modifier.width(130.dp), 12.dp)
                Bar(Modifier.width(84.dp), 9.dp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Dot(32.dp)
            Bar(Modifier.width(72.dp), 26.dp, RoundedCornerShape(10.dp))
            Dot(32.dp)
        }
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bar(Modifier.fillMaxWidth(), 11.dp)
            Bar(Modifier.fillMaxWidth(0.94f), 11.dp)
            Bar(Modifier.fillMaxWidth(0.58f), 11.dp)
        }
    }
}

@Composable
private fun MatchShape() {
    Row(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            if (i == 1) {
                Bar(Modifier.width(92.dp), 46.dp, RoundedCornerShape(14.dp))
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Dot(64.dp)
                    Bar(Modifier.width(76.dp), 11.dp)
                }
            }
        }
    }
    Bar(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(), height = 40.dp, shape = RoundedCornerShape(14.dp))
    ListRows(6)
}

@Composable
private fun ProfileShape() {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(96.dp)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
            repeat(3) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Bar(Modifier.width(34.dp), 18.dp)
                    Bar(Modifier.width(54.dp), 9.dp)
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Bar(Modifier.width(170.dp), 15.dp)
        Bar(Modifier.width(110.dp), 11.dp)
    }
    GridShape(2)
    ListRows(3)
}

@Composable
private fun GridShape(rows: Int) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) { Bar(Modifier.weight(1f), 88.dp, RoundedCornerShape(18.dp)) }
            }
        }
    }
}

@Composable
private fun PitchShape() {
    Bar(Modifier.padding(16.dp).fillMaxWidth(), height = 420.dp, shape = RoundedCornerShape(22.dp))
    ListRows(3)
}
