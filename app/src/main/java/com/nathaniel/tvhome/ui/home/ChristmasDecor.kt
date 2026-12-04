package com.nathaniel.tvhome.ui.home

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Warm holiday palette taken from the Christmas design: cocoa glass with a thin gold ring. */
object Festive {
    val Cocoa = Color(0xFF3A2823).copy(alpha = 0.84f)
    val CocoaButton = Color(0xFF2C201D).copy(alpha = 0.86f)
    val Gold = Color(0xFFD8B46A)
    val GoldSoft = Color(0xFFD8B46A).copy(alpha = 0.55f)
    val Cream = Color(0xFFFFEBC8)

    internal val Red = Color(0xFFE53935)
    internal val RedDark = Color(0xFFB0191B)
    internal val Pine = listOf(Color(0xFF244F22), Color(0xFF32682C), Color(0xFF4A8A3E), Color(0xFF2B5C27))
    internal val BulbWarm = Color(0xFFFFD66B)
    internal val BulbRed = Color(0xFFFF4D4D)
}

/** False when the TV's "Remove animations" / animator-scale setting is off, so twinkles and snow hold still. */
@Composable
internal fun rememberFestiveMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}

/**
 * A pine garland wrapped around the dock: it climbs the left side, bends around the rounded top
 * corners, runs along the top edge and drapes back down the right side. Needles fan outwards from
 * the outline, and a string of fairy lights winds over and under the branch, twinkling slowly and
 * out of step like real bulbs.
 *
 * Give it the dock's exact bounds (e.g. `matchParentSize()`); it deliberately draws past them.
 */
@Composable
fun WrappedGarland(cornerRadius: Dp, modifier: Modifier = Modifier, drape: Float = 0.74f) {
    val motion = rememberFestiveMotion()
    val time by rememberInfiniteTransition(label = "garland").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(TWINKLE_PERIOD_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "twinkle",
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val r = cornerRadius.toPx().coerceAtMost(minOf(w, h) / 2f)
        val bottom = h * drape
        // Clockwise outline: up the left side, around both top corners, down the right side.
        val outline = Path().apply {
            moveTo(0f, bottom)
            lineTo(0f, r)
            arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false)
            lineTo(w - r, 0f)
            arcTo(Rect(w - 2 * r, 0f, w, 2 * r), 270f, 90f, false)
            lineTo(w, bottom)
        }
        val measure = PathMeasure().apply { setPath(outline, false) }
        val length = measure.length
        if (length <= 0f) return@Canvas

        val taperLength = 16.dp.toPx()
        fun taper(d: Float): Float {
            val e = (minOf(d, length - d) / taperLength).coerceIn(0f, 1f)
            return e * e * (3f - 2f * e)
        }
        // Outward normal for a clockwise outline in screen coordinates.
        fun normal(d: Float): Offset = measure.getTangent(d).let { Offset(it.y, -it.x) }

        // Branch core hugging the dock edge.
        drawPath(outline, Festive.Pine[0], style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))

        // Needles: a dark back layer, then brighter ones on top, mostly pointing outwards.
        val needle = 12.dp.toPx()
        val step = 1.6.dp.toPx()
        val count = (length / step).toInt()
        for (layer in 0..1) for (i in 0..count) {
            val d = i * step
            val p = measure.getPosition(d)
            val n = normal(d)
            val t = taper(d)
            val seed = ((i * 7919) % 97) / 97f
            val lean = if ((i + layer) % 2 == 0) 1f else -1f
            val color = if (layer == 0) Festive.Pine[0] else Festive.Pine[1 + (i * 3) % (Festive.Pine.size - 1)]
            // Outer needles stand tall; inner ones are short so the dock's apps stay clear.
            for ((side, scale) in listOf(1f to 1f, -1f to 0.45f)) {
                val angle = Math.toRadians((lean * (14f + seed * 44f)).toDouble())
                val dir = Offset(
                    (n.x * cos(angle) - n.y * sin(angle)).toFloat(),
                    (n.x * sin(angle) + n.y * cos(angle)).toFloat(),
                ) * side
                val len = needle * scale * (0.6f + 0.6f * seed) * (if (layer == 0) 1f else 0.85f) * (0.35f + 0.65f * t)
                drawLine(color, p, p + dir * len, strokeWidth = 1.1.dp.toPx(), cap = StrokeCap.Round)
            }
        }

        // Fairy lights winding around the branch: a gold wire weaving over and under it.
        val period = 34.dp.toPx()
        val amplitude = 4.5.dp.toPx()
        fun wireAt(d: Float): Offset = measure.getPosition(d) + normal(d) * (amplitude * sin(2 * PI * d / period).toFloat() * taper(d))
        val wire = Path().apply {
            var d = 0f
            moveTo(wireAt(0f).x, wireAt(0f).y)
            while (d < length) {
                d = (d + 2.dp.toPx()).coerceAtMost(length)
                val q = wireAt(d)
                lineTo(q.x, q.y)
            }
        }
        drawPath(wire, Festive.Gold.copy(alpha = 0.85f), style = Stroke(1.dp.toPx()))
        var index = 0
        var d = period / 4f
        while (d < length - taperLength / 2) {
            val c = wireAt(d)
            val color = if (index % 4 == 2) Festive.BulbRed else Festive.BulbWarm
            val phase = (index * 0.37f) % 1f
            val glow = if (motion) 0.55f + 0.45f * ((sin((time + phase) * 2f * PI).toFloat() + 1f) / 2f) else 1f
            drawCircle(
                Brush.radialGradient(listOf(color.copy(alpha = 0.55f * glow), Color.Transparent), center = c, radius = 7.dp.toPx()),
                radius = 7.dp.toPx(),
                center = c,
            )
            drawCircle(color.copy(alpha = 0.75f + 0.25f * glow), radius = 2.6.dp.toPx(), center = c)
            drawCircle(Color.White.copy(alpha = 0.7f * glow), radius = 1.dp.toPx(), center = c + Offset(-0.7.dp.toPx(), -0.7.dp.toPx()))
            d += period / 2f
            index++
        }
    }
}

