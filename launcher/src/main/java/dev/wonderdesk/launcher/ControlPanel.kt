package dev.wonderdesk.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.wonderdesk.shared.*
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * The colours of the floating button's panel: always dark, so opening it at night doesn't light up the room, and always the current look's
 * own dark: deep water for Aqua, night grass for Bliss, space for Super.
 */
class PanelSkin(val top: Color, val bottom: Color, val accent: Color, val glow: Color) {
    val text = Color(0xFFF4F9FF)
    val soft = Color(0xFFB4C7DD)
    val tile = Color.White.copy(alpha = .09f)
    val edge = Color.White.copy(alpha = .20f)

    companion object {
        fun of(look: WonderLook, accent: Color): PanelSkin {
            val (top, bottom) = when (look) {
                WonderLook.BLISS -> Color(0xFF14506E) to Color(0xFF0B2E2A)
                WonderLook.SUPER -> Color(0xFF33206B) to Color(0xFF0B0A26)
                WonderLook.DARK -> Color(0xFF1C2738) to Color(0xFF090D16)
                else -> Color(0xFF0E4A86) to Color(0xFF051B3C)
            }
            // A little of the chosen menu colour, and an accent light enough to read on the dark.
            return PanelSkin(lerp(top, accent, .14f), lerp(bottom, accent, .05f), lerp(accent, Color.White, .45f), lerp(accent, Color.White, .3f))
        }
    }
}

/** Slow bubbles rising behind the panel. They only move while it is open, and stay still in Battery Saver. */
fun Modifier.panelBackdrop(skin: PanelSkin, moving: Boolean): Modifier = composedBackdrop(skin, moving)

private fun Modifier.composedBackdrop(skin: PanelSkin, moving: Boolean): Modifier = this.composed(factory = {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) { if (moving) { var last = 0L; while (true) withFrameMillis { now -> if (last == 0L) last = now; if (now - last >= 30) { t += (now - last) / 1000f; last = now } } } }
    drawBehind {
        drawRect(Brush.verticalGradient(listOf(skin.top, skin.bottom)))
        // light from above
        drawRect(Brush.radialGradient(listOf(skin.glow.copy(alpha = .34f), Color.Transparent), Offset(size.width * .28f, 0f), size.width * .9f))
        for (i in 0 until 15) {
            val seed = (i * 37 % 15) / 15f; val r = (3f + (i * 53 % 11)) * density * .9f
            val speed = .035f + (i * 29 % 7) * .008f; val up = ((seed + t * speed) % 1f)
            val y = size.height * (1.08f - up * 1.16f); val x = size.width * ((i * 61 % 100) / 100f) + sin(t * .7f + i) * 7f * density
            val a = (sin(up * 3.1416f)).coerceIn(0f, 1f)
            drawCircle(Brush.radialGradient(listOf(Color.Transparent, skin.glow.copy(alpha = .10f * a), Color.White.copy(alpha = .30f * a)), Offset(x, y), r), r, Offset(x, y))
            drawCircle(Color.White.copy(alpha = .28f * a), r, Offset(x, y), style = Stroke(1f * density * .8f))
            drawCircle(Color.White.copy(alpha = .55f * a), r * .16f, Offset(x - r * .35f, y - r * .38f))
        }
    }
})

private val Rec = Color(0xFFFF5A4D)
private val Good = Color(0xFF4CD97B)
private val Off = Color(0xFF8B9BB0)
private val Busy = Color(0xFFFFC14D)

/** One app's controls: its picture, how it is doing, and its buttons. The arrow folds the buttons away, and that is remembered. */
@Composable
private fun Section(pkg: String, title: String, status: String, light: Color, skin: PanelSkin, onOpen: () -> Unit, content: (@Composable ColumnScope.() -> Unit)?) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("assist", android.content.Context.MODE_PRIVATE) }
    var folded by remember(pkg) { mutableStateOf(prefs.getBoolean("folded.$pkg", false)) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(skin.tile).border(1.dp, skin.edge.copy(alpha = .12f), RoundedCornerShape(16.dp)).padding(10.dp).animateContentSize()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
            val art = remember(pkg) { context.suiteArt(pkg, 72) }
            if (art != null) Image(art, null, Modifier.size(30.dp))
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Text(title, color = skin.text, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(light)); Spacer(Modifier.width(6.dp))
                    Text(status, color = skin.soft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (content != null) Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClickLabel = if (folded) "Show the buttons of $title" else "Fold $title") { folded = !folded; prefs.edit().putBoolean("folded.$pkg", folded).apply() }, contentAlignment = Alignment.Center) {
                Icon(WonderIcons.ExpandMore, if (folded) "Show $title" else "Fold $title", Modifier.size(22.dp).graphicsLayer { rotationZ = if (folded) 0f else 180f }, tint = skin.soft)
            }
        }
        if (!folded && content != null) content()
    }
}

