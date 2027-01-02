package aeeL.kibox.ui

import aeeL.kibox.R
import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat

/* Shared view building blocks. Views are created once and updated in place. */

/** What a screen needs in order to draw and to talk back. */
class ScreenHost(
    val context: Context,
    val dialogs: Dialogs,
    val actions: KiboxActions,
    val state: () -> KiboxUiState,
    val openStore: (String) -> Unit,
    val pickExportZip: (String, Int) -> Unit,
    val pickImportZip: (String, Int) -> Unit,
) {
    var landscape = false
    var insetTop = 0

    /** What the full-screen loader says while the last action runs. */
    var busyLabel: String? = null

    private val icons = HashMap<String, Drawable>()

    /** Re-checks at tap time, so a late confirmation cannot overlap other work. */
    fun ifIdle(label: String? = null, action: KiboxActions.() -> Unit) {
        if (state().busy) return
        busyLabel = label
        actions.action()
    }

    /** A new instance per call: views of different sizes must not share bounds. */
    fun icon(game: GameCard): Drawable {
        if (game.deviceInstalled) {
            try {
                val cached = icons[game.packageName]
                    ?: context.packageManager.getApplicationIcon(game.packageName)
                        .also { icons[game.packageName] = it }
                return cached.constantState?.newDrawable(context.resources) ?: cached
            } catch (t: Throwable) {
                // Fall through to the initials tile.
            }
        }
        return InitialsDrawable(context, initials(game.displayName))
    }
}

class PrimaryAction(
    val label: String,
    val enabled: Boolean,
    val solid: Boolean = false,
    val run: () -> Unit
)

/** The parts of the shell that the current screen decides. */
class Chrome(
    val title: String,
    val idle: String,
    val idleTone: Tone = Tone.OK,
    val action: PrimaryAction? = null,
    val loading: Boolean = false
)

interface Screen {
    val view: View

    /** Shown beside the screen in landscape instead of inside it. */
    val hero: View? get() = null

    fun bind(state: KiboxUiState): Chrome
}

interface Holder {
    val view: View
}

/** A column whose rows are reused by key, so progress ticks keep focus and scroll. */
class KeyedColumn(context: Context) : LinearLayout(context) {

    private val holders = HashMap<Any, Holder>()

    var itemParams: () -> LayoutParams = { context.spaced() }

    init {
        orientation = VERTICAL
    }

    fun <T, H : Holder> submit(
        items: List<T>, key: (T) -> Any, create: (T) -> H, bind: (H, T) -> Unit
    ) {
        holders.keys.retainAll(items.map(key).toSet())
        items.forEachIndexed { index, item ->
            @Suppress("UNCHECKED_CAST")
            val holder = holders.getOrPut(key(item)) { create(item) } as H
            if (getChildAt(index) !== holder.view) {
                (holder.view.parent as? ViewGroup)?.removeView(holder.view)
                addView(holder.view, index, itemParams())
            }
            bind(holder, item)
        }
        while (childCount > items.size) removeViewAt(childCount - 1)
    }
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.color(res: Int): Int = ContextCompat.getColor(this, res)

fun Context.spaced(top: Int = 8) =
    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

fun Context.column(vararg children: View) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    children.forEach { addView(it, context.spaced()) }
}

fun Context.scrolling(content: View) = ScrollView(this).apply {
    isVerticalScrollBarEnabled = false
    addView(content)
}

fun Context.label(
    value: CharSequence = "",
    style: Int = R.style.Term_Text,
    tint: Int? = null,
    medium: Boolean = false
) = TextView(this, null, 0, style).apply {
    text = value
    typeface = if (medium) Fonts.medium(context) else Fonts.regular(context)
    if (tint != null) setTextColor(context.color(tint))
}

fun Context.caption(value: CharSequence = "") = label(value, R.style.Term_Text_Caption)