private const val TWINKLE_PERIOD_MS = 2_800

/** Satin bow with two loops, a knot and two tails. */
@Composable
fun RedBow(modifier: Modifier = Modifier) {
    Canvas(modifier) { drawBow() }
}

private fun DrawScope.drawBow() {
    val w = size.width
    val h = size.height
    val ribbon = Brush.verticalGradient(listOf(Festive.Red, Festive.RedDark))
    val outline = Stroke(0.8.dp.toPx())
    // Tails first so the loops sit over them.
    for (side in listOf(-1f, 1f)) {
        val tail = Path().apply {
            moveTo(w * 0.5f, h * 0.5f)
            lineTo(w * (0.5f + side * 0.1f), h * 0.98f)
            lineTo(w * (0.5f + side * 0.2f), h * 0.86f)
            lineTo(w * (0.5f + side * 0.27f), h * 0.96f)
            lineTo(w * (0.5f + side * 0.1f), h * 0.5f)
            close()
        }
        drawPath(tail, ribbon)
        drawPath(tail, Festive.RedDark, style = outline)
        val loop = Path().apply {
            moveTo(w * 0.5f, h * 0.48f)
            cubicTo(w * (0.5f + side * 0.12f), h * 0.0f, w * (0.5f + side * 0.52f), h * 0.02f, w * (0.5f + side * 0.47f), h * 0.36f)
            cubicTo(w * (0.5f + side * 0.44f), h * 0.6f, w * (0.5f + side * 0.2f), h * 0.6f, w * 0.5f, h * 0.48f)
            close()
        }
        drawPath(loop, ribbon)
        drawPath(loop, Festive.RedDark, style = outline)
        // Inner fold gives the loop depth.
        drawLine(Festive.RedDark.copy(alpha = 0.7f), Offset(w * (0.5f + side * 0.1f), h * 0.42f), Offset(w * (0.5f + side * 0.34f), h * 0.22f), 1.dp.toPx(), StrokeCap.Round)
        // Satin highlight.
        drawLine(Color.White.copy(alpha = 0.35f), Offset(w * (0.5f + side * 0.2f), h * 0.12f), Offset(w * (0.5f + side * 0.36f), h * 0.1f), 1.2.dp.toPx(), StrokeCap.Round)
    }
    drawRoundRect(ribbon, Offset(w * 0.42f, h * 0.36f), Size(w * 0.16f, h * 0.24f), CornerRadius(w * 0.05f))
    drawRoundRect(Festive.RedDark, Offset(w * 0.42f, h * 0.36f), Size(w * 0.16f, h * 0.24f), CornerRadius(w * 0.05f), style = outline)
}