@Composable
private fun RowScope.Control(icon: ImageVector, label: String, skin: PanelSkin, on: Boolean = false, tint: Color? = null, enabled: Boolean = true, click: () -> Unit) {
    val c = tint ?: skin.accent
    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) c.copy(alpha = .30f) else Color.White.copy(alpha = if (enabled) .10f else .04f))
        .clickable(enabled = enabled, onClick = click).padding(horizontal = 1.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) c else skin.soft.copy(alpha = .5f))
        Text(label, Modifier.padding(top = 3.dp), color = if (enabled) skin.text else skin.soft.copy(alpha = .6f), style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(10.5f, androidx.compose.ui.unit.TextUnitType.Sp), letterSpacing = androidx.compose.ui.unit.TextUnit(0f, androidx.compose.ui.unit.TextUnitType.Sp)), maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

private fun installed(c: Context, pkg: String) = runCatching { c.packageManager.getPackageInfo(pkg, 0) }.isSuccess

/** Memories' recorder: what it is doing now, and everything it can do from here. */
@Composable
fun MemoriesControls(s: AccessibilityService, skin: PanelSkin, run: (id: String, close: Boolean) -> Unit) {
    if (!remember { installed(s, "dev.wonderdesk.memories") }) return
    val on = AssistState.recording; val clip = AssistState.clipMode; val writing = AssistState.writing
    val now by produceState(System.currentTimeMillis(), on, writing, AssistState.savedAt) { while (true) { value = System.currentTimeMillis(); delay(1000) } }
    val length = ((now - AssistState.since) / 1000).coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }
    val secs = AssistState.seconds
    val (status, light) = when {
        AssistState.stuck -> "Memories isn't answering. Open it to check" to Busy
        AssistState.saving -> "Saving your recording" to Busy
        now - AssistState.savedAt < 6000 -> "Saved to Movies" to Good
        on && clip && !writing -> "Clip mode is on, keeping the last $secs s" to Good
        on -> (if (clip) "Recording a clip  $length" else "Recording the screen  $length") to Rec
        else -> "Not recording" to Off
    }
    Section("dev.wonderdesk.memories", "Memories", status, light, skin, { run("app:dev.wonderdesk.memories", true) }) {
        Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                !on -> {
                    Control(WonderIcons.Videocam, "Record", skin, tint = Rec, enabled = !AssistState.saving) { run("recfull", true) }
                    Control(WonderIcons.ContentCut, "Clip mode", skin, enabled = !AssistState.saving) { run("recclip", true) }
                    Control(WonderIcons.PhotoLibrary, "Screenshot", skin) { run("screenshot", true) }
                }
                clip && !writing -> {
                    Control(WonderIcons.Save, "Save last $secs s", skin, tint = Good) { run("snap", false) }
                    Control(WonderIcons.Videocam, "Start a clip", skin, tint = Rec) { run("clip", true) }
                    Control(WonderIcons.Stop, "Turn off", skin) { run("recstop", false) }
                }
                clip -> {
                    Control(WonderIcons.Save, "Save this clip", skin, on = true, tint = Good) { run("clip", false) }
                    Control(WonderIcons.Stop, "Save and turn off", skin, tint = Rec) { run("recstop", false) }
                }
                else -> Control(WonderIcons.Stop, "Stop and save", skin, on = true, tint = Rec) { run("recstop", false) }
            }
        }
    }
}

