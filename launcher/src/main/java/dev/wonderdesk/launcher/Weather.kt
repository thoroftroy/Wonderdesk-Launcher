package dev.wonderdesk.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.PowerManager
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The real weather and season in the animated wallpapers.
 *
 * Seasons come from the date and which half of the world the phone is in (nothing leaves the phone). Live weather is opt in:
 * every 30 minutes at most, and only while a wallpaper is on screen, the position rounded to about 10 km is sent to Open-Meteo
 * (a free weather service with no account). The last answer is kept with its time, so the wallpaper never waits on the network
 * and shows nothing invented when the answer is old or missing.
 */
object Weather {
    private const val PREFS = "weather"
    private const val EVERY_MS = 30 * 60_000L
    /** Older than this, live weather is not shown at all rather than shown wrong. */
    private const val STALE_MS = 3 * 3600_000L

    /** What the sky is doing, each from 0 (none) to 1 (as much as it gets). */
    data class Conditions(val cloud: Float = 0f, val rain: Float = 0f, val snow: Float = 0f, val fog: Float = 0f, val storm: Boolean = false, val wind: Float = 0f, val label: String = "Clear", val tempC: Float = Float.NaN)

    enum class Season(val label: String) { SPRING("Spring"), SUMMER("Summer"), AUTUMN("Autumn"), WINTER("Winter") }

    @Volatile private var loaded = false
    @Volatile var live = false; private set
    @Volatile var seasons = true; private set
    @Volatile private var current: Conditions? = null
    @Volatile var fetchedAt = 0L; private set
    @Volatile var status: String = ""; private set
    @Volatile private var fetching = false
    @Volatile private var nextTry = 0L
    /** Shown instead of the real conditions while you try them in settings; never saved. */
    @Volatile var previewWeather: String? = null
    @Volatile var previewSeason: Season? = null
    /** Battery Saver is on: draw fewer drops and flakes, and don't fetch. Set by the wallpaper. */
    @Volatile var lowPower = false

