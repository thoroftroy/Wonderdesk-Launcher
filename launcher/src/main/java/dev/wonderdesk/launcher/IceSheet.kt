package dev.wonderdesk.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * A frozen lake from below, as if you look into the ice at its cut edge: milky at the top where the frost is, clear and deep blue below,
 * with cracks that run through it like panes of light, layers from the nights it grew, and columns of flat white bubbles that froze in as
 * they rose. The picture of the ice is made once; each frame only clips it to how thick the ice is and adds what moves.
 */
class IceSheet(private val w: Int, private val h: Int) {
    private val rnd = Random(29)
    private val deepest = h * DEPTH
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shape = Path(); private val edge = Path(); private val box = RectF()
    private val steps = 48
    private val picture: Bitmap by lazy { paint() }
    private var t = 0f

    /** The bottom of the ice at [x]: long soft swells with a few sharper ribs, the same every frame. */
    fun under(x: Float, level: Float, ice: Float): Float = level + deepest * (.22f + .78f * ice) * swell(x / w)
    private fun swell(u: Float) = .83f + .065f * sin(u * 5.3f + .8f) + .045f * sin(u * 12.7f + 2.1f) + .022f * sin(u * 31f + 4f)

    // ---- what changes: bubbles that froze in while you watched, and cracks where you tapped
    private class Disc(var x: Float, var y: Float, val r: Float) { var age = 0f }
    private class Crack(val x: Float, val y: Float, val arms: List<FloatArray>) { var age = 0f }
    private val discs = ArrayList<Disc>()
    private val cracks = ArrayList<Crack>()
    private val glints = List(16) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), rnd.nextFloat() * 6.28f, .5f + rnd.nextFloat()) }
    private val needles = List(30) { floatArrayOf(rnd.nextFloat() * w, rnd.nextFloat(), rnd.nextFloat() * 6.28f, .4f + rnd.nextFloat() * .6f, rnd.nextFloat() * 6.28f) }

    fun freeze(x: Float, y: Float, r: Float) { if (discs.size >= 26) discs.removeAt(0); discs += Disc(x, y.coerceIn(h * .012f, deepest), r) }

    /** [y] from the top of the ice. Jagged arms run out from the spot, some with a side branch, and heal after a while. */
    fun crack(x: Float, y: Float) {
        val n = 6 + rnd.nextInt(3)
        cracks += Crack(x, y, List(n) { i ->
            var a = i * 6.2832f / n + (rnd.nextFloat() - .5f) * .7f; var px = 0f; var py = 0f; val far = w * (.05f + rnd.nextFloat() * .13f)
            val pts = FloatArray(12); for (k in 0 until 6) { pts[k * 2] = px; pts[k * 2 + 1] = py; a += (rnd.nextFloat() - .5f) * .8f; px += cos(a) * far / 5; py += sin(a) * far / 5 }; pts
        })
        if (cracks.size > 5) cracks.removeAt(0)
    }

    fun step(dt: Float) {
        t += dt
        for (d in discs) { d.age += dt; d.y = (d.y - h * .00035f * dt).coerceAtLeast(h * .01f) }
        discs.removeAll { it.age > 150f }
        for (c in cracks) c.age += dt
        cracks.removeAll { it.age > 16f }
        for (q in needles) { q[1] -= dt * .008f * q[3]; q[0] += sin(t * .3f + q[2]) * w * .006f * dt; if (q[1] < 0f) { q[1] = 1f; q[0] = rnd.nextFloat() * w } }
    }

    fun draw(c: Canvas, level: Float, ice: Float, night: Float) {
        val bright = 1f - night * .62f; val show = (ice * 4f).coerceAtMost(1f)
        fun white(a: Float) = Color.argb((a * bright * show * 255).toInt().coerceIn(0, 255), 236, 248, 255)
        shape.rewind(); edge.rewind(); shape.moveTo(0f, level)
        for (i in 0..steps) { val x = w * i / steps.toFloat(); val y = under(x, level, ice); if (i == 0) { edge.moveTo(x, y) } else edge.lineTo(x, y); shape.lineTo(x, y) }
        shape.lineTo(w.toFloat(), level); shape.close()

        // Ice crystals drifting in the water, catching the light as they turn.
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        for (q in needles) {
            val y = level + deepest * .6f + q[1] * (h * .95f - deepest); val turn = sin(t * .9f * q[3] + q[2]); val l = h * .0035f * q[3]
            val a = q[4] + t * .2f * q[3]; val dim = (1f - q[1]) * .75f + .1f
            p.color = white((.12f + .75f * abs(turn) * abs(turn) * abs(turn)) * dim); p.strokeWidth = h * .0007f
            for (k in 0..2) { val b = a + k * 1.0472f; val dx = cos(b) * l * (.35f + .65f * abs(turn)); val dy = sin(b) * l; c.drawLine(q[0] - dx, y - dy, q[0] + dx, y + dy, p) }
        }
        p.style = Paint.Style.FILL

        // Light that comes out under the ice and fades into the water.
        val low = level + deepest * (.22f + .78f * ice) * .8f; val glow = h * .11f
        p.color = Color.WHITE; p.shader = LinearGradient(0f, low - h * .02f, 0f, low + glow, white(.34f), Color.argb(0, 200, 232, 250), Shader.TileMode.CLAMP)
        c.drawRect(0f, low - h * .03f, w.toFloat(), low + glow, p); p.shader = null

        c.save(); c.clipPath(shape)
        // At night the whole picture darkens towards blue.
        val m = (bright * 255).toInt(); p.colorFilter = if (night > .02f) LightingColorFilter(Color.rgb((m * (1f - .25f * night)).toInt(), (m * (1f - .1f * night)).toInt(), m), 0) else null
        p.alpha = (show * 255).toInt(); box.set(0f, level, w.toFloat(), level + deepest * 1.02f); c.drawBitmap(picture, null, box, p); p.colorFilter = null
        for (d in discs) disc(c, d.x, level + d.y, d.r * 1.55f, (d.age / 2.5f).coerceAtMost(1f) * ((150f - d.age) / 12f).coerceIn(0f, 1f) * .8f * bright * show)
        for (k in cracks) {
            val grow = (k.age / .16f).coerceAtMost(1f); val a = ((16f - k.age) / 6f).coerceIn(0f, 1f)
            p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND
            for (arm in k.arms) for (i in 0 until 5) {
                if (i / 5f > grow) break
                val x0 = k.x + arm[i * 2]; val y0 = level + k.y + arm[i * 2 + 1]; val x1 = k.x + arm[i * 2 + 2]; val y1 = level + k.y + arm[i * 2 + 3]
                p.strokeWidth = h * .006f * (1f - i / 6f); p.color = white(.16f * a); c.drawLine(x0, y0, x1, y1, p)
                p.strokeWidth = h * .0014f * (1f - i / 7f); p.color = white(.95f * a); c.drawLine(x0, y0, x1, y1, p)
            }
            p.style = Paint.Style.FILL
            if (k.age < .35f) { p.color = white(.5f * (1f - k.age / .35f)); c.drawCircle(k.x, level + k.y, w * .05f * (.4f + k.age * 2f), p) }
        }
        // Glints inside the ice.
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        for (g in glints) { val s = sin(t * g[3] * .8f + g[2]); if (s < .55f) continue
            val a = (s - .55f) / .45f; val x = g[0] * w; val y = level + g[1] * deepest * .8f; val l = h * .004f * a
            p.strokeWidth = h * .0008f; p.color = white(a); c.drawLine(x - l, y, x + l, y, p); c.drawLine(x, y - l, x, y + l, p) }
        // The bottom edge from the inside: darker, so the ice has a thickness.
        p.color = Color.argb((60 * show).toInt(), 8, 40, 74); p.strokeWidth = h * .012f; c.drawPath(edge, p)
        c.restore()
        // And its bright rim, where the light leaves it.
        p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = h * .0052f; p.color = white(.20f); c.drawPath(edge, p)
        p.strokeWidth = h * .0014f; p.color = white(.9f); c.drawPath(edge, p)
        p.style = Paint.Style.FILL; p.alpha = 255
    }

    /** A bubble frozen flat: a white lens, brighter along its upper edge. */
    private fun disc(c: Canvas, x: Float, y: Float, r: Float, a: Float) {
        if (a <= .01f || r < 1f) return
        val ry = r * .3f; box.set(x - r, y - ry, x + r, y + ry)
        c.save(); c.translate(x, y); c.scale(1f, .3f)
        p.style = Paint.Style.FILL; p.color = Color.WHITE
        p.shader = RadialGradient(0f, r * .25f, r * 1.05f, intArrayOf(Color.argb((a * 120).toInt(), 226, 242, 252), Color.argb((a * 190).toInt(), 240, 249, 255), Color.argb((a * 235).toInt(), 255, 255, 255)), floatArrayOf(0f, .75f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, r, p); p.shader = null; c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = max(1f, r * .06f); p.color = Color.argb((a * 255).toInt().coerceIn(0, 255), 255, 255, 255); c.drawArc(box, 190f, 160f, false, p); p.style = Paint.Style.FILL
    }

    private fun paint(): Bitmap {
        val bh = deepest.toInt().coerceAtLeast(8); val b = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888); val c = Canvas(b); val hh = bh.toFloat(); val ww = w.toFloat()
        val q = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // The ice itself: white frost at the top, then blue that gets deeper and clearer.
        q.shader = LinearGradient(0f, 0f, 0f, hh, intArrayOf(0xF5F2FAFF.toInt(), 0xE0C4E4F6.toInt(), 0xC07DBCE2.toInt(), 0xA04A94C6.toInt(), 0x9A2F78AE.toInt()), floatArrayOf(0f, .12f, .38f, .75f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, ww, hh, q); q.shader = null
        // Clouds of tiny air bubbles, thick near the top.
        val fog = fog(96, 40); q.alpha = 255; c.drawBitmap(fog, null, RectF(0f, 0f, ww, hh), q)
        // Layers from the nights it froze.
        q.style = Paint.Style.STROKE
        for (k in 0 until 5) {
            val y0 = hh * (.2f + k * .15f + rnd.nextFloat() * .04f); val path = Path(); val ph = rnd.nextFloat() * 6f
            for (i in 0..30) { val x = ww * i / 30f; val y = y0 + hh * .025f * sin(i * .35f + ph) + hh * .012f * sin(i * .9f + ph); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            q.strokeWidth = hh * .035f; q.color = Color.argb(20, 255, 255, 255); c.drawPath(path, q); q.strokeWidth = max(1f, hh * .003f); q.color = Color.argb(70, 235, 248, 255); c.drawPath(path, q)
        }
        // Cracks: each is a broken pane standing in the ice, seen at an angle. One side is a bright line, the rest fades out. Most are deep
        // inside and faint; two or three are near and sharp.
        q.style = Paint.Style.FILL
        for (k in 0 until 8) {
            val near = if (k % 3 == 1) 1f else .28f + rnd.nextFloat() * .25f
            val side = if (rnd.nextBoolean()) 1f else -1f; var x = ww * ((k + .1f + rnd.nextFloat() * .8f) / 8f); var y = -2f
            val lean = (rnd.nextFloat() - .5f) * 1.7f; val long = hh * (.3f + rnd.nextFloat() * .65f); val pts = ArrayList<Pair<Float, Float>>(); pts += x to y
            while (y < long) { val dy = hh * (.09f + rnd.nextFloat() * .16f); y += dy; x += dy * lean + (rnd.nextFloat() - .5f) * hh * .08f; pts += x to y }
            val deep = ww * (.07f + rnd.nextFloat() * .13f)
            for (i in 0 until pts.size - 1) {
                val (x0, y0) = pts[i]; val (x1, y1) = pts[i + 1]; val s0 = deep * (1f - y0.coerceAtLeast(0f) / (long * 1.25f)); val s1 = deep * (1f - y1 / (long * 1.25f)).coerceAtLeast(.1f)
                val pane = Path().apply { moveTo(x0, y0); lineTo(x1, y1); lineTo(x1 + side * s1, y1 - s1 * .35f); lineTo(x0 + side * s0, y0 - s0 * .35f); close() }
                q.color = Color.WHITE; q.shader = LinearGradient(x0, 0f, x0 + side * s0, 0f, Color.argb(((120 - (i * 37 % 50)) * (.45f + .55f * near)).toInt(), 240, 250, 255), Color.argb(0, 220, 240, 255), Shader.TileMode.CLAMP); c.drawPath(pane, q)
            }
            q.shader = null; q.style = Paint.Style.STROKE; q.strokeCap = Paint.Cap.ROUND; q.strokeJoin = Paint.Join.ROUND
            val line = Path(); pts.forEachIndexed { i, (a, e) -> if (i == 0) line.moveTo(a, e) else line.lineTo(a, e) }
            q.color = Color.argb((50 * near).toInt(), 255, 255, 255); q.strokeWidth = max(2f, hh * .012f); c.drawPath(line, q); q.color = Color.argb((205 * near).toInt(), 255, 255, 255); q.strokeWidth = max(1f, hh * (.0018f + .002f * near)); c.drawPath(line, q)
            // a branch or two
            for (j in 1 until pts.size - 1) if (near == 1f && rnd.nextFloat() < .35f) { val (a, e) = pts[j]; val l = hh * (.06f + rnd.nextFloat() * .1f); val dir = -side
                q.strokeWidth = max(1f, hh * .003f); q.color = Color.argb(140, 255, 255, 255); c.drawLine(a, e, a + dir * l, e + l * .5f, q); c.drawLine(a + dir * l, e + l * .5f, a + dir * l * 1.5f, e + l * 1.1f, q) }
            q.style = Paint.Style.FILL
        }
        // Columns of bubbles, frozen one above the other: bigger towards the bottom.
        for (k in 0 until 11) {
            val x = ww * ((k + rnd.nextFloat()) / 11f); val n = 3 + rnd.nextInt(5); val r0 = ww * (.006f + rnd.nextFloat() * rnd.nextFloat() * .026f); var y = hh * (.72f + rnd.nextFloat() * .06f)
            for (i in 0 until n) { val r = r0 * (1f - i / (n + 1f)) * (.8f + rnd.nextFloat() * .4f); disc(c, x + (rnd.nextFloat() - .5f) * r0 * .5f, y, r, .85f - i * .06f); y -= r * .62f + hh * (.018f + rnd.nextFloat() * .035f); if (y < hh * .08f) break }
        }
        q.color = Color.WHITE
        repeat(150) { q.alpha = 60 + rnd.nextInt(150); c.drawCircle(rnd.nextFloat() * ww, hh * rnd.nextFloat() * rnd.nextFloat(), max(.7f, h * .0004f * (1f + rnd.nextFloat() * 2f)), q) }
        return b
    }

    /** Soft white patches, denser at the top. */
    private fun fog(n: Int, rows: Int): Bitmap {
        val waves = List(9) { floatArrayOf(1f + rnd.nextFloat() * 9f, 1f + rnd.nextFloat() * 6f, rnd.nextFloat() * 6.28f) }
        val px = IntArray(n * rows)
        for (y in 0 until rows) for (x in 0 until n) {
            val u = x / n.toFloat(); val v = y / rows.toFloat(); var s = 0f; for (k in waves) s += sin((u * k[0] + v * k[1] * .6f) * PI.toFloat() * 2f + k[2])
            val f = (s / 5f + .35f).coerceIn(0f, 1f) * (1f - v) * (1f - v * .6f)
            px[y * n + x] = Color.argb((f * 150).toInt().coerceIn(0, 255), 246, 252, 255)
        }
        return Bitmap.createBitmap(px, n, rows, Bitmap.Config.ARGB_8888)
    }

    companion object { /** How thick the ice gets, of the screen's height. */ const val DEPTH = .185f }
}
