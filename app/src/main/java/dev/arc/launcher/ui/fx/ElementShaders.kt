package dev.arc.launcher.ui.fx

import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Element
import kotlin.math.roundToInt

/**
 * AGSL (Android 13+) backdrops for the four nature elements. Each is a single cheap fragment
 * shader (≤ 3 fbm octaves, effect masks early-out) rendered into a one-third-resolution offscreen
 * layer and scaled up, which suits their soft look and cuts the GPU fill cost ~9×. The layer is an
 * isolated cached texture: it re-renders only on ambient ticks (30fps), never on scroll frames. Canvas particles are drawn on top
 * (see ElementParticles.kt); below API 33 the Canvas effects in Elements.kt are used instead.
 */
object ElementShaders {
    /** Offscreen layer scale: one third resolution (soft noise upscales invisibly). */
    const val LAYER_SCALE = 1f / 3f
    /** Shader time wraps so float precision never degrades over long sessions. */
    private const val TIME_WRAP = 3600f

    /**
     * Android 13+ on a real device. Robolectric (JVM tests) renders on a software canvas, which
     * rejects RuntimeShader, so tests take the Canvas fallback path.
     */
    val supportsShaders get() = isShaderSupported()

    fun isShaderSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && Build.FINGERPRINT != "robolectric"

    fun hasShader(element: Element) = element in SOURCES

    /** Source for [element], or null when it has no shader backdrop. */
    fun source(element: Element): String? = SOURCES[element]?.let { COMMON + it }

    fun shaderTime(seconds: Float) = seconds % TIME_WRAP

    /**
     * The four tap slots as float4 (x, y, ageSec, active) in layer pixels. Taps older than
     * [maxAge] are inactive; [scale] maps root pixels into the (half-size) layer.
     */
    fun touchUniforms(now: Long, scale: Float, maxAge: Float = 2.4f): Array<FloatArray> = Array(TouchFx.SLOTS) { i ->
        val t = TouchFx.tap(i)
        val age = if (t.at == Long.MIN_VALUE) Float.MAX_VALUE else (now - t.at) / 1000f
        if (age in 0f..maxAge) floatArrayOf(t.x * scale, t.y * scale, age, 1f) else floatArrayOf(0f, 0f, 0f, 0f)
    }

    /** Finger as float4 (x, y, down, secondsSinceLastMove) in layer pixels. */
    fun fingerUniform(now: Long, scale: Float): FloatArray = floatArrayOf(
        TouchFx.fingerX * scale,
        TouchFx.fingerY * scale,
        if (TouchFx.fingerDown) 1f else 0f,
        TouchFx.fingerAge(now).coerceAtMost(60f),
    )

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    internal fun create(element: Element): RuntimeShader? {
        val src = source(element) ?: return null
        // A shader that fails to compile on some GPU driver must never take the launcher down.
        return runCatching { RuntimeShader(src) }
            .onFailure { Log.w("ArcFx", "Element shader for $element failed to compile; using Canvas fallback", it) }
            .getOrNull()
    }

    // --- AGSL -------------------------------------------------------------------------------

    private const val COMMON = """
uniform float2 iResolution;
uniform float iTime;
uniform float uStrength;
layout(color) uniform half4 uAccent;
uniform float4 uTouch0;
uniform float4 uTouch1;
uniform float4 uTouch2;
uniform float4 uTouch3;
uniform float4 uFinger;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

// 3 octaves, renormalised to ~0..1 like the old 4-octave sum.
float fbm(float2 p) {
    float v = 0.5 * vnoise(p);
    p = p * 2.03 + float2(1.7, 9.2);
    v += 0.25 * vnoise(p);
    p = p * 2.03 + float2(1.7, 9.2);
    v += 0.125 * vnoise(p);
    return v * 1.0667;
}

float fbm2(float2 p) {
    return (0.5 * vnoise(p) + 0.25 * vnoise(p * 2.03 + float2(1.7, 9.2))) * 1.2444;
}

// Effects stay softer where the app list and labels live, so text keeps its contrast.
float labelDim(float2 uv) {
    float m = smoothstep(0.12, 0.28, uv.x) * (1.0 - smoothstep(0.86, 1.0, uv.x))
            * smoothstep(0.16, 0.28, uv.y) * (1.0 - smoothstep(0.86, 0.97, uv.y));
    return 1.0 - 0.45 * m;
}

// Expanding ring from a tap: 1 on the wavefront, fading with age.
float ring(float4 tp, float2 fc, float speed, float width, float life) {
    if (tp.w < 0.5 || tp.z > life) return 0.0;
    float r = length(fc - tp.xy) / iResolution.y;
    float front = r - tp.z * speed;
    return exp(-front * front / (width * width)) * (1.0 - tp.z / life);
}

float rings(float2 fc, float speed, float width, float life) {
    return ring(uTouch0, fc, speed, width, life) + ring(uTouch1, fc, speed, width, life)
         + ring(uTouch2, fc, speed, width, life) + ring(uTouch3, fc, speed, width, life);
}
"""