    fun load(c: Context) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        live = p.getBoolean("live", false); seasons = p.getBoolean("seasons", true)
        fetchedAt = p.getLong("at", 0L)
        current = p.getString("now", null)?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }
        loaded = true
    }

    fun setLive(c: Context, on: Boolean) { if (!loaded) load(c); live = on; c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("live", on).apply(); if (on) refresh(c, force = true) }
    fun setSeasons(c: Context, on: Boolean) { if (!loaded) load(c); seasons = on; c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("seasons", on).apply() }

    /** The season here and now, or null where there are no real seasons (near the equator) or seasons are off. */
    fun season(date: LocalDate = LocalDate.now()): Season? {
        previewSeason?.let { return it }
        if (!seasons) return null
        val lat = Sun.position()?.first
        return seasonFor(date, lat)
    }

    /** Meteorological seasons, flipped south of the equator; none within 15° of it (and a northern guess when the position is unknown). */
    fun seasonFor(date: LocalDate, lat: Double?): Season? {
        if (lat != null && abs(lat) < 15.0) return null
        val south = lat != null && lat < 0
        val m = (date.monthValue - 1 + (if (south) 6 else 0)) % 12 + 1
        return when (m) { 3, 4, 5 -> Season.SPRING; 6, 7, 8 -> Season.SUMMER; 9, 10, 11 -> Season.AUTUMN; else -> Season.WINTER }
    }

    /** The weather to draw: a preview, or real conditions that are fresh enough, else nothing. */
    fun conditions(): Conditions? {
        previewWeather?.let { return preset(it) }
        if (!live) return null
        val c = current ?: return null
        return if (System.currentTimeMillis() - fetchedAt > STALE_MS) null else c
    }

    /** "Light rain, 6 °C · 12 min ago", for settings. */
    fun describe(): String {
        if (!live) return "Off"
        val c = current ?: return status.ifEmpty { "Waiting for the first report" }
        val mins = ((System.currentTimeMillis() - fetchedAt) / 60_000).toInt()
        val age = when { mins < 1 -> "just now"; mins < 60 -> "$mins min ago"; else -> "${mins / 60} h ago" }
        val t = if (c.tempC.isNaN()) "" else ", %.0f °C".format(c.tempC)
        val old = if (System.currentTimeMillis() - fetchedAt > STALE_MS) " (too old, not shown)" else ""
        return "${c.label}$t · $age$old" + if (status.isNotEmpty()) " · $status" else ""
    }

    /** Asks for new conditions if it is time. Cheap to call often; the network part runs on its own thread. */
    fun refresh(c: Context, force: Boolean = false) {
        if (!loaded) load(c)
        if (!live || fetching) return
        if (!force && System.currentTimeMillis() < maxOf(nextTry, fetchedAt + EVERY_MS)) return
        val pm = c.getSystemService(PowerManager::class.java)
        if (!force && pm?.isPowerSaveMode == true) return
        val pos = Sun.position() ?: run { status = "Needs your approximate location (turn on Match the real sun)"; return }
        fetching = true
        Thread {
            try {
                // Rounded to 0.1°, about 10 km: enough for the weather, not enough to say where you are.
                val url = java.net.URL("https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f&current=weather_code,cloud_cover,wind_speed_10m,temperature_2m".format(java.util.Locale.US, pos.first, pos.second))
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 10_000; setRequestProperty("User-Agent", "Wonderdesk-Launcher") }
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                val cur = JSONObject(body).getJSONObject("current")
                val now = fromCode(cur.optInt("weather_code"), cur.optDouble("cloud_cover", 0.0).toFloat() / 100f, cur.optDouble("wind_speed_10m", 0.0).toFloat() / 3.6f, cur.optDouble("temperature_2m", Double.NaN).toFloat())
                current = now; fetchedAt = System.currentTimeMillis(); status = ""; nextTry = fetchedAt + EVERY_MS
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("now", toJson(now).toString()).putLong("at", fetchedAt).apply()
            } catch (e: Exception) {
                status = "Couldn't reach the weather service"
                // Try again in ten minutes; the last good report stays until it is too old.
                nextTry = System.currentTimeMillis() + 10 * 60_000L
            } finally { fetching = false }
        }.apply { isDaemon = true; name = "wonderdesk-weather" }.start()
    }

    /** WMO weather codes (as Open-Meteo reports them) to what the wallpaper draws. */
    fun fromCode(code: Int, cloud: Float, windMs: Float, tempC: Float): Conditions {
        val wind = (windMs / 15f).coerceIn(0f, 1f)
        val cl = cloud.coerceIn(0f, 1f)
        return when (code) {
            0 -> Conditions(cloud = min(cl, .1f), wind = wind, label = "Clear", tempC = tempC)
            1 -> Conditions(cloud = maxOf(cl, .2f), wind = wind, label = "Mostly clear", tempC = tempC)
            2 -> Conditions(cloud = maxOf(cl, .5f), wind = wind, label = "Partly cloudy", tempC = tempC)
            3 -> Conditions(cloud = maxOf(cl, .85f), wind = wind, label = "Overcast", tempC = tempC)
            45, 48 -> Conditions(cloud = maxOf(cl, .7f), fog = 1f, wind = wind, label = "Fog", tempC = tempC)
            51, 53, 55, 56, 57 -> Conditions(cloud = .8f, rain = .25f + (code % 10 - 1) * .06f, wind = wind, label = "Drizzle", tempC = tempC)
            61, 66, 80 -> Conditions(cloud = .85f, rain = .4f, wind = wind, label = "Light rain", tempC = tempC)
            63, 81 -> Conditions(cloud = .9f, rain = .7f, wind = wind, label = "Rain", tempC = tempC)
            65, 67, 82 -> Conditions(cloud = 1f, rain = 1f, wind = wind, label = "Heavy rain", tempC = tempC)
            71, 77, 85 -> Conditions(cloud = .85f, snow = .4f, wind = wind, label = "Light snow", tempC = tempC)
            73 -> Conditions(cloud = .9f, snow = .7f, wind = wind, label = "Snow", tempC = tempC)
            75, 86 -> Conditions(cloud = 1f, snow = 1f, wind = wind, label = "Heavy snow", tempC = tempC)
            95, 96, 99 -> Conditions(cloud = 1f, rain = .9f, storm = true, wind = maxOf(wind, .5f), label = "Thunderstorm", tempC = tempC)
            else -> Conditions(cloud = cl, wind = wind, label = "Cloud ${(cl * 100).toInt()}%", tempC = tempC)
        }
    }

    val PRESETS = listOf("clear", "cloudy", "fog", "rain", "snow", "storm")
    fun preset(id: String) = when (id) {
        "cloudy" -> fromCode(3, .9f, 4f, Float.NaN)
        "fog" -> fromCode(45, .8f, 1f, Float.NaN)
        "rain" -> fromCode(63, 1f, 6f, Float.NaN)
        "snow" -> fromCode(73, 1f, 3f, Float.NaN)
        "storm" -> fromCode(95, 1f, 12f, Float.NaN)
        "freezing" -> fromCode(0, .1f, 1f, -8f)
        else -> fromCode(0, 0f, 2f, Float.NaN)
    }

    private fun toJson(c: Conditions) = JSONObject().put("cloud", c.cloud.toDouble()).put("rain", c.rain.toDouble()).put("snow", c.snow.toDouble()).put("fog", c.fog.toDouble())
        .put("storm", c.storm).put("wind", c.wind.toDouble()).put("label", c.label).put("temp", if (c.tempC.isNaN()) JSONObject.NULL else c.tempC.toDouble())
    private fun fromJson(o: JSONObject) = Conditions(o.optDouble("cloud").toFloat(), o.optDouble("rain").toFloat(), o.optDouble("snow").toFloat(), o.optDouble("fog").toFloat(),
        o.optBoolean("storm"), o.optDouble("wind").toFloat(), o.optString("label", "Clear"), o.optDouble("temp", Double.NaN).toFloat())
}

