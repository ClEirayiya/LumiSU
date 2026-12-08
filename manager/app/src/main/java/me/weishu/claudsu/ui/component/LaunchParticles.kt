package me.weishu.claudsu.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The cold-start sequence: the app icon in the middle, motes of light orbiting it, then everything
 * falls inward and the interface fades in behind them.
 *
 * Three things move on one clock, which is what keeps it from looking like three separate
 * animations:
 *
 *  - the icon scales up from 86 % and holds, then drifts a little larger while it fades;
 *  - the motes start on a ring around the icon and spiral inward, accelerating, each one drawing a
 *    short streak behind itself so the direction of travel is legible;
 *  - the opaque backdrop covering the interface fades out last, so what the user reads as "the
 *    particles vanish and the app appears" is really the last third of one timeline.
 *
 * It plays **once per process**. [shownThisProcess] is a plain file-level flag on purpose: an
 * activity recreation (rotation, theme switch, returning from another app while the process lives)
 * must not replay it, but a fresh launch must. Tap anywhere to skip.
 */
private var shownThisProcess = false

private const val DURATION_MS = 1700
private const val PARTICLE_COUNT = 150

private val CORE = listOf(
    Color(0xFFFF4BD8), // the magenta of the reference scene
    Color(0xFFB06BFF),
    Color(0xFF56D9FF),
    Color(0xFFFFFFFF),
)

private class Mote(
    val angle: Float,
    /** Multiple of the icon's half-size, so the ring hugs the icon on every screen. */
    val startRadius: Float,
    val radius: Float,
    val spin: Float,
    val alpha: Float,
    val color: Color,
)

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge0 == edge1) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** The app's own launcher icon, decoded once and scaled to a sane size. */
@Composable
private fun rememberAppIcon(): ImageBitmap? {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            context.packageManager.getApplicationIcon(context.packageName)
                .toBitmap(width = 192, height = 192)
                .asImageBitmap()
        }.getOrNull()
    }
}

/**
 * Draws the launch sequence and then removes itself.
 *
 * [onFinished] is optional; the component hides itself either way, so a caller that only wants the
 * effect can ignore it.
 */
@Composable
fun LaunchParticles(modifier: Modifier = Modifier, onFinished: () -> Unit = {}) {
    var visible by remember { mutableStateOf(!shownThisProcess) }
    if (!visible) return

    val progress = remember { Animatable(0f) }
    val icon = rememberAppIcon()
    val backdrop = MaterialTheme.colorScheme.background
    val motes = remember {
        val random = Random(System.nanoTime())
        List(PARTICLE_COUNT) {
            Mote(
                angle = random.nextFloat() * 2f * PI.toFloat(),
                startRadius = 1.15f + random.nextFloat() * 1.85f,
                radius = 0.9f + random.nextFloat() * 2.4f,
                spin = (random.nextFloat() - 0.5f) * 0.9f,
                alpha = 0.40f + random.nextFloat() * 0.60f,
                color = CORE[random.nextInt(CORE.size)],
            )
        }
    }

    fun finish() {
        if (visible) {
            shownThisProcess = true
            visible = false
            onFinished()
        }
    }

    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(DURATION_MS, easing = LinearEasing))
        finish()
    }

    val t = progress.value
    val glow = MaterialTheme.colorScheme.primary

    // Icon: in fast, hold, then a last breath as it leaves.
    val iconAlpha = smoothStep(0.02f, 0.26f, t) * (1f - smoothStep(0.74f, 0.96f, t))
    val iconScale = 0.86f + 0.14f * smoothStep(0.02f, 0.38f, t) + 0.08f * smoothStep(0.70f, 1f, t)

    // The backdrop is what actually hides the interface, so it leaves last and on its own curve.
    val backdropAlpha = 1f - smoothStep(0.70f, 0.99f, t)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backdrop.copy(alpha = backdropAlpha))
            .pointerInput(Unit) { detectTapGestures { finish() } },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val short = minOf(size.width, size.height)
            val center = Offset(size.width / 2f, size.height / 2f)
            // The ring is measured against the icon, not the screen: a fixed fraction of the
            // screen would leave the motes stranded far out on a tablet and crowding the icon on
            // a small phone.
            val iconHalf = 52.dp.toPx()

            // A soft halo under the icon: without it the icon sits on a flat rectangle and the
            // motes read as unrelated confetti.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = 0.18f * iconAlpha), Color.Transparent),
                    center = center,
                    radius = iconHalf * 3.2f,
                ),
                radius = iconHalf * 3.2f,
                center = center,
            )

            // Converging: slow at first, then a fall. Ends just behind the icon.
            val fall = smoothStep(0.12f, 0.94f, t).let { it * it }
            val fade = 1f - smoothStep(0.55f, 0.95f, t)

            for (mote in motes) {
                val angle = mote.angle + mote.spin * t
                val from = iconHalf * mote.startRadius
                val to = iconHalf * 0.22f
                val distance = from + (to - from) * fall
                val streak = iconHalf * 0.42f * fall
                val alpha = (mote.alpha * fade).coerceIn(0f, 1f)
                if (alpha <= 0.01f) continue

                val dx = cos(angle)
                val dy = sin(angle)
                val head = Offset(center.x + dx * distance, center.y + dy * distance)
                val tail = Offset(center.x + dx * (distance + streak), center.y + dy * (distance + streak))
                val radius = mote.radius * (short / 420f).coerceAtLeast(0.6f)

                // Streak first, then the head, so the head stays crisp on top.
                drawLine(
                    color = mote.color.copy(alpha = alpha * 0.35f),
                    start = tail,
                    end = head,
                    strokeWidth = radius * 0.9f,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = mote.color.copy(alpha = alpha * 0.16f),
                    radius = radius * 3.2f,
                    center = head,
                )
                drawCircle(color = mote.color.copy(alpha = alpha), radius = radius, center = head)
            }
        }

        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier
                    .size(104.dp)
                    .scale(iconScale)
                    .alpha(iconAlpha),
            )
        }
    }
}