    private const val FIRE = """
// Flame tongues licking up from the bottom edge, a heat-shimmer band and rising smoke.
half4 main(float2 fc) {
    float2 uv = fc / iResolution;
    float yb = 1.0 - uv.y;
    float asp = iResolution.x / iResolution.y;
    float t = iTime;
    float k = labelDim(uv) * uStrength;
    // Taps leave a short warm bloom where the finger touched.
    float bloom = rings(fc, 0.05, 0.05, 1.0);
    // Flames live in the bottom ~45%: everything above is just the tap bloom.
    if (yb > 0.48) {
        return half4(half3(uAccent.rgb) * half(bloom * 0.25 * k), half(bloom * 0.25 * k));
    }
    float2 q = float2(uv.x * asp * 3.2, yb * 3.0);
    float w = fbm2(q * 0.8 + float2(0.0, -t * 0.9));
    float n = fbm(float2(q.x + w * 0.9, q.y - t * 1.7));
    float tongues = n * 1.15 - yb * 2.4 + 0.18 * sin(q.x * 2.1 + t * 1.3);
    float f = smoothstep(0.02, 0.42, tongues);
    float core = smoothstep(0.35, 0.75, tongues);
    float3 col = mix(float3(0.45, 0.04, 0.0), uAccent.rgb, smoothstep(0.0, 0.5, f));
    col = mix(col, float3(1.0, 0.76, 0.22), core);
    col = mix(col, float3(1.0, 0.96, 0.82), smoothstep(0.7, 1.0, core));
    // Brighter right at the bottom edge (below the last app), fainter up behind the labels.
    float a = f * 0.62 * (1.0 + 0.45 * (1.0 - smoothstep(0.0, 0.12, yb))) * (1.0 - 0.35 * smoothstep(0.12, 0.3, yb));
    // Firelight flicker: the whole flame breathes a little.
    float flicker = 0.88 + 0.12 * sin(t * 11.0) * sin(t * 7.3);
    a *= flicker;
    // Heat shimmer: a faint wavering band just above the flames.
    float sh = exp(-pow((yb - 0.34) * 7.0, 2.0)) * (0.5 + 0.5 * sin(q.x * 9.0 + t * 5.0 + vnoise(q * 3.0 - t) * 6.0));
    float3 shCol = mix(uAccent.rgb, float3(1.0, 0.8, 0.4), 0.5);
    // Smoke wisps drifting up above the fire.
    float sm = yb > 0.25 ? fbm2(float2(q.x * 0.7 + t * 0.05, q.y * 0.9 - t * 0.35)) : 0.0;
    sm = smoothstep(0.55, 0.85, sm) * smoothstep(0.25, 0.42, yb) * (1.0 - smoothstep(0.42, 0.62, yb));
    float3 outc = col * a + shCol * sh * 0.05 + float3(0.55, 0.5, 0.5) * sm * 0.08 + uAccent.rgb * bloom * 0.25;
    float outa = a + sh * 0.05 + sm * 0.08 + bloom * 0.25;
    return half4(half3(outc * k), half(clamp(outa * k, 0.0, 1.0)));
}
"""

