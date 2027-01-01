package dev.wonderdesk.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * What is above you in Aqua when it rains or freezes, seen from below like everything else in that scene: a ceiling that starts over your
 * head at the top of the screen and runs away into the distance until the water swallows it.
 *
 * In rain it is the water's surface under a grey sky, with the rings of the drops spreading over it. In the cold it is a sheet of ice with
 * plates, cracks and frost in it and the light coming through; snow lands on it and slowly covers it. Nothing is laid over the picture:
 * sizes, speeds and rings all follow the same perspective.
 *
 * The ice is painted once, away from the screen, and fades in when it is ready ([now]: wait for it, for still pictures).
 */
class Overhead(private val w: Int, private val h: Int, private val now: Boolean) {
    private val rnd = Random(41)
    /** How far down the screen the ceiling reaches. */
    private val reach = h * .47f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val add = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD) }
    private val src = Rect(); private val dst = RectF(); private var t = 0f
    private var ice = 0f; private var rain = 0f; private var pile = 0f

    /** The size of things at [y] on the screen: 1 right above you, small in the distance. */
    private fun scale(y: Float) = 1f - FAR * (y / reach).coerceIn(0f, 1f)
    /** How flat a circle lying in the ceiling looks there. */
    private fun tilt(y: Float) = .26f + .30f * scale(y)

    /** Where something rising at [x] meets the ceiling: what is close ([near] 1, large bubbles) high up, what is far lower down. */
    fun meets(x: Float, near: Float): Float = reach * (.66f - .56f * near.coerceIn(0f, 1f)) + h * .006f * sin(x / w * 9f + near * 20f) + h * .003f * sin(x / w * 23f + near * 7f)

    // ---- rings and snowflakes: both live on the ceiling
    private class Ring(val x: Float, val y: Float, val size: Float, val life: Float) { var age = 0f }
    private val rings = ArrayList<Ring>()
    private class Flake(val x: Float, val y: Float, val size: Float, val turn: Float) { var age = 0f }
    private val flakes = ArrayList<Flake>()
    private class Disc(val x: Float, val y: Float, val r: Float) { var age = 0f }
    private val discs = ArrayList<Disc>()
    private class Crack(val x: Float, val y: Float, val arms: List<FloatArray>) { var age = 0f }
    private val cracks = ArrayList<Crack>()
    private var nextRing = 0f; private var nextFlake = 0f

    private val ringSprite by lazy { makeRing(256) }
    private val flakeSprite by lazy { makeFlake(128) }
    private val dot by lazy { glowSprite(64, 0xFFFFFFFF.toInt(), 0x66FFFFFF, 0x00FFFFFF) }
    private val glow by lazy { glowSprite(128, 0xFFFFFFFF.toInt(), 0x66FFFFFF, 0x18FFFFFF, 0x00FFFFFF) }

    /** Something broke the surface from below (a bubble) or above (a drop). */
    fun ring(x: Float, y: Float, strength: Float = 1f) { if (rings.size < 34) rings += Ring(x, y, (.10f + rnd.nextFloat() * .13f) * strength, 2.1f + rnd.nextFloat() * 1.1f) }
    fun freeze(x: Float, y: Float, r: Float) { if (discs.size >= 30) discs.removeAt(0); discs += Disc(x, y, r) }

    /** A tap on the ice cracks it, in perspective. Returns whether there was ice. */
    fun tap(x: Float, y: Float): Boolean {
        if (ice < .3f || y > reach * .86f) return false
        val n = 6 + rnd.nextInt(3); val s = scale(y)
        cracks += Crack(x, y, List(n) { i ->
            var a = i * 6.2832f / n + (rnd.nextFloat() - .5f) * .7f; var px = 0f; var py = 0f; val far = w * s * (.08f + rnd.nextFloat() * .20f)
            FloatArray(14).also { q -> for (k in 0 until 7) { q[k * 2] = px; q[k * 2 + 1] = py * tilt(y) * 1.5f; a += (rnd.nextFloat() - .5f) * .8f; px += cos(a) * far / 6; py += sin(a) * far / 6 } }
        })
        if (cracks.size > 6) cracks.removeAt(0)
        return true
    }

    /** [ice], [pile] (snow lying), [rain] and [snow] (falling now) from 0 to 1. */
    fun step(dt: Float, ice: Float, pile: Float, rain: Float, snow: Float, calm: Boolean) {
        t += dt; this.ice = ice; this.pile = pile; this.rain = rain
        if (ice > .01f) pictures()
        // Rain: each drop a ring of its own, spread over the seconds. Few enough to follow one with your eyes.
        if (rain > .02f && ice < .5f) { nextRing -= dt; if (nextRing <= 0f) { nextRing = (.34f - .22f * rain) * (.5f + rnd.nextFloat()) * (if (calm) 2f else 1f); val v = .04f + .74f * sqrt(rnd.nextFloat()); ring(rnd.nextFloat() * w, reach * v) } }
        for (q in rings) q.age += dt / q.life
        rings.removeAll { it.age >= 1f }
        if (snow > .02f && ice > .3f) { nextFlake -= dt; if (nextFlake <= 0f) { nextFlake = (.20f - .13f * snow) * (.5f + rnd.nextFloat()) * (if (calm) 2f else 1f); val v = .02f + .72f * rnd.nextFloat()
            flakes += Flake(rnd.nextFloat() * w, reach * v, w * (.014f + rnd.nextFloat() * .017f) * scale(reach * v), rnd.nextFloat() * 60f) } }
        for (f in flakes) f.age += dt
        flakes.removeAll { it.age > 9f }
        for (d in discs) d.age += dt
        discs.removeAll { it.age > 150f }
        for (c in cracks) c.age += dt
        cracks.removeAll { it.age > 18f }
        if (ready && show < 1f) show = if (now) 1f else (show + dt / .8f).coerceAtMost(1f)
    }

    // ---- pictures made once
    @Volatile private var ready = false; @Volatile private var asked = false
    private var show = 0f
    private var sheet: Bitmap? = null; private var cover: Bitmap? = null; private var ferns: Bitmap? = null
    private fun pictures() {
        if (asked) return
        asked = true
        val make = { val a = paintIce(); val b = paintCover(); val c = paintFerns(); sheet = a; cover = b; ferns = c; ready = true }
        if (now) { make(); show = 1f } else Thread(make).apply { isDaemon = true; priority = Thread.MIN_PRIORITY; name = "wonderdesk-ice" }.start()
    }

    /** [light] is the colour and strength of the daylight or moonlight that comes through, [night] 0 to 1, [sunX] where it stands. */
    fun draw(c: Canvas, light: Int, night: Float, sunX: Float, flash: Float) {
        val bright = 1f - night * .72f
        if (rain > .01f) drawSurface(c, bright, flash)
        val s = sheet
        if (ice > .01f && s != null) {
            val a = (ice * 2.2f).coerceAtMost(1f) * show
            // The ice takes the colour of the hour: rose at dawn, steel blue at night.
            val d = blend(blend(0xFFFFFFFF.toInt(), light, .45f), 0xFF2E4F78.toInt(), night * .86f)
            p.colorFilter = LightingColorFilter(d and 0xFFFFFF, 0); p.alpha = (a * 255).toInt(); dst.set(0f, 0f, w.toFloat(), reach); c.drawBitmap(s, null, dst, p)
            // The sun or the moon behind it, scattered by the frost.
            src.set(0, 0, glow.width, glow.height); val r = w * (.62f - .2f * night)
            add.colorFilter = LightingColorFilter(light and 0xFFFFFF, 0); add.alpha = (a * (1f - .6f * pile) * (150 - 70 * night)).toInt().coerceIn(0, 255)
            dst.set(sunX - r, -r * .62f, sunX + r, r * .74f); c.drawBitmap(glow, src, dst, add)
            // A clear freezing night: northern lights on the other side.
            if (night > .4f && pile < .5f) for (i in 0..2) {
                val x = w * (.18f + .32f * i) + sin(t * .11f + i * 2f) * w * .16f; val rx = w * (.34f + .08f * sin(t * .17f + i)); val g = (night - .4f) / .6f * (1f - pile * 2f)
                add.colorFilter = LightingColorFilter(if (i == 1) 0x6A5CFF else 0x2CF0A8, 0); add.alpha = (a * g * (62 + 34 * sin(t * .4f + i * 1.7f))).toInt().coerceIn(0, 255)
                dst.set(x - rx, reach * .02f, x + rx, reach * .86f); c.drawBitmap(glow, src, dst, add)
            }
            if (pile > .01f) { val k = cover!!; p.alpha = (a * (pile * 1.5f).coerceAtMost(1f) * 235).toInt(); dst.set(0f, 0f, w.toFloat(), reach); c.drawBitmap(k, null, dst, p) }
            drawOnIce(c, a * bright, p.colorFilter); p.colorFilter = null; p.alpha = 255
        }
        if (rings.isNotEmpty()) drawRings(c, bright * (1f - ice).coerceAtLeast(0f))
    }

    /** Frost that grows in from the corners of the glass you are looking through. Goes over everything else. */
    fun drawFerns(c: Canvas, night: Float) {
        val f = ferns ?: return; if (ice < .2f) return
        p.colorFilter = null; p.alpha = (((ice - .2f) / .5f).coerceAtMost(1f) * show * (1f - night * .5f) * 215).toInt().coerceIn(0, 255)
        dst.set(0f, h - f.height.toFloat(), w.toFloat(), h.toFloat()); c.drawBitmap(f, null, dst, p); p.alpha = 255
    }

    // ---- rain
    private val swell by lazy { val n = 256; val k = (2 * PI / n).toFloat(); val px = IntArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val f = (sin(k * (2 * x + y)) + sin(k * (-x + 3 * y) + 1.3f) + sin(k * (3 * x - 2 * y) + 4f) + .6f * sin(k * (-5 * x - 3 * y) + 2f) + .5f * sin(k * (6 * x + 5 * y) + .4f)) / 4.1f
            val v = (f * .5f + .5f).coerceIn(0f, 1f); px[y * n + x] = ((v * v * v * 255f).toInt() shl 24) or 0xFFFFFF }
        Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888) }
    private val waves by lazy { List(2) { BitmapShader(swell, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) } }
    private val mat = Matrix(); private val nine = FloatArray(9)
    private val sea = Paint(Paint.FILTER_BITMAP_FLAG)
    private var skyGlow: LinearGradient? = null

    /** The underside of open water: grey daylight on a slow swell. */
    private fun drawSurface(c: Canvas, bright: Float, flash: Float) {
        val a = rain * (1f - ice).coerceAtLeast(0f); if (a < .01f) return
        val g = skyGlow ?: LinearGradient(0f, 0f, 0f, reach, intArrayOf(0xC8DCE8E6.toInt(), 0x66BFD2D2, 0x00B0C8C8), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP).also { skyGlow = it }
        p.colorFilter = null; p.color = Color.WHITE; p.shader = g; p.alpha = (a * bright * 150).toInt(); c.drawRect(0f, 0f, w.toFloat(), reach, p); p.shader = null
        for (i in 0..1) {
            val n = 256f; val k = n * (if (i == 0) .85f else 1.5f); val k2 = k * 1.9f
            val ox = (t * n * (if (i == 0) .010f else -.014f)) % n; val oy = (t * n * (if (i == 0) .022f else .016f)) % n; val d = reach / FAR
            nine[0] = w / k; nine[1] = w * .5f / k2; nine[2] = -w * ox / k - w * .5f * oy / k2; nine[3] = 0f; nine[4] = d / k2; nine[5] = -d * (oy / k2 + 1f); nine[6] = 0f; nine[7] = 1f / k2; nine[8] = -oy / k2
            mat.setValues(nine); val sh = waves[i]; sh.setLocalMatrix(mat); sea.shader = sh
            sea.colorFilter = LightingColorFilter(if (i == 0) 0xF2FFFF else 0x0E2C34, 0)
            var top = 0f; val bands = 30
            for (b in 0 until bands) { val bottom = kotlin.math.round(reach * (b + 1) / bands); val f = (b + .5f) / bands
                sea.alpha = (a * (if (i == 0) (120f + 90f * flash) * bright else 120f) * (1f - f) * (1f - f * f)).toInt().coerceIn(0, 255); c.drawRect(0f, top, w.toFloat(), bottom, sea); top = bottom }
        }
        if (flash > .01f) { add.colorFilter = LightingColorFilter(0xC8D2FF, 0); add.alpha = (flash * flash * 210).toInt(); src.set(0, 0, glow.width, glow.height); dst.set(-w * .3f, -reach * .9f, w * 1.3f, reach * 1.25f); c.drawBitmap(glow, src, dst, add) }
    }

    private fun drawRings(c: Canvas, bright: Float) {
        if (bright <= .01f) return
        src.set(0, 0, ringSprite.width, ringSprite.height); p.colorFilter = null
        for (q in rings) {
            val s = scale(q.y); val out = 1f - (1f - q.age) * (1f - q.age); val rx = w * q.size * s * (.08f + 1.5f * out); val ry = rx * tilt(q.y)
            val a = (1f - q.age) * (1f - q.age) * (q.age * 9f).coerceAtMost(1f) * (.35f + .65f * s)
            p.alpha = (a * (.35f + .65f * bright) * 380).toInt().coerceIn(0, 255); dst.set(q.x - rx, q.y - ry, q.x + rx, q.y + ry); c.drawBitmap(ringSprite, src, dst, p)
            // the dimple of the drop itself, gone in a moment
            if (q.age < .12f) { val k = 1f - q.age / .12f; val r = w * .016f * s; p.alpha = (k * bright * 220).toInt(); dst.set(q.x - r, q.y - r * .6f, q.x + r, q.y + r * .6f); c.drawBitmap(dot, null, dst, p) }
        }
        p.alpha = 255
    }

    /** A wave crest with a fainter one inside it; the trough between them is darker than the water. */
    private fun makeRing(n: Int): Bitmap {
        val px = IntArray(n * n); val m = n / 2f
        for (y in 0 until n) for (x in 0 until n) {
            val dx = (x + .5f - m) / m; val dy = (y + .5f - m) / m; val d = sqrt(dx * dx + dy * dy); if (d > 1f) continue
            fun hump(at: Float, wide: Float) = exp(-((d - at) / wide) * ((d - at) / wide))
            // The far side of the ring catches more light.
            val lit = .7f - .3f * dy
            val crest = (hump(.88f, .035f) + .5f * hump(.66f, .045f) + .22f * hump(.44f, .05f)) * lit; val dip = .5f * hump(.78f, .05f) + .28f * hump(.55f, .05f)
            px[y * n + x] = if (crest >= dip) Color.argb(((crest - dip) * 235).toInt().coerceIn(0, 255), 240, 252, 255) else Color.argb(((dip - crest) * 150).toInt().coerceIn(0, 255), 6, 32, 42)
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    // ---- ice
    private fun drawOnIce(c: Canvas, a: Float, tint: android.graphics.ColorFilter?) {
        for (d in discs) { val s = (d.age / 2.5f).coerceAtMost(1f) * ((150f - d.age) / 12f).coerceIn(0f, 1f); disc(c, p, d.x, d.y, d.r * 1.7f, tilt(d.y), s * .85f * a) }
        // Snow: out of focus high above, sharp when it touches the ice, then part of the cover.
        for (f in flakes) {
            val down = (f.age / 1.5f).coerceAtMost(1f); val k = 1f - down; val stay = (1f - (f.age - 5f) / 4f).coerceIn(0f, 1f)
            val ty = .45f + .4f * tilt(f.y)
            if (k > 0f) { val r = f.size * (1.1f + 2.6f * k); p.colorFilter = tint; p.alpha = (a * (1f - k) * (1f - down * down) * 230).toInt().coerceIn(0, 255); dst.set(f.x - r, f.y - r * ty - k * h * .012f, f.x + r, f.y + r * ty - k * h * .012f); c.drawBitmap(dot, null, dst, p) }
            p.colorFilter = null; p.alpha = (a * down * down * down * stay * 240).toInt().coerceIn(0, 255)
            c.save(); c.translate(f.x, f.y - k * h * .012f); c.scale(1f, ty); c.rotate(f.turn + k * 40f); dst.set(-f.size, -f.size, f.size, f.size); c.drawBitmap(flakeSprite, null, dst, p); c.restore()
        }
        for (k in cracks) {
            val grow = (k.age / .2f).coerceAtMost(1f) * 6f; val b = ((18f - k.age) / 7f).coerceIn(0f, 1f) * a; val s = scale(k.y)
            p.colorFilter = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            for (pass in 0..1) for (arm in k.arms) {
                path.rewind(); path.moveTo(k.x, k.y)
                for (i in 1..6) { if (i > grow + 1f) break; path.lineTo(k.x + arm[i * 2], k.y + arm[i * 2 + 1]) }
                p.strokeWidth = h * s * (if (pass == 0) .0065f else .0013f); p.color = Color.argb(((if (pass == 0) .20f else .95f) * b * 255).toInt().coerceIn(0, 255), 240, 250, 255); c.drawPath(path, p)
            }
            p.style = Paint.Style.FILL
            if (k.age < .35f) { val q = 1f - k.age / .35f; val r = w * .09f * s * (1.4f - q * .8f); p.alpha = (q * a * 200).toInt().coerceIn(0, 255); dst.set(k.x - r, k.y - r * .6f, k.x + r, k.y + r * .6f); c.drawBitmap(dot, null, dst, p) }
        }
    }
    private val path = Path()

    /** A bubble frozen flat into the ice: milky, with a bright rim. */
    private fun disc(c: Canvas, q: Paint, x: Float, y: Float, r: Float, flat: Float, a: Float) {
        if (a <= .01f || r < .8f) return
        c.save(); c.translate(x, y); c.scale(1f, flat)
        q.style = Paint.Style.FILL; q.color = Color.WHITE
        q.shader = RadialGradient(0f, r * .2f, r * 1.05f, intArrayOf(Color.argb((a * 105).toInt().coerceIn(0, 255), 214, 238, 248), Color.argb((a * 165).toInt().coerceIn(0, 255), 234, 247, 253), Color.argb((a * 240).toInt().coerceIn(0, 255), 255, 255, 255)), floatArrayOf(0f, .78f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(0f, 0f, r, q); q.shader = null; c.restore()
    }

    private val noise by lazy { noiseTile(256, 77L, 5) }
    private fun at(x: Float, y: Float): Float {
        val fx = floor(x); val fy = floor(y); val u = x - fx; val v = y - fy; val x0 = fx.toInt() and 255; val y0 = fy.toInt() and 255; val x1 = (x0 + 1) and 255; val y1 = (y0 + 1) and 255
        val a = noise[y0 * 256 + x0]; val b = noise[y0 * 256 + x1]; val c = noise[y1 * 256 + x0]; val d = noise[y1 * 256 + x1]
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
    }
    private fun soft(a: Float, b: Float, x: Float): Float { val k = ((x - a) / (b - a)).coerceIn(0f, 1f); return k * k * (3 - 2 * k) }

    /** The sheet of ice in perspective, pixel by pixel: plates with cracks between them, hairlines inside, patches of frost, clear dark ice. */
    private fun paintIce(): Bitmap {
        val bh = reach.toInt().coerceAtLeast(8); val px = IntArray(w * bh); noise
        val along = reach / FAR / w * 1.55f
        IntStream.range(0, bh).parallel().forEach { y ->
            val v = y / bh.toFloat(); val s = 1f - FAR * v; val z = 1f / s; val dot = CELLS / (w * s)
            for (x in 0 until w) {
                var a = (x / w.toFloat() - .5f) * z * CELLS + 40f; var b = z * along * CELLS + 7f
                val cloud = at(a * 27f, b * 27f + 31f); val fine = at(a * 88f + 9f, b * 88f)
                val a0 = a; a += (at(a * 38f + 90f, b * 38f) - .5f) * .8f; b += (at(a0 * 38f, b * 38f + 140f) - .5f) * .8f
                // the two nearest plates
                val ia = floor(a).toInt(); val ib = floor(b).toInt(); var f1 = 9f; var f2 = 9f; var id = 0
                for (j in -1..1) for (i in -1..1) {
                    val hx = ia + i; val hy = ib + j; var n = hx * 374761393 + hy * 668265263; n = (n xor (n ushr 13)) * 1274126177; n = n xor (n ushr 16)
                    val dx = hx + (n and 1023) / 1023f - a; val dy = hy + (n ushr 10 and 1023) / 1023f - b; val d = dx * dx + dy * dy
                    if (d < f1) { f2 = f1; f1 = d; id = n } else if (d < f2) f2 = d
                }
                val e = sqrt(f2) - sqrt(f1)
                val wide = max(.010f + .05f * (fine - .35f).coerceAtLeast(0f) * cloud, dot * 1.3f)
                val line = (1f - soft(wide * .35f, wide * 1.5f, e)) * (.55f + .45f * soft(.3f, .6f, cloud))
                val halo = exp(-e * 8f) * (.16f + .42f * fine)
                val r1 = 1f - abs(2f * at(a * 56f + 50f, b * 56f + 60f) - 1f); val hair = soft(1f - max(.035f, dot * 3.2f), 1f, r1) * .34f * s
                val frost = soft(.40f, .72f, cloud * .62f + fine * .38f)
                val plate = ((id ushr 20 and 255) / 255f - .5f) * .16f
                val l = (.16f + .52f * frost + plate + halo + hair + .16f * (fine - .5f)).coerceIn(0f, 1f)
                var c = if (l < .35f) blend(0xFF10506F.toInt(), 0xFF3E97B6.toInt(), l / .35f) else if (l < .7f) blend(0xFF3E97B6.toInt(), 0xFFAEDFEC.toInt(), (l - .35f) / .35f) else blend(0xFFAEDFEC.toInt(), 0xFFF6FDFF.toInt(), (l - .7f) / .3f)
                c = blend(c, 0xFFFFFFFF.toInt(), line * .88f)
                val al = .95f * (1f - soft(.50f, 1f, v + (cloud - .5f) * .16f))
                px[y * w + x] = (c and 0xFFFFFF) or ((al * 255).toInt() shl 24)
            }
        }
        val out = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, bh) }
        // Gas that froze in on its way up: swarms of flat white discs.
        val c = Canvas(out); val q = Paint(Paint.ANTI_ALIAS_FLAG); val dice = Random(8)
        repeat(9) { val cy = bh * (.05f + .6f * dice.nextFloat()); val cx = w * dice.nextFloat(); val s = scale(cy)
            repeat(5 + dice.nextInt(8)) { val x = cx + w * s * .17f * (dice.nextFloat() - .5f) * 2f; val y = cy + w * s * .10f * (dice.nextFloat() - .5f) * 2f
                val r = w * scale(y) * (.005f + .022f * dice.nextFloat() * dice.nextFloat()); disc(c, q, x, y, r, tilt(y), .5f + .4f * dice.nextFloat()) } }
        return out
    }

    /** Snow lying on the ice, from below: soft pale drifts that hold the light back, thin between them. */
    private fun paintCover(): Bitmap {
        val bw = w / 2; val bh = (reach / 2).toInt().coerceAtLeast(8); val px = IntArray(bw * bh); val along = reach / FAR / w * 1.55f
        IntStream.range(0, bh).parallel().forEach { y ->
            val v = y / bh.toFloat(); val z = 1f / (1f - FAR * v)
            for (x in 0 until bw) {
                val a = (x / bw.toFloat() - .5f) * z * CELLS + 11f; val b = z * along * CELLS + 3f
                val big = at(a * 25f, b * 25f); val mid = at(a * 60f + 70f, b * 60f + 20f); val n = big * .68f + mid * .32f; val deep = soft(.36f, .60f, n)
                val rim = soft(.34f, .42f, n) * (1f - soft(.42f, .56f, n))
                val c = blend(blend(0xFFB9CDE2.toInt(), 0xFFE9F1F9.toInt(), at(a * 90f, b * 90f + 50f)), 0xFFFFFFFF.toInt(), rim * .7f)
                px[y * bw + x] = (c and 0xFFFFFF) or (((.22f + .74f * deep) * (1f - soft(.55f, 1f, v + (big - .5f) * .14f)) * 255).toInt() shl 24)
            }
        }
        return Bitmap.createBitmap(px, bw, bh, Bitmap.Config.ARGB_8888)
    }

    /** Frost on the lower corners: a breath of white with crystals of every size growing in it, thickest at the very edge, no two alike. */
    private fun paintFerns(): Bitmap {
        val bh = (h * .30f).toInt(); val b = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888); val c = Canvas(b); val dice = Random(23)
        val q = Paint(Paint.ANTI_ALIAS_FLAG)
        for (side in 0..1) { val x = if (side == 0) 0f else w.toFloat(); q.shader = RadialGradient(x, bh * 1.05f, w * .56f, intArrayOf(0xA0EAF7FF.toInt(), 0x40DDF1FC, 0x00D8EEFA), floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w.toFloat(), bh.toFloat(), q) }
        q.shader = null; q.style = Paint.Style.STROKE; q.strokeCap = Paint.Cap.ROUND
        fun grow(x0: Float, y0: Float, a0: Float, long: Float, level: Int, strong: Float) {
            var x = x0; var y = y0; var a = a0; val n = if (level == 0) 22 else if (level == 1) 9 else 4; val step = long / n; var bend = (dice.nextFloat() - .5f) * .05f
            for (i in 0 until n) {
                val f = i / n.toFloat(); val nx = x + cos(a) * step; val ny = y + sin(a) * step
                q.strokeWidth = w * (if (level == 0) .0026f else if (level == 1) .0016f else .0010f) * (1f - f * .7f); q.color = Color.argb(((if (level == 0) 200 else if (level == 1) 150 else 105) * strong * (1f - f * .75f)).toInt(), 244, 252, 255); c.drawLine(x, y, nx, ny, q)
                // Branches leave at the angle ice likes, but not at every joint and never twice as long.
                if (level < 2 && i > 0) for (d in intArrayOf(-1, 1)) if (dice.nextFloat() < .78f) { val l = long * .46f * (1f - f) * (.25f + dice.nextFloat() * .9f); if (l > w * .005f) grow(nx, ny, a + d * (1.047f + (dice.nextFloat() - .5f) * .16f), l, level + 1, strong * (1f - f * .4f)) }
                x = nx; y = ny; bend += (dice.nextFloat() - .5f) * .03f; a += bend
            }
        }
        for (side in 0..1) { val k = if (side == 0) 1f else -1f; val edge = if (side == 0) 0f else w.toFloat()
            repeat(17) { i ->
                // Along the bottom edge and up the side, shorter the further from the corner.
                val along = dice.nextFloat() * dice.nextFloat(); val low = i % 3 != 0
                val x = if (low) edge + k * w * .42f * along else edge; val y = if (low) bh.toFloat() else bh * (1f - .72f * along)
                val into = if (low) -1.5708f + k * (dice.nextFloat() - .35f) * 1.1f else (if (side == 0) 0f else PI.toFloat()) - k * (.2f + dice.nextFloat() * .9f)
                grow(x, y, into, bh * (.16f + .42f * dice.nextFloat()) * (1f - along * .6f), 0, .55f + .45f * dice.nextFloat()) } }
        return b
    }

    private fun makeFlake(n: Int): Bitmap {
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val q = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
        c.translate(n / 2f, n / 2f); val r = n * .46f
        repeat(6) { q.strokeWidth = n * .05f; c.drawLine(0f, 0f, 0f, -r, q); q.strokeWidth = n * .036f
            for ((f, l) in listOf(.38f to .22f, .62f to .26f, .82f to .14f)) for (d in intArrayOf(-1, 1)) c.drawLine(0f, -r * f, d * r * l, -r * (f + l * .75f), q)
            c.rotate(60f) }
        return b
    }

    private companion object { /** How much smaller the far end is. */ const val FAR = .84f; /** Plates of ice across the top of the screen. */ const val CELLS = 2.6f }
}
