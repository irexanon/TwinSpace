package com.example.ui.components

import android.content.Intent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure Kotlin rule determining when and how long the HollowSpace opening animation plays.
 */
object IntroRule {
    const val DEFAULT_DURATION_MS = 1150

    /** Plays only on a fresh launcher start when system animator scale is enabled (> 0). */
    fun shouldPlay(
        recreated: Boolean,
        animatorScale: Float,
        launcherStart: Boolean,
        baseDurationMs: Int = DEFAULT_DURATION_MS,
    ): Boolean = !recreated && launcherStart && durationMs(baseDurationMs, animatorScale) > 0

    /**
     * Launcher icon tap: ACTION_MAIN with CATEGORY_LAUNCHER, excluding Recents re-launches
     * (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY).
     */
    fun isLauncherStart(action: String?, hasLauncherCategory: Boolean, flags: Int): Boolean =
        action == Intent.ACTION_MAIN &&
            hasLauncherCategory &&
            (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0

    /**
     * Scales duration down when system animator scale < 1; never stretches above 1; 0 disables it.
     */
    fun durationMs(baseDurationMs: Int = DEFAULT_DURATION_MS, animatorScale: Float = 1f): Int {
        if (baseDurationMs <= 0) return 0
        val scale = if (animatorScale > 0f) min(animatorScale, 1f) else 0f
        return (baseDurationMs * scale).roundToInt()
    }
}

private const val APPEAR_END = 0.24f
private const val MEET_END = 0.42f
private const val CLICK_END = 0.56f
private const val RING_END = 0.68f
private const val GLOW_START = 0.28f
private const val GLOW_END = 0.62f
private const val INNER_START = 0.34f
private const val INNER_END = 0.60f
private const val WORD_START = 0.46f
private const val WORD_END = 0.70f
private const val OUT_START = 0.80f

private val PortalUnit = 2.4.dp
private val WordRise = 10.dp

private fun span(t: Float, start: Float, end: Float): Float = ((t - start) / (end - start)).coerceIn(0f, 1f)
private fun phase(t: Float, start: Float, end: Float): Float = FastOutSlowInEasing.transform(span(t, start, end))

private fun backOut(x: Float): Float {
    val c1 = 1.6f
    val c3 = c1 + 1f
    val y = x - 1f
    return 1f + c3 * y * y * y + c1 * y * y
}

/**
 * Animated HollowSpace opening overlay, opaque from frame 0 to bridge seamlessly from the
 * system window background into the app. Tap anywhere to skip immediately.
 */
@Composable
fun HollowIntroOverlay(
    durationMs: Int,
    onFinished: () -> Unit,
) {
    val finish by rememberUpdatedState(onFinished)
    val ended = remember { booleanArrayOf(false) }
    val end = remember {
        {
            if (!ended[0]) {
                ended[0] = true
                finish()
            }
        }
    }
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(durationMs) {
        if (durationMs > 0) {
            kotlinx.coroutines.withTimeoutOrNull(durationMs.toLong() + 400L) {
                val start = withFrameNanos { it }
                while (progress < 1f) {
                    val now = withFrameNanos { it }
                    progress = ((now - start) / 1_000_000f / durationMs).coerceIn(0f, 1f)
                }
            }
        }
        progress = 1f
        end()
    }

    val scheme = MaterialTheme.colorScheme
    val background = scheme.background
    val hollowTone = scheme.onBackground
    val spaceTone = scheme.primary
    val outerAccent = scheme.primary.copy(alpha = 0.92f)
    val outerSecondary = scheme.tertiary.takeIf { it != Color.Unspecified } ?: scheme.primary

    val name = stringResource(R.string.app_name)
    val word = remember(name, hollowTone, spaceTone) {
        buildAnnotatedString {
            val split = if (name.startsWith("Hollow")) 6 else name.length
            withStyle(SpanStyle(color = hollowTone)) { append(name.substring(0, split)) }
            withStyle(SpanStyle(color = spaceTone)) { append(name.substring(split)) }
        }
    }
    val wordStyle = MaterialTheme.typography.headlineSmall.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
    )
    val measurer = rememberTextMeasurer()
    val wordLayout = remember(word, wordStyle, measurer) { measurer.measure(word, wordStyle) }

    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val out = phase(progress, OUT_START, 1f)
                alpha = 1f - out
                scaleX = 1f + 0.06f * out
                scaleY = 1f + 0.06f * out
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    end()
                }
            }
            .clearAndSetSemantics {},
    ) {
        drawRect(background)
        val t = progress
        val appear = phase(t, 0f, APPEAR_END)
        val meet = phase(t, 0f, MEET_END)
        val click = 1f + 0.07f * sin(PI.toFloat() * span(t, MEET_END, CLICK_END))
        val ring = span(t, MEET_END, RING_END)
        val glow = phase(t, GLOW_START, GLOW_END)
        val innerSettle = backOut(span(t, INNER_START, INNER_END))
        val wordIn = phase(t, WORD_START, WORD_END)
        val u = PortalUnit.toPx()
        val travel = size.width * 0.34f * (1f - meet) / u
        val spinOuter = -110f * (1f - meet)
        val spinInner = 95f * (1f - innerSettle.coerceIn(0f, 1.2f))

        withTransform({
            translate(center.x - 54f * u, center.y - 58f * u)
            scale(u, u, pivot = Offset.Zero)
        }) {
            if (glow > 0f) {
                val radius = 30f + 24f * glow
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(spaceTone.copy(alpha = 0.28f * glow), spaceTone.copy(alpha = 0f)),
                        center = Offset(54f, 54f),
                        radius = radius,
                    ),
                    radius = radius,
                    center = Offset(54f, 54f),
                )
            }
            if (ring > 0f && ring < 1f) {
                val eased = FastOutSlowInEasing.transform(ring)
                drawCircle(
                    color = spaceTone,
                    radius = 22f + 32f * eased,
                    center = Offset(54f, 54f),
                    alpha = 0.45f * (1f - ring),
                    style = Stroke(width = 1.6f - 1.0f * eased),
                )
            }

            scale(click, click, pivot = Offset(54f, 54f)) {
                // Outer blue/indigo orbital crescent sliding in from left
                translate(left = -travel) {
                    rotate(spinOuter, pivot = Offset(54f, 54f)) {
                        drawArc(
                            color = outerAccent,
                            startAngle = 115f,
                            sweepAngle = 215f,
                            useCenter = false,
                            topLeft = Offset(30f, 30f),
                            size = Size(48f, 48f),
                            alpha = appear,
                            style = Stroke(width = 5.4f, cap = StrokeCap.Round),
                        )
                        drawArc(
                            color = outerSecondary.copy(alpha = 0.65f),
                            startAngle = -55f,
                            sweepAngle = 150f,
                            useCenter = false,
                            topLeft = Offset(34.5f, 34.5f),
                            size = Size(39f, 39f),
                            alpha = appear,
                            style = Stroke(width = 3.2f, cap = StrokeCap.Round),
                        )
                    }
                }

                // Inner crisp hollow portal arc sliding in from right and locking into orbit
                translate(left = travel) {
                    rotate(spinInner, pivot = Offset(54f, 54f)) {
                        val innerScale = 0.86f + 0.14f * innerSettle.coerceIn(0f, 1.15f)
                        scale(innerScale, innerScale, pivot = Offset(54f, 54f)) {
                            drawArc(
                                color = hollowTone,
                                startAngle = -145f,
                                sweepAngle = 285f,
                                useCenter = false,
                                topLeft = Offset(40f, 40f),
                                size = Size(28f, 28f),
                                alpha = appear,
                                style = Stroke(width = 4.0f, cap = StrokeCap.Round),
                            )
                        }
                    }
                }
            }
        }

        if (wordIn > 0f) {
            val top = center.y + 28f * u + WordRise.toPx() * (1f - wordIn)
            drawText(
                wordLayout,
                topLeft = Offset(center.x - wordLayout.size.width / 2f, top),
                alpha = wordIn,
            )
        }
    }
}