/**
 * Draws the weather and season over a scene, each kind in its own colours: slate and teal for rain, pale blue and white for snow, dark
 * indigo for a storm, milk for fog.
 *
 * Aqua looks up from under water. In rain or snow the surface comes into view at the top of the screen, with a strip of sky above it:
 * raindrops fall there, dent the water, send rings along it and pull small bubbles down. In the cold the surface freezes into a slab of
 * ice with icicles under it, and falling snow piles up on top, a little higher the longer it snows. Bliss gets rain with splashes in the
 * grass, or snow that slowly covers the ground, and leaves and petals. Space (Super) has no weather. Fewer particles in Battery Saver.
 */
class WeatherLayer(private val w: Int, private val h: Int) {
    private val rnd = Random(17)
    private class P(var x: Float, var y: Float, var v: Float, var r: Float, var a: Float)
    private val drops = ArrayList<P>()
    private val flakes = ArrayList<P>()
    private val leaves = ArrayList<P>()
    /** Where drops hit the water: x, and a for the time since. */
    private val hits = ArrayList<P>()
    /** Small bubbles pulled under by a drop, on their way up again. */
    private val fizz = ArrayList<P>()
    /** Droplets thrown up by a hit: v is the speed up, r the speed sideways. */
    private val splash = ArrayList<P>()
    private var flash = 0f
    private var nextFlash = 10f
    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    private val under = android.graphics.Path()
    var lowPower = false

    // How far each thing has come, moving slowly to what the weather asks for. The first frame starts where it belongs.
    private var started = false
    private var surface = 0f; private var ice = 0f; private var pile = 0f; private var rainTint = 0f; private var snowTint = 0f; private var stormTint = 0f

    // Shapes that stay the same from frame to frame, so nothing shimmers.
    private val n = 40
    private val underside = FloatArray(n + 1) { .62f + rnd.nextFloat() * .38f }
    private val drift = FloatArray(n + 1) { i -> val u = i / n.toFloat(); (.62f + .2f * sin(u * 7f + 1f) + .14f * sin(u * 17f + 2f) + .06f * rnd.nextFloat()) }
    private val cracks = List(8) { FloatArray(6) { rnd.nextFloat() } }
    private val trapped = List(16) { FloatArray(3) { rnd.nextFloat() } }
    private val icicles = List(13) { i -> floatArrayOf((i + .2f + rnd.nextFloat() * .6f) / 13f, .35f + rnd.nextFloat() * .65f, .007f + rnd.nextFloat() * .008f) }

