package com.example.ui.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.BackdropStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val TAU = 6.2831855f
private val SPACE_DARK_TINTS = arrayOf(Color.White, Color(0xFFCAD8FF), Color(0xFFFFE3BD))
private val SPACE_LIGHT_TINTS = arrayOf(Color(0xFF1D1B30), Color(0xFF2B4380), Color(0xFF6B4D2B))

private fun fract(v: Float) = v - floor(v)

private fun hash(i: Int, cycle: Float, salt: Float = 0f): Float =
    fract(sin(i * 12.9898f + cycle * 78.233f + salt * 37.719f) * 43758.547f)

private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Stable
private class ParticleField(val count: Int, seed: Int) {
    private val rnd = Random(seed)
    val x = FloatArray(count) { rnd.nextFloat() }
    val y = FloatArray(count) { rnd.nextFloat() }
    val size = FloatArray(count) { rnd.nextFloat() }
    val speed = FloatArray(count) { 0.4f + rnd.nextFloat() * 0.6f }
    val phase = FloatArray(count) { rnd.nextFloat() * TAU }
    val vx = FloatArray(count) { rnd.nextFloat() - 0.5f }
    val vy = FloatArray(count) { rnd.nextFloat() - 0.5f }
    val kind = IntArray(count) { rnd.nextInt(3) }
}

/**
 * Silky 60/120fps animated atmospheric background inspired by TwinnDroid.
 *
 * Performance & accessibility guarantees:
 * - Zero recompositions per frame (state read strictly inside [drawBehind]).
 * - Pauses automatically when the lifecycle is not RESUMED.
 * - Freezes into a calm static ambient frame when system reduced motion is enabled.
 */
@Composable
fun AnimatedBackdrop(
    style: BackdropStyle,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val lifecycleOwner = LocalLifecycleOwner.current

    val timeState = remember { mutableFloatStateOf(14f) }
    val spaceDust = remember { ParticleField(160, 7) }
    val spaceWarp = remember { ParticleField(72, 23) }
    val dotsField = remember { ParticleField(28, 13) }
    val scratchCoords = remember { FloatArray(64) }
    val wavePath = remember { Path() }

    if (style != BackdropStyle.NONE && !reducedMotion) {
        LaunchedEffect(style, lifecycleOwner) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var last = 0L
                while (true) {
                    withFrameNanos { now ->
                        if (last != 0L) {
                            timeState.floatValue += ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                        }
                        last = now
                    }
                }
            }
        }
    }

    val bg = scheme.background
    val dark = bg.luminance() < 0.5f
    val c1 = scheme.primary
    val c2 = scheme.secondary
    val c3 = scheme.tertiary
    val ink = if (dark) Color.White else Color(0xFF1D1B30)

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(bg)
                if (style == BackdropStyle.NONE || size.width <= 1f || size.height <= 1f) return@drawBehind
                val t = timeState.floatValue
                when (style) {
                    BackdropStyle.AURORA -> drawAurora(t, c1, c2, c3, dark)
                    BackdropStyle.SPACE -> drawSpace(t, spaceDust, spaceWarp, ink, dark)
                    BackdropStyle.PARTICLES -> drawParticles(t, dotsField, scratchCoords, c1, c2, dark)
                    BackdropStyle.ORBS -> drawOrbs(t, c1, c2, c3, dark)
                    BackdropStyle.WAVES -> drawWaves(t, wavePath, c1, c2, c3, dark)
                    BackdropStyle.NONE -> Unit
                }
            }
    )
}

