package dev.wonderdesk.launcher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.wonderdesk.shared.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** What the recorder is doing, as Memories last told us. */
object AssistState {
    var recording by mutableStateOf(false)
    var clipMode by mutableStateOf(false)
    var writing by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var since by mutableLongStateOf(0L)
    var seconds by mutableIntStateOf(15)
    var savedAt by mutableLongStateOf(0L)
    /** Memories was asked and didn't answer. */
    var stuck by mutableStateOf(false)
    @Volatile var heardAt = 0L

    /**
     * Asks Memories what it is doing. What the button believed used to be only what it was last told, so when Android closed Memories in
     * the middle of a recording it went on saying "recording" for ever, with a Stop that did nothing and no way to start again.
     * No answer within a few seconds means there is no recorder running.
     */
    fun ask(c: Context) {
        val at = System.currentTimeMillis()
        runCatching { c.sendBroadcast(Intent(RecorderBridge.ASK).setPackage("dev.wonderdesk.memories").addFlags(Intent.FLAG_RECEIVER_FOREGROUND)) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (heardAt < at) { recording = false; writing = false; saving = false } }, 4000)
    }
    /** The button is hidden until you bring it back (menu, tile or shortcut). */
    var hidden by mutableStateOf(false)
}

/** Wayfinder's Safe folder, as Wayfinder last told us. Nothing is shown until it has (an older Wayfinder never does). */
object SafeState {
    var known by mutableStateOf(false)
    var setUp by mutableStateOf(false)
    var unlocked by mutableStateOf(false)
    var files by mutableIntStateOf(0)
    var apps by mutableStateOf<List<String>>(emptyList())
    const val STATE = "dev.wonderdesk.wayfinder.SAFE_STATE"
    fun ask(c: Context, lock: Boolean = false) { runCatching { c.sendBroadcast(Intent(if (lock) "dev.wonderdesk.wayfinder.SAFE_LOCK" else "dev.wonderdesk.wayfinder.SAFE_ASK").setPackage("dev.wonderdesk.wayfinder").addFlags(Intent.FLAG_RECEIVER_FOREGROUND)) } }
    fun heard(i: Intent) { setUp = i.getBooleanExtra("setUp", false); unlocked = i.getBooleanExtra("unlocked", false); files = i.getIntExtra("files", 0); apps = i.getStringArrayExtra("apps").orEmpty().toList(); known = true }
}

/** What a shortcut in the floating button's menu is. [pkg] set means it opens that app and shows the app's own art. */
data class AssistAct(val id: String, val label: String, val icon: ImageVector?, val group: String, val pkg: String? = null)

/** Everything about the floating button that can be changed, and what each shortcut does. */
object AssistActions {
    private val APPS = listOf("Beacon" to "dev.wonderdesk.beacon", "Polaris" to "dev.wonderdesk.polaris", "Scribble" to "dev.wonderdesk.scribble", "Chronicle" to "dev.wonderdesk.chronicle",
        "Timepiece" to "dev.wonderdesk.timepiece", "Memories" to "dev.wonderdesk.memories", "Ripple" to "dev.wonderdesk.ripple", "Vault" to "dev.wonderdesk.vault",
        "Control Room" to "dev.wonderdesk.controlroom", "Wayfinder" to "dev.wonderdesk.wayfinder", "Pages" to "dev.wonderdesk.pages", "Packrat" to "dev.wonderdesk.packrat", "Abacus" to "dev.wonderdesk.abacus",
        "Pulse" to "dev.wonderdesk.pulse", "Safekeeper" to "dev.wonderdesk.safekeeper", "Echo" to "dev.wonderdesk.echo", "Apphub" to "dev.wonderdesk.apphub", "Bliss Player" to "com.blissplayer.music.debug")

