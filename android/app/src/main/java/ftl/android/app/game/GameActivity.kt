package ftl.android.app.game

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ftl.android.AndroidHost
import ftl.android.GameFiles
import ftl.android.ModSession
import ftl.android.app.FtlApplication
import ftl.android.app.MemoryNotice
import ftl.android.app.log.DebugLog
import ftl.android.audio.AudioMixer
import ftl.browser.BrowserEngine
import ftl.android.app.mods.ModLaunch
import ftl.android.app.sync.SyncEngine
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import xyz.znix.xftl.savegame.RunLoadException

/**
 * Plays one save. The engine runs on the game thread (GameView); this activity forwards input and lifecycle to it and saves on
 * every pause, so a process killed in the background loses nothing (the save is already on the device).
 */
class GameActivity : Activity() {
    private lateinit var view: GameView
    private lateinit var renderer: GameRenderer
    private lateinit var input: Input
    private lateinit var loading: TextView
    private var session: GameSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var closing = false

    private val host = object : AndroidHost {
        // xml is null when the engine removed the file: a new run or a destroyed ship clears the run, as on the website.
        override fun onSave(kind: String, xml: String?) { session?.onSave(kind, xml) }
        override fun exit() { runOnUiThread { saveAndClose() } }
        override fun luaExit(source: String) { runOnUiThread { onLuaExit(source) } }
        override fun openUrl(url: String) { runOnUiThread { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } } }
        override fun setWindowTitle(title: String) { runOnUiThread { setTitle(title) } }
        override fun luaLog(kind: Int, text: String) { Log.println(if (kind >= 2) Log.WARN else Log.INFO, "FTL-Lua", text) }
        override fun debugEvent(category: String, name: String, payload: String, severity: String) {
            if (severity != "info") Log.w("FTL", "$category/$name $payload")
        }
        override fun checkpointPut(name: String, xml: String) {
            getSharedPreferences("checkpoints", Context.MODE_PRIVATE).edit().putString(name, xml).apply()
        }
        override fun checkpointGet(name: String): String? = getSharedPreferences("checkpoints", Context.MODE_PRIVATE).getString(name, null)
        override fun haptic(kind: Int, count: Int) = haptics.play(kind, count)
    }
    /** Settings > Haptics as it was when this game started. */
    private val haptics by lazy { Haptics.load(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = FtlApplication.app
        val id = intent.getStringExtra(EXTRA_SAVE) ?: return finish()
        val save = app.store.get(id) ?: return finish()
        session = GameSession(save) { id -> app.sync.written(id) }
        app.sync.playing = save.id
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        AndroidHost.set(host)
        loading = TextView(this).apply {
            text = "Loading FTL…"
            setTextColor(0xFFE6E6E6.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF000000.toInt())
        }
        frame = FrameLayout(this).apply {
            addView(loading, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        setContentView(frame)
        // Back is FTL's Escape. From Android 13 it arrives here, not as a key event (predictive back).
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { if (::input.isInitialized) input.escape() }
        }
        scope.launch(Dispatchers.Main) {
            try {
                // A modded save: its archives merged over the game data first (web/mods/boot.mjs does the same).
                val launch = if (save.setup.vanilla) null else withContext(Dispatchers.IO) {
                    ModLaunch.prepare(app.filesDir, app.gameData, app.mods, save.setup, app.assets) { msg -> runOnUiThread { loading.text = msg } }
                }
                modLaunch = launch
                launch?.warnings?.forEach { Log.i("FTL", "Mod merge: $it") }
                // Ask before running (sweep M1b): scripts that use io, os, debug or package wait for the player's Run.
                ftl.android.LuaLibs.current = null
                if (launch != null && !allowLuaLibraries(launch)) {
                    finish()
                    return@launch
                }
                GameFiles.install(launch?.files ?: app.gameData.files())
                ModSession.current = launch?.session
                startGame(save.setup)
            } catch (e: ModLaunch.MissingMods) {
                showError(e, "Mods missing")
            } catch (e: Exception) {
                Log.e("FTL", "Modded start failed", e)
                DebugLog.caught("The modded start failed", e)
                showError(e)
            } catch (e: OutOfMemoryError) {
                Log.e("FTL", "Modded start ran out of memory", e)
                DebugLog.caught("The modded start ran out of memory", e)
                showError(e)
            }
        }
    }

    private lateinit var frame: FrameLayout
    private var modLaunch: ModLaunch? = null

    /** Scans the session's scripts, asks about the mods not yet allowed, and sets this game's sandbox (LuaLibs). */
    private suspend fun allowLuaLibraries(launch: ModLaunch): Boolean {
        val real = ftl.android.app.mods.LuaSandbox.unsandboxed(this)
        val found = withContext(Dispatchers.IO) {
            ftl.mods.LuaScan.scanLaunch(launch.mods.map { it.label }, launch.mods.map { it.sha256 }, launch.session.scripts,
                { launch.files.read(it) }, launch.scriptOwners)
        }
        val asking = found.filter { !ftl.android.app.mods.LuaSandbox.allowed(this, it.sha256, real) }
        if (asking.isNotEmpty()) {
            val yes = suspendCancellableCoroutine { done ->
                AlertDialog.Builder(this)
                    .setTitle(if (asking.size == 1) "Run this mod's scripts?" else "Run these mods' scripts?")
                    .setMessage(ftl.mods.LuaScan.promptText(asking, real).joinToString("\n\n"))
                    .setPositiveButton("Run") { _, _ -> done.resume(true) }
                    .setNegativeButton("Don't run") { _, _ -> done.resume(false) }
                    .setCancelable(false)
                    .show()
            }
            if (!yes) return false
            for (m in asking) ftl.android.app.mods.LuaSandbox.setAnswer(this, m.sha256, if (real) "real" else "run")
        }
        // Real files and a shell only for the scripts of mods allowed with the sandbox off; everything else stays inside.
        val approved = launch.mods.indices.filter { real && ftl.android.app.mods.LuaSandbox.answer(this, launch.mods[it].sha256) == "real" }.toSet()
        val sources = launch.scriptOwners.filter { it.value in approved }.keys.toList()
        val folder = ftl.android.app.mods.LuaSandbox.folder(this).apply { mkdirs() }
        ftl.android.LuaLibs.current = ftl.android.LuaLibs(folder.path, real, filesDir.path, sources)
        return true
    }

    /** A mod script called os.exit (the original closes FTL): nothing more is saved, the launcher names the mod. */
    private fun onLuaExit(source: String) {
        if (closing) return
        session?.frozen = true
        val launch = modLaunch
        val mod = launch?.scriptOwners?.get(source)?.let { launch.mods.getOrNull(it)?.label } ?: source.ifEmpty { "A mod" }
        AlertDialog.Builder(this).setCancelable(false).setTitle("The game was closed by a mod")
            .setMessage("$mod's script called os.exit, which closes the game in the original. Your last save is kept.")
            .setPositiveButton("Back to the launcher") { _, _ -> closing = true; setResult(RESULT_OK, Intent().putExtra(EXTRA_SAVE, session?.id).putExtra(EXTRA_CLOSED, true)); finish() }
            .show()
    }

    /**
     * Wide and Custom keep the controls clear of a camera cutout: the part of the cutout's safe insets that falls on the
     * game view, in canvas units (HudLayout). The picture itself still covers the whole view.
     */
    private fun safeArea(fit: ScreenFit, frameW: Int, frameH: Int, viewW: Int, viewH: Int) {
        val layout = xyz.znix.xftl.game.HudLayout
        if (fit.layout == ScreenFit.Layout.ORIGINAL || viewW <= 0) {
            layout.safeLeft = 0; layout.safeRight = 0
            return
        }
        // display cutouts exist from Android 9 (API 28)
        var insetLeft = 0
        var insetRight = 0
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val cutout = window.decorView.rootWindowInsets?.displayCutout
            insetLeft = cutout?.safeInsetLeft ?: 0
            insetRight = cutout?.safeInsetRight ?: 0
        }
        val left = (frameW - viewW) / 2
        val unit = fit.canvasWidth(viewW, viewH) / viewW.toFloat()
        layout.safeLeft = ((insetLeft - left).coerceAtLeast(0) * unit).toInt()
        layout.safeRight = ((insetRight - (frameW - left - viewW)).coerceAtLeast(0) * unit).toInt()
    }

    /** A setup's name as the save list's badge has it. */
    private fun setupName(setup: ftl.saves.Setup): String =
        if (setup.vanilla) "No mods" else if (setup.mods.size == 1) setup.mods[0].name else "${setup.mods.size} mods"

    private fun startGame(setup: ftl.saves.Setup) {
        val app = FtlApplication.app
        val fit = ScreenFit.load(this)
        // Settings > Screen's layout of the flight controls (HudLayout) as it is now, Custom's places of this save's mod setup
        // (SetupPlaces); the arranger's Done keeps them for the setup.
        val setupKey = setup.key
        val places = ScreenFit.setupPlaces(this)
        places.migrate(runCatching { app.store.list().map { it.setup.key } }.getOrDefault(emptyList()) + setupKey)
        ScreenFit.noteSetup(this, setupKey, setupName(setup))
        xyz.znix.xftl.game.HudLayout.configure(fit.layout.key, places.places(setupKey))
        xyz.znix.xftl.game.HudLayout.arrangeRequested = fit.layout == ScreenFit.Layout.CUSTOM && ScreenFit.arrangeRequested(this)
        if (xyz.znix.xftl.game.HudLayout.arrangeRequested) ScreenFit.requestArrange(this, false)
        val appContext = applicationContext
        xyz.znix.xftl.game.HudLayout.onSaved = { text -> ScreenFit.savePlaces(appContext, setupKey, text) }
        renderer = GameRenderer(
            fit = fit,
            screenH = ScreenFit.screenSize(this).second,
            start = {
                val s = session!!
                val saved = app.store.get(s.id)
                val run = saved?.run ?: s.runXml
                BrowserEngine.consoleConfig(ConsoleButton.enabled(this))
                BrowserEngine.start(run?.contains("enableAE=\"true\"") ?: true, run, saved?.profile ?: s.profileXml, app.store.settings())
                // Hyperspace's start-up error boxes: the screen stays black and the game waits until the last is closed.
                val boxes = BrowserEngine.hsErrorBoxes().toList()
                if (boxes.isNotEmpty()) {
                    renderer.held = true
                    runOnUiThread { HsErrorBox.showAll(this, boxes) { renderer.held = false } }
                }
            },
            onReady = { runOnUiThread { loading.visibility = View.GONE } },
            onError = { e -> runOnUiThread { showError(e) } },
            onKeyboard = { show, focusY -> runOnUiThread { view.showKeyboard(show, focusY) } },
            onDropped = { names ->
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Some content is missing")
                        .setMessage("Removed from the run, as the current game files or mods lack it:\n\n" + names.joinToString("\n"))
                        .setPositiveButton("OK", null)
                        .show()
                }
            },
            // Settings > Magnifier as it was when this game started; its haptic is Settings > Haptics' Magnifier.
            magnifier = Magnifier.forGame(Magnifier.enabled(this)),
            onMagnifier = { haptics.play(xyz.znix.xftl.game.TouchHaptics.MAGNIFIER, 1) },
            // Settings > Pinch to zoom as it was when this game started; a minimap dragged elsewhere is kept there.
            zoom = Zoom.load(this).let { settings ->
                Zoom.forGame(Zoom.enabled(this), settings) { x, y -> Zoom.save(applicationContext, Zoom.load(applicationContext).copy(placeX = x, placeY = y)) }
            },
        )
        input = Input(renderer)
        view = GameView(this, renderer).apply {
            input = this@GameActivity.input
            setOnTouchListener { _, e -> this@GameActivity.input.onTouch(e) }
            setOnGenericMotionListener { _, e -> this@GameActivity.input.onMouse(e) }
        }
        // The view is the picture: what is left of the screen around it is black. A finger there is not a game finger,
        // but the frame must take it: an unclaimed first finger leaves every later one with no target in this window.
        frame.setOnTouchListener { _, e -> this@GameActivity.input.onFrameTouch(e, view) }
        val place = {
            if (frame.width > 0 && frame.height > 0) {
                val (w, h) = fit.viewSize(frame.width, frame.height)
                val now = view.layoutParams
                if (now.width != w || now.height != h) view.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
                safeArea(fit, frame.width, frame.height, w, h)
                consoleButton?.place(frame.width, frame.height)
            }
        }
        frame.addView(view, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        // The debug console's floating >_ button (launcher setting "Debug console", docs/CONSOLE.md).
        if (ConsoleButton.enabled(this)) {
            consoleButton = ConsoleButton(this) { view.queueEvent { if (BrowserEngine.running()) BrowserEngine.consoleToggle() } }
            frame.addView(consoleButton)
            frame.postDelayed(::watchFlight, 400)
        }
        place()
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> frame.post { place() } }
        AudioMixer.get().start()
        // The engine reports the game's moments only when one of them is switched on (Settings > Haptics).
        xyz.znix.xftl.game.GameHaptics.on = haptics.kind != Haptics.Kind.NONE && haptics.settings.gameMoments
        if (resumed) resumeGame()
    }

    private var consoleButton: ConsoleButton? = null

    /** The >_ button shows while a run is on screen (not in the menus or the hangar). */
    private fun watchFlight() {
        val button = consoleButton ?: return
        if (isDestroyed) return
        if (resumed) view.queueEvent {
            val flying = BrowserEngine.running() && BrowserEngine.inFlight()
            runOnUiThread { button.visibility = if (flying) View.VISIBLE else View.GONE }
        }
        frame.postDelayed(::watchFlight, 400)
    }

    private var heartbeat: Job? = null

    /** While playing, the lock heartbeat tells this device when another one has overridden it. */
    private fun startHeartbeat() {
        val app = FtlApplication.app
        val id = session?.id ?: return
        heartbeat?.cancel()
        heartbeat = scope.launch {
            while (isActive) {
                when (val r = app.sync.heartbeat(id)) {
                    is SyncEngine.LockResult.Overridden -> { overridden(r.by, r.at); return@launch }
                    // Started offline and someone else holds it now: play on here; the launcher asks afterwards.
                    is SyncEngine.LockResult.Held -> return@launch
                    else -> {}
                }
                delay(60_000)
            }
        }
    }

    /** Another device took this save: stop at once; nothing this game still has is kept (docs/SAVES.md, "Locks"). */
    private suspend fun overridden(by: ftl.saves.LockInfo?, at: String?) {
        val s = session ?: return
        s.frozen = true
        withContext(Dispatchers.Main) {
            renderer.suspended = true
            view.queueEvent { if (BrowserEngine.running()) BrowserEngine.shutdown() }
            AlertDialog.Builder(this@GameActivity)
                .setTitle(ftl.android.app.SaveWords.words("overriddenTitle"))
                .setMessage(ftl.android.app.SaveWords.overridden(by?.device, at))
                .setPositiveButton("Back to saves") { _, _ ->
                    scope.launch { runCatching { FtlApplication.app.sync.acknowledgeOverride(s.id, at) } }
                    closing = true
                    finish()
                }
                .setCancelable(false)
                .show()
        }
    }

    private var resumed = false

    // Audio focus: a call or another app's sound silences the game until the focus returns; a short ducking request
    // is left to the system to duck.
    @Volatile private var focusLost = false
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> focusLost = false
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> focusLost = true
                }
                Log.i("FTL", "Audio focus change $change")
                applySilence()
            }
            .build()
    }

    // In the background the game stands still and so do its sounds. Without the focus on screen the game goes on, and
    // its sounds with it, unheard: held sources would fill the engine's voices and all sound at once afterwards.
    private fun applySilence() {
        AudioMixer.get().setPaused(!resumed)
        AudioMixer.get().setMuted(focusLost)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        haptics.foreground = true
        MemoryNotice.playing(this)
        if (::view.isInitialized) resumeGame()
    }

    private fun resumeGame() {
        startHeartbeat()
        session?.setRunning(true)
        focusLost = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_FAILED
        applySilence()
        view.onResume()
        view.queueEvent { if (BrowserEngine.running()) BrowserEngine.focusChanged(true) }
    }

    override fun onPause() {
        resumed = false
        haptics.foreground = false
        MemoryNotice.left(this)
        if (::view.isInitialized) {
            // As the page does when it is hidden: release input and save; the save reaches the device store before the
            // game thread pauses.
            input.releaseFingers()
            onGlThread {
                if (BrowserEngine.running()) {
                    BrowserEngine.resetInput()
                    BrowserEngine.focusChanged(false)
                    BrowserEngine.save()
                }
            }
            session?.flush()
            session?.setRunning(false)
            heartbeat?.cancel()
            applySilence()
            audioManager.abandonAudioFocusRequest(focusRequest)
            view.onPause()
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::view.isInitialized) view.queueEvent { if (BrowserEngine.running()) BrowserEngine.focusChanged(hasFocus) }
    }

    override fun onDestroy() {
        if (::view.isInitialized) {
            onGlThread { if (BrowserEngine.running()) BrowserEngine.shutdown() }
            view.shutdown()
            AudioMixer.get().reset()
            AudioMixer.get().stop()
        }
        session?.let { s ->
            s.close()
            if (FtlApplication.app.sync.playing == s.id) FtlApplication.app.sync.playing = null
            if (!s.frozen) FtlApplication.app.sync.finish(s.id)
        }
        scope.cancel()
        modLaunch?.close()
        ModSession.current = null
        xyz.znix.xftl.game.GameHaptics.on = false
        AndroidHost.set(null)
        super.onDestroy()
    }

    /** Runs on the game thread and waits for it (at most two seconds). */
    private fun onGlThread(action: () -> Unit) {
        val done = CountDownLatch(1)
        view.queueEvent {
            try { action() } catch (e: Throwable) { Log.e("FTL", "GL task failed", e) } finally { done.countDown() }
        }
        done.await(2, TimeUnit.SECONDS)
    }

    /** The engine quit (its menu's Quit): save, then back to the launcher. */
    private fun saveAndClose() {
        if (closing) return
        closing = true
        session?.flush()
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SAVE, session?.id).putExtra(EXTRA_CLOSED, true))
        finish()
    }

    // Below Android 13 Back only comes as this key; from 13 the callback in onCreate has it.
    @SuppressLint("GestureBackNavigation")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            // From Android 13 the back callback (onCreate) handles it; the key event must not toggle the menu again.
            if (Build.VERSION.SDK_INT < 33 && event.action == KeyEvent.ACTION_UP) input.escape()
            return true
        }
        val handled = when (event.action) {
            KeyEvent.ACTION_DOWN -> input.onKey(event.keyCode, event, true)
            KeyEvent.ACTION_UP -> input.onKey(event.keyCode, event, false)
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        if (ev.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) input.onMouse(ev) else super.dispatchGenericMotionEvent(ev)

    private fun showError(e: Throwable, title: String = "The game stopped") {
        // A taken-over game shows only the takeover notice.
        if (isFinishing || session?.frozen == true) return
        val dialog = AlertDialog.Builder(this).setCancelable(false).setPositiveButton("Back to saves") { _, _ -> finish() }
        val id = session?.id
        when {
            MemoryNotice.isOutOfMemory(e) -> dialog.setTitle(MemoryNotice.RAN_OUT_TITLE).setMessage(MemoryNotice.RAN_OUT_TEXT)
            e is ModLaunch.MissingMods -> dialog.setTitle(title).setMessage(e.message ?: "")
            importFailure(e) != null -> dialog.setTitle("This import cannot be played").setMessage(importFailure(e) + "\n\nThe save keeps the files from the original game.")
            causedByTheRun(e) && id != null -> dialog.setTitle("This run cannot be loaded")
                .setMessage("It is damaged, or it was made for other game files or mods.")
                .setNegativeButton("Delete this save") { _, _ -> deleteAsked = id; finish() }
            else -> dialog.setTitle(title).setMessage("Your last save is kept. To report this, export the log under Settings > Advanced.\n\n" + (e.message ?: e.javaClass.simpleName))
        }
        dialog.show()
    }

    /** The reason a save imported from the original game does not convert (NativeImport.Failed), for the player. */
    private fun importFailure(e: Throwable): String? {
        var t: Throwable? = e
        repeat(16) {
            if (t is xyz.znix.xftl.vanillasave.NativeImport.Failed) return t?.message
            t = t?.cause ?: return null
        }
        return null
    }

    private fun causedByTheRun(e: Throwable): Boolean {
        var t: Throwable? = e
        repeat(16) {
            if (t == null) return false
            if (t is RunLoadException) return true
            t = t?.cause
        }
        return false
    }

    companion object {
        const val EXTRA_SAVE = "save"
        const val EXTRA_CLOSED = "closed"

        /** The save the player chose to delete after its run would not load; the launcher asks the usual question. */
        @Volatile var deleteAsked: String? = null

        fun intent(context: Context, saveId: String) = Intent(context, GameActivity::class.java).putExtra(EXTRA_SAVE, saveId)
    }
}
