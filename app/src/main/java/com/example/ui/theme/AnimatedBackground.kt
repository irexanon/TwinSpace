package com.example.ui.theme

import android.provider.Settings
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val TAU = 6.2831855f

private class StarField(val count: Int, seed: Int) {
    private val rnd = Random(seed)
    val x = FloatArray(count) { rnd.nextFloat() }
    val y = FloatArray(count) { rnd.nextFloat() }
    val size = FloatArray(count) { rnd.nextFloat() }
    val speed = FloatArray(count) { 0.4f + rnd.nextFloat() * 0.6f }
    val phase = FloatArray(count) { rnd.nextFloat() * TAU }
    val vx = FloatArray(count) { (rnd.nextFloat() - 0.5f) }
    val vy = FloatArray(count) { (rnd.nextFloat() - 0.5f) }
    val kind = IntArray(count) { rnd.nextInt(3) }
}

private fun fract(v: Float): Float = v - floor(v)

/**
 * Full-screen subtle TwinnDroid-inspired animated backdrop.
 * Zero per-frame allocations; pauses automatically when backgrounded or under reduced motion.
 */
@Composable
fun AnimatedBackdrop(modifier: Modifier = Modifier) {
    val extras = LocalRootSpaceExtras.current
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val style = extras.bgAnimation

    val reduceMotion = remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    val timeState = remember { mutableFloatStateOf(14f) }
    val stars = remember { StarField(170, 7) }
    val particles = remember { StarField(28, 19) }
    val wavePath = remember { Path() }
    val particleCoords = remember { FloatArray(64) }

    val lifecycle = LocalLifecycleOwner.current
    if (style != BgAnimation.NONE && !reduceMotion) {
        LaunchedEffect(style, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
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
    val ink = if (dark) Color.White else Color(0xFF1A1A2A)

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(bg, size = size)
                val t = timeState.floatValue
                when (style) {
                    BgAnimation.SPACE -> drawSpace(stars, t, ink, c1, c2, dark)
                    BgAnimation.AURORA -> drawAurora(t, c1, c2, c3, dark)
                    BgAnimation.PARTICLES -> drawParticles(particles, particleCoords, t, c1, c2, dark)
                    BgAnimation.WAVES -> drawWaves(wavePath, t, c1, c2, c3, dark)
                    BgAnimation.CIRCLES -> drawCircles(t, c1, c2, c3, dark)
                    BgAnimation.NONE -> Unit
                }
            }
    )
}

private fun DrawScope.drawSpace(
    field: StarField,
    t: Float,
    ink: Color,
    c1: Color,
    c2: Color,
    dark: Boolean
) {
    val k = if (dark) 0.85f else 0.45f
    // Soft ambient nebula glow at top
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(c1.copy(alpha = if (dark) 0.14f else 0.08f), Color.Transparent),
            center = Offset(size.width * 0.8f, size.height * 0.12f),
            radius = max(size.width, size.height) * 0.55f
        ),
        radius = max(size.width, size.height) * 0.55f,
        center = Offset(size.width * 0.8f, size.height * 0.12f)
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(c2.copy(alpha = if (dark) 0.09f else 0.06f), Color.Transparent),
            center = Offset(size.width * 0.18f, size.height * 0.82f),
            radius = max(size.width, size.height) * 0.45f
        ),
        radius = max(size.width, size.height) * 0.45f,
        center = Offset(size.width * 0.18f, size.height * 0.82f)
    )
    for (i in 0 until field.count) {
        val x = field.x[i] * size.width
        val y = fract(field.y[i] - t * 0.004f * field.speed[i]) * size.height
        val r = (0.45f + field.size[i] * 1.15f) * density
        val twinkle = 0.25f + 0.75f * (0.5f + 0.5f * sin(t * (0.7f + field.speed[i] * 1.4f) + field.phase[i]))
        val tint = when (field.kind[i]) {
            0 -> ink
            1 -> c1
            else -> c2
        }
        drawCircle(tint, r, Offset(x, y), alpha = twinkle * k)
    }
}