    val CATALOG: List<AssistAct> by lazy {
        listOf(
            AssistAct("home", "Home", WonderIcons.Home, "System"), AssistAct("back", "Back", WonderIcons.ArrowBack, "System"), AssistAct("recents", "Recents", WonderIcons.Layers, "System"),
            AssistAct("notifications", "Alerts", WonderIcons.Notifications, "System"), AssistAct("quick", "Quick set", WonderIcons.Tune, "System"), AssistAct("lock", "Lock", WonderIcons.Lock, "System"),
            AssistAct("screenshot", "Screenshot", WonderIcons.PhotoLibrary, "System"), AssistAct("power", "Power", WonderIcons.Bolt, "System"), AssistAct("split", "Split", WonderIcons.Dashboard, "System"),
            AssistAct("volup", "Vol up", WonderIcons.VolumeUp, "System"), AssistAct("voldown", "Vol down", WonderIcons.VolumeOff, "System"),
            AssistAct("rec", "Record", WonderIcons.Videocam, "Recording"), AssistAct("clip", "Clip", WonderIcons.ContentCut, "Recording"), AssistAct("snap", "Save last seconds", WonderIcons.Save, "Recording"),
            AssistAct("newnote", "New note", WonderIcons.NoteAdd, "Quick"), AssistAct("newevent", "New event", WonderIcons.Event, "Quick"), AssistAct("search", "Search", WonderIcons.Search, "Quick"),
            AssistAct("hide", "Hide", WonderIcons.VisibilityOff, "Quick"), AssistAct("vault", "Passwords", WonderIcons.Key, "Quick"),
            AssistAct("ripplenote", "Ripple note", WonderIcons.NoteAdd, "Ripple"), AssistAct("ripplenotes", "Notepads", WonderIcons.Notes, "Ripple"),
            AssistAct("ripplefiles", "Files", WonderIcons.Folder, "Ripple"), AssistAct("ripplewake", "Wake PC", WonderIcons.Bolt, "Ripple"),
        ) + APPS.map { (n, p) -> AssistAct("app:$p", n, null, "Apps", p) }
    }
    fun byId(id: String) = CATALOG.firstOrNull { it.id == id }
    val DEFAULT = listOf("screenshot", "newnote", "search", "vault", "app:dev.wonderdesk.beacon", "notifications", "lock", "hide")
    /** What a tap, double tap or long press on the button itself can do. */
    val GESTURES = listOf("menu" to "Open the menu", "hide" to "Hide the button", "home" to "Home", "back" to "Back", "recents" to "Recents", "screenshot" to "Screenshot", "rec" to "Record or stop", "lock" to "Lock", "none" to "Nothing")
    val ACCENTS = listOf("look" to "Match my look", "blue" to "Blue", "green" to "Green", "purple" to "Purple", "orange" to "Orange", "red" to "Red", "graphite" to "Graphite")
    fun accent(id: String, fallback: Color) = when (id) { "blue" -> Color(0xFF1E6FE8); "green" -> Color(0xFF1F9D55); "purple" -> Color(0xFF7B4BD8); "orange" -> Color(0xFFE8831E); "red" -> Color(0xFFD93B3B); "graphite" -> Color(0xFF3B4250); else -> fallback }

