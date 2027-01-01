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

    val PRESETS = listOf("clear", "cloudy", "fog", "rain", "storm", "snow", "freezing")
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
 * What the weather is doing to the scene, moving slowly from one kind to the next, and the things that fall through the air.
 *
 * The scenes take their colours and shapes from [ice], [pile], [rainTint], [snowTint] and [stormTint] themselves: Aqua gets a surface with
 * rings or a ceiling of ice ([Overhead]), Bliss a closed sky, wet or white hills. Only what really is in front of the scene is drawn here:
 * rain and snow in the air, leaves, petals, fog and lightning. Space (Super) has no weather. Fewer particles in Battery Saver.
 */
class WeatherLayer(private val w: Int, private val h: Int) {
    private val rnd = Random(17)
    private class P(var x: Float, var y: Float, var v: Float, var r: Float, var a: Float)
    private val drops = ArrayList<P>()
    private val flakes = ArrayList<P>()
    private val leaves = ArrayList<P>()
    /** Droplets thrown up by a hit: v is the speed up, r the speed sideways. */
    private val splash = ArrayList<P>()
    /** Lightning, 1 at the strike. */
    var flash = 0f; private set
    private var nextFlash = 10f
    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val soft = Paint(Paint.FILTER_BITMAP_FLAG); private val box = android.graphics.RectF()
    private val flake by lazy { glowSprite(48, 0xFFFFFFFF.toInt(), 0xCCFFFFFF.toInt(), 0x00FFFFFF) }
    var lowPower = false

    // How far each thing has come, moving slowly to what the weather asks for. The first frame starts where it belongs.
    private var started = false
    /** How frozen it is, how much snow lies, and how far it has turned to rain, snow and storm; each 0 to 1. */
    var ice = 0f; private set
    var pile = 0f; private set
    var rainTint = 0f; private set
    var snowTint = 0f; private set
    var stormTint = 0f; private set

    fun step(dt: Float, base: String, c: Weather.Conditions?, season: Weather.Season?) {
        t += dt
        if (base == "super") return
        val scale = if (lowPower) .35f else 1f
        val aqua = base == "aqua"
        val wind = c?.wind ?: 0f; val rain = c?.rain ?: 0f; val snow = c?.snow ?: 0f
        val cold = BubbleField.coldness()
        val wantIce = if (snow > 0f) cold.coerceAtLeast(.75f) else if (cold > .3f) cold else 0f
        fun to(now: Float, want: Float, secs: Float) = if (!started) want else now + (want - now) * (dt / secs).coerceAtMost(1f)
        ice = to(ice, wantIce, 6f)
        rainTint = to(rainTint, if (rain > 0f) .45f + rain * .55f else 0f, 4f); snowTint = to(snowTint, if (snow > 0f) .5f + snow * .5f else 0f, 4f); stormTint = to(stormTint, if (c?.storm == true) 1f else 0f, 4f)
        // Snow piles up over a few minutes and is gone quickly in rain or warmth.
        pile = if (!started) (if (snow > 0f) .55f else 0f) else if (snow > 0f) (pile + dt * snow / 240f).coerceAtMost(1f) else (pile - dt * (if (rain > 0f) .05f else if (cold > .3f) .0005f else .02f)).coerceAtLeast(0f)
        started = true

        // rain, in the air over the field
        val wantDrops = if (aqua) 0 else (rain * 170 * scale).toInt()
        while (drops.size < wantDrops) drops += P(rnd.nextFloat() * w * 1.3f - w * .15f, -rnd.nextFloat() * h, h * (1.1f + rnd.nextFloat() * .5f), h * (.025f + rnd.nextFloat() * .02f), .35f + rnd.nextFloat() * .35f)
        while (drops.size > wantDrops) drops.removeAt(drops.lastIndex)
        for (d in drops) {
            d.y += d.v * dt; d.x += wind * d.v * .35f * dt
            val land = h * (.72f + d.a * .4f)
            if (d.y > land) {
                if (d.x in 0f..w.toFloat() && splash.size < 70) repeat(2) { splash += P(d.x, land.coerceAtMost(h - 2f), h * (.05f + rnd.nextFloat() * .06f), (rnd.nextFloat() - .5f) * w * .08f, 1f) }
                d.y = -d.r - rnd.nextFloat() * h * .4f; d.x = rnd.nextFloat() * w * 1.3f - w * .15f
            }
        }
        for (q in splash) { q.x += q.r * dt; q.y -= q.v * dt; q.v -= h * .42f * dt; q.a -= dt * 2.6f }
        splash.removeAll { it.a <= 0f }

        // snow: likewise; what is near is larger and falls faster
        val wantFlakes = if (aqua) 0 else (snow * 170 * scale).toInt()
        while (flakes.size < wantFlakes) flakes += (rnd.nextFloat() * rnd.nextFloat()).let { near -> P(rnd.nextFloat() * w, rnd.nextFloat() * h, h * (.035f + near * .09f), h * (.0009f + near * .0042f), rnd.nextFloat() * 6.28f) }
        while (flakes.size > wantFlakes) flakes.removeAt(flakes.lastIndex)
        for (f in flakes) { f.y += f.v * dt; f.a += dt; f.x += (sin(f.a) * 12f + wind * 60f) * dt; if (f.y > h) { f.y = -5f; f.x = rnd.nextFloat() * w }; if (f.x > w) f.x -= w; if (f.x < 0) f.x += w }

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
        val cloudy = ((c?.cloud ?: 0f) * .3f * (1f - maxOf(rainTint, snowTint, stormTint))).coerceAtMost(.4f)
        if (cloudy > .01f) wash(cv, Color.argb((cloudy * 255).toInt(), 86, 96, 110), Color.argb((cloudy * 110).toInt(), 86, 96, 110))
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

        if (!aqua) {
            drawDrops(cv, c, bright)
            for (f in flakes) { val r = f.r * 2.1f; soft.alpha = ((if (f.r > h * .0028f) 165 else 235) * bright).toInt(); box.set(f.x - r, f.y - r, f.x + r, f.y + r); cv.drawBitmap(flake, null, box, soft) }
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
        if (flash > 0f && !aqua) { paint.color = Color.argb((flash * flash * 170).toInt(), 235, 240, 255); cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint) }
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
}