/** Slouched Santa hat with a fluffy brim and pom-pom, sized to sit on a round button. */
@Composable
fun SantaHat(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val body = Path().apply {
            moveTo(w * 0.1f, h * 0.74f)
            cubicTo(w * 0.12f, h * 0.22f, w * 0.42f, h * 0.02f, w * 0.66f, h * 0.06f)
            cubicTo(w * 0.84f, h * 0.09f, w * 0.92f, h * 0.26f, w * 0.9f, h * 0.46f)
            cubicTo(w * 0.8f, h * 0.36f, w * 0.72f, h * 0.36f, w * 0.7f, h * 0.44f)
            lineTo(w * 0.9f, h * 0.74f)
            close()
        }
        drawPath(body, Brush.verticalGradient(listOf(Festive.Red, Festive.RedDark), startY = 0f, endY = h * 0.75f))
        drawPath(body, Color.White.copy(alpha = 0.16f), style = Stroke(1.dp.toPx()))
        // Soft sheen along the crown.
        drawArc(Color.White.copy(alpha = 0.28f), 200f, 70f, false, Offset(w * 0.24f, h * 0.14f), Size(w * 0.5f, h * 0.6f), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
        val fur = Brush.verticalGradient(listOf(Color.White, Color(0xFFF1F2F5), Color(0xFFD9DCE2)), startY = h * 0.6f, endY = h * 0.92f)
        drawRoundRect(fur, Offset(w * 0.02f, h * 0.62f), Size(w * 0.96f, h * 0.3f), CornerRadius(h * 0.15f))
        val pom = Offset(w * 0.9f, h * 0.5f)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFDDE0E6)), center = pom - Offset(w * 0.03f, h * 0.03f), radius = w * 0.13f), radius = w * 0.11f, center = pom)
    }
}

/** Two spiky holly leaves and three berries, for the corner of the Now Playing button. */
@Composable
fun HollySprig(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, h * 0.55f)
        for ((angle, shade) in listOf(-35f to Color(0xFF2E7D32), 35f to Color(0xFF388E3C), 160f to Color(0xFF2E7D32))) {
            rotate(angle, pivot = center) { drawHollyLeaf(center, w * 0.5f, w * 0.22f, shade) }
        }
        for ((dx, dy) in listOf(-0.09f to 0.02f, 0.08f to 0.04f, 0f to -0.07f)) {
            val c = center + Offset(w * dx, h * dy)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFF5A5A), Color(0xFFC21818)), center = c, radius = w * 0.1f), radius = w * 0.1f, center = c)
            drawCircle(Color.White.copy(alpha = 0.6f), radius = w * 0.028f, center = c + Offset(-w * 0.03f, -w * 0.03f))
        }
    }
}

/** A holly leaf pointing up from [base]: scalloped edges with points, and a pale midrib. */
private fun DrawScope.drawHollyLeaf(base: Offset, length: Float, width: Float, color: Color) {
    val tip = base + Offset(0f, -length)
    val leaf = Path().apply {
        moveTo(base.x, base.y)
        val points = 3
        for (side in listOf(-1f, 1f)) {
            if (side > 0) moveTo(base.x, base.y)
            for (i in 1..points) {
                val f = i / (points + 1f)
                val bulge = sin(f * PI).toFloat()
                val prevY = base.y - length * ((i - 0.5f) / (points + 1f))
                quadraticTo(base.x + side * width * bulge * 0.6f, prevY, base.x + side * width * bulge, base.y - length * f)
            }
            lineTo(tip.x, tip.y)
        }
    }
    drawPath(leaf, color)
    drawLine(Color(0xFF9CCC65).copy(alpha = 0.8f), base, tip, strokeWidth = length * 0.05f, cap = StrokeCap.Round)
}

/** Reindeer antlers that sprout above the focused dock icon. [grow] runs 0→1 with focus. */
@Composable
fun ReindeerAntlers(grow: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (grow <= 0.01f) return@Canvas
        val w = size.width
        val h = size.height
        val brown = Color(0xFFB07A44).copy(alpha = grow)
        val stroke = 2.4.dp.toPx()
        for (side in listOf(-1f, 1f)) {
            val baseX = w * (0.5f + side * 0.2f)
            val main = Path().apply {
                moveTo(baseX, h)
                cubicTo(baseX + side * w * 0.02f, h * (1f - 0.5f * grow), baseX + side * w * 0.2f, h * (1f - 0.75f * grow), baseX + side * w * 0.3f, h * (1f - 0.95f * grow))
            }
            drawPath(main, brown, style = Stroke(stroke, cap = StrokeCap.Round))
            // Two tines branching inwards/upwards.
            val t1 = Offset(baseX + side * w * 0.06f, h * (1f - 0.45f * grow))
            drawLine(brown, t1, t1 + Offset(-side * w * 0.07f, -h * 0.3f * grow), stroke * 0.85f, StrokeCap.Round)
            val t2 = Offset(baseX + side * w * 0.17f, h * (1f - 0.7f * grow))
            drawLine(brown, t2, t2 + Offset(side * w * 0.01f, -h * 0.28f * grow), stroke * 0.8f, StrokeCap.Round)
        }
    }
}

