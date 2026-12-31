package aeeL.kibox.ui

import aeeL.kibox.R
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/**
 * The single Activity: header, status line and primary action around one
 * [Screen] chosen by the state's mode. Holds no backend reference and does no I/O.
 */
class LauncherActivity : ComponentActivity() {

    private lateinit var model: KiboxViewModel
    private lateinit var dialogs: Dialogs
    private lateinit var host: ScreenHost

    private lateinit var icon: View
    private lateinit var backButton: View
    private lateinit var title: TextView
    private lateinit var tag: TextView
    private lateinit var checkButton: Button
    private lateinit var marker: TextView
    private lateinit var status: TextView
    private lateinit var dismiss: View
    private lateinit var content: FrameLayout
    private lateinit var scan: View
    private lateinit var primary: Button
    private lateinit var spinner: GlyphSpinner

    private var cursor: BlinkingCursor? = null
    private var shownStatus: String? = null
    private var screen: Screen? = null
    private var screenMode: Mode? = null
    private var landscape = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this)[KiboxViewModel::class.java]
        dialogs = Dialogs(this)
        host = ScreenHost(this, dialogs, model.actions, { model.state.value }, ::openStore)
        // Overrides a portrait lock in the manifest; still follows the user's rotate setting.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        enterFullscreen()
        buildShell()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (model.state.value.mode == Mode.Home) moveTaskToBack(true)
                else model.actions.back()
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.actions.refresh()
                model.state.collect { render(it) }
            }
        }
    }

    /** Only called when the manifest handles rotation; otherwise onCreate runs again. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if ((newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) != landscape) {
            stopAnimations()
            buildShell()
            render(model.state.value)
        }
        hideSystemBars()
    }

    override fun onStop() {
        stopAnimations()
        super.onStop()
    }

    override fun onDestroy() {
        dialogs.dismiss()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun buildShell() {
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        setContentView(R.layout.activity_launcher)
        screen = null

        icon = findViewById(R.id.icon)
        backButton = findViewById(R.id.back)
        title = findViewById(R.id.title)
        tag = findViewById(R.id.tag)
        checkButton = findViewById(R.id.check_updates)
        marker = findViewById(R.id.marker)
        status = findViewById(R.id.status)
        dismiss = findViewById(R.id.dismiss)
        content = findViewById(R.id.content)
        scan = findViewById(R.id.scan)
        primary = findViewById(R.id.action)
        spinner = GlyphSpinner(marker)

        for (v in listOf(marker, status, tag, findViewById<TextView>(R.id.dismiss))) {
            v.typeface = Fonts.regular(this)
        }
        for (v in listOf(findViewById(R.id.prompt), title, checkButton, primary,
            findViewById<TextView>(R.id.back))) {
            v.typeface = Fonts.medium(this)
        }

        backButton.onTap { model.actions.back() }
        checkButton.relabel(getString(R.string.check_updates))
        checkButton.contentDescription = getString(R.string.check_updates_description)
        checkButton.onTap { model.actions.checkUpdates() }
        dismiss.onTap {
            model.dismissedNote = model.state.value.note
            render(model.state.value)
        }

        val root = findViewById<View>(R.id.root)
        val pad = resources.getDimensionPixelSize(R.dimen.space_4)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(safe.left + pad, safe.top + pad, safe.right + pad, safe.bottom + pad)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun render(state: KiboxUiState) {
        val mode = state.mode
        if (screenMode != null && screenMode != mode) {
            // A dialog about the previous page must not outlive it.
            dialogs.dismiss()
            screen = null
        }
        screenMode = mode
        val active = screen ?: newScreen(mode).also { attach(it) }
        val chrome = active.bind(state)

        val home = mode == Mode.Home
        icon.show(home)
        backButton.show(!home)
        checkButton.show(home)
        checkButton.enable(!state.busy && !state.updateCheckRunning)
        title.text = chrome.title
        tag.show(chrome.tag.isNotEmpty())
        tag.text = getString(R.string.tag_format, chrome.tag)

        val action = chrome.action
        primary.show(action != null)
        if (action != null) {
            primary.relabel(action.label)
            primary.enable(action.enabled)
            primary.onTap(action.run)
        }
        scan.visibility =
            if (state.busy || state.updateCheckRunning) View.VISIBLE else View.INVISIBLE
        renderStatus(state, chrome)
    }

    private fun newScreen(mode: Mode): Screen = when (mode) {
        Mode.Home -> HomeScreen(host)
        is Mode.Game -> GameScreen(host, mode.gameId)
        Mode.Components -> ComponentsScreen(host)
    }

    private fun attach(next: Screen) {
        screen = next
        content.removeAllViews()
        // Keeps lines readable on tablets and wide landscape screens.
        val wide = !landscape && resources.configuration.screenWidthDp > 600
        content.addView(
            next.view,
            FrameLayout.LayoutParams(if (wide) dp(560) else -1, -1, android.view.Gravity.CENTER_HORIZONTAL)
        )
        if (Motion.enabled(this)) {
            next.view.alpha = 0f
            next.view.animate().alpha(1f).setDuration(160).start()
        }
    }

    private fun renderStatus(state: KiboxUiState, chrome: Chrome) {
        if (state.note !== model.dismissedNote) model.dismissedNote = null
        val note = state.note?.takeIf { it !== model.dismissedNote }
        var noteShown = false
        when {
            state.busy -> message(null, R.color.accent, getString(R.string.working))
            state.updateCheckRunning ->
                message(null, R.color.accent, getString(R.string.checking))
            note != null -> {
                noteShown = true
                toned(note.tone, note.text)
            }
            chrome.loading -> message(null, R.color.accent, chrome.idle)
            else -> toned(chrome.idleTone, chrome.idle)
        }
        dismiss.show(noteShown)
    }

    private fun toned(tone: Tone, text: String) {
        when (tone) {
            Tone.OK -> message(Glyph.OK, R.color.ok, text, blink = true)
            Tone.WARN -> message(Glyph.WARN, R.color.warn, text)
            Tone.ERR -> message(Glyph.ERR, R.color.err, text)
        }
    }

    /** First line is the headline, the rest is dimmed. A null glyph spins. */
    private fun message(glyph: String?, tint: Int, value: String, blink: Boolean = false) {
        val key = "$glyph|$value"
        if (key == shownStatus) return
        stopAnimations()
        shownStatus = key
        marker.setTextColor(color(tint))
        if (glyph == null) spinner.start() else marker.text = glyph
        val text = SpannableStringBuilder(value)
        val cut = value.indexOf('\n')
        if (cut >= 0) {
            text.setSpan(
                ForegroundColorSpan(color(R.color.text_dim)),
                cut, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (blink) {
            text.append(' ').append(Glyph.CURSOR)
            val span = BlinkSpan(color(R.color.accent))
            text.setSpan(span, value.length + 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            cursor = BlinkingCursor(status, span).also { it.start() }
        }
        status.text = text
        status.contentDescription = value
    }

    private fun stopAnimations() {
        spinner.stop()
        cursor?.stop()
        cursor = null
        shownStatus = null
    }

    private fun openStore(packageName: String) {
        val urls = listOf(
            "market://details?id=$packageName",
            "https://play.google.com/store/apps/details?id=$packageName"
        )
        for (url in urls) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                return
            } catch (e: ActivityNotFoundException) {
                // Try the next address.
            }
        }
        Toast.makeText(this, R.string.no_store, Toast.LENGTH_LONG).show()
    }

    private fun enterFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