    private fun prefs(c: Context) = c.getSharedPreferences("assist", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("on", false)
    fun setEnabled(c: Context, v: Boolean) { prefs(c).edit().putBoolean("on", v).apply(); if (v) AssistState.hidden = false; LockService.instance?.refreshButton() }
    fun size(c: Context) = prefs(c).getInt("size", 52)
    fun opacity(c: Context) = prefs(c).getInt("opacity", 85)
    fun snap(c: Context) = prefs(c).getBoolean("snap", false)
    /** Off by default: Android has no way to leave one overlay out of a recording, so hiding it only means you cannot see your own Clip button. A new key, so an old saved choice does not carry over. */
    fun hideWhileRecording(c: Context) = prefs(c).getBoolean("hideRec2", false)
    /** With the Launcher as the phone's digital assistant: the button keeps out of sight and only comes up with the menu when you hold the power button. */
    fun powerOnly(c: Context) = prefs(c).getBoolean("powerOnly", true)
    /** Is the Launcher the chosen Digital assistant app (so holding the power button opens this menu)? */
    fun isAssistant(c: Context) = runCatching { android.provider.Settings.Secure.getString(c.contentResolver, "assistant").orEmpty().startsWith(c.packageName + "/") }.getOrDefault(false)
    /** Chosen as the assistant with an older version: Android then still opens a screen for it, and calls shrink. Choosing it once more fixes that. */
    fun oldAssistant(c: Context) = isAssistant(c) && runCatching { android.provider.Settings.Secure.getString(c.contentResolver, "assistant").orEmpty().endsWith("AssistEntryActivity") }.getOrDefault(false)
    fun powerOnlyActive(c: Context) = powerOnly(c) && isAssistant(c)
    fun accentId(c: Context) = prefs(c).getString("accent", "look") ?: "look"
    fun gesture(c: Context, k: String) = prefs(c).getString("g_$k", when (k) { "tap" -> "menu"; "long" -> "hide"; else -> "none" }) ?: "none"
    fun set(c: Context, key: String, v: Any) { prefs(c).edit().apply { when (v) { is Boolean -> putBoolean(key, v); is Int -> putInt(key, v); is String -> putString(key, v) } }.apply(); LockService.instance?.refreshButton() }
    /** Start recording in clip mode (a silent rolling buffer you save from, never a long file you forgot about). */
    fun recClip(c: Context) = prefs(c).getBoolean("recClip", true)
    /** What New note makes: a Scribble note, or a Ripple note that is kept in sync with a computer. */
    fun noteTarget(c: Context) = prefs(c).getString("noteTarget", "scribble") ?: "scribble"
    fun chosen(c: Context): List<String> {
        // The menu changed a lot (Home and Back went, Record leads). Everyone starts from the new default once, so an old saved list can
        // never leave it without Record or empty; after that your own choices are kept.
        if (prefs(c).getInt("actionsV", 1) < 3) prefs(c).edit().remove("actions").putInt("actionsV", 3).apply()
        // Passwords came later: added once to a list you already set up, after Search (you can take it out again).
        if (prefs(c).getInt("vaultAdded", 0) < 1) {
            prefs(c).getString("actions", null)?.split(',')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() && "vault" !in it }?.let { l ->
                val at = (l.indexOf("search").takeIf { it >= 0 } ?: (l.size - 1)) + 1
                prefs(c).edit().putString("actions", (l.take(at) + "vault" + l.drop(at)).joinToString(",")).apply()
            }
            prefs(c).edit().putInt("vaultAdded", 1).apply()
        }
        val saved = prefs(c).getString("actions", null)?.split(',')?.filter { it.isNotBlank() && byId(it) != null }.orEmpty()
        return saved.ifEmpty { DEFAULT }
    }
    fun resetChosen(c: Context) { prefs(c).edit().remove("actions").apply() }
    fun setChosen(c: Context, l: List<String>) { prefs(c).edit().putString("actions", l.joinToString(",")).apply() }
    fun pos(c: Context): Pair<Int, Int> = prefs(c).getInt("x", -1) to prefs(c).getInt("y", 600)
    fun setPos(c: Context, x: Int, y: Int) { prefs(c).edit().putInt("x", x).putInt("y", y).apply() }

    /** Which shortcuts to show right now: the recording ones change with what the recorder is doing. */
    fun live(c: Context): List<AssistAct> = chosen(c).mapNotNull { id ->
        val a = byId(id) ?: return@mapNotNull null
        // The recorder's and Ripple's controls are at the top of the panel already.
        if (a.group == "Recording" || a.group == "Ripple") null
        // An app you don't have would be an empty circle that does nothing.
        else if (a.pkg != null && runCatching { c.getSystemService(android.content.pm.LauncherApps::class.java).getActivityList(a.pkg, android.os.Process.myUserHandle()).isEmpty() }.getOrDefault(false)) null else a
    }