private fun DrawScope.drawAurora(
    t: Float,
    c1: Color,
    c2: Color,
    c3: Color,
    dark: Boolean
) {
    val w = size.width
    val h = size.height
    val strength = if (dark) 0.24f else 0.16f

    // Three slow-breathing radial aurora clouds drifting organically across the canvas
    val cx1 = w * (0.22f + 0.14f * sin(t * 0.28f))
    val cy1 = h * (0.18f + 0.08f * cos(t * 0.22f))
    val r1 = max(w, h) * 0.62f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(c1.copy(alpha = strength * 1.15f), Color.Transparent),
            center = Offset(cx1, cy1),
            radius = r1
        ),
        radius = r1,
        center = Offset(cx1, cy1)
    )

    val cx2 = w * (0.82f + 0.12f * cos(t * 0.24f + 1.2f))
    val cy2 = h * (0.42f + 0.12f * sin(t * 0.19f + 0.7f))
    val r2 = max(w, h) * 0.56f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(c2.copy(alpha = strength * 0.95f), Color.Transparent),
            center = Offset(cx2, cy2),
            radius = r2
        ),
        radius = r2,
        center = Offset(cx2, cy2)
    )

    val cx3 = w * (0.38f + 0.16f * sin(t * 0.21f + 2.5f))
    val cy3 = h * (0.84f + 0.09f * cos(t * 0.26f + 1.8f))
    val r3 = max(w, h) * 0.58f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(c3.copy(alpha = strength * 0.85f), Color.Transparent),
            center = Offset(cx3, cy3),
            radius = r3
        ),
        radius = r3,
        center = Offset(cx3, cy3)
    )
}