/** Wayfinder: how full the phone is, the places you go to most, and the Safe folder. While that is locked there is only the way to unlock it. */
@Composable
fun WayfinderControls(s: AccessibilityService, skin: PanelSkin, run: (id: String, close: Boolean) -> Unit) {
    if (!remember { installed(s, "dev.wonderdesk.wayfinder") }) return
    val (free, all) = remember { runCatching { android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).let { it.availableBytes to it.totalBytes } }.getOrDefault(0L to 0L) }
    fun gb(b: Long) = if (b >= 10_000_000_000) "${b / 1_000_000_000} GB" else "%.1f GB".format(b / 1e9)
    val full = all > 0 && free < all / 12
    val known = SafeState.known; val open = known && SafeState.unlocked; val apps = SafeState.apps
    // Of a locked Safe folder nothing is said but that it is locked.
    val safe = when { !known || !SafeState.setUp -> ""; !open -> "  ·  Safe locked"; apps.isEmpty() -> "  ·  Safe open"
        else -> "  ·  Safe open, ${apps.joinToString(" and ")} can see ${if (SafeState.files == 1) "a file" else "${SafeState.files} files"}" }
    Section("dev.wonderdesk.wayfinder", "Wayfinder", (if (all > 0) "${gb(free)} free" else "Files on this phone") + safe, if (open) Rec else if (full) Busy else Good, skin, { run("app:dev.wonderdesk.wayfinder", true) }) {
        Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Control(WonderIcons.Folder, "Browse", skin) { run("wf:browse", true) }
            Control(WonderIcons.Search, "Search", skin) { run("wf:search", true) }
            Control(WonderIcons.Download, "Downloads", skin) { run("wf:Download", true) }
            Control(WonderIcons.PhotoLibrary, "Camera", skin) { run("wf:DCIM", true) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Control(WonderIcons.Hub, "Network", skin) { run("wf:network", true) }
            Control(WonderIcons.Delete, "Bin", skin) { run("wf:trash", true) }
            if (open) { Control(WonderIcons.Shield, "Open Safe", skin) { run("safeopen", true) }; Control(WonderIcons.Lock, "Lock Safe", skin, on = true, tint = Rec) { run("safelock", false) } }
            else if (known) Control(WonderIcons.LockOpen, if (SafeState.setUp) "Unlock Safe" else "Set up Safe", skin, tint = Good) { run("safeunlock", true) }
        }
    }
}

/** Ripple's computers: connected or not and why, what they are doing, and the buttons Ripple offers for that state. */
@Composable
fun RippleControls(s: AccessibilityService, skin: PanelSkin, run: (id: String, close: Boolean) -> Unit) {
    if (!remember { installed(s, "dev.wonderdesk.ripple") }) return
    val cards = AssistCards.list.filter { it.isRipple }
    if (cards.isEmpty()) {
        Section("dev.wonderdesk.ripple", "Ripple", "No computer in use", Off, skin, { run("app:dev.wonderdesk.ripple", true) }, null)
        return
    }
    var asked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(asked) { if (asked != null) { delay(6000); asked = null } }
    cards.forEach { card ->
        val lines = card.text.orEmpty().split('\n'); val connected = "Disconnect" in card.labels
        val waiting = asked == card.id
        LaunchedEffect(card.text) { if (asked == card.id) asked = null }
        val light = if (connected) Good else if (lines[0].startsWith("Asleep") || lines[0].startsWith("Shut") || lines[0].startsWith("Not")) Off else Busy
        Section("dev.wonderdesk.ripple", card.title, if (waiting) "Asking ${card.title}…" else lines[0], if (waiting) Busy else light, skin, { runCatching { card.open?.send() }; run("", true) }) {
            lines.drop(1).filter { it.isNotBlank() }.forEach { Text(it, Modifier.padding(top = 4.dp), color = skin.soft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                card.actions.forEachIndexed { i, pi ->
                    val label = card.labels.getOrNull(i).orEmpty()
                    val icon = when (label) { "New session" -> WonderIcons.Add; "Lock" -> WonderIcons.Lock; "Sleep" -> WonderIcons.Bedtime; "Disconnect" -> WonderIcons.Close; "Wake" -> WonderIcons.Bolt; else -> WonderIcons.Cast }
                    Control(icon, label, skin, tint = if (label == "Disconnect") Rec else null) { asked = card.id; runCatching { pi.send() } }
                }
            }
            if (connected) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Control(WonderIcons.Code, "Terminal", skin) { runCatching { card.open?.send() }; run("", true) }
                Control(WonderIcons.Folder, "Files", skin) { run("ripplefiles", true) }
                Control(WonderIcons.Notes, "Notepads", skin) { run("ripplenotes", true) }
                Control(WonderIcons.NoteAdd, "New note", skin) { run("ripplenote", true) }
            }
        }
    }
}
