package dev.wonderdesk.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.wonderdesk.shared.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A wallpaper picture with the home screen's icons drawn on it, so you can see how icons will sit on it. */
fun homePreview(base: Bitmap): Bitmap {
    val b = base.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(b)
    val w = b.width.toFloat(); val h = b.height.toFloat()
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0x66101828; c.drawRect(0f, 0f, w, h * .035f, p)
    p.color = 0xEEFFFFFF.toInt()
    val colors = intArrayOf(0xFF3B82F6.toInt(), 0xFFEF4444.toInt(), 0xFF22C55E.toInt(), 0xFFF59E0B.toInt(), 0xFF8B5CF6.toInt(), 0xFF06B6D4.toInt())
    for (r in 0 until 4) for (col in 0 until 4) { p.color = colors[(r * 4 + col) % colors.size]; val s = w * .15f; val x = w * (.08f + col * .225f); val y = h * (.08f + r * .12f); c.drawRoundRect(RectF(x, y, x + s, y + s), s * .26f, s * .26f, p) }
    p.color = 0x88FFFFFF.toInt(); c.drawRoundRect(RectF(w * .06f, h * .9f, w * .94f, h * .975f), w * .05f, w * .05f, p)
    for (i in 0 until 4) { p.color = colors[(i + 2) % colors.size]; val s = w * .13f; val x = w * (.1f + i * .21f); c.drawRoundRect(RectF(x, h * .905f, x + s, h * .905f + s), s * .26f, s * .26f, p) }
    return b
}

fun lockPreview(c: Context, base: Bitmap, look: LockLook): Bitmap {
    val b = base.copy(Bitmap.Config.ARGB_8888, true)
    LockDraw.draw(Canvas(b), c, b.width, b.height, look)
    return b
}

@Composable
fun PhoneThumb(bmp: Bitmap?, label: String, modifier: Modifier = Modifier) {
    val p = wonderPalette()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.width(62.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(9.dp)).background(p.window).border(1.dp, p.panelBorder, RoundedCornerShape(9.dp))) {
            bmp?.let { Image(it.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = p.secondaryText)
    }
}