    /** One tap makes a new note in a Ripple notepad (kept in sync with your computer) and opens it in Scribble. */
    private fun quickRippleNote(s: Context) {
        runCatching { s.startActivity(Intent().setClassName("dev.wonderdesk.ripple", "dev.wonderdesk.ripple.QuickNoteActivity").addFlags(OVER)) }
    }

    /** No receiver permission here: that asks whether Memories holds its own permission, which it did not, and Android dropped every command. */
    private fun toCinema(s: AccessibilityService, action: String) { s.sendBroadcast(Intent(action).setPackage("dev.wonderdesk.memories")) }

    private fun openApp(s: Context, pkg: String, extra: Intent.() -> Unit = {}) {
        val la = s.getSystemService(android.content.pm.LauncherApps::class.java)
        val comp = la.getActivityList(pkg, android.os.Process.myUserHandle()).firstOrNull()?.componentName ?: return
        runCatching { s.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(comp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED).apply(extra)) }
    }

    /** For small windows over what you are doing. "No user action": or a call in the app below takes it for leaving and shrinks. */
    private const val OVER = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION

    /** Runs one shortcut from the accessibility service. */
    fun run(s: AccessibilityService, id: String) {
        fun global(a: Int) = s.performGlobalAction(a)
        when {
            id.startsWith("app:") -> openApp(s, id.removePrefix("app:"))
            id == "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME)
            id == "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK)
            id == "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            id == "notifications" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            id == "quick" -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            id == "lock" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            id == "screenshot" -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            id == "power" -> global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            id == "split" -> global(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
            id == "volup" -> s.getSystemService(android.media.AudioManager::class.java).adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
            id == "voldown" -> s.getSystemService(android.media.AudioManager::class.java).adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
            id == "recstop" -> { toCinema(s, RecorderBridge.STOP); AssistState.ask(s) }
            id == "rec" && AssistState.recording -> { toCinema(s, RecorderBridge.STOP); AssistState.ask(s) }
            id == "rec" || id == "recfull" || id == "recclip" -> {
                // No prompts: the accessibility service presses Start on Android's screen-capture permission for the next few seconds.
                AutoConfirm.arm()
                runCatching { s.startActivity(Intent().setClassName("dev.wonderdesk.memories", "dev.wonderdesk.cinema.RecordActivity").putExtra("clip", if (id == "recfull") false else if (id == "recclip") true else recClip(s)).addFlags(OVER)) }
            }
            id == "clip" -> if (AssistState.writing) toCinema(s, RecorderBridge.SAVE_CLIP) else toCinema(s, RecorderBridge.CLIP)
            id == "snap" -> toCinema(s, RecorderBridge.SNAP)
            id == "newnote" -> if (noteTarget(s) == "ripple") quickRippleNote(s) else openApp(s, "dev.wonderdesk.scribble") { putExtra("new", true) }
            id == "safelock" -> SafeState.ask(s, lock = true)
            id == "safeunlock" -> runCatching { s.startActivity(Intent().setClassName("dev.wonderdesk.wayfinder", "dev.wonderdesk.wayfinder.SafeUnlockActivity").addFlags(OVER)) }
            id == "safeopen" -> openApp(s, "dev.wonderdesk.wayfinder") { putExtra("tab", "safe") }
            id.startsWith("wf:") -> openApp(s, "dev.wonderdesk.wayfinder") {
                when (val to = id.removePrefix("wf:")) { "search" -> putExtra("search", true); "browse", "network", "trash" -> putExtra("tab", to); else -> putExtra("path", android.os.Environment.getExternalStorageDirectory().path + "/" + to) }
            }
            id == "ripplenote" -> quickRippleNote(s)
            id == "ripplenotes" -> openApp(s, "dev.wonderdesk.ripple") { putExtra("open", "notepads") }
            id == "ripplefiles" -> openApp(s, "dev.wonderdesk.ripple") { putExtra("open", "files") }
            id == "ripplewake" -> runCatching { s.sendBroadcast(Intent("dev.wonderdesk.ripple.CMD_WAKE").setPackage("dev.wonderdesk.ripple")) }
            id == "newevent" -> openApp(s, "dev.wonderdesk.chronicle") { putExtra("new", true) }
            id == "search" -> openApp(s, "dev.wonderdesk.beacon") { putExtra("search", true) }
            id == "hide" -> { AssistState.hidden = true; LockService.instance?.refreshButton() }
            id == "vault" -> {
                // Vault's quick look: unlock and copy a login without opening Vault. It is told which app you are in, so that app's logins come first.
                val here = runCatching { s.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.root?.packageName?.toString() }.getOrNull()
                    ?: runCatching { s.rootInActiveWindow?.packageName?.toString() }.getOrNull()
                val pkg = here?.takeIf { it != s.packageName && it != "com.android.systemui" && it != "dev.wonderdesk.vault" }.orEmpty()
                runCatching { s.startActivity(Intent().setClassName("dev.wonderdesk.vault", "dev.wonderdesk.vault.QuickLookActivity").putExtra("pkg", pkg)
                    .addFlags(OVER)) }.onFailure { openApp(s, "dev.wonderdesk.vault") }
            }
        }
    }
}