    private fun mix(a: Int, b: Int, f: Float): Int { val k = f.coerceIn(0f, 1f); fun ch(s: Int): Int = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * k).toInt() shl s
        return ch(24) or ch(16) or ch(8) or ch(0) }
    private fun fade(c: Int, a: Float) = (c and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    /** The height of the water at [x]: slow waves, and the dents and rings that drops make in it. Ice keeps it still. */
    private fun waterline(x: Float): Float {
        val base = -h * .02f + (h * .105f) * surface; val calm = 1f - ice
        var y = base + (sin(x / w * 9f + t * 1.1f) * .0022f + sin(x / w * 21f - t * 1.7f) * .0012f) * h * calm
        if (calm > .02f) for (q in hits) {
            val d = abs(x - q.x) / w; val front = q.a * .16f
            if (d < front + .03f) y += sin((d - front) * 150f) * h * .0055f * q.r * calm * (1f - q.a) * (1f - q.a) * (1f - (abs(d - front) / .05f).coerceAtMost(1f))
        }
        return y
    }

    fun step(dt: Float, base: String, c: Weather.Conditions?, season: Weather.Season?) {
        t += dt
        if (base == "super") return
        val scale = if (lowPower) .35f else 1f
        val aqua = base == "aqua"
        val wind = c?.wind ?: 0f; val rain = c?.rain ?: 0f; val snow = c?.snow ?: 0f
        val cold = BubbleField.coldness()
        val wantIce = if (snow > 0f) cold.coerceAtLeast(.75f) else if (cold > .3f) cold else 0f
        fun to(now: Float, want: Float, secs: Float) = if (!started) want else now + (want - now) * (dt / secs).coerceAtMost(1f)
        surface = to(surface, if (rain > 0f || snow > 0f || wantIce > 0f || pile > .05f) 1f else 0f, 3f)
        ice = to(ice, wantIce, 6f)
        rainTint = to(rainTint, if (rain > 0f) .45f + rain * .55f else 0f, 4f); snowTint = to(snowTint, if (snow > 0f) .5f + snow * .5f else 0f, 4f); stormTint = to(stormTint, if (c?.storm == true) 1f else 0f, 4f)
        // Snow piles up over a few minutes and is gone quickly in rain or warmth.
        pile = if (!started) (if (snow > 0f) .55f else 0f) else if (snow > 0f) (pile + dt * snow / 240f).coerceAtMost(1f) else (pile - dt * (if (rain > 0f) .05f else if (cold > .3f) .0005f else .02f)).coerceAtLeast(0f)
        started = true

        // rain: over the whole field in Bliss, in the strip of sky above the water in Aqua
        val floor = if (aqua) h * .085f else h.toFloat()
        val wantDrops = (rain * (if (aqua) 34 else 170) * scale).toInt()
        while (drops.size < wantDrops) drops += P(rnd.nextFloat() * w * 1.3f - w * .15f, -rnd.nextFloat() * floor, h * (if (aqua) .5f + rnd.nextFloat() * .25f else 1.1f + rnd.nextFloat() * .5f), h * (if (aqua) .014f + rnd.nextFloat() * .012f else .025f + rnd.nextFloat() * .02f), .35f + rnd.nextFloat() * .35f)
        while (drops.size > wantDrops) drops.removeAt(drops.lastIndex)
        for (d in drops) {
            d.y += d.v * dt; d.x += wind * d.v * .35f * dt
            val land = if (aqua) waterline(d.x) else h * (.72f + d.a * .4f)
            if (d.y > land) {
                if (d.x in 0f..w.toFloat()) {
                    if (aqua) {
                        if (hits.size < 26) hits += P(d.x, land, 0f, .6f + rnd.nextFloat() * .7f, 0f)
                        if (ice < .4f && fizz.size < 90) repeat(1 + rnd.nextInt(3)) { fizz += P(d.x + (rnd.nextFloat() - .5f) * w * .02f, land + h * (.008f + rnd.nextFloat() * .035f), h * (.018f + rnd.nextFloat() * .02f), h * (.0012f + rnd.nextFloat() * .0022f), 1f) }
                    }
                    if (splash.size < 70) repeat(2) { splash += P(d.x, land.coerceAtMost(h - 2f), h * (.05f + rnd.nextFloat() * .06f), (rnd.nextFloat() - .5f) * w * .14f, 1f) }
                }
                d.y = -d.r - rnd.nextFloat() * floor * .4f; d.x = rnd.nextFloat() * w * 1.3f - w * .15f
            }
        }
        for (q in hits) q.a += dt * .75f
        hits.removeAll { it.a >= 1f }
        for (q in fizz) { q.y -= q.v * dt; q.x += sin(t * 5f + q.v) * w * .01f * dt; q.a -= dt * .45f }
        fizz.removeAll { it.a <= 0f || it.y < h * .07f * surface }
        for (q in splash) { q.x += q.r * dt; q.y -= q.v * dt; q.v -= h * .42f * dt; q.a -= dt * 2.6f }
        splash.removeAll { it.a <= 0f }

        // snow: likewise
        val wantFlakes = (snow * (if (aqua) 46 else 140) * scale).toInt()
        while (flakes.size < wantFlakes) flakes += P(rnd.nextFloat() * w, rnd.nextFloat() * floor, h * (if (aqua) .014f + rnd.nextFloat() * .016f else .05f + rnd.nextFloat() * .06f), h * (.0007f + rnd.nextFloat() * .0016f), rnd.nextFloat() * 6.28f)
        while (flakes.size > wantFlakes) flakes.removeAt(flakes.lastIndex)
        for (f in flakes) { f.y += f.v * dt; f.a += dt; f.x += (sin(f.a) * 12f + wind * 60f) * dt; if (f.y > floor) { f.y = -5f; f.x = rnd.nextFloat() * w }; if (f.x > w) f.x -= w; if (f.x < 0) f.x += w }

        // spring petals and autumn leaves, only a few, and not while it pours
        val wantLeaves = if (!aqua && (season == Weather.Season.AUTUMN || season == Weather.Season.SPRING) && rain < .5f && snow < .3f) (9 * scale).toInt().coerceAtLeast(3) else 0
        while (leaves.size < wantLeaves) leaves += P(rnd.nextFloat() * w, -rnd.nextFloat() * h, h * (.04f + rnd.nextFloat() * .04f), 6f + rnd.nextFloat() * 8f, rnd.nextFloat() * 6.28f)
        while (leaves.size > wantLeaves) leaves.removeAt(leaves.lastIndex)
        for (l in leaves) { l.y += l.v * dt; l.a += dt * 1.4f; l.x += (sin(l.a * .7f) * 30f + wind * 80f + 8f) * dt; if (l.y > h + 20) { l.y = -20f; l.x = rnd.nextFloat() * w } }
        // lightning
        if (c?.storm == true) {
            nextFlash -= dt
            if (nextFlash <= 0f) { flash = 1f; nextFlash = 8f + rnd.nextFloat() * 14f }
        }
        flash = (flash - dt * 2.5f).coerceAtLeast(0f)
    }

    private fun wash(cv: Canvas, top: Int, bottom: Int) {
        // The paint's own alpha multiplies the shader's, so reset it from whatever was drawn last.
        paint.color = Color.WHITE; paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint); paint.shader = null
    }

    fun draw(cv: Canvas, base: String, c: Weather.Conditions?, season: Weather.Season?, night: Float) {
        if (base == "super") return
        val aqua = base == "aqua"; val bright = 1f - night * .55f
        // Plain clouds only grey the light.
        val cloudy = ((c?.cloud ?: 0f) * .3f * (1f - maxOf(rainTint, snowTint))).coerceAtMost(.4f)
        if (cloudy > .01f) wash(cv, Color.argb((cloudy * 255).toInt(), 86, 96, 110), Color.argb((cloudy * 110).toInt(), 86, 96, 110))
        // Rain: slate above, deep teal below. Snow: the whole picture turns pale and blue. A storm goes dark indigo.
        if (rainTint > .01f) wash(cv, fade(0x4F6A7C, .62f * rainTint), fade(0x0B2F3C, .5f * rainTint))
        if (snowTint > .01f) wash(cv, fade(mix(0xDDEBF7, 0x5D7396, night), .55f * snowTint), fade(mix(0x8FB6DC, 0x2A4068, night), .42f * snowTint))
        if (stormTint > .01f) wash(cv, fade(0x17173A, .62f * stormTint), fade(0x0A0A24, .5f * stormTint))
        // season: winter cool, autumn warm, both faint
        when (season) {
            Weather.Season.WINTER -> { paint.color = Color.argb(26, 170, 200, 255); cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint) }
            Weather.Season.AUTUMN -> {
                // Fades in from the middle down, so there is no edge across the screen.
                paint.color = Color.WHITE
                paint.shader = LinearGradient(0f, h * .35f, 0f, h.toFloat(), Color.argb(0, 255, 150, 60), Color.argb(30, 255, 150, 60), Shader.TileMode.CLAMP)
                cv.drawRect(0f, h * .35f, w.toFloat(), h.toFloat(), paint); paint.shader = null
            }
            else -> {}
        }
        if ((c?.fog ?: 0f) > 0f) { paint.color = Color.argb((c!!.fog * 95).toInt(), 220, 225, 230); cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint) }

        if (aqua) { if (surface > .02f) drawSurface(cv, c, night, bright) }
        else {
            if (pile > .02f) drawGroundSnow(cv, bright)
            drawDrops(cv, c, bright)
            for (f in flakes) { paint.color = Color.argb((225 * bright).toInt(), 250, 252, 255); cv.drawCircle(f.x, f.y, f.r * 1.3f, paint) }
        }
        // leaves or petals
        if (leaves.isNotEmpty()) {
            val autumn = season == Weather.Season.AUTUMN
            for ((i, l) in leaves.withIndex()) {
                paint.color = if (autumn) (if (i % 3 == 0) Color.argb(220, 200, 70, 30) else if (i % 3 == 1) Color.argb(220, 230, 150, 40) else Color.argb(220, 170, 90, 40)) else Color.argb(210, 255, 190, 210)
                cv.save(); cv.translate(l.x, l.y); cv.rotate(Math.toDegrees(l.a.toDouble()).toFloat())
                cv.drawOval(-l.r, -l.r * .45f * abs(cos(l.a)), l.r, l.r * .45f * abs(cos(l.a)) + 1f, paint); cv.restore()
            }
        }
        if (flash > 0f) { paint.color = Color.argb((flash * flash * 170).toInt(), 235, 240, 255); cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint) }
    }

    private fun drawDrops(cv: Canvas, c: Weather.Conditions?, bright: Float) {
        if (drops.isNotEmpty()) {
            paint.strokeWidth = maxOf(2f, h * .0011f); paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
            val slant = (c?.wind ?: 0f) * .35f
            for (d in drops) { paint.color = Color.argb((d.a * 300 * bright).toInt().coerceAtMost(255), 214, 230, 246); cv.drawLine(d.x, d.y, d.x - slant * d.r, d.y - d.r, paint) }
            paint.style = Paint.Style.FILL
        }
        for (q in splash) { paint.color = Color.argb((q.a * 190 * bright).toInt().coerceIn(0, 255), 226, 240, 252); cv.drawCircle(q.x, q.y, h * .0011f, paint) }
    }

    /** Aqua: the water's surface with the sky above it, and the ice and snow on it. */
    private fun drawSurface(cv: Canvas, c: Weather.Conditions?, night: Float, bright: Float) {
        val top = h * .085f * surface; val dark = night * .8f
        val ys = FloatArray(n + 1) { waterline(w * it / n.toFloat()) }
        // the sky above the water
        val high = mix(mix(mix(0xFF6FA6D8.toInt(), 0xFF46586A.toInt(), rainTint), 0xFF9FB4C9.toInt(), snowTint), 0xFF1E2038.toInt(), stormTint); val low = mix(mix(mix(0xFFBFE0F6.toInt(), 0xFF8299AB.toInt(), rainTint), 0xFFE4EDF6.toInt(), snowTint), 0xFF4A4E70.toInt(), stormTint)
        path.rewind(); path.moveTo(0f, -2f); for (i in 0..n) path.lineTo(w * i / n.toFloat(), ys[i]); path.lineTo(w.toFloat(), -2f); path.close()
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, 0f, 0f, top.coerceAtLeast(1f), mix(high, 0xFF060A18.toInt(), dark), mix(low, 0xFF18233F.toInt(), dark), Shader.TileMode.CLAMP)
        cv.drawPath(path, paint); paint.shader = null

        // light that comes through just under the surface
        paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, top * .9f, 0f, top + h * .07f, Color.argb((85 * bright * surface).toInt(), 225, 244, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        path.rewind(); path.moveTo(0f, top + h * .07f); for (i in 0..n) path.lineTo(w * i / n.toFloat(), ys[i]); path.lineTo(w.toFloat(), top + h * .07f); path.close(); cv.drawPath(path, paint); paint.shader = null

        if (ice < .4f) {
            // rings running outwards on the underside of the surface
            paint.style = Paint.Style.STROKE
            for (q in hits) for (k in 0..1) {
                val r = w * (.012f + q.a * .16f) * (1f - k * .4f); val a = (1f - q.a) * (1f - q.a)
                paint.strokeWidth = h * .0016f * (1.2f - q.a); paint.color = Color.argb((210 * a * bright).toInt(), 232, 247, 255)
                cv.drawArc(q.x - r, top + h * .004f - r * .16f, q.x + r, top + h * .004f + r * .2f, 0f, 180f, false, paint)
            }
            paint.style = Paint.Style.FILL
            for (q in fizz) { paint.color = Color.argb((q.a * 170 * bright).toInt().coerceIn(0, 255), 236, 249, 255); cv.drawCircle(q.x, q.y, q.r, paint) }
        }
        for (f in flakes) { paint.color = Color.argb((245 * (1f - night * .3f)).toInt(), 255, 255, 255); cv.drawCircle(f.x, f.y, f.r * 1.4f, paint) }
        if (ice > .02f) drawIce(cv, ys, bright)
        // the surface line itself: bright where the light catches it
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        path.rewind(); for (i in 0..n) if (i == 0) path.moveTo(0f, ys[0]) else path.lineTo(w * i / n.toFloat(), ys[i])
        if (ice < .9f) {
            paint.strokeWidth = h * .0045f; paint.color = Color.argb((80 * bright * (1f - ice)).toInt(), 190, 226, 246); cv.drawPath(path, paint)
            paint.strokeWidth = h * .0016f; paint.color = Color.argb((235 * bright * (1f - ice)).toInt(), 244, 252, 255); cv.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        if (pile > .02f) drawPile(cv, ys, bright)
        drawDrops(cv, c, bright)
    }

    /** A slab of ice from the surface down: see-through blue with cracks, trapped air and icicles underneath. */
    private fun drawIce(cv: Canvas, ys: FloatArray, bright: Float) {
        val thick = h * (.012f + .04f * ice); fun low(i: Int) = ys[i] + thick * underside[i]
        val at = ys[n / 2]
        // icicles first, so they grow out of the slab
        for (q in icicles) {
            val i = (q[0] * n).toInt().coerceIn(0, n); val x = q[0] * w; val y = low(i) - thick * .15f; val len = h * .055f * q[1] * ice; val hw = h * q[2] * .75f
            under.rewind(); under.moveTo(x - hw, y); under.quadTo(x - hw * .3f, y + len * .45f, x, y + len); under.quadTo(x + hw * .3f, y + len * .45f, x + hw, y); under.close()
            paint.color = Color.WHITE; paint.shader = LinearGradient(x - hw, 0f, x + hw, 0f, Color.argb((225 * bright).toInt(), 236, 248, 255), Color.argb((150 * bright).toInt(), 128, 186, 226), Shader.TileMode.CLAMP)
            cv.drawPath(under, paint); paint.shader = null
        }
        under.rewind(); under.moveTo(0f, ys[0]); for (i in 0..n) under.lineTo(w * i / n.toFloat(), ys[i]); for (i in n downTo 0) under.lineTo(w * i / n.toFloat(), low(i)); under.close()
        paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, at, 0f, at + thick, Color.argb((248 * bright * ice.coerceAtLeast(.6f)).toInt(), 232, 246, 255), Color.argb((205 * bright * ice.coerceAtLeast(.6f)).toInt(), 122, 184, 226), Shader.TileMode.CLAMP)
        cv.drawPath(under, paint); paint.shader = null
        cv.save(); cv.clipPath(under)
        for (q in trapped) { paint.color = Color.argb((150 * bright).toInt(), 255, 255, 255); cv.drawCircle(q[0] * w, at + thick * (.25f + q[1] * .55f), h * (.0008f + q[2] * .0018f), paint) }
        paint.style = Paint.Style.STROKE; paint.strokeWidth = h * .0011f; paint.color = Color.argb((225 * bright).toInt(), 255, 255, 255)
        for (k in cracks) {
            val x = k[0] * w; val x1 = x + (k[1] - .5f) * w * .12f; val x2 = x1 + (k[2] - .5f) * w * .14f
            cv.drawLine(x, at, x1, at + thick * .45f, paint); cv.drawLine(x1, at + thick * .45f, x2, at + thick, paint); cv.drawLine(x1, at + thick * .45f, x1 + (k[3] - .5f) * w * .09f, at + thick * .7f, paint)
        }
        cv.restore()
        under.rewind(); for (i in 0..n) if (i == 0) under.moveTo(0f, low(0)) else under.lineTo(w * i / n.toFloat(), low(i))
        paint.strokeWidth = h * .0018f; paint.color = Color.argb((240 * bright).toInt(), 246, 252, 255); cv.drawPath(under, paint); paint.style = Paint.Style.FILL
    }

    /** Snow lying on the ice, in soft drifts. */
    private fun drawPile(cv: Canvas, ys: FloatArray, bright: Float) {
        val deep = h * .034f * pile; fun up(i: Int) = ys[i] - deep * drift[i]
        path.rewind(); path.moveTo(0f, ys[0] + h * .003f); path.lineTo(0f, up(0))
        for (i in 0 until n) { val x0 = w * i / n.toFloat(); val x1 = w * (i + 1) / n.toFloat(); path.quadTo(x0, up(i), (x0 + x1) / 2f, (up(i) + up(i + 1)) / 2f) }
        path.lineTo(w.toFloat(), up(n)); path.lineTo(w.toFloat(), ys[n] + h * .003f); path.close()
        val b = (255 * (.45f + .55f * bright)).toInt()
        paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, ys[n / 2] - deep, 0f, ys[n / 2], Color.rgb(b, b, b), Color.rgb((b * .8f).toInt(), (b * .88f).toInt(), (b * .98f).toInt()), Shader.TileMode.CLAMP)
        cv.drawPath(path, paint); paint.shader = null
    }

    /** Bliss: snow covering the ground, thin at the horizon and deep in front. */
    private fun drawGroundSnow(cv: Canvas, bright: Float) {
        val b = (255 * (.4f + .6f * bright)).toInt()
        paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, h * .6f, 0f, h.toFloat(), Color.argb(0, b, b, b), Color.argb((215 * pile).toInt(), b, b, b), Shader.TileMode.CLAMP); cv.drawRect(0f, h * .6f, w.toFloat(), h.toFloat(), paint); paint.shader = null
        for (layer in 0..1) {
            val y0 = h * (1f - (if (layer == 0) .15f else .085f) * pile)
            path.rewind(); path.moveTo(0f, h.toFloat()); for (i in 0..n) path.lineTo(w * i / n.toFloat(), y0 - h * .035f * pile * drift[if (layer == 0) i else n - i]); path.lineTo(w.toFloat(), h.toFloat()); path.close()
            paint.shader = LinearGradient(0f, y0 - h * .03f, 0f, h.toFloat(), Color.rgb(b, b, b), Color.rgb((b * .78f).toInt(), (b * .86f).toInt(), (b * .97f).toInt()), Shader.TileMode.CLAMP); cv.drawPath(path, paint); paint.shader = null
        }
    }
}