/** The lock screen look: layout and style chips and a few switches, with a preview that follows. */
@Composable
fun LockPanel(source: Source, tick: Int, onChange: () -> Unit) {
    val context = LocalContext.current
    val p = wonderPalette()
    var look by remember { mutableStateOf(LockLook.load(context)) }
    fun update(n: LockLook) { look = n; LockLook.save(context, n); onChange() }
    val base by produceState<Bitmap?>(null, source.signature, tick) { value = withContext(Dispatchers.Default) { runCatching { WpConfig.staticBitmap(context, source, 360, 640) }.getOrNull() } }
    val preview = remember(base, look) { base?.let { lockPreview(context, it, look) } }
    Panel(title = "Lock screen", footer = "Android always shows its own clock on the lock screen and apps can't remove it, so nothing extra is drawn unless you turn this on. When on, this layout sits below Android's clock and only shows on the lock screen when Wonderdesk's animated wallpaper is chosen for it.") {
        SwitchRow("Add my own clock and info", look.show, { update(look.copy(show = it)) }, subtitle = "Off: only Android's own lock screen clock shows", icon = WonderIcons.Schedule, tint = Color(0xFF1E7FE8))
        if (look.show) {
        PanelDivider()
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(104.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(12.dp)).background(p.window).border(1.dp, p.panelBorder, RoundedCornerShape(12.dp))) {
                preview?.let { Image(it.asImageBitmap(), "Lock screen preview", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Layout", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { LockLook.LAYOUTS.forEach { (k, l) -> Chip(l, look.layout == k, { update(look.copy(layout = k)) }) } }
                Text("Clock style", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { LockLook.STYLES.forEach { (k, l) -> Chip(l, look.style == k, { update(look.copy(style = k)) }) } }
            }
        }
        PanelDivider()
        SwitchRow("Date", look.date, { update(look.copy(date = it)) }, icon = WonderIcons.Event, tint = Color(0xFF1E7FE8))
        PanelDivider()
        SwitchRow("Battery level", look.battery, { update(look.copy(battery = it)) }, icon = WonderIcons.Bolt, tint = Color(0xFF2E9E44))
        PanelDivider()
        SwitchRow("Next alarm", look.alarm, { update(look.copy(alarm = it)) }, icon = WonderIcons.Notifications, tint = Color(0xFFE39A12))
        }
    }
}

/** Build your own dynamic scene: pick the world, how time passes, random events, and rules that change things. */
@Composable
fun CustomSceneEditor(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var cfg by remember { mutableStateOf(SceneConfig.custom(context)) }
    var addingRule by remember { mutableStateOf(false) }
    val p = wonderPalette()
    val preview by produceState<Bitmap?>(null, cfg) { value = withContext(Dispatchers.Default) { runCatching { SceneRunner.still(cfg, 180, 320) }.getOrNull() } }
    WonderDialog(onDismissRequest = onDismiss, title = { Text("Custom scene") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PhoneThumb(preview, "Preview")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("World", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("aqua", "bliss", "super").forEach { b -> Chip(SceneConfig.name(b), cfg.base == b, { cfg = cfg.copy(base = b) }) } }
                    Text("Colour shift ${cfg.hueShift}°", style = MaterialTheme.typography.labelLarge)
                    Slider(cfg.hueShift.toFloat(), { cfg = cfg.copy(hueShift = it.toInt()) }, valueRange = 0f..350f)
                }
            }
            Text("Time of day", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Follow the clock", cfg.fixedHour < 0 && cfg.daySpeed == 1, { cfg = cfg.copy(fixedHour = -1f, daySpeed = 1) })
                Chip("Fast day", cfg.fixedHour < 0 && cfg.daySpeed == 60, { cfg = cfg.copy(fixedHour = -1f, daySpeed = 60) })
                Chip("Very fast", cfg.fixedHour < 0 && cfg.daySpeed == 360, { cfg = cfg.copy(fixedHour = -1f, daySpeed = 360) })
                Chip("Fixed hour", cfg.fixedHour >= 0, { cfg = cfg.copy(fixedHour = if (cfg.fixedHour >= 0) cfg.fixedHour else 18.3f) })
            }
            if (cfg.fixedHour >= 0) { Text("Always ${"%d:%02d".format(cfg.fixedHour.toInt(), ((cfg.fixedHour % 1) * 60).toInt())}", style = MaterialTheme.typography.labelMedium); Slider(cfg.fixedHour, { cfg = cfg.copy(fixedHour = it) }, valueRange = 0f..23.9f) }
            SwitchRow("Random events", cfg.events, { cfg = cfg.copy(events = it) }, subtitle = "Shooting stars, fish, rainbows, comets", icon = WonderIcons.Bolt, tint = Color(0xFFF2A516))
            if (cfg.events) Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(1 to "Rare", 2 to "Now and then", 3 to "Often").forEach { (v, l) -> Chip(l, cfg.eventRate == v, { cfg = cfg.copy(eventRate = v) }) } }
            SwitchRow("Turn red when the battery is low", cfg.batteryTint, { cfg = cfg.copy(batteryTint = it) }, icon = WonderIcons.Warning, tint = Color(0xFFE5483C))
            SwitchRow("Glow while charging", cfg.chargingGlow, { cfg = cfg.copy(chargingGlow = it) }, icon = WonderIcons.Bolt, tint = Color(0xFF2E9E44))
            Text("Rules", style = MaterialTheme.typography.labelLarge)
            if (cfg.rules.isEmpty()) Text("A rule changes the world or the colours when something is true, like “between 22:00 and 6:00 use Super”.", style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
            cfg.rules.forEachIndexed { i, r -> ListRow(r.label(), icon = WonderIcons.Tune, tint = Color(0xFF8E44AD), trailing = { TextButton(onClick = { cfg = cfg.copy(rules = cfg.rules - r) }) { Text("Remove") } }) }
            WButton("Add a rule", { addingRule = true }, icon = WonderIcons.Add)
        }
    }, confirmButton = { TextButton(onClick = { SceneConfig.saveCustom(context, cfg); onDismiss() }) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
    if (addingRule) RuleDialog(onDismiss = { addingRule = false }) { cfg = cfg.copy(rules = cfg.rules + it); addingRule = false }
}