/** Terminal-style section header: "$ ls ruang/". */
fun Context.section(command: Int): TextView {
    val value = SpannableStringBuilder(getString(R.string.section_format, getString(command)))
    value.setSpan(
        ForegroundColorSpan(color(R.color.accent)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    )
    return label(value, tint = R.color.text_dim).apply {
        setPadding(0, context.dp(12), 0, context.dp(4))
        ViewCompat.setAccessibilityHeading(this, true)
    }
}

fun Context.button(text: String, danger: Boolean = false, onClick: () -> Unit) =
    Button(this, null, 0, if (danger) R.style.Term_Button_Danger else R.style.Term_Button).apply {
        typeface = Fonts.medium(context)
        relabel(text)
        onTap(onClick)
    }

fun Button.relabel(value: String) {
    text = context.getString(R.string.action_format, value)
    contentDescription = value
}

fun View.onTap(action: () -> Unit) = setOnClickListener {
    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    action()
}

fun View.enable(on: Boolean) {
    isEnabled = on
    alpha = if (on) 1f else 0.4f
}

fun View.show(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

/** Joins lines into one text, tinting those that carry a color resource. */
fun Context.lines(vararg parts: Pair<String, Int?>): CharSequence {
    val out = SpannableStringBuilder()
    for ((text, tint) in parts) {
        if (out.isNotEmpty()) out.append('\n')
        val start = out.length
        out.append(text)
        if (tint != null) {
            out.setSpan(
                ForegroundColorSpan(color(tint)), start, out.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }
    return out
}

/** A hairline box with its name sitting on the top border. */
fun Context.panel(title: TextView, body: View) = FrameLayout(this).apply {
    body.setBackgroundResource(R.drawable.bg_outline)
    body.setPadding(dp(10), dp(14), dp(10), dp(10))
    addView(body, FrameLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
    title.setBackgroundColor(color(R.color.background))
    title.setPadding(dp(6), 0, dp(6), 0)
    ViewCompat.setAccessibilityHeading(title, true)
    addView(title, FrameLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
}

/** An app icon with rounded corners, silent for screen readers. */
fun Context.iconView() = ImageView(this).apply {
    scaleType = ImageView.ScaleType.FIT_CENTER
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.22f)
        }
    }
    clipToOutline = true
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** A 48dp button that shows one symbol. */
fun Context.square(symbol: String, description: String, onClick: () -> Unit) =
    button(symbol, onClick = onClick).apply {
        text = symbol
        contentDescription = description
        minWidth = dp(48)
        minimumWidth = dp(48)
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
    }

private fun PackageState.Downloading.percent(): Int? {
    val total = totalBytes ?: return null
    if (total <= 0L) return null
    return (bytesRead * 100 / total).toInt().coerceIn(0, 100)
}

private fun Context.phaseName(phase: Phase) = getString(
    when (phase) {
        Phase.DOWNLOADING -> R.string.phase_downloading
        Phase.VERIFYING -> R.string.phase_verifying
        Phase.EXTRACTING -> R.string.phase_extracting
        Phase.INSTALLING -> R.string.phase_installing
    }
)

/** A failed or running update still counts as installed while a version is reported. */
val GameCard.modInstalled: Boolean
    get() = mod is PackageState.Idle ||
        mod !is PackageState.NotInstalled && modVersionName != null

/** One-line form of a running download or install. */
fun Context.progressLine(state: PackageState): String = when (state) {
    is PackageState.Downloading -> state.percent()
        ?.let { getString(R.string.progress_percent, phaseName(state.phase), it) }
        ?: getString(R.string.progress_busy, phaseName(state.phase))
    is PackageState.Installing -> state.label.ifBlank {
        getString(R.string.progress_busy, getString(R.string.phase_installing))
    }
    else -> ""
}

/** Mod status text and color for a game. */
fun Context.modStatus(game: GameCard): Pair<String, Int> = when (val mod = game.mod) {
    PackageState.NotInstalled -> getString(R.string.mod_not_downloaded) to R.color.text_dim
    PackageState.Idle ->
        if (game.updateAvailable) getString(R.string.mod_update_available) to R.color.warn
        else (game.modVersionName?.let { getString(R.string.mod_version, it) }
            ?: getString(R.string.mod_installed)) to R.color.ok
    is PackageState.Downloading, is PackageState.Installing ->
        progressLine(mod) to R.color.accent
    is PackageState.Failed -> getString(R.string.mod_failed, mod.message) to R.color.err
}

/** Progress bar, bytes, failure message and retry. Hidden when there is nothing to report. */
class PackageProgress(private val context: Context) : Holder {
    private val headline = context.label(medium = true)
    private val bar = context.label(tint = R.color.accent)
    private val scan = ScanBar(context)
    private val detail = context.caption()
    private var onRetry: () -> Unit = {}
    private val retry = context.button(context.getString(R.string.retry)) { onRetry() }
    override val view = context.column(headline, bar).apply {
        addView(scan, LinearLayout.LayoutParams(-1, context.dp(2)).apply { topMargin = context.dp(8) })
        addView(detail, context.spaced(4))
        addView(retry, context.spaced())
    }

    fun bind(state: PackageState, busy: Boolean, retryAction: () -> Unit) {
        onRetry = retryAction
        val failed = state as? PackageState.Failed
        view.show(state.working || failed != null)
        headline.setTextColor(context.color(if (failed != null) R.color.err else R.color.text))
        headline.text =
            if (failed != null) context.getString(R.string.failed_format, failed.message)
            else context.progressLine(state)

        val download = state as? PackageState.Downloading
        val percent = download?.percent()
        bar.show(percent != null)
        if (percent != null) bar.text = "█".repeat(percent / 5) + "░".repeat(20 - percent / 5)
        bar.contentDescription = headline.text
        scan.show(state.working && percent == null)

        val total = download?.totalBytes
        detail.show(download != null && (download.bytesRead > 0 || total != null))
        if (download != null) {
            val read = Formatter.formatShortFileSize(context, download.bytesRead)
            detail.text =
                if (total != null) context.getString(
                    R.string.progress_bytes, read, Formatter.formatShortFileSize(context, total)
                )
                else context.getString(R.string.progress_bytes_read, read)
        }
        retry.show(failed?.retryable == true)
        retry.enable(!busy)
    }
}