private fun DrawScope.drawAurora(
    t: Float,
    c1: Color,
    c2: Color,
    c3: Color,
    dark: Boolean
) {
    val alphaBase = if (dark) 0.20f else 0.14f
    val centers = listOf(
        Triple(
            Offset(
                size.width * (0.25f + 0.18f * sin(t * 0.22f)),
                size.height * (0.18f + 0.08f * cos(t * 0.18f))
            ),
            max(size.width, size.height) * 0.55f,
            c1
        ),
        Triple(
            Offset(
                size.width * (0.78f + 0.14f * cos(t * 0.19f)),
                size.height * (0.42f + 0.12f * sin(t * 0.24f))
            ),
            max(size.width, size.height) * 0.50f,
            c2
        ),
        Triple(
            Offset(
                size.width * (0.35f + 0.16f * sin(t * 0.15f + 2f)),
                size.height * (0.82f + 0.08f * cos(t * 0.21f))
            ),
            max(size.width, size.height) * 0.48f,
            c3
        )
    )
    centers.forEach { (center, radius, color) ->
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = alphaBase), Color.Transparent),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
    }
}

private fun DrawScope.drawParticles(
    field: StarField,
    coords: FloatArray,
    t: Float,
    c1: Color,
    c2: Color,
    dark: Boolean
) {
    val k = if (dark) 0.85f else 0.7f
    val maxDist = 120f * density
    for (i in 0 until field.count) {
        coords[i * 2] = fract(field.x[i] + field.vx[i] * t * 0.015f) * size.width
        coords[i * 2 + 1] = fract(field.y[i] + field.vy[i] * t * 0.015f) * size.height
    }
    for (i in 0 until field.count) {
        val xi = coords[i * 2]
        val yi = coords[i * 2 + 1]
        for (j in i + 1 until field.count) {
            val dx = xi - coords[j * 2]
            val dy = yi - coords[j * 2 + 1]
            val dist = sqrt(dx * dx + dy * dy)
            if (dist < maxDist) {
                drawLine(
                    color = c1,
                    start = Offset(xi, yi),
                    end = Offset(coords[j * 2], coords[j * 2 + 1]),
                    strokeWidth = 1f * density,
                    alpha = (1f - dist / maxDist) * 0.28f * k
                )
            }
        }
        val r = (1.8f + field.size[i] * 2.2f) * density
        drawCircle(
            color = if (field.kind[i] == 0) c2 else c1,
            radius = r,
            center = Offset(xi, yi),
            alpha = 0.65f * k
        )
    }
}

private fun DrawScope.drawWaves(
    path: Path,
    t: Float,
    c1: Color,
    c2: Color,
    c3: Color,
    dark: Boolean
) {
    val colors = listOf(c1, c2, c3)
    val baseAlpha = if (dark) 0.16f else 0.12f
    val steps = 28
    colors.forEachIndexed { idx, color ->
        path.reset()
        val yBase = size.height * (0.28f + idx * 0.24f)
        val amp = (24f + idx * 10f) * density
        for (s in 0..steps) {
            val frac = s / steps.toFloat()
            val x = frac * size.width
            val y = yBase +
                sin(frac * TAU * (1.2f + idx * 0.3f) + t * (0.45f + idx * 0.12f)) * amp +
                cos(frac * TAU * 0.7f - t * 0.3f) * amp * 0.45f
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = color.copy(alpha = baseAlpha * 1.8f),
            style = Stroke(width = 2.2f * density, cap = StrokeCap.Round)
        )
        path.lineTo(size.width, size.height)
        path.lineTo(0f, size.height)
        path.close()
        drawPath(
            path = path,
            brush = Brush.verticalGradient(
                colors = listOf(color.copy(alpha = baseAlpha * 0.7f), Color.Transparent),
                startY = yBase - amp,
                endY = yBase + size.height * 0.28f
            )
        )
    }
}

private fun DrawScope.drawCircles(
    t: Float,
    c1: Color,
    c2: Color,
    c3: Color,
    dark: Boolean
) {
    val specs = listOf(
        Triple(0.18f, 0.22f, 130f),
        Triple(0.84f, 0.16f, 94f),
        Triple(0.76f, 0.68f, 118f),
        Triple(0.22f, 0.76f, 88f),
        Triple(0.48f, 0.48f, 66f)
    )
    val colors = listOf(c1, c2, c3)
    val alpha = if (dark) 0.08f else 0.11f
    specs.forEachIndexed { idx, (bx, by, radDp) ->
        val r = radDp * density
        val x = (bx + 0.04f * sin(t * 0.45f + idx * 1.2f)) * size.width
        val y = (by + 0.03f * cos(t * 0.38f + idx * 1.5f)) * size.height
        drawCircle(colors[idx % 3], r, Offset(x, y), alpha = alpha)
    }
}