@Composable
private fun RuleDialog(onDismiss: () -> Unit, onAdd: (Rule) -> Unit) {
    var kind by remember { mutableStateOf("hours") }
    var a by remember { mutableIntStateOf(22) }
    var b by remember { mutableIntStateOf(6) }
    var base by remember { mutableStateOf("") }
    var hue by remember { mutableIntStateOf(0) }
    WonderDialog(onDismissRequest = onDismiss, title = { Text("New rule") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("When", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Time of day", kind == "hours", { kind = "hours"; a = 22; b = 6 }); Chip("Charging", kind == "charging", { kind = "charging" }); Chip("Battery low", kind == "battery", { kind = "battery"; a = 20 })
            }
            if (kind == "hours") { Text("From $a:00", style = MaterialTheme.typography.labelMedium); Slider(a.toFloat(), { a = it.toInt() }, valueRange = 0f..23f, steps = 22); Text("Until $b:00", style = MaterialTheme.typography.labelMedium); Slider(b.toFloat(), { b = it.toInt() }, valueRange = 0f..23f, steps = 22) }
            if (kind == "battery") { Text("Below $a%", style = MaterialTheme.typography.labelMedium); Slider(a.toFloat(), { a = it.toInt() }, valueRange = 5f..60f) }
            Text("Then use", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.scrollRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Same world", base.isEmpty(), { base = "" }); listOf("aqua", "bliss", "super").forEach { x -> Chip(SceneConfig.name(x), base == x, { base = x }) }
            }
            Text("Shift the colours by $hue°", style = MaterialTheme.typography.labelMedium); Slider(hue.toFloat(), { hue = it.toInt() }, valueRange = 0f..350f)
        }
    }, confirmButton = { TextButton(onClick = { onAdd(Rule(kind, a, b, base, hue)) }) { Text("Add") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** A scene full screen and live, with a slider to see it at any hour. Tap the scene to interact. */
@Composable
fun ScenePreview(id: String, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var hour by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    val base = androidx.compose.runtime.remember(id) { SceneConfig.resolve(context, id) }
    val cfg = androidx.compose.runtime.remember(base, hour) { base.copy(fixedHour = hour) }
    // The drawing loop below starts once, so it reads the hour through this, or moving the slider would only change the label.
    val liveCfg by androidx.compose.runtime.rememberUpdatedState(cfg)
    // The dialog's window can reach under the home and back buttons, which made the controls untappable: measure how far.
    val guard = rememberNavGuard()
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().measureNav(guard).background(androidx.compose.ui.graphics.Color.Black)) {
            androidx.compose.foundation.layout.BoxWithConstraints(androidx.compose.ui.Modifier.fillMaxSize()) {
                val ratio = (constraints.maxWidth.toFloat() / constraints.maxHeight.coerceAtLeast(1)).coerceIn(.3f, 3f)
                val h = 900; val w = (h * ratio).toInt().coerceAtLeast(200)
                val bmp = androidx.compose.runtime.remember(w) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
                val canvas = androidx.compose.runtime.remember(bmp) { android.graphics.Canvas(bmp) }
                val runner = androidx.compose.runtime.remember(bmp, id) { SceneRunner(w, h) }
                var frame by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                androidx.compose.runtime.LaunchedEffect(runner) {
                    var last = 0L
                    while (true) androidx.compose.runtime.withFrameNanos { t ->
                        if (last == 0L) last = t
                        val dt = ((t - last) / 1e9f).coerceAtMost(.1f)
                        if (dt >= 1f / 30f) { runner.update(dt, liveCfg, 100, false); runner.draw(canvas, liveCfg); last = t; frame++ }
                    }
                }
                androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize().pointerInput(runner) {
                    detectTapGestures { o -> runner.tap(o.x / size.width * w, o.y / size.height * h, liveCfg) }
                }) { frame; drawImage(bmp.asImageBitmap(), dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium) }
            }
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + guard.clearDp()).clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(androidx.compose.ui.graphics.Color(0x99000000)).padding(12.dp)) {
                androidx.compose.material3.Text(if (hour < 0) "Time of day: now" else "Time of day: " + Sun.label(hour), color = androidx.compose.ui.graphics.Color.White, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                androidx.compose.material3.Slider(if (hour < 0) java.time.LocalTime.now().let { it.hour + it.minute / 60f } else hour, { hour = it }, valueRange = 0f..24f)
                // Try each weather and season here; nothing is saved and the real ones come back on Close.
                var wx by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Weather.previewWeather) }
                var se by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Weather.previewSeason) }
                androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Weather.previewWeather = null; Weather.previewSeason = null } }
                @androidx.compose.runtime.Composable fun pill(label: String, on: Boolean, click: () -> Unit) =
                    androidx.compose.material3.Text(label, androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .background(if (on) androidx.compose.ui.graphics.Color(0xFF1E7FE8) else androidx.compose.ui.graphics.Color.White.copy(alpha = .14f)).clickable(onClick = click).padding(horizontal = 10.dp, vertical = 5.dp),
                        color = androidx.compose.ui.graphics.Color.White, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                Row(androidx.compose.ui.Modifier.scrollRow(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    pill("Real weather", wx == null) { wx = null; Weather.previewWeather = null }
                    Weather.PRESETS.forEach { id -> pill(id.replaceFirstChar { it.uppercase() }, wx == id) { wx = id; Weather.previewWeather = id } }
                }
                Row(androidx.compose.ui.Modifier.scrollRow(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    pill("Today's season", se == null) { se = null; Weather.previewSeason = null }
                    Weather.Season.values().forEach { s2 -> pill(s2.label, se == s2) { se = s2; Weather.previewSeason = s2 } }
                }
                Row(androidx.compose.ui.Modifier.scrollRow(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    pill("Freezing", wx == "freezing") { wx = "freezing"; Weather.previewWeather = "freezing" }
                    pill("Bubble burst", false) { BubbleField.burstRequested = true }
                }
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.TextButton(onClick = { hour = -1f }) { androidx.compose.material3.Text("Now") }
                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = onClose) { androidx.compose.material3.Text("Close") }
                }
            }
        }
    }
}

