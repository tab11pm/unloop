package com.tabek.mindfulpause.ui.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import com.tabek.mindfulpause.ui.theme.*
import kotlin.math.*
import kotlin.random.Random

private val EmberCore = Color(0xFFFFD2B8)
internal val Ember = Color(0xFFFF7C6B)
internal val EmberDeep = Color(0xFFC8386A)
private val Star = Color(0xFFC6C8FF)

/** One point per day of a year, as polar coordinates in a unit ring (0 = inner edge, 1 = outer). */
internal class YearDots(seed: Int) {
    class Dot(val angle: Float, val row: Int, val depth: Float, val size: Float)

    val all: List<Dot>

    init {
        val random = Random(seed)
        all = List(DAYS) { i ->
            val row = i % ROWS
            val turn = (i / ROWS + (row % 2) * .5f) / (DAYS / ROWS)
            Dot(turn * 2 * PI.toFloat(), row, (row + (random.nextFloat() - .5f) * .26f) / (ROWS - 1),
                1.4f + random.nextFloat() * .8f)
        }
    }

    /** [n] days spread evenly around the ring, taken from the outer rows. */
    fun around(n: Int): List<Dot> {
        val rows = List(2) { shift -> all.filter { it.row == ROWS - 1 - shift } }
        val taken = LinkedHashSet<Dot>()
        for (k in 0 until n.coerceAtMost(MAX_AROUND)) {
            // Jump around the circle so neighbours never leave one after another.
            val turn = ((k * 3) % n + .35f) / n * 2 * PI.toFloat()
            rows[k % 2].filterNot(taken::contains).minByOrNull { abs(it.angle - turn) }?.let(taken::add)
        }
        return taken.toList()
    }

    /** The [n] days closest to the bottom of the ring: the gap they fall out of. */
    fun bottom(n: Int): List<Dot> =
        all.sortedBy { abs(it.angle - PI.toFloat() / 2) }.take(n.coerceIn(0, DAYS))

    companion object {
        const val DAYS = 365
        const val ROWS = 5
        const val MAX_AROUND = 40
    }
}

/** Shared pace of both scenes: a day leaves every [step] ms and needs [flight] ms to arrive. */
internal class LossTiming(val count: Int, maxEmbers: Int, val hold: Float, maxStep: Float, val flight: Float, span: Float) {
    val embers = count.coerceIn(0, maxEmbers)
    val step = if (embers == 0) 0f else min(maxStep, span / embers)
    val end = hold + flight + embers * step

    fun progress(ember: Int, ms: Float) = ((ms - hold - ember * step) / flight).unit()

    /** The number to show when [done] of the embers have already counted. */
    fun shown(done: Int): Int = if (done >= embers) count else (count.toLong() * done / embers).toInt()
    fun departed(ms: Float) = if (step == 0f) 0 else (((ms - hold) / step).toInt() + 1).takeIf { ms >= hold }?.coerceAtMost(embers) ?: 0
    fun arrived(ms: Float) = departed(ms - flight)
}

private class EmberPainter {
    private val glow = Brush.radialGradient(listOf(Ember.copy(.62f), EmberDeep.copy(.22f), EmberDeep.copy(0f)), Offset.Zero, 1f)
    private val core = Brush.radialGradient(0f to EmberCore, .5f to Ember, 1f to EmberDeep, center = Offset(-.2f, -.3f), radius = 1.25f)

    /** [heat] 0 is still a cool star of the ring, 1 is a burning ember. */
    fun DrawScope.ember(at: Offset, radius: Float, heat: Float, alpha: Float) {
        if (alpha <= 0f || radius <= 0f) return
        translate(at.x, at.y) {
            scale(radius * 3f, radius * 3f, Offset.Zero) { drawCircle(glow, 1f, Offset.Zero, alpha * heat) }
            scale(radius, radius, Offset.Zero) { drawCircle(core, 1f, Offset.Zero, alpha * heat) }
            if (heat < 1f) drawCircle(Star, radius, Offset.Zero, alpha * (1f - heat))
        }
    }
}

