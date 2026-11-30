package com.sportpro.app.ui.theme

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import org.intellij.lang.annotations.Language

/**
 * «Vidrio líquido»: refracción de verdad, calculada en la GPU (AGSL, Android 13 o superior).
 * En versiones anteriores la barra usa el vidrio desenfocado de siempre con la gota dibujada encima.
 */
@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
val liquidGlassSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/**
 * Copia viva de lo que está DETRÁS del vidrio. La pantalla se graba en [layer] y la barra la vuelve
 * a dibujar dentro de la gota, que la deforma: por eso el agua distorsiona lo que pasa por debajo.
 */
@Stable
class LiquidBackdrop(val layer: GraphicsLayer) {
    var position by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberLiquidBackdrop(): LiquidBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidBackdrop(layer) }
}

/** Marca el contenido que se verá a través del vidrio. */
fun Modifier.liquidSource(backdrop: LiquidBackdrop): Modifier = this
    .onGloballyPositioned { backdrop.position = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/** Dibuja lo que hay detrás, alineado con su sitio real en la pantalla. [base] rellena lo transparente. */
@Composable
fun Modifier.drawLiquidBackdrop(backdrop: LiquidBackdrop, base: Color): Modifier {
    var mine by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { mine = it.positionInRoot() }
        .drawBehind {
            drawRect(base)
            val d = backdrop.position - mine
            translate(d.x, d.y) { drawLayer(backdrop.layer) }
        }
}

/**
 * Forma del agua en un instante: dos gotas (la que llega y la que se queda atrás) que se funden en
 * una sola superficie. Medidas en píxeles, dentro de la capa donde se dibuja.
 */
class LiquidShape(
    val lead: Offset,
    val trail: Offset,
    val halfLead: Size,
    val halfTrail: Size,
    /** Qué tan pegajosa es la unión entre ambas gotas (0 = sin unión). */
    val blend: Float = 0f,
    /** Alto de las ondas del borde y su fase: el temblor del agua al moverse. */
    val wobble: Float = 0f,
    val phase: Float = 0f,
)

/** Óptica del material: cuánto dobla la luz, cuánto aumenta, color del velo y brillos. */
class LiquidOptics(
    /** Ancho del borde curvo, en píxeles: ahí es donde más se dobla la imagen. */
    val edge: Float,
    val refraction: Float,
    val zoom: Float = 1f,
    val chroma: Float = 0f,
    val veil: Color,
    val gloss: Float = 0f,
    val shadow: Float = 0f,
    /** Solo doblar lo dibujado (iconos), sin velo ni brillos: para la capa que va sobre el vidrio. */
    val inkOnly: Boolean = false,
)

/**
 * Cada píxel busca a qué distancia está del borde del agua. Cerca del borde la superficie se curva
 * como una lente y la imagen se toma de más adentro (refracción); rojo y azul se doblan distinto
 * (aberración). Encima van el brillo del canto, el reflejo de la luz y la sombra.
 */
@Language("AGSL")
private const val LIQUID_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float2 uLead;
uniform float2 uTrail;
uniform float2 uHalfLead;
uniform float2 uHalfTrail;
uniform float uBlend;
uniform float uWobble;
uniform float uPhase;
uniform float uEdge;
uniform float uRefr;
uniform float uZoom;
uniform float uChroma;
uniform float uGloss;
uniform float uShadow;
uniform float uPx;
uniform float uInk;
uniform float4 uVeil;

float capsule(float2 p, float2 h) {
    float r = min(h.x, h.y);
    float2 q = abs(p) - h + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;
}

float field(float2 p) {
    float a = capsule(p - uLead, uHalfLead);
    float b = capsule(p - uTrail, uHalfTrail);
    float k = max(uBlend, 0.001);
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    float d = mix(b, a, h) - k * h * (1.0 - h);
    float wave = sin(p.x / (11.0 * uPx) + uPhase) + 0.6 * sin(p.y / (7.0 * uPx) - uPhase * 1.3);
    return d + uWobble * wave;
}

float3 fetch(float2 p) {
    return content.eval(clamp(p, float2(0.5), uSize - 0.5)).rgb;
}

half4 main(float2 p) {
    float d = field(p);
    float cover = clamp(0.5 - d, 0.0, 1.0);

    float below = max(field(p - float2(0.0, 2.0 * uPx)), 0.0) / (4.0 * uPx);
    float shade = uShadow * exp(-below * below);
    if (cover <= 0.0) {
        return half4(0.0, 0.0, 0.0, shade);
    }

    float e = max(uPx, 1.0);
    float2 g = float2(field(p + float2(e, 0.0)) - field(p - float2(e, 0.0)),
                      field(p + float2(0.0, e)) - field(p - float2(0.0, e)));
    float2 n = g / max(length(g), 0.0001);

    float inside = clamp(-d / uEdge, 0.0, 1.0);
    float rest = 1.0 - inside;
    float bend = 1.0 - sqrt(max(1.0 - rest * rest, 0.0));

    float2 base = uLead + (p - uLead) / uZoom;
    float2 shift = n * bend * uRefr;
    if (uInk > 0.5) {
        return content.eval(base - shift) * cover;
    }
    float3 c;
    if (uChroma > 0.0) {
        c = float3(fetch(base - shift * (1.0 - uChroma)).r,
                   fetch(base - shift).g,
                   fetch(base - shift * (1.0 + uChroma)).b);
    } else {
        c = fetch(base - shift);
    }
    c = mix(c, uVeil.rgb, uVeil.a * (1.0 - 0.75 * bend));
    c *= 1.0 - 0.10 * bend * uGloss;

    float2 light = normalize(float2(-0.5, -0.85));
    float facing = dot(n, light);
    float rim = exp(d / (1.1 * uPx));
    float halo = exp(d / (5.0 * uPx));
    float spec = pow(max(facing, 0.0), 1.6);
    float back = pow(max(-facing, 0.0), 2.2);
    c += uGloss * (rim * (0.22 + 0.75 * spec + 0.55 * back) + halo * (0.16 * spec + 0.20 * back));

    float2 hot = (p - uLead - float2(-0.42, -0.50) * uHalfLead) / (uHalfLead * float2(0.30, 0.15));
    c += uGloss * 0.30 * exp(-dot(hot, hot));

    c = clamp(c, 0.0, 1.0);
    float alpha = cover + (1.0 - cover) * shade;
    return half4(half3(c * cover), alpha);
}
"""

/** Un «material» listo para usar. Cada capa necesita el suyo (los uniformes son propios). */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class LiquidMaterial {
    private val shader = RuntimeShader(LIQUID_AGSL)

    /** Efecto para esta forma y óptica; [blur] en píxeles difumina lo de atrás antes de refractarlo. */
    fun effect(size: Size, density: Float, shape: LiquidShape, optics: LiquidOptics, blur: Float = 0f): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("uSize", size.width, size.height)
        shader.setFloatUniform("uLead", shape.lead.x, shape.lead.y)
        shader.setFloatUniform("uTrail", shape.trail.x, shape.trail.y)
        shader.setFloatUniform("uHalfLead", shape.halfLead.width, shape.halfLead.height)
        shader.setFloatUniform("uHalfTrail", shape.halfTrail.width, shape.halfTrail.height)
        shader.setFloatUniform("uBlend", shape.blend)
        shader.setFloatUniform("uWobble", shape.wobble)
        shader.setFloatUniform("uPhase", shape.phase)
        shader.setFloatUniform("uEdge", optics.edge)
        shader.setFloatUniform("uRefr", optics.refraction)
        shader.setFloatUniform("uZoom", optics.zoom)
        shader.setFloatUniform("uChroma", optics.chroma)
        shader.setFloatUniform("uGloss", optics.gloss)
        shader.setFloatUniform("uShadow", optics.shadow)
        shader.setFloatUniform("uPx", density)
        shader.setFloatUniform("uInk", if (optics.inkOnly) 1f else 0f)
        shader.setFloatUniform("uVeil", optics.veil.red, optics.veil.green, optics.veil.blue, optics.veil.alpha)
        val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
        val effect = if (blur > 0f) {
            RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        } else {
            lens
        }
        return effect.asComposeRenderEffect()
    }
}