    private const val WATER = """
// Underwater: pool-light caustics, god rays from the surface, depth haze, ripples at taps.
float caustic(float2 p, float t) {
    float2 i = p;
    float c = 1.0;
    float inten = 0.005;
    for (int n = 0; n < 3; n++) {
        float tt = t * (1.0 - (3.5 / float(n + 1)));
        i = p + float2(cos(tt - i.x) + sin(tt + i.y), sin(tt - i.y) + cos(tt + i.x));
        c += 1.0 / length(float2(p.x / (sin(i.x + tt) / inten), p.y / (cos(i.y + tt) / inten)));
    }
    c /= 3.0;
    c = 1.17 - pow(c, 1.4);
    return pow(abs(c), 8.0);
}

half4 main(float2 fc) {
    float2 uv = fc / iResolution;
    float asp = iResolution.x / iResolution.y;
    float t = iTime * 0.35;
    float k = labelDim(uv) * uStrength;
    // Ripples bend the light pattern as well as drawing a bright ring.
    float rip = rings(fc, 0.32, 0.018, 2.2);
    float2 p = float2(uv.x * asp, uv.y) * 7.5 - 250.0 + rip * 0.35;
    float c = clamp(caustic(p, t), 0.0, 1.0);
    float3 light = mix(float3(0.85, 0.97, 1.0), uAccent.rgb, 0.45);
    float rays = smoothstep(0.6, 1.0, sin(uv.x * 14.0 + uv.y * 3.0 + t * 0.8) * 0.5 + 0.5)
               + 0.6 * smoothstep(0.7, 1.0, sin(uv.x * 23.0 - uv.y * 2.0 - t * 0.6) * 0.5 + 0.5);
    rays *= (1.0 - smoothstep(0.0, 0.75, uv.y)) * 0.5;
    float haze = smoothstep(0.3, 1.0, uv.y) * 0.18;
    float a = c * 0.16 * (1.0 - uv.y * 0.5) + rays * 0.09 + rip * 0.32;
    float3 outc = light * a + uAccent.rgb * 0.25 * haze;
    float outa = a + haze;
    return half4(half3(outc * k), half(clamp(outa * k, 0.0, 1.0)));
}
"""

    private const val ICE = """
// Frost creeping in from the edges, glinting crystals, drifting cold mist, sparkle at taps.
// Kept dim and blue-tinted, out of the header band (clock/date/telemetry) and the label column,
// so white text stays crisp; the warped-noise frost only runs near the edges.
half4 main(float2 fc) {
    float2 uv = fc / iResolution;
    float asp = iResolution.x / iResolution.y;
    float2 px = fc / iResolution.y;
    float t = iTime;
    float k = labelDim(uv) * uStrength;
    float e = min(min(uv.x, 1.0 - uv.x) * asp, min(uv.y, 1.0 - uv.y));
    float creep = 0.085 + 0.02 * sin(t * 0.07);
    // Header band (top ~22%): no frost body, only a faint edge glint.
    float header = 1.0 - smoothstep(0.17, 0.24, uv.y);
    // Label column between the arc and the rail: frost only as a thin glint at the rail edge.
    float column = smoothstep(0.3, 0.38, uv.x) * (1.0 - smoothstep(0.86, 0.92, uv.x));
    float body = (1.0 - header) * (1.0 - column);
    float frost = 0.0;
    float ridge = 0.0;
    if (e < creep + 0.08) {
        float2 wq = px * 7.0;
        float warp = fbm(wq + float2(fbm2(wq * 1.7), fbm2(wq * 1.7 + 3.1)));
        float m = 1.0 - smoothstep(creep * 0.4, creep + 0.05, e + (warp - 0.5) * 0.09);
        ridge = 1.0 - abs(fbm2(px * 18.0 + warp * 2.0) * 2.0 - 1.0);
        ridge = ridge * ridge * ridge;
        ridge = ridge * ridge;
        frost = m * (0.25 + ridge * 0.75) * (0.15 + 0.85 * body);
    }
    float2 cell = floor(px * 40.0);
    float hv = hash21(cell);
    float glint = 0.0;
    if (hv > 0.92) {
        float2 cf = fract(px * 40.0) - 0.5;
        float tw = pow(max(0.0, sin(t * (1.5 + hv * 2.0) + hv * 40.0)), 24.0);
        glint = tw * (1.0 - smoothstep(0.0, 0.25, length(cf))) * (0.35 + frost) * (0.4 + 0.6 * body);
    }
    float mist = vnoise(float2(px.x * 1.6 + t * 0.04, px.y * 3.0 + t * 0.015));
    mist = smoothstep(0.5, 0.85, mist) * 0.05 * (1.0 - header);
    // A frost ring flashes out from each tap.
    float tap = rings(fc, 0.18, 0.02, 1.4) * (0.4 + ridge);
    // Cold blue rather than white, so white text stands out against it.
    float3 ice = mix(uAccent.rgb, float3(0.78, 0.9, 1.0), 0.45);
    float a = frost * 0.24 + glint * 0.55 + mist + tap * 0.4;
    return half4(half3(ice * a * k), half(clamp(a * k, 0.0, 1.0)));
}
"""