private fun DrawScope.star(at: Offset, size: Float) {
    drawCircle(Iris.copy(.13f), size * 3.2f, at)
    drawCircle(Iris.copy(.34f), size * 1.9f, at)
    drawCircle(Star, size, at)
}

private fun YearDots.Dot.at(center: Offset, inner: Float, outer: Float) =
    center + Offset(cos(angle), sin(angle)) * (inner + (outer - inner) * depth)

/** The year around an app. One by one the lost days catch fire and spiral into its icon. */
@Composable
internal fun SwallowRing(art: AppArt, timing: LossTiming, time: () -> Float, modifier: Modifier) {
    val dots = remember { YearDots(3) }
    val lost = remember(timing.embers) { dots.around(timing.embers) }
    val coin = remember { CoinPainter() }
    Box(modifier) {
        // The still part never reads the clock, so its layer is drawn once.
        Canvas(Modifier.matchParentSize()) {
            val unit = size.minDimension / 260f
            val gone = lost.toHashSet()
            dots.all.forEach { if (it !in gone) star(it.at(center, 76f * unit, 116f * unit), it.size * unit) }
        }
        Spacer(Modifier.matchParentSize().drawWithCache {
            val unit = size.minDimension / 260f
            val painter = EmberPainter()
            val halo = Brush.radialGradient(
                0f to Ember.copy(.85f), .54f to Ember.copy(.85f), .7f to EmberDeep.copy(.42f), 1f to EmberDeep.copy(0f),
                center = Offset.Zero, radius = 100f * unit,
            )
            onDrawBehind {
                val ms = time()
                val eaten = timing.arrived(ms)
                val since = ms - timing.hold - timing.flight
                if (eaten > 0) {
                    val beat = if (eaten < timing.embers) (since % timing.step) / timing.step
                        else ((since - (timing.embers - 1) * timing.step) / 260f).unit()
                    translate(center.x, center.y) {
                        scale(1.16f - .16f * beat, Offset.Zero) { drawCircle(halo, 100f * unit, Offset.Zero, 1f - .4f * beat) }
                    }
                }
                lost.forEachIndexed { i, dot ->
                    val home = dot.at(center, 76f * unit, 116f * unit)
                    val p = timing.progress(i, ms)
                    if (p == 0f) return@forEachIndexed star(home, dot.size * unit)
                    drawCircle(Ember.copy(.6f * (p * 4).unit()), 3f * unit, home, style = Stroke(unit))
                    if (p >= 1f) return@forEachIndexed
                    val fly = ((p - .16f) / .84f).unit()
                    val u = fly * fly * (1.55f - .55f * fly)
                    val r0 = (home - center).getDistance()
                    val r = r0 - (r0 - 30f * unit) * u.pow(1.5f)
                    val a = dot.angle + 4.4f * u.pow(1.25f)
                    val lit = (p / .16f).smooth()
                    with(painter) {
                        ember(center + Offset(cos(a), sin(a)) * r, (2.2f + 4.4f * lit) * unit, lit, 1f)
                    }
                }
                translate(center.x, center.y) {
                    scale(1.75f * unit, Offset.Zero) { with(coin) { coin(art) } }
                }
            }
        })
    }
}