/**
 * Slow, gentle snowfall drawn behind the interface, in three depths like real snow seen through a
 * window: tiny dim flakes far away, mid-sized flakes, and a few large, soft, out-of-focus flakes
 * close by. Each flake sways at its own pace on a faint breeze, and the snow builds up softly
 * over a few seconds instead of appearing all at once. Holds still when animations are off.
 */
@Composable
fun Snowfall(modifier: Modifier = Modifier) {
    if (!rememberFestiveMotion()) return
    val flakes = remember {
        List(FAR_FLAKES) { Flake(it, Depth.Far) } + List(MID_FLAKES) { Flake(1_000 + it, Depth.Mid) } + List(NEAR_FLAKES) { Flake(2_000 + it, Depth.Near) }
    }
    // A continuous clock in seconds, read only while drawing so the snow never recomposes Home.
    val clock by produceState(0f) {
        var start = 0L
        while (true) withFrameNanos { now ->
            if (start == 0L) start = now
            value = (now - start) / 1_000_000_000f
        }
    }
    Canvas(modifier) {
        val time = clock
        val buildUp = (time / SNOW_BUILD_UP_SECONDS).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val margin = 24.dp.toPx()
        val travel = size.height + margin * 2
        for (flake in flakes) {
            val fall = (time / flake.fallSeconds + flake.offset) % 1f
            val y = -margin + fall * travel
            val sway = flake.swayDp.dp.toPx() * sin(2f * PI.toFloat() * (time / flake.swaySeconds + flake.phase))
            val drift = flake.driftDpPerSecond.dp.toPx() * time
            val x = ((flake.x * size.width + drift + sway) % size.width + size.width) % size.width
            // Flakes fade in near the top and out near the bottom, so none pop in or out of view.
            val edge = minOf(fall / 0.08f, (1f - fall) / 0.08f).coerceIn(0f, 1f)
            val alpha = flake.alpha * edge * buildUp
            if (alpha <= 0.01f) continue
            val radius = flake.radiusDp.dp.toPx()
            val center = Offset(x, y)
            // Soft halo then a brighter core; near flakes are mostly halo, like out-of-focus snow.
            drawCircle(Color.White.copy(alpha = alpha * flake.halo), radius = radius * 2.2f, center = center)
            drawCircle(Color.White.copy(alpha = alpha * (1f - flake.halo * 0.5f)), radius = radius, center = center)
        }
    }
}

private enum class Depth { Far, Mid, Near }

private class Flake(seed: Int, depth: Depth) {
    private val rnd = java.util.Random(seed * 7_919L + depth.ordinal)
    private fun r() = rnd.nextFloat()
    private fun between(a: Float, b: Float) = a + (b - a) * r()

    val x = r()
    val offset = r()
    val phase = r()
    val fallSeconds: Float
    val swaySeconds: Float
    val swayDp: Float
    val driftDpPerSecond: Float
    val radiusDp: Float
    val alpha: Float
    val halo: Float

    init {
        when (depth) {
            Depth.Far -> { fallSeconds = between(70f, 95f); swaySeconds = between(9f, 14f); swayDp = between(3f, 7f); driftDpPerSecond = between(1f, 2.5f); radiusDp = between(0.6f, 1.1f); alpha = between(0.25f, 0.4f); halo = 0.25f }
            Depth.Mid -> { fallSeconds = between(45f, 60f); swaySeconds = between(7f, 11f); swayDp = between(8f, 14f); driftDpPerSecond = between(2f, 4f); radiusDp = between(1.3f, 2.1f); alpha = between(0.45f, 0.65f); halo = 0.3f }
            Depth.Near -> { fallSeconds = between(28f, 38f); swaySeconds = between(6f, 9f); swayDp = between(12f, 20f); driftDpPerSecond = between(3f, 6f); radiusDp = between(2.8f, 3.8f); alpha = between(0.2f, 0.3f); halo = 0.6f }
        }
    }
}

private const val FAR_FLAKES = 40
private const val MID_FLAKES = 24
private const val NEAR_FLAKES = 8
private const val SNOW_BUILD_UP_SECONDS = 4f