    private const val AIR = """
// Soft drifting cloud layers, a gust sweeping across now and then, a swirl that follows the finger.
half4 main(float2 fc) {
    float2 uv = fc / iResolution;
    float2 px = fc / iResolution.y;
    float t = iTime;
    float k = labelDim(uv) * uStrength;
    float2 f = uFinger.xy / iResolution.y;
    float held = uFinger.z > 0.5 ? 1.0 : exp(-uFinger.w * 1.5);
    float2 d = px - f;
    float r = length(d);
    float ang = held * 2.2 * exp(-r * r * 18.0);
    float s = sin(ang);
    float c = cos(ang);
    float2 sp = f + float2(c * d.x - s * d.y, s * d.x + c * d.y);
    float2 q = sp * 1.4 + float2(t * 0.035, 0.0);
    float cl = fbm(q + fbm2(q * 0.6 + t * 0.02));
    float cl2 = fbm2(sp * 3.0 + float2(t * 0.07, 0.3));
    float clouds = smoothstep(0.42, 0.85, cl) * 0.6 + smoothstep(0.5, 0.9, cl2) * 0.3;
    float g = fract(t * 0.11);
    float gx = g * 1.6 - 0.3;
    float gust = exp(-pow((uv.x - gx) * 5.0, 2.0)) * smoothstep(0.0, 0.2, g) * (1.0 - smoothstep(0.6, 1.0, g));
    float swirl = held * exp(-r * r * 30.0) * 0.08;
    float puff = rings(fc, 0.22, 0.03, 1.2) * 0.25;
    float3 col = mix(float3(1.0), uAccent.rgb, 0.35);
    float a = clouds * 0.13 + gust * 0.06 * (0.4 + clouds) + swirl + puff;
    return half4(half3(col * a * k), half(clamp(a * k, 0.0, 1.0)));
}
"""

    private val SOURCES = mapOf(
        Element.Fire to FIRE,
        Element.Water to WATER,
        Element.Ice to ICE,
        Element.Air to AIR,
    )
}

/**
 * The compiled shader for [element] (a RuntimeShader), or null when the device can't run it or
 * the element has none, in which case the caller falls back to the Canvas effect. Typed as Any so
 * this file loads on pre-13 devices.
 */
@Composable
internal fun rememberElementShader(element: Element): Any? =
    if (!ElementShaders.supportsShaders || !ElementShaders.hasShader(element)) null
    else remember(element) { ElementShaders.create(element) }

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun ElementShaderLayer(shader: RuntimeShader, element: Element, c: ArcColors, time: State<Float>, ambient: Boolean) {
    val scale = ElementShaders.LAYER_SCALE
    val brush = remember(shader) { ShaderBrush(shader) }
    Spacer(
        Modifier
            .fillMaxSize()
            // Measure the drawing at a third of the size, then scale its offscreen layer back up:
            // the shader runs on a ninth of the pixels. The Offscreen layer is a cached texture
            // that only re-renders when the clock/touch state read below changes, so scroll
            // frames just composite it.
            .layout { m, cons ->
                val w = cons.maxWidth
                val h = cons.maxHeight
                val p = m.measure(Constraints.fixed((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1)))
                layout(w, h) {
                    p.placeWithLayer(0, 0) {
                        scaleX = 1f / scale
                        scaleY = 1f / scale
                        transformOrigin = TransformOrigin(0f, 0f)
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                }
            }
            .drawBehind {
                val now = SystemClock.uptimeMillis()
                // Reading the shared clock here is what schedules redraws: none while idle.
                val t = if (ambient) ElementShaders.shaderTime(time.value) else 7.3f
                shader.setFloatUniform("iResolution", size.width, size.height)
                shader.setFloatUniform("iTime", t)
                shader.setFloatUniform("uStrength", 1f)
                shader.setColorUniform("uAccent", c.accent.toArgb())
                val taps = ElementShaders.touchUniforms(now, scale)
                shader.setFloatUniform("uTouch0", taps[0])
                shader.setFloatUniform("uTouch1", taps[1])
                shader.setFloatUniform("uTouch2", taps[2])
                shader.setFloatUniform("uTouch3", taps[3])
                // Only the air shader reads the finger; drivers may strip unused uniforms.
                if (element == Element.Air) shader.setFloatUniform("uFinger", ElementShaders.fingerUniform(now, scale))
                drawRect(brush)
            }
    )
}