/** The whole year at once. Lost days drop out of the bottom and cool down below it. */
@Composable
internal fun FallingRing(timing: LossTiming, time: () -> Float, modifier: Modifier) {
    val dots = remember { YearDots(12) }
    val lost = remember(timing.count) { dots.bottom(timing.count) }
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            val (origin, unit) = ringPlace()
            val gone = lost.toHashSet()
            dots.all.forEach { if (it !in gone) star(it.at(origin, 126f * unit, 170f * unit), it.size * 1.05f * unit) }
        }
        Spacer(Modifier.matchParentSize().drawWithCache {
            val painter = EmberPainter()
            val rest = restingPlaces(timing.embers)
            val heat = Brush.radialGradient(listOf(EmberDeep.copy(.5f), EmberDeep.copy(.2f), EmberDeep.copy(0f)), Offset.Zero, 1f)
            onDrawBehind {
                val (origin, unit) = ringPlace()
                val ms = time()
                val floor = origin.y + 164f * unit
                val room = size.height - floor - 14f * unit
                translate(origin.x, floor + room * .5f) {
                    scale(190f * unit, max(room * .8f, 60f * unit), Offset.Zero) {
                        drawCircle(heat, 1f, Offset.Zero, ((ms - timing.hold) / (timing.end - timing.hold)).smooth())
                    }
                }
                lost.forEachIndexed { i, dot ->
                    val home = dot.at(origin, 126f * unit, 170f * unit)
                    // Beyond the drawn embers the remaining days simply go dark in step with them.
                    val ember = if (lost.size <= timing.embers) i else i * timing.embers / lost.size
                    val p = timing.progress(ember, ms)
                    if (p == 0f) star(home, dot.size * 1.05f * unit)
                }
                rest.forEachIndexed { i, place ->
                    val p = timing.progress(i, ms)
                    if (p == 0f) return@forEachIndexed
                    val home = lost[i * lost.size / rest.size].at(origin, 126f * unit, 170f * unit)
                    val end = Offset(origin.x + place.x * unit, floor + room * place.y)
                    val fall = ((p - .14f) / .86f).unit().let { it * it * (3f - 2f * it) }
                    val lit = (p / .14f).smooth()
                    val size = (5.2f - 1.5f * place.y) * (1f + .2f * (1f - fall))
                    with(painter) {
                        ember(home + (end - home) * fall, (2f + (size - 2f) * lit) * unit, lit, 1f - .45f * place.y * fall)
                    }
                }
            }
        })
    }
}

private fun DrawScope.ringPlace(): Pair<Offset, Float> {
    val unit = min(size.width / 350f, size.height / 500f)
    return Offset(size.width / 2, 174f * unit) to unit
}

/** x in ring units from the axis, y as a share of the space under the ring. The first falls farthest. */
private fun restingPlaces(n: Int): List<Offset> {
    val random = Random(12)
    val places = ArrayList<Offset>(n)
    for (k in 0 until n) {
        val y = (k + .5f) / n
        var best = Offset(0f, y)
        // Try a few spots and keep the first one that doesn't sit on another ember.
        for (attempt in 0 until 60) {
            best = Offset((random.nextFloat() * 2 - 1) * (13f + 78f * y), (y + (random.nextFloat() - .5f) * .06f).unit())
            if (places.all { (it.x - best.x).pow(2) + ((it.y - best.y) * 140f).pow(2) > 170f }) break
        }
        places += best
    }
    return places.sortedByDescending { it.y }
}

/** Share of a whole as lit points, starting from the top. */
@Composable
internal fun ShareRing(share: Float, modifier: Modifier) {
    val dots = remember { YearDots(6).all.filter { it.row < 3 } }
    Canvas(modifier) {
        val unit = size.minDimension / 104f
        dots.forEach { dot ->
            val turn = dot.angle / (2 * PI.toFloat())
            val angle = dot.angle - PI.toFloat() / 2
            val at = center + Offset(cos(angle), sin(angle)) * ((33f + 26f * dot.depth) * unit)
            if (turn < share) star(at, dot.size * .8f * unit) else drawCircle(Mist.copy(.34f), dot.size * .5f * unit, at)
        }
    }
}

/** The glass coin of an app at any size, for lists and cards. */
@Composable
internal fun AppCoin(art: AppArt, modifier: Modifier) {
    val painter = remember { CoinPainter() }
    Canvas(modifier) {
        translate(center.x, center.y) {
            scale(size.minDimension / 66f, Offset.Zero) { with(painter) { coin(art) } }
        }
    }
}
