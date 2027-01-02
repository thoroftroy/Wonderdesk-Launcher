package dev.wonderdesk.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Paints the backgrounds in every weather, to look at and to time. The pictures land in the app's own external files folder.
 * With `-e which aqua-rain-12,aqua-freezing-22` only those are made.
 */
@RunWith(AndroidJUnit4::class)
class ScenePictures {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @After fun back() { Weather.previewWeather = null }

    @Test fun everyWeather() {
        val out = File(context.getExternalFilesDir(null), "scenes").apply { deleteRecursively(); mkdirs() }
        val which = InstrumentationRegistry.getArguments().getString("which")?.split(",") ?: listOf("aqua", "bliss").flatMap { b -> listOf("clear", "rain", "snow", "storm", "freezing").flatMap { w -> listOf(12, 22).map { "$b-$w-$it" } } }
        val times = StringBuilder()
        for (name in which) {
            val (base, weather, hour) = name.split("-")
            Weather.previewWeather = weather
            val b = Bitmap.createBitmap(1080, 2410, Bitmap.Config.ARGB_8888); val c = Canvas(b)
            val run = SceneRunner(1080, 2410, now = true); val cfg = SceneConfig(base, hour.toFloat())
            repeat(420) { run.update(.033f, cfg, 100, false) }
            run.draw(c, cfg)
            val t0 = System.nanoTime(); repeat(5) { run.update(.033f, cfg, 100, false); run.draw(c, cfg) }
            times.append("$name ${(System.nanoTime() - t0) / 5_000_000} ms\n")
            File(out, "$name.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            // Not one flat colour: something has been painted.
            assertTrue(name, (0 until 2410 step 200).map { b.getPixel(540, it) }.distinct().size > 4)
            b.recycle()
        }
        File(out, "times.txt").writeText(times.toString())
    }

    /** Rain that turns to frost and back while the wallpaper runs, with taps, on the path the wallpaper uses (the ice is painted in the background). */
    @Test fun changing() {
        val out = File(context.getExternalFilesDir(null), "changing").apply { deleteRecursively(); mkdirs() }
        val b = Bitmap.createBitmap(1080, 2410, Bitmap.Config.ARGB_8888); val c = Canvas(b); val run = SceneRunner(1080, 2410); val cfg = SceneConfig("aqua", 15f)
        var n = 0; var longest = 0L
        for ((weather, frames) in listOf("rain" to 60, "freezing" to 260, "snow" to 200, "rain" to 260, "clear" to 160)) {
            Weather.previewWeather = weather
            repeat(frames) { i ->
                if (weather == "freezing" && i == 200) { run.tap(300f, 260f, cfg); run.tap(800f, 620f, cfg) }
                val t = System.nanoTime(); run.update(.05f, cfg, 100, false); longest = maxOf(longest, System.nanoTime() - t)
                Thread.sleep(4)
                if (i % 50 == 20) { run.draw(c, cfg); File(out, "%02d-$weather.jpg".format(n++)).outputStream().use { o -> Bitmap.createScaledBitmap(b, 270, 602, true).compress(Bitmap.CompressFormat.JPEG, 90, o) } }
            }
        }
        // Painting the ice must not hold up the wallpaper.
        assertTrue("longest step ${longest / 1_000_000} ms", longest < 120_000_000)
    }

    /** Bubbles rising to the surface in the rain, a picture every few tenths of a second side by side: they have to move with the surface, not across it. */
    @Test fun risingInRain() {
        val out = File(context.getExternalFilesDir(null), "rising").apply { deleteRecursively(); mkdirs() }
        for (weather in listOf("rain", "freezing")) {
            Weather.previewWeather = weather
            val b = Bitmap.createBitmap(1080, 2410, Bitmap.Config.ARGB_8888); val c = Canvas(b); val run = SceneRunner(1080, 2410, now = true); val cfg = SceneConfig("aqua", 13f)
            repeat(420) { run.update(.033f, cfg, 100, false) }
            val strip = Bitmap.createBitmap(540 * 6, 1205, Bitmap.Config.ARGB_8888); val sc = Canvas(strip)
            for (i in 0 until 6) { run.draw(c, cfg); sc.drawBitmap(b, null, android.graphics.Rect(540 * i, 0, 540 * i + 536, 1205), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)); repeat(24) { run.update(.033f, cfg, 100, false) } }
            File(out, "$weather.jpg").outputStream().use { strip.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
    }

    /** The wallpaper draws with the graphics chip: that has to give the same picture as the previews. */
    @Test fun sameOnTheGraphicsChip() {
        val out = File(context.getExternalFilesDir(null), "scenes").apply { mkdirs() }
        for (name in listOf("aqua-rain", "aqua-freezing", "aqua-snow", "bliss-snow")) {
            val (base, weather) = name.split("-"); Weather.previewWeather = weather
            val run = SceneRunner(1080, 2410, now = true); val cfg = SceneConfig(base, 12f); repeat(300) { run.update(.033f, cfg, 100, false) }
            val plain = Bitmap.createBitmap(1080, 2410, Bitmap.Config.ARGB_8888); run.draw(Canvas(plain), cfg)
            val reader = android.media.ImageReader.newInstance(1080, 2410, android.graphics.PixelFormat.RGBA_8888, 2, android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
            val node = android.graphics.RenderNode("scene").apply { setPosition(0, 0, 1080, 2410) }; val r = android.graphics.HardwareRenderer().apply { setContentRoot(node); setSurface(reader.surface) }
            val times = LongArray(20)
            for (i in times.indices) { val c = node.beginRecording(); run.draw(c, cfg); node.endRecording(); val t = System.nanoTime(); r.createRenderRequest().setWaitForPresent(true).syncAndDraw(); times[i] = System.nanoTime() - t; if (i < times.size - 1) { Thread.sleep(4); reader.acquireLatestImage()?.close() } }
            Thread.sleep(150)
            val image = reader.acquireLatestImage(); val chip = Bitmap.wrapHardwareBuffer(image.hardwareBuffer!!, null)!!.copy(Bitmap.Config.ARGB_8888, false)
            var off = 0L; var n = 0
            for (y in 5 until 2410 step 23) for (x in 5 until 1080 step 23) { val a = plain.getPixel(x, y); val b = chip.getPixel(x, y); for (k in listOf(0, 8, 16)) off += kotlin.math.abs((a ushr k and 255) - (b ushr k and 255)); n += 3 }
            File(out, "chip-$name.jpg").outputStream().use { chip.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            image.close(); r.destroy(); reader.close()
            android.util.Log.i("SCENES", "$name differs by ${off.toFloat() / n} of 255, frame ${times.sorted()[10] / 1_000_000} ms")
            assertTrue("$name differs by ${off.toFloat() / n}", off.toFloat() / n < 4f)
        }
    }
}
