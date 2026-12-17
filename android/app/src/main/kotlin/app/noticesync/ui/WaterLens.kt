package app.noticesync.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.dp

// Only the content behind floating controls is recorded. No screen capture or CPU readback.
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

fun Modifier.captureBehind(glass: Backdrop) = onGloballyPositioned {
    glass.origin = it.positionInRoot()
}.drawWithContent {
    glass.layer.record { this@drawWithContent.drawContent() }
    drawLayer(glass.layer)
}

@Composable
fun WaterLens(modifier: Modifier, strong: Boolean, pressed: Boolean) {
    val backdrop = LocalBackdrop.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val position = if (backdrop == null) Modifier else Modifier.onGloballyPositioned { origin = it.positionInRoot() }
    val effect = if (Build.VERSION.SDK_INT >= 33) lensEffect(strong, pressed) else Modifier
    Box(modifier.then(position).then(effect).drawWithCache {
        val light = Brush.linearGradient(listOf(Color.White, Color(0xffb2f3fa), Color.White))
        val tint = Brush.verticalGradient(listOf(Color(0x88ffffff),
            Color(if (strong) 0xc000d5f1 else 0x3026d5ed), Color(0x7058f3ff)))
        onDrawBehind {
            drawRect(light, alpha = if (strong) .7f else .28f)
            if (backdrop != null) {
                val delta = backdrop.origin - origin
                translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
            }
            if (Build.VERSION.SDK_INT < 33) drawRect(tint)
        }
    })
}

@RequiresApi(33)
@Composable
private fun lensEffect(strong: Boolean, pressed: Boolean): Modifier {
    val shader = remember { RuntimeShader(LENS) }
    return Modifier.graphicsLayer {
        if (size.minDimension > 0f) {
            shader.setFloatUniform("bounds", size.width, size.height)
            shader.setFloatUniform("tint", if (strong) .68f else .15f)
            shader.setFloatUniform("depth", if (pressed) .44f else .27f)
            renderEffect = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "scene").asComposeRenderEffect()
        }
    }
}

// Capsule distance field. Bend the sampled layer inward at the curved rim,
// keeping text on a separate layer so labels stay sharp.
private const val LENS = """
uniform shader scene;
uniform float2 bounds;
uniform float tint;
uniform float depth;
half4 main(float2 p) {
    float2 halfSize = bounds * .5;
    float r = min(halfSize.x,halfSize.y);
    float2 v = p - halfSize;
    float2 segment = halfSize - r;
    float2 d = v - clamp(v,-segment,segment);
    float dist = length(d);
    float2 normal = d / max(dist, .001);
    float edge = clamp(dist/r,0.,1.);
    float2 q = p - normal * (r * depth * pow(edge, 4.));
    float2 spread = float2(r*.06,0.);
    half4 sampleColor = (scene.eval(q + spread) + scene.eval(q - spread)
        + scene.eval(q + spread.yx) + scene.eval(q - spread.yx)) * .25;
    float3 base = sampleColor.rgb + (1. - sampleColor.a);
    float3 cyan = float3(.0,.84,.96);
    float light = dot(normal, float2(-.45,-.89));
    float fresnel = pow(edge, 7.);
    float3 color = mix(base, float3(1.), .42);
    float height = p.y / bounds.y;
    float x = p.x / bounds.x;
    float gleam = .5 + .5*cos(8.*x + depth*9.);
    float reflection = 1. - smoothstep(.12, .46, height + .085 * sin(x*7.));
    float band = exp(-pow(abs(height - .80)*11., 2.));
    color = mix(color, cyan, tint + .16*fresnel);
    color = mix(color, float3(1.), reflection * (.26 + .36 * gleam));
    color += float3(.0,.045,.03) * band;
    float bevel = exp(-pow(abs(edge - .87)*13., 2.));
    color *= 1. - .24*pow(edge, 15.) - .085*bevel*(1.-light);
    color = mix(color, float3(.75,1.,1.), .48 * band * (1. - gleam));
    float shine = smoothstep(.78,.98,edge) * pow(abs(light), 5.);
    float line = smoothstep(.92,.96,edge) * (1. - smoothstep(.97,1.,edge));
    color = mix(color, float3(1.), min(1.,shine*.92 + line*.65));
    color += float3(.0,.045,.05)*smoothstep(.25,.95,edge);
    return half4(color,1.);
}
"""