private fun DrawScope.drawSpace(
    t: Float,
    dust: ParticleField,
    warp: ParticleField,
    ink: Color,
    dark: Boolean
) {
    val w = size.width
    val h = size.height
    val dp = density
    val k = if (dark) 0.9f else 0.65f
    val tints = if (dark) SPACE_DARK_TINTS else SPACE_LIGHT_TINTS

    for (i in 0 until dust.count) {
        val x = dust.x[i] * w
        val y = dust.y[i] * h
        val r = (0.4f + dust.size[i] * 0.9f) * dp
        val tw = 0.25f + 0.75f * (0.5f + 0.5f * sin(t * (0.6f + dust.speed[i] * 1.4f) + dust.phase[i]))
        drawCircle(tints[dust.kind[i]], r, Offset(x, y), alpha = tw * 0.75f * k)
    }

    val cx = w * 0.5f
    val cy = h * 0.42f
    val reach = max(w, h) * 0.52f
    for (i in 0 until warp.count) {
        val prog = t * 0.045f * warp.speed[i] + warp.phase[i] / TAU
        val life = floor(prog)
        val z = (1f - (prog - life)).coerceAtLeast(0.03f)
        val ang = hash(i, life) * TAU
        val dist = 0.08f + sqrt(hash(i, life, 1f)) * 0.9f
        val persp = 0.14f / z
        val dx = cos(ang) * dist * reach
        val dy = sin(ang) * dist * reach
        val x = cx + dx * persp
        val y = cy + dy * persp
        if (x < -40f || x > w + 40f || y < -40f || y > h + 40f) continue
        val near = 1f - z
        val r = (0.5f + warp.size[i] * 0.8f) * dp * (0.5f + near * near * 1.4f)
        val a = smoothstep(0f, 0.25f, near) * (if (z < 0.07f) z / 0.07f else 1f) * k
        val tint = tints[warp.kind[i]]
        if (z < 0.22f) {
            val tp = 0.14f / (z + 0.022f)
            drawLine(
                color = tint,
                start = Offset(cx + dx * tp, cy + dy * tp),
                end = Offset(x, y),
                strokeWidth = r * 0.65f,
                cap = StrokeCap.Round,
                alpha = a * 0.28f
            )
        }
        drawCircle(tint, r, Offset(x, y), alpha = a)
    }

    // Occasional gentle shooting star
    val period = 18f
    val cyc = floor(t / period)
    val local = t - cyc * period
    if (local <= 1.0f) {
        val pr = local / 1.0f
        val left = hash(1, cyc, 7f) > 0.5f
        val ang = ((if (left) 142f else 28f) + hash(1, cyc, 5f) * 14f) * (PI.toFloat() / 180f)
        val dx = cos(ang)
        val dy = sin(ang)
        val sx = (if (left) 0.5f + hash(1, cyc, 3f) * 0.45f else hash(1, cyc, 3f) * 0.45f) * w
        val sy = hash(1, cyc, 4f) * h * 0.35f
        val travel = 280f * dp
        val hx = sx + dx * travel * pr
        val hy = sy + dy * travel * pr
        val len = 120f * dp * (1f - abs(pr - 0.5f))
        val tx = hx - dx * len
        val ty = hy - dy * len
        val fade = sin(pr * PI.toFloat())
        drawLine(
            brush = Brush.linearGradient(
                listOf(Color.Transparent, ink.copy(alpha = 0.85f * fade * k)),
                Offset(tx, ty),
                Offset(hx, hy)
            ),
            start = Offset(tx, ty),
            end = Offset(hx, hy),
            strokeWidth = 1.6f * dp,
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawParticles(
    t: Float,
    f: ParticleField,
    buf: FloatArray,
    c1: Color,
    c2: Color,
    dark: Boolean
) {
    val w = size.width
    val h = size.height
    val dp = density
    val maxD = 128f * dp
    val k = if (dark) 0.85f else 0.75f

    for (i in 0 until f.count) {
        buf[i * 2] = fract(f.x[i] + f.vx[i] * t * 0.011f) * w
        buf[i * 2 + 1] = fract(f.y[i] + f.vy[i] * t * 0.011f) * h
    }
    for (i in 0 until f.count) {
        val xi = buf[i * 2]
        val yi = buf[i * 2 + 1]
        for (j in i + 1 until f.count) {
            val dx = xi - buf[j * 2]
            val dy = yi - buf[j * 2 + 1]
            val dist = sqrt(dx * dx + dy * dy)
            if (dist < maxD) {
                drawLine(
                    color = c1,
                    start = Offset(xi, yi),
                    end = Offset(buf[j * 2], buf[j * 2 + 1]),
                    strokeWidth = 1f * dp,
                    alpha = (1f - dist / maxD) * 0.30f * k
                )
            }
        }
        val r = (2f + f.size[i] * 2.2f) * dp
        drawCircle(
            color = if (f.kind[i] == 0) c2 else c1,
            radius = r,
            center = Offset(xi, yi),
            alpha = 0.65f * k
        )
    }
}

private val ORB_SPECS = floatArrayOf(
    0.16f, 0.20f, 130f, 0.11f,
    0.84f, 0.14f, 94f, 0.09f,
    0.72f, 0.44f, 72f, 0.10f,
    0.85f, 0.76f, 118f, 0.09f,
    0.20f, 0.70f, 88f, 0.10f,
    0.48f, 0.90f, 96f, 0.08f
)

private fun DrawScope.drawOrbs(
    t: Float,
    c1: Color,
    c2: Color,
    c3: Color,
    dark: Boolean
) {
    val w = size.width
    val h = size.height
    val dp = density
    val mult = if (dark) 1.0f else 1.25f

    for (i in 0 until ORB_SPECS.size / 4) {
        val bx = ORB_SPECS[i * 4]
        val by = ORB_SPECS[i * 4 + 1]
        val r = ORB_SPECS[i * 4 + 2] * dp
        val x = (bx + 0.045f * sin(t * TAU / (8.4f + i * 1.1f) + i)) * w
        val y = (by + 0.035f * cos(t * TAU / (9.2f + i * 0.8f) + i * 1.3f)) * h
        val col = when (i % 3) {
            0 -> c1
            1 -> c2
            else -> c3
        }
        drawCircle(
            brush = Brush.radialGradient(
                listOf(col.copy(alpha = ORB_SPECS[i * 4 + 3] * mult), Color.Transparent),
                center = Offset(x, y),
                radius = r * 1.35f
            ),
            radius = r * 1.35f,
            center = Offset(x, y)
        )
    }
}

private fun DrawScope.drawWaves(
    t: Float,
    path: Path,
    c1: Color,
    c2: Color,
    c3: Color,
    dark: Boolean
) {
    val w = size.width
    val h = size.height
    val dp = density
    val cols = arrayOf(c1, c2, c3)
    val baseAlpha = if (dark) 0.11f else 0.09f

    for (layer in 0 until 3) {
        path.reset()
        val baseY = h * (0.64f + layer * 0.12f)
        val amp = (22f - layer * 4f) * dp
        val freq = 1.6f + layer * 0.45f
        val speed = 0.55f + layer * 0.22f
        val steps = 28
        path.moveTo(0f, h)
        for (s in 0..steps) {
            val frac = s.toFloat() / steps
            val x = frac * w
            val y = baseY +
                sin(frac * TAU * freq + t * speed + layer * 1.7f) * amp +
                cos(frac * TAU * (freq * 0.5f) - t * speed * 0.7f) * (amp * 0.45f)
            path.lineTo(x, y)
        }
        path.lineTo(w, h)
        path.close()
        drawPath(
            path = path,
            color = cols[layer].copy(alpha = baseAlpha * (1f + layer * 0.15f))
        )
    }
}