/** The short window after tapping Record in which the accessibility service answers Android's screen-capture permission dialog. */
object AutoConfirm {
    @Volatile private var until = 0L
    fun arm() { until = System.currentTimeMillis() + 25_000; LockService.instance?.resetRechecks() }
    fun disarm() { until = 0L }
    fun active() = System.currentTimeMillis() < until
}

/** The names of the screen recorder's remote controls in Memories (kept in step with its RecorderControl). */
object RecorderBridge {
    const val STATE = "dev.wonderdesk.memories.REC_STATE"
    const val CLIP = "dev.wonderdesk.memories.CTL_CLIP"
    const val SAVE_CLIP = "dev.wonderdesk.memories.CTL_SAVE_CLIP"
    const val SNAP = "dev.wonderdesk.memories.CTL_SNAP"
    const val STOP = "dev.wonderdesk.memories.CTL_STOP"
    const val ASK = "dev.wonderdesk.memories.CTL_ASK"
}

/** Lifecycle plumbing so Compose can live in a window the accessibility service owns. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    init { saved.performAttach(); saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store
    fun destroy() { registry.currentState = Lifecycle.State.DESTROYED; store.clear() }
}

/**
 * The round button that floats over every app, and its menu. Drag it anywhere (it stays exactly where you leave it unless you turn
 * on snapping), tap for the menu. While the screen is being recorded it draws nothing at all, so it can never appear in a recording,
 * but it still answers a tap in the same spot.
 */
class FloatingButton(private val s: AccessibilityService) {
    private val wm = s.getSystemService(WindowManager::class.java)
    private var buttonView: ComposeView? = null
    private var panelView: ComposeView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelHeight = 0
    private val panelOpen = mutableStateOf(false)
    private val anchor = mutableStateOf(intArrayOf(0, 0, 0, 0))
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val owner = OverlayOwner()
    private var buttonParams: WindowManager.LayoutParams? = null
    private var receiver: BroadcastReceiver? = null
    private val dm get() = s.resources.displayMetrics