/**
 * Keeps a full screen dialog's controls clear of the navigation bar. A dialog has its own window, and on some phones that
 * window reaches under the home and back buttons whatever it is told, so this compares where the dialog really ends on the
 * screen with where the bar begins (read from the app's own window) and gives the difference as padding.
 */
class NavGuard(val appView: android.view.View, val navPx: Int) {
    var overlapPx by mutableIntStateOf(0)
    @Composable fun clearDp(): androidx.compose.ui.unit.Dp = with(androidx.compose.ui.platform.LocalDensity.current) { overlapPx.toDp() }
}

@Composable
fun rememberNavGuard(): NavGuard {
    val v = androidx.compose.ui.platform.LocalView.current
    val nav = androidx.core.view.ViewCompat.getRootWindowInsets(v)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
    return remember(v, nav) { NavGuard(v, nav) }
}

/** Put on the dialog's full size root, inside the dialog. */
@Composable
fun androidx.compose.ui.Modifier.measureNav(g: NavGuard): androidx.compose.ui.Modifier {
    val dialogView = androidx.compose.ui.platform.LocalView.current
    return this.then(androidx.compose.ui.Modifier.onGloballyPositioned { c ->
        val d = IntArray(2); dialogView.getLocationOnScreen(d)
        val root = g.appView.rootView; val a = IntArray(2); root.getLocationOnScreen(a)
        val barTop = a[1] + root.height - g.navPx
        val bottom = d[1] + c.positionInWindow().y.toInt() + c.size.height
        g.overlapPx = (bottom - barTop).coerceAtLeast(0)
    })
}