    private fun lp(w: Int, h: Int, touchable: Boolean = true) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }

    private fun compose(content: @Composable () -> Unit) = ComposeView(s).also { v ->
        v.setViewTreeLifecycleOwner(owner); v.setViewTreeSavedStateRegistryOwner(owner); v.setViewTreeViewModelStoreOwner(owner)
        v.setContent { WonderKitTheme { content() } }
    }

    fun show() {
        hide()
        if (AssistState.hidden) return
        listenToRecorder()
        val size = (AssistActions.size(s) * dm.density).toInt()
        val (sx, sy) = AssistActions.pos(s)
        val p = lp(size, size)
        p.x = (if (sx < 0) dm.widthPixels - size else sx).coerceIn(0, (dm.widthPixels - size).coerceAtLeast(0)); p.y = sy.coerceIn(0, (dm.heightPixels - size).coerceAtLeast(0))
        buttonParams = p
        val v = compose { ButtonBody(p) }
        runCatching { wm.addView(v, p) }.onSuccess { buttonView = v }
        addPanel(); AssistState.ask(s); SafeState.ask(s)
        // Ripple's cards (computer on or asleep, terminals) are posted by Ripple; ask for them now.
        runCatching { s.sendBroadcast(Intent("dev.wonderdesk.assist.REFRESH").setPackage("dev.wonderdesk.ripple")) }
    }

    /** Recording state comes from Memories; the button hides itself from the recording while it runs. */
    private fun listenToRecorder() {
        if (receiver != null) return
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { if (i.action == SafeState.STATE) { SafeState.heard(i); return }; AssistState.recording = i.getBooleanExtra("running", false); AssistState.clipMode = i.getBooleanExtra("clip", false); AssistState.writing = i.getBooleanExtra("writing", false)
                AssistState.saving = i.getBooleanExtra("saving", false); AssistState.since = i.getLongExtra("since", 0L); AssistState.seconds = i.getIntExtra("seconds", 15); AssistState.savedAt = i.getLongExtra("savedAt", 0L)
                AssistState.heardAt = System.currentTimeMillis() }
        }
        val f = IntentFilter(RecorderBridge.STATE).apply { addAction(SafeState.STATE) }
        if (android.os.Build.VERSION.SDK_INT >= 33) s.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") s.registerReceiver(receiver, f)
    }

    @Composable
    private fun ButtonBody(p: WindowManager.LayoutParams) {
        val context = LocalContext.current
        val pal = wonderPalette()
        val view = androidx.compose.ui.platform.LocalView.current
        val accent = AssistActions.accent(AssistActions.accentId(context), pal.accent)
        var pressed by remember { mutableStateOf(false) }
        var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
        var idle by remember { mutableStateOf(false) }
        LaunchedEffect(lastTouch) { idle = false; delay(2800); idle = true }
        val scale by animateFloatAsState(if (pressed) .88f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press")
        val base = AssistActions.opacity(context) / 100f
        val recordingHide = AssistState.recording && AssistActions.hideWhileRecording(context)
        // Nothing is drawn while recording, so no recording can ever contain the button; touches still reach it.
        val btnAlpha by animateFloatAsState(if (recordingHide) 0f else if (idle) base * .55f else base, tween(350), label = "alpha")
        val art = remember { context.appArt(96) }
        val squircle = RoundedCornerShape(30)
        fun doGesture(id: String) { when (id) { "menu" -> openPanel(p); "none" -> {}; else -> { if (id == "hide") view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); AssistActions.run(s, id) } } }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = btnAlpha; scaleX = scale; scaleY = scale }
            .shadow(if (recordingHide) 0.dp else 6.dp, CircleShape)
            .clip(CircleShape)
            .pointerInput(Unit) { detectTapGestures(onPress = { pressed = true; lastTouch = System.currentTimeMillis(); tryAwaitRelease(); pressed = false; lastTouch = System.currentTimeMillis() },
                onTap = { doGesture(AssistActions.gesture(context, "tap")) }, onDoubleTap = { doGesture(AssistActions.gesture(context, "double")) }, onLongPress = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); doGesture(AssistActions.gesture(context, "long")) }) }
            .pointerInput(Unit) { detectDragGestures(onDragStart = { lastTouch = System.currentTimeMillis(); pressed = false }, onDragEnd = {
                if (AssistActions.snap(context)) { p.x = if (p.x + p.width / 2 < dm.widthPixels / 2) 0 else dm.widthPixels - p.width; runCatching { wm.updateViewLayout(buttonView, p) } }
                AssistActions.setPos(context, p.x, p.y) }, onDrag = { change, d ->
                change.consume()
                p.x = (p.x + d.x.roundToInt()).coerceIn(0, (dm.widthPixels - p.width).coerceAtLeast(0)); p.y = (p.y + d.y.roundToInt()).coerceIn(0, (dm.heightPixels - p.height).coerceAtLeast(0))
                runCatching { wm.updateViewLayout(buttonView, p) } }) },
            contentAlignment = Alignment.Center) {
            // The Wonderdesk icon itself, the whole size of the button: no border, no tile behind it.
            if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        // A red dot while the screen is being recorded, and nothing for anything else.
        if (AssistState.recording && !recordingHide) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(Color(0xFFE5483C)).border(1.5.dp, Color.White, CircleShape))
        }
    }

    /** The menu is built once, right after the button, and kept ready (a 1 pixel window nobody can touch), so opening it is instant. */
    private fun addPanel() {
        if (panelView != null) return
        val p = lp(1, 1)
        p.flags = (p.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()) or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        if (android.os.Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0)
        val v = compose { PanelBody() }
        v.setOnTouchListener { _, event ->
            if (event.action == android.view.MotionEvent.ACTION_OUTSIDE) closePanel()
            false
        }
        runCatching { wm.addView(v, p) }.onSuccess { panelView = v; panelParams = p }
    }

    /** Opens the button's menu from outside (the power-button assistant gesture), showing the button first if it was hidden. */
    fun openMenuNow() {
        // Brought up by the power button: once you are done with the menu it goes away again by itself.
        summoned = AssistActions.powerOnlyActive(s)
        if (buttonParams == null || buttonView == null) { AssistState.hidden = false; show() }
        buttonParams?.let { bp -> handler.post { openPanel(bp) } }
    }

    private fun openPanel(bp: WindowManager.LayoutParams) {
        val v = panelView ?: return; val p = panelParams ?: return
        handler.removeCallbacksAndMessages(null)
        anchor.value = intArrayOf(bp.x, bp.y, bp.width, bp.height)
        p.width = minOf((356 * dm.density).toInt(), dm.widthPixels - (24 * dm.density).toInt())
        p.height = WindowManager.LayoutParams.WRAP_CONTENT
        p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        positionPanel(panelHeight)
        AssistState.ask(s); SafeState.ask(s)
        runCatching { s.sendBroadcast(Intent("dev.wonderdesk.assist.REFRESH").setPackage("dev.wonderdesk.ripple")) }
        panelOpen.value = true
    }

    private fun positionPanel(height: Int) {
        panelHeight = height
        val p = panelParams ?: return
        val v = panelView ?: return
        val insets = if (android.os.Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()) else null
        val edge = (12 * dm.density).toInt()
        val top = (insets?.top ?: (24 * dm.density).toInt()) + edge
        val bottom = dm.heightPixels - (insets?.bottom ?: (24 * dm.density).toInt()) - edge
        val left = (insets?.left ?: 0) + edge
        val right = dm.widthPixels - (insets?.right ?: 0) - edge
        val a = anchor.value
        p.x = (a[0] + a[2] / 2 - p.width / 2).coerceIn(left, (right - p.width).coerceAtLeast(left))
        val below = a[1] + a[3] + edge
        val above = a[1] - height - edge
        p.y = (if (bottom - below >= height || bottom - below >= a[1] - top) below else above)
            .coerceIn(top, (bottom - height).coerceAtLeast(top))
        runCatching { wm.updateViewLayout(v, p) }
    }

    /** The menu was opened by the power button and the button should leave with it. */
    private var summoned = false

    private fun closePanel() {
        panelOpen.value = false
        if (summoned) {
            summoned = false
            // After the closing animation and the chosen shortcut have run.
            handler.postDelayed({ AssistState.hidden = true; LockService.instance?.refreshButton() }, 420)
            return
        }
        // Let the closing animation finish, then shrink the window back so it can't catch touches.
        handler.postDelayed({
            val v = panelView ?: return@postDelayed; val p = panelParams ?: return@postDelayed
            p.width = 1; p.height = 1; p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(v, p) }
        }, 160)
    }

    @Composable
    private fun PanelBody() {
        val context = LocalContext.current
        val pal = wonderPalette()
        val accent = AssistActions.accent(AssistActions.accentId(context), pal.accent)
        val look = LocalLook.current
        val skin = remember(look, accent) { PanelSkin.of(look, accent) }
        val open = panelOpen.value
        val acts = AssistActions.live(context)
        val density = dm.density
        val cols = 4
        val panelW = minOf(356f, dm.widthPixels / density - 24f).dp
        val maxHeight = minOf(560f, dm.heightPixels / density * .68f).dp
        val scroll = rememberScrollState()
        /** Runs a control. Some stay on the panel, where you see it happen; the rest close it first. */
        fun press(id: String, close: Boolean) { if (close) { closePanel(); if (id.isNotEmpty()) handler.postDelayed({ AssistActions.run(s, id) }, 180) } else AssistActions.run(s, id) }
        AnimatedVisibility(open, enter = fadeIn(tween(90)), exit = fadeOut(tween(80))) {
                val shape = RoundedCornerShape(24.dp)
                Column(Modifier.width(panelW).heightIn(max = maxHeight).onSizeChanged { size ->
                    panelView?.post { if (panelOpen.value) positionPanel(size.height) }
                }.clip(shape).panelBackdrop(skin, moving = !rememberBatterySaver()).border(1.dp, skin.edge, shape).padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Quick controls", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = skin.text)
                        androidx.compose.material3.IconButton(onClick = { closePanel() }) { Icon(WonderIcons.Close, "Close quick controls", tint = skin.soft) }
                    }
                    // Fades out at an edge with more behind it.
                    Column(Modifier.weight(1f, fill = false).graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
                        drawContent(); val f = 26.dp.toPx(); val clear = Color.Transparent; val full = Color.Black
                        if (scroll.canScrollForward) drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(full, clear), size.height - f, size.height), androidx.compose.ui.geometry.Offset(0f, size.height - f), androidx.compose.ui.geometry.Size(size.width, f), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                        if (scroll.canScrollBackward) drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(clear, full), 0f, f), size = androidx.compose.ui.geometry.Size(size.width, f), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    }.verticalScroll(scroll)) {
                    if (open && remember(open) { AssistActions.oldAssistant(context) }) Text("Calls shrink when you open this with the power button. Tap to fix it: choose None, then Wonderdesk Launcher again.", Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(skin.tile)
                        .clickable { closePanel(); runCatching { s.startActivity(Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = skin.text)
                    if (AssistCards.enabled(context)) {
                        MemoriesControls(s, skin) { id, close -> press(id, close) }
                        RippleControls(s, skin) { id, close -> press(id, close) }
                        WayfinderControls(s, skin) { id, close -> press(id, close) }
                        AssistCardsSection(skin, scrollable = false) { closePanel() }
                    }
                    if (acts.isEmpty()) Text("Restore the default shortcuts", Modifier.padding(6.dp).clip(RoundedCornerShape(16.dp)).background(skin.tile).clickable { AssistActions.resetChosen(context) }.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = skin.accent)
                    acts.chunked(cols).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { a ->
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { press(a.id, true) }.padding(horizontal = 4.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Box(Modifier.size(42.dp).clip(CircleShape).background(skin.tile), contentAlignment = Alignment.Center) {
                                        val art = a.pkg?.let { remember(it) { context.suiteArt(it, 96) } }
                                        if (art != null) Image(art, null, Modifier.size(30.dp)) else if (a.icon != null) Icon(a.icon, null, Modifier.size(22.dp), tint = skin.accent)
                                    }
                                    Text(a.label, Modifier.padding(top = 3.dp), style = TextStyle11, color = skin.text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    }
                }
        }
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null); panelOpen.value = false
        panelView?.let { runCatching { wm.removeView(it) } }; panelView = null; panelParams = null
        buttonView?.let { runCatching { wm.removeView(it) } }; buttonView = null
    }

    fun destroy() { hide(); receiver?.let { runCatching { s.unregisterReceiver(it) } }; receiver = null; owner.destroy() }

    private val TextStyle11 = androidx.compose.ui.text.TextStyle(fontSize = 10.5.sp, lineHeight = 12.sp)
}
