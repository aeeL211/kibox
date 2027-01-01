/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 * Keep listeners as classes, not lambdas.
 */

package aeeL.mods.ui

import aeeL.mods.data.MenuBackend
import aeeL.mods.domain.FeatureEntry
import aeeL.mods.domain.FeatureIds
import aeeL.mods.domain.FeaturePage
import aeeL.mods.natives.init as bridgeInit
import aeeL.mods.util.Log
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.util.SparseIntArray
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

private const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT

@Suppress("DEPRECATION")
class Menu(private val context: Context) {
    companion object {
        private const val TAG = "Menu"

        private const val MENU_WIDTH_DP = 320

        private const val PANEL_WINDOW_SHARE = 0.4f

        private const val MENU_HEIGHT_DP = 260

        private const val WAIT_INITIAL_MS = 500L
        private const val WAIT_LIB_MS = 600L

        private const val OPEN_REFRESH_DELAY_MS = 48L

        private const val ICON_FADE_MS = 140L

        private const val SWAP_FAILSAFE_MS = 700L

        private const val TICK_INTERVAL_MS = 1000L
    }

    private val backend = MenuBackend(context)
    private lateinit var floatingIcon: FloatingIcon

    private lateinit var rootContainer: RelativeLayout
    private lateinit var expandedPanel: LinearLayout
    private lateinit var panelFrame: LinearLayout
    private lateinit var featureContainer: LinearLayout
    private lateinit var settingsContainer: LinearLayout
    private lateinit var sectionContainer: LinearLayout
    private lateinit var bodyHost: FrameLayout

    private lateinit var railHost: ScrollView
    private lateinit var rail: CategoryRail
    private val pages = ArrayList<LinearLayout>()
    private val pageScroll = SparseIntArray()
    private var pageIndex = 0
    private var targetPage = 0
    private lateinit var rootFrame: FrameLayout

    private lateinit var scrollView: ScrollView
    private lateinit var settingsScroll: ScrollView
    private var settingsOpen = false
    private var skipLibraryWait = false
    private val menuDialog: MenuDialog
    private var isDestroyed = false

    private val displayResetters = ArrayList<Runnable>()

    private val tickHandler = Handler(Looper.getMainLooper())
    private val monitors = ArrayList<Runnable>()
    private var isTickRunning = false

    private var renderHidden = false

    private var pageSwapping = false

    private val tick = object : Runnable {
        override fun run() {
            if (!isTickRunning) {
                return
            }
            if (expandedPanel.visibility == View.VISIBLE) {
                runMonitors()
            }
            tickHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    private val refreshOnOpen = object : Runnable {
        override fun run() {
            if (!isDestroyed && expandedPanel.visibility == View.VISIBLE) {
                runMonitors()
            }
        }
    }

    private val releaseSwap = object : Runnable {
        override fun run() {
            pageSwapping = false
            tickHandler.removeCallbacks(this)
        }
    }

    private fun runMonitors() {
        val count = monitors.size
        for (i in 0 until count) {
            try {
                monitors[i].run()
            } catch (t: Throwable) {
                Log.d(TAG, "Observer failed", t)
            }
        }
    }

    private fun registerMonitor(r: Runnable) {
        monitors.add(r)
    }

    private fun startTick() {
        if (isTickRunning) {
            return
        }
        isTickRunning = true
        tickHandler.postDelayed(tick, TICK_INTERVAL_MS)
    }

    private fun visiblePage(): ViewGroup {
        if (settingsOpen) {
            return settingsContainer
        }
        if (pageIndex >= 0 && pageIndex < pages.size) {
            return pages[pageIndex]
        }
        return featureContainer
    }

    private fun expandMenu() {
        floatingIcon.setIconAnimation(false)
        floatingIcon.container.animate().cancel()
        expandedPanel.visibility = View.VISIBLE
        floatingIcon.container.visibility = View.VISIBLE
        Transition.panelOpen(
            expandedPanel,
            floatingIcon.container,
            floatingIcon.iconAlpha,
            object : Runnable {
                override fun run() {
                    floatingIcon.container.visibility = View.GONE
                }
            }
        )
        Motion.cascade(visiblePage(), true)
        tickHandler.removeCallbacks(refreshOnOpen)
        tickHandler.postDelayed(refreshOnOpen, Transition.MORPH_OPEN_MS + OPEN_REFRESH_DELAY_MS)
    }

    private fun collapseMenu(hideIcon: Boolean) {
        if (expandedPanel.visibility != View.VISIBLE) {
            return
        }
        tickHandler.removeCallbacks(refreshOnOpen)
        floatingIcon.container.animate().cancel()
        floatingIcon.container.visibility = View.VISIBLE
        floatingIcon.setIconAnimation(!hideIcon)
        Transition.panelClose(
            expandedPanel,
            floatingIcon.container,
            !hideIcon,
            floatingIcon.iconAlpha,
            object : Runnable {
                override fun run() {
                    expandedPanel.visibility = View.GONE
                }
            }
        )
    }

    init {
        menuDialog = MenuDialog(context)
        rootFrame = FrameLayout(context)
        rootContainer = RelativeLayout(context)

        expandedPanel = LinearLayout(context)
        expandedPanel.visibility = View.GONE
        expandedPanel.orientation = LinearLayout.VERTICAL
        expandedPanel.layoutParams = LinearLayout.LayoutParams(
            dp(MENU_WIDTH_DP.toFloat()),
            WRAP_CONTENT
        )
        expandedPanel.pivotX = 0f
        expandedPanel.pivotY = 0f

        panelFrame = LinearLayout(context)
        panelFrame.orientation = LinearLayout.VERTICAL
        panelFrame.background = Theme.panel(context)
        panelFrame.setPadding(
            dp(Theme.FRAME_SIDE_DP),
            dp(Theme.FRAME_DP),
            dp(Theme.FRAME_SIDE_DP),
            dp(Theme.FRAME_DP)
        )

        floatingIcon = FloatingIcon(
            context,
            backend,
            rootFrame,
            expandedPanel,
            object : Runnable {
                override fun run() {
                    expandMenu()
                }
            }
        )
        rootFrame.setOnTouchListener(floatingIcon.createDragTouchListener())

        settingsContainer = LinearLayout(context)
        settingsContainer.orientation = LinearLayout.VERTICAL
        settingsContainer.setPadding(dp(10f), dp(6f), dp(10f), dp(8f))
        buildSettingsPage(backend.settingsEntries())

        val header = LinearLayout(context)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.background = Theme.header(context)
        header.setPadding(0, 0, dp(2f), 0)
        header.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(HeaderButton.HEIGHT_DP))

        val title = Theme.createText(context, "", Theme.SECTION_SP, Theme.TITLE_TEXT)
        title.gravity = Gravity.CENTER_VERTICAL
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(dp(8f), 0, dp(4f), 0)
        header.addView(title, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))

        val subTitle = Theme.createText(context, "", Theme.DESC_SP, Theme.STRIP_TEXT)

        scrollView = ScrollView(context)
        bodyHost = FrameLayout(context)
        bodyHost.background = Theme.body(context)
        bodyHost.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)

        rail = CategoryRail(context)
        rail.setListener(object : CategoryRail.Listener {
            override fun onSelect(index: Int) {
                showPage(index)
            }

            override fun onLongPress(index: Int) {
                Toast.makeText(rail.context, rail.nameAt(index), Toast.LENGTH_SHORT).show()
            }
        })
        railHost = ScrollView(context)
        railHost.setBackgroundColor(Theme.HEADER)
        railHost.isVerticalScrollBarEnabled = false
        railHost.overScrollMode = View.OVER_SCROLL_NEVER
        railHost.isVerticalFadingEdgeEnabled = true
        railHost.setFadingEdgeLength(dp(10f))
        railHost.addView(
            rail,
            FrameLayout.LayoutParams(dp(CategoryRail.WIDTH_DP.toFloat()), WRAP_CONTENT)
        )
        railHost.visibility = View.GONE
        val bodyRow = LinearLayout(context)
        bodyRow.orientation = LinearLayout.HORIZONTAL
        scrollView.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        scrollView.overScrollMode = View.OVER_SCROLL_NEVER
        scrollView.isVerticalFadingEdgeEnabled = true
        scrollView.setFadingEdgeLength(dp(14f))
        Theme.scrollbarStyle(context, scrollView)
        featureContainer = LinearLayout(context)
        featureContainer.orientation = LinearLayout.VERTICAL
        featureContainer.setPadding(dp(8f), dp(4f), dp(8f), dp(6f))

        settingsScroll = ScrollView(context)
        settingsScroll.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        settingsScroll.overScrollMode = View.OVER_SCROLL_NEVER
        settingsScroll.isVerticalFadingEdgeEnabled = true
        settingsScroll.setFadingEdgeLength(dp(14f))
        Theme.scrollbarStyle(context, settingsScroll)
        settingsScroll.visibility = View.GONE
        settingsScroll.addView(settingsContainer)

        val trailBtn = HeaderButton(context, IconPattern.KECILKAN)
        val settingBtn = HeaderButton(
            context,
            IconPattern.PENGATURAN,
            CategoryRail.WIDTH_DP.toFloat()
        )
        settingBtn.contentDescription = "Setelan"
        settingBtn.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                if (pageSwapping) {
                    return
                }
                pageSwapping = true
                tickHandler.removeCallbacks(releaseSwap)
                tickHandler.postDelayed(releaseSwap, SWAP_FAILSAFE_MS)

                val toSettings = !settingsOpen
                settingsOpen = toSettings
                if (toSettings) {
                    settingsScroll.scrollTo(0, 0)
                    Motion.push(scrollView, settingsScroll, true, releaseSwap)
                } else {
                    if (pages.isNotEmpty() && pageIndex != targetPage) {
                        showPageNow(targetPage)
                    }
                    Motion.push(settingsScroll, scrollView, false, releaseSwap)
                }
                Motion.railShow(rail, !toSettings, true)
                settingBtn.morph(
                    if (toSettings) IconPattern.TRIANGLE_LEFT else IconPattern.PENGATURAN,
                    if (toSettings) -90f else 90f
                )
                trailBtn.morph(
                    if (toSettings) IconPattern.SEMBUNYI else IconPattern.KECILKAN,
                    if (toSettings) 90f else -90f
                )
                trailBtn.contentDescription =
                    if (toSettings) "Sembunyikan ikon" else "Kecilkan menu"
                settingBtn.contentDescription = if (toSettings) "Kembali" else "Setelan"
            }
        })

        trailBtn.contentDescription = "Kecilkan menu"
        trailBtn.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                if (settingsOpen) {
                    collapseMenu(true)
                    Toast.makeText(
                        view.context,
                        "Ikon disembunyikan. Ingat posisi ikon agar mudah ditemukan",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    collapseMenu(false)
                }
            }
        })

        header.addView(
            settingBtn,
            0,
            LinearLayout.LayoutParams(
                dp(CategoryRail.WIDTH_DP.toFloat()),
                dp(HeaderButton.HEIGHT_DP)
            )
        )
        header.addView(
            trailBtn,
            LinearLayout.LayoutParams(
                dp(HeaderButton.WIDTH_DP),
                dp(HeaderButton.HEIGHT_DP)
            )
        )

        rootContainer.addView(floatingIcon.container)
        rootContainer.addView(expandedPanel)
        panelFrame.addView(header)
        val zigTop = Theme.WavyEdge(context, Theme.HEADER, true)
        zigTop.background = Theme.body(context)
        val bodyColumn = LinearLayout(context)
        bodyColumn.orientation = LinearLayout.VERTICAL
        bodyColumn.addView(zigTop, LinearLayout.LayoutParams(MATCH_PARENT, dp(5f)))
        scrollView.addView(featureContainer)
        bodyHost.addView(scrollView)
        bodyHost.addView(settingsScroll)
        bodyRow.addView(
            railHost,
            LinearLayout.LayoutParams(dp(CategoryRail.WIDTH_DP.toFloat()), MATCH_PARENT)
        )
        bodyColumn.addView(bodyHost)
        bodyRow.addView(bodyColumn, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        panelFrame.addView(
            bodyRow,
            LinearLayout.LayoutParams(MATCH_PARENT, dp((MENU_HEIGHT_DP + 5).toFloat()))
        )
        expandedPanel.addView(panelFrame, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        floatingIcon.applyIcon()
        bridgeInit(context, title, subTitle)
        Theme.applyFont(expandedPanel)
        Theme.applyFont(settingsContainer)
        startTick()
    }

    fun show() {
        if (rootContainer.parent == null) {
            rootFrame.addView(rootContainer)
        }

        val loader = object : Runnable {
            private var viewLoaded = false

            override fun run() {
                if (isDestroyed) {
                    return
                }
                if (backend.isSaveEnabled() && !backend.isGameLibraryLoaded() && !skipLibraryWait) {
                    if (!viewLoaded) {
                        addCategory(
                            featureContainer,
                            "Simpan preferensi aktif. Menunggu library game dimuat.\n\n" +
                                "Paksa muat menu tidak selalu langsung menerapkan mod. Nyalakan ulang sakelarnya setelah game selesai dimuat."
                        )
                        addActionButton(
                            featureContainer,
                            FeatureEntry.Button(FeatureIds.FORCE_LOAD, "Paksa muat menu")
                        )
                        Theme.applyFont(featureContainer)
                        viewLoaded = true
                    }
                    tickHandler.postDelayed(this, WAIT_LIB_MS)
                } else {
                    renderPaged(backend.featurePages())
                    Theme.applyFont(featureContainer)
                }
            }
        }
        tickHandler.postDelayed(loader, WAIT_INITIAL_MS)
    }

    fun attachToActivity(activity: Activity): Boolean {
        val parent = activity.window?.decorView as? ViewGroup ?: return false
        if (rootFrame.parent === parent) {
            fitPanelTo(parent)
            return true
        }
        (rootFrame.parent as? ViewGroup)?.removeView(rootFrame)
        val params = FrameLayout.LayoutParams(
            WRAP_CONTENT,
            WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        )
        parent.addView(rootFrame, params)
        floatingIcon.restoreIconPosition()
        floatingIcon.applyIconPosition()
        rootFrame.removeOnLayoutChangeListener(fitOnLayout)
        rootFrame.addOnLayoutChangeListener(fitOnLayout)
        menuDialog.setWindowContext(activity)
        rootFrame.post {
            fitPanelTo(parent)
            Log.i(
                TAG,
                "Menu laid out: root=${rootFrame.width}px panel=${expandedPanel.width}px" +
                    " parent=${parent.width}px display=" +
                    activity.resources.displayMetrics.widthPixels + "px"
            )
        }
        return true
    }

    private val fitOnLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        (rootFrame.parent as? ViewGroup)?.let { fitPanelTo(it) }
    }

    private fun fitPanelTo(parent: ViewGroup) {
        val available = if (parent.width > 0) {
            parent.width - parent.paddingLeft - parent.paddingRight
        } else {
            context.resources.displayMetrics.widthPixels
        }
        if (available <= 0) {
            return
        }
        val panel = dp(MENU_WIDTH_DP.toFloat())
        val width = if (available / context.resources.displayMetrics.density <= MENU_WIDTH_DP) {
            Math.min(panel, available)
        } else {
            Math.min(panel, (available * PANEL_WINDOW_SHARE).toInt())
        }
        if (width <= 0) {
            return
        }
        val params = expandedPanel.layoutParams
        if (params.width != width) {
            params.width = width
            expandedPanel.layoutParams = params
            Log.i(
                TAG,
                "Menu panel: ${width}px of ${available}px, hostDensity=" +
                    context.resources.displayMetrics.density + " activityDensity=" +
                    parent.resources.displayMetrics.density
            )
        }
    }

    fun detachFromActivity() {
        rootFrame.removeOnLayoutChangeListener(fitOnLayout)
        (rootFrame.parent as? ViewGroup)?.removeView(rootFrame)
        menuDialog.setWindowContext(context)
    }

    fun closeDialogs() {
        menuDialog.close()
    }

    private fun buildSettingsPage(entries: List<FeatureEntry>) {
        renderEntries(entries, settingsContainer)

        if (displayResetters.isNotEmpty()) {
            val repeat = createButton("Setel ulang tampilan")
            val box = createButtonBox(IconPattern.ULANG, repeat)
            repeat.setOnClickListener(object : View.OnClickListener {
                override fun onClick(view: View) {
                    for (r in displayResetters) {
                        r.run()
                    }
                    Toast.makeText(context, "Tampilan kembali ke bawaan", Toast.LENGTH_SHORT).show()
                }
            })
            (box.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12f)
            settingsContainer.addView(box)
        }
    }

    private fun renderPaged(pages: List<FeaturePage>) {
        featureContainer.removeAllViews()
        this.pages.clear()
        pageScroll.clear()
        rail.clear()
        pageIndex = 0
        targetPage = 0
        for (page in pages) {
            addPage(page)
        }
        if (this.pages.isEmpty()) {
            return
        }

        showPageNow(0)
        railHost.visibility = if (this.pages.size > 1) View.VISIBLE else View.GONE
        Motion.railShow(rail, !settingsOpen, false)
        if (!settingsOpen && !isMenuCollapsed()) {
            Motion.cascade(this.pages[0], true)
        }
    }

    private fun addPage(source: FeaturePage) {
        val page = LinearLayout(context)
        page.orientation = LinearLayout.VERTICAL
        renderEntries(source.entries, page)
        Theme.applyFont(page)
        pages.add(page)
        val title = Html.fromHtml(source.title).toString()
        rail.addTab(title, IconPattern.forCategory(title))
    }

    private fun showPageNow(index: Int) {
        pageIndex = index
        targetPage = index
        rail.setSelected(index)
        featureContainer.removeAllViews()
        featureContainer.addView(pages[index])
    }

    private fun showPage(index: Int) {
        if (pageSwapping || index < 0 || index >= pages.size) {
            return
        }
        if (index == targetPage) {
            scrollView.smoothScrollTo(0, 0)
            return
        }
        val down = index > targetPage
        targetPage = index
        rail.setSelected(index)
        Motion.exitThen(
            scrollView,
            down,
            object : Runnable {
                override fun run() {
                    try {
                        pageScroll.put(pageIndex, scrollView.scrollY)
                        showPageNow(targetPage)
                        scrollView.post(object : Runnable {
                            override fun run() {
                                scrollView.scrollTo(0, pageScroll.get(pageIndex, 0))
                            }
                        })
                        Motion.cascade(pages[pageIndex], down)
                    } catch (ignored: IllegalStateException) {
                    }
                    runMonitors()
                }
            }
        )
    }

    private fun renderEntries(entries: List<FeatureEntry>, layout: LinearLayout) {
        for (entry in entries) {
            try {
                when (entry) {
                    is FeatureEntry.Toggle -> addSwitch(layout, entry)

                    is FeatureEntry.Slider -> addSlider(layout, entry)

                    is FeatureEntry.Button -> addActionButton(layout, entry)

                    is FeatureEntry.OnOffButton -> addOnOffButton(layout, entry)

                    is FeatureEntry.Spinner -> {
                        addText(layout, entry.name)
                        addSpinner(layout, entry)
                    }

                    is FeatureEntry.TextInput -> addTextInput(layout, entry)

                    is FeatureEntry.NumberInput -> addNumberInput(layout, entry)

                    is FeatureEntry.CheckBox -> addCheckBox(layout, entry)

                    is FeatureEntry.Radio -> addRadioButton(layout, entry)

                    is FeatureEntry.Section -> addSection(layout, entry)

                    is FeatureEntry.Link -> addLinkButton(layout, entry)

                    is FeatureEntry.Category -> addCategory(layout, entry.title)

                    is FeatureEntry.Text ->
                        if (entry.rich) {
                            addRichText(layout, entry.text)
                        } else {
                            addText(layout, entry.text)
                        }
                }
            } catch (error: RuntimeException) {
                Log.e(TAG, "Feature entry skipped: $entry", error)
            }
        }
    }

    private fun addSwitch(layout: LinearLayout, entry: FeatureEntry.Toggle) {
        val featureNumber = entry.number
        val featureName = entry.name
        val toggle = AnimatedSwitch(context)
        toggle.contentDescription = featureName
        toggle.isDuplicateParentStateEnabled = true
        toggle.isChecked = backend.toggleValue(entry)
        toggle.setOnCheckedChangeListener(object : CompoundButton.OnCheckedChangeListener {
            override fun onCheckedChanged(buttonView: CompoundButton, isChecked: Boolean) {
                backend.saveToggle(entry, isChecked)
            }
        })

        val label = Theme.createText(context, featureName, Theme.ROW_SP, Theme.TEXT)
        val row = createRow(IconPattern.iconFor(featureNumber, featureName), label, toggle)
        row.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                toggle.toggle()
            }
        })
        Press.attach(row)
        Press.attach(toggle, row)
        installExplanation(row, featureNumber, featureName)
        installExplanation(toggle, featureNumber, featureName)
        layout.addView(row)
    }

    private fun addSlider(layout: LinearLayout, entry: FeatureEntry.Slider) {
        val featureNumber = entry.number
        val featureName = entry.name
        val initialValue = backend.sliderValue(entry)
        val defaultValue = if (featureNumber == FeatureIds.ICON_OPACITY) {
            FeatureIds.DEFAULT_ICON_OPACITY
        } else {
            entry.default
        }
        if (featureNumber == FeatureIds.ICON_OPACITY) {
            floatingIcon.iconAlpha = initialValue / 100f
        } else if (featureNumber == FeatureIds.ICON_SIZE) {
            floatingIcon.iconSizeDp = initialValue
        }

        val unit = sliderUnit(featureNumber)

        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_VERTICAL

        val titleRow = LinearLayout(context)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL

        val title = Theme.createText(context, featureName, Theme.ROW_SP, Theme.TEXT)
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        titleRow.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        val valueText = Theme.createText(
            context,
            formatSliderValue(initialValue, entry.decimals) + unit,
            Theme.DESC_SP,
            Theme.TEXT
        )
        valueText.gravity = Gravity.CENTER
        valueText.setSingleLine(true)
        valueText.minWidth = dp(44f)
        valueText.setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
        valueText.background = Theme.createSmallButton(context)
        valueText.contentDescription = "$featureName, ketuk untuk kembali ke bawaan"
        titleRow.addView(valueText, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        val seekBar = SeekBar(context)
        seekBar.setProgressDrawable(Theme.seekbarProgress(context))
        seekBar.setThumb(Theme.seekbarThumb(context))
        seekBar.setThumbOffset(0)
        seekBar.setPadding(dp(Theme.SLIDER_PAD_DP), 0, dp(Theme.SLIDER_PAD_DP), 0)
        seekBar.setMax(entry.max - entry.min)
        seekBar.setProgress(initialValue - entry.min)
        val defaultProgress = Math.max(0, Math.min(entry.max, defaultValue) - entry.min)
        seekBar.contentDescription = featureName
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                Transition.stopSlide(seekBar)
                seekBar.parent.requestDisallowInterceptTouchEvent(true)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
            }

            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                var value = progress + entry.min
                if (value < entry.min) {
                    value = entry.min
                }
                if (value > entry.max) {
                    value = entry.max
                }
                backend.saveSlider(entry, value)
                if (fromUser && value == defaultValue) {
                    seekBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                valueText.text = formatSliderValue(value, entry.decimals) + unit
                if (featureNumber == FeatureIds.ICON_OPACITY ||
                    featureNumber == FeatureIds.ICON_SIZE
                ) {
                    if (featureNumber == FeatureIds.ICON_OPACITY) {
                        floatingIcon.iconAlpha = value / 100f
                    } else {
                        floatingIcon.iconSizeDp = value
                    }
                    floatingIcon.applyIcon()
                }
            }
        })

        valueText.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                Transition.slide(seekBar, defaultProgress)
            }
        })
        Press.attach(valueText, valueText, 0f, 0f, Theme.RADIUS_SMALL)

        if (featureNumber == FeatureIds.ICON_OPACITY || featureNumber == FeatureIds.ICON_SIZE) {
            displayResetters.add(object : Runnable {
                override fun run() {
                    Transition.slide(seekBar, defaultProgress)
                }
            })
        }

        column.addView(titleRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(seekBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(Theme.SLIDER_HEIGHT_DP)))
        val row = createRow(IconPattern.iconFor(featureNumber, featureName), column, null)
        installExplanation(row, featureNumber, featureName)
        layout.addView(row)
    }

    private fun sliderUnit(featureNumber: Int): String {
        if (featureNumber == FeatureIds.ICON_OPACITY) {
            return "%"
        }
        if (featureNumber == FeatureIds.ICON_SIZE) {
            return "dp"
        }
        return ""
    }

    private fun formatSliderValue(value: Int, decimalPlaces: Int): String {
        if (decimalPlaces <= 0) {
            return value.toString()
        }
        return String.format(Locale.US, "%." + decimalPlaces + "f", value / 10f)
    }

    private fun addActionButton(layout: LinearLayout, entry: FeatureEntry.Button) {
        val featureNumber = entry.number
        val featureName = entry.name
        val button = createButton(Html.fromHtml(featureName))
        val box = createButtonBox(IconPattern.iconFor(featureNumber, featureName), button)
        button.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                if (featureNumber == FeatureIds.FORCE_LOAD) {
                    skipLibraryWait = true
                }
                backend.trigger(entry)
                flashConfirm(box)
            }
        })

        installExplanation(box, featureNumber, featureName)
        installExplanation(button, featureNumber, featureName)
        layout.addView(box)
    }

    private fun addLinkButton(layout: LinearLayout, entry: FeatureEntry.Link) {
        val featureName = entry.name
        val button = createButton(Html.fromHtml(featureName))
        button.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW)
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    intent.data = Uri.parse(entry.url)
                    context.startActivity(intent)
                } catch (e: RuntimeException) {
                    Toast.makeText(
                        context,
                        "Tautan tidak bisa dibuka. Pasang aplikasi untuk membuka tautan ini",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
        val box = createButtonBox(IconPattern.TELEGRAM, button)
        installExplanation(box, FeatureIds.FORCE_LOAD, featureName)
        installExplanation(button, FeatureIds.FORCE_LOAD, featureName)
        layout.addView(box)
    }

    private fun addOnOffButton(layout: LinearLayout, entry: FeatureEntry.OnOffButton) {
        val featureNumber = entry.number
        val featureName = entry.name
        val button = createButton("")
        val label = featureName.replace("OnOff_", "")
        val initialEnabled = backend.onOffValue(entry)
        val box = createButtonBox(IconPattern.iconFor(featureNumber, featureName), button)
        showOnOffState(label, button, box, initialEnabled, false)

        val firstClickState = !initialEnabled
        button.setOnClickListener(object : View.OnClickListener {
            private var enabled = firstClickState

            override fun onClick(view: View) {
                backend.saveOnOff(entry, enabled)
                showOnOffState(label, button, box, enabled, true)
                enabled = !enabled
            }
        })
        installExplanation(box, featureNumber, label)
        installExplanation(button, featureNumber, label)
        layout.addView(box)
    }

    @SuppressLint("SetTextI18n")
    private fun showOnOffState(
        label: String,
        button: Button,
        box: LinearLayout,
        enabled: Boolean,
        animate: Boolean
    ) {
        button.text = Html.fromHtml(label + (if (enabled) ": ON" else ": OFF"))
        setRing(box, enabled, animate)
    }

    private fun setRing(box: View, on: Boolean, animate: Boolean) {
        if (!Press.setOn(box, on, animate)) {
            box.background = if (on) Theme.tanButtonActive(context) else Theme.tanButton(context)
        }
    }

    private fun flashConfirm(box: View) {
        Press.flash(box)
    }

    private fun addSpinner(layout: LinearLayout, entry: FeatureEntry.Spinner) {
        val featureNumber = entry.number
        val featureName = entry.name
        val lists = ArrayList(entry.values)

        val spinner = Spinner(context, Spinner.MODE_DROPDOWN)
        val aa = object : ArrayAdapter<String>(
            context,
            android.R.layout.simple_spinner_item,
            lists
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                Theme.applyFont(view)
                view.setTextColor(Theme.TEXT)
                view.setTextSize(Theme.ROW_SP)
                return view
            }

            override fun getDropDownView(
                position: Int,
                convertView: View?,
                parent: ViewGroup
            ): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                Theme.applyFont(view)
                view.setBackgroundColor(Theme.BODY)
                view.setTextColor(Theme.TEXT)
                view.setTextSize(Theme.ROW_SP)
                view.setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                return view
            }
        }
        aa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = aa
        val selected = backend.spinnerValue(entry)
        spinner.setSelection(if (selected >= 0 && selected < lists.size) selected else 0)
        spinner.background?.setColorFilter(Theme.TEXT, PorterDuff.Mode.SRC_ATOP)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parentView: AdapterView<*>?,
                selectedItemView: View?,
                position: Int,
                id: Long
            ) {
                backend.saveSpinner(entry, position)
                val child = parentView!!.getChildAt(0)
                if (child is TextView) {
                    child.setTextColor(Theme.TEXT)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        val row = createRow(IconPattern.iconFor(featureNumber, featureName), spinner, null)
        row.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                spinner.performClick()
            }
        })
        Press.attach(row)
        Press.attach(spinner, row)
        installExplanation(row, featureNumber, featureName)
        installExplanation(spinner, featureNumber, featureName)
        layout.addView(row)
    }

    private fun addNumberInput(layout: LinearLayout, entry: FeatureEntry.NumberInput) {
        val featureNumber = entry.number
        val featureName = entry.name
        val maxValue = entry.max
        val useLong = entry.useLong
        val button = createButton("")
        val savedValue = backend.numberValue(entry)
        button.text = Html.fromHtml("$featureName: $savedValue")
        val hint = if (maxValue != 0L) "Nilai maksimum: " + maxValue else null
        button.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                menuDialog.showInput(
                    "Masukkan angka",
                    hint,
                    backend.numberValue(entry).toString().takeIf { it != "0" },
                    true,
                    if (useLong) 20 else 10,
                    object : MenuDialog.TextListener {
                        override fun onTextEntered(text: String) {
                            var value: Long
                            try {
                                val input = if (text.isEmpty()) "0" else text
                                value = if (useLong) input.toLong() else input.toInt().toLong()
                                if (maxValue != 0L && value >= maxValue) {
                                    value = maxValue
                                }
                            } catch (error: NumberFormatException) {
                                value = if (maxValue != 0L) {
                                    maxValue
                                } else {
                                    if (useLong) Long.MAX_VALUE else Int.MAX_VALUE.toLong()
                                }
                            }

                            button.text = Html.fromHtml("$featureName: $value")
                            backend.saveNumber(entry, value)
                        }
                    },
                    null,
                    null
                )
            }
        })

        val box = createButtonBox(IconPattern.iconFor(featureNumber, featureName), button)
        installExplanation(box, featureNumber, featureName)
        installExplanation(button, featureNumber, featureName)
        layout.addView(box)
    }

    private fun addTextInput(layout: LinearLayout, entry: FeatureEntry.TextInput) {
        val featureNumber = entry.number
        val featureName = entry.name
        val savedText = backend.textValue(entry)
        if (featureNumber == FeatureIds.ICON_SOURCE) {
            addImageInput(layout, entry, savedText)
            return
        }

        val button = createButton("")
        button.text = Html.fromHtml(featureName + ": " + savedText)
        button.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                menuDialog.showInput(
                    "Masukkan teks",
                    null,
                    backend.textValue(entry),
                    false,
                    0,
                    object : MenuDialog.TextListener {
                        override fun onTextEntered(text: String) {
                            button.text = Html.fromHtml(featureName + ": " + text)
                            backend.saveText(entry, text)
                        }
                    },
                    null,
                    null
                )
            }
        })

        val box = createButtonBox(IconPattern.iconFor(featureNumber, featureName), button)
        installExplanation(box, featureNumber, featureName)
        installExplanation(button, featureNumber, featureName)
        layout.addView(box)
    }

    private fun addImageInput(
        layout: LinearLayout,
        entry: FeatureEntry.TextInput,
        savedSource: String?
    ) {
        val featureNumber = entry.number
        val featureName = entry.name
        floatingIcon.iconSource = savedSource ?: ""

        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL

        val title = Theme.createText(context, featureName, Theme.ROW_SP, Theme.TEXT)
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        column.addView(title)

        val sourceLabel = Theme.createText(
            context,
            describeSource(floatingIcon.iconSource),
            Theme.DESC_SP,
            Theme.MUTED
        )
        sourceLabel.setSingleLine(true)
        sourceLabel.ellipsize = TextUtils.TruncateAt.MIDDLE
        column.addView(sourceLabel)

        val row = createRow(IconPattern.iconFor(featureNumber, featureName), column, null)
        installExplanation(row, featureNumber, featureName)
        row.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                menuDialog.showInput(
                    "Sumber gambar ikon",
                    "URL HTTPS gambar atau GIF. Kosongkan untuk ikon bawaan.",
                    floatingIcon.iconSource,
                    false,
                    0,
                    object : MenuDialog.TextListener {
                        override fun onTextEntered(text: String) {
                            applyIconSource(text, entry, sourceLabel)
                        }
                    },
                    "Bawaan",
                    object : Runnable {
                        override fun run() {
                            applyIconSource("", entry, sourceLabel)
                        }
                    }
                )
            }
        })
        Press.attach(row)

        displayResetters.add(object : Runnable {
            override fun run() {
                if (floatingIcon.iconSource.length > 0) {
                    applyIconSource("", entry, sourceLabel)
                }
            }
        })

        layout.addView(row)
    }

    private fun applyIconSource(
        source: String?,
        entry: FeatureEntry.TextInput,
        sourceLabel: TextView
    ) {
        val text = if (source == null) "" else source.trim()
        if (text.startsWith("http://")) {
            Toast.makeText(context, "URL gambar harus HTTPS", Toast.LENGTH_SHORT).show()
            return
        }
        floatingIcon.iconSource = text
        sourceLabel.text = describeSource(text)
        floatingIcon.applyIcon()
        backend.saveText(entry, text)
    }

    private fun describeSource(source: String): String =
        if (source.length == 0) "Bawaan" else source

    private fun addCheckBox(layout: LinearLayout, entry: FeatureEntry.CheckBox) {
        val featureNumber = entry.number
        val featureName = entry.name
        val checkBox = CheckBox(context)
        checkBox.text = featureName
        checkBox.setTextColor(Theme.TEXT)
        checkBox.setTextSize(Theme.ROW_SP)
        checkBox.typeface = Theme.font(context)
        checkBox.setButtonDrawable(Theme.check(context))
        checkBox.setPadding(dp(8f), 0, 0, 0)
        checkBox.isChecked = backend.checkBoxValue(entry)
        checkBox.setOnCheckedChangeListener(object : CompoundButton.OnCheckedChangeListener {
            override fun onCheckedChanged(buttonView: CompoundButton, isChecked: Boolean) {
                backend.saveCheckBox(entry, isChecked)
            }
        })
        val row = createRow(IconPattern.iconFor(featureNumber, featureName), checkBox, null)
        row.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                checkBox.toggle()
            }
        })
        Press.attach(row)
        Press.attach(checkBox, row)
        installExplanation(row, featureNumber, featureName)
        installExplanation(checkBox, featureNumber, featureName)
        layout.addView(row)
    }

    @SuppressLint("SetTextI18n")
    private fun addRadioButton(layout: LinearLayout, entry: FeatureEntry.Radio) {
        val featureNumber = entry.number
        val featureName = entry.name
        val choices = ArrayList(entry.options)
        val inline = choices.size <= 2

        val label = Theme.createText(context, featureName, Theme.ROW_SP, Theme.TEXT)
        if (inline) {
            label.setSingleLine(true)
            label.ellipsize = TextUtils.TruncateAt.END
        }

        val radioGroup = RadioGroup(context)
        radioGroup.orientation = if (inline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL

        for (i in 0 until choices.size) {
            val choiceButton = RadioButton(context)
            val value = i + 1
            choiceButton.text = choices[i]
            choiceButton.setTextColor(Theme.TEXT)
            choiceButton.setTextSize(Theme.ROW_SP)
            choiceButton.typeface = Theme.font(context)
            choiceButton.setButtonDrawable(null)
            choiceButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
                null,
                null,
                Theme.radio(context),
                null
            )
            choiceButton.setCompoundDrawablePadding(dp(8f))
            choiceButton.gravity = Gravity.CENTER_VERTICAL
            choiceButton.setPadding(dp(8f), 0, dp(2f), 0)
            choiceButton.minHeight = dp(Theme.TARGET_DP - 8f)
            choiceButton.minimumHeight = dp(Theme.TARGET_DP - 8f)
            choiceButton.setOnClickListener(object : View.OnClickListener {
                override fun onClick(view: View) {
                    backend.saveRadio(entry, value)
                }
            })
            Press.attach(choiceButton)
            installExplanation(choiceButton, featureNumber, featureName)
            radioGroup.addView(choiceButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }

        val savedIndex = backend.radioValue(entry)
        if (savedIndex > 0 && savedIndex <= choices.size) {
            (radioGroup.getChildAt(savedIndex - 1) as RadioButton).isChecked = true
        }

        val content = LinearLayout(context)
        if (inline) {
            content.orientation = LinearLayout.HORIZONTAL
            content.gravity = Gravity.CENTER_VERTICAL
            content.addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            content.addView(radioGroup, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        } else {
            content.orientation = LinearLayout.VERTICAL
            content.addView(label, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            content.addView(radioGroup, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val row = createRow(IconPattern.iconFor(featureNumber, featureName), content, null)
        installExplanation(row, featureNumber, featureName)
        installExplanation(radioGroup, featureNumber, featureName)
        layout.addView(row)
    }

    @SuppressLint("SetTextI18n")
    private fun addSection(layout: LinearLayout, entry: FeatureEntry.Section) {
        val sectionTitle = entry.title
        val initialOpen = backend.isSectionOpen(sectionTitle, entry.open)

        val section = LinearLayout(context)
        section.orientation = LinearLayout.VERTICAL
        val sectionParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        sectionParams.setMargins(0, dp(10f), 0, 0)
        section.layoutParams = sectionParams

        val header = LinearLayout(context)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.background = Theme.sectionHeaderPress(context)
        header.setPadding(dp(14f), 0, dp(10f), 0)
        header.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(Theme.TARGET_DP))

        val heading = Theme.createText(context, sectionTitle, Theme.SECTION_SP, Theme.TITLE_TEXT)
        heading.setSingleLine(true)
        heading.ellipsize = TextUtils.TruncateAt.END
        val titleParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        header.addView(heading, titleParams)

        val arrow = Theme.FoldArrow.create(
            context,
            if (initialOpen) Theme.FoldArrow.DIRECTION_DOWN else Theme.FoldArrow.DIRECTION_RIGHT,
            Theme.TITLE_TEXT,
            20
        )
        header.addView(arrow, LinearLayout.LayoutParams(dp(20f), dp(20f)))

        val content = LinearLayout(context)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(0, dp(4f), 0, dp(2f))
        content.background = Theme.sectionBody(context)
        sectionContainer = content

        val wrapper = LinearLayout(context)
        wrapper.orientation = LinearLayout.VERTICAL
        wrapper.addView(content)
        wrapper.visibility = if (initialOpen) View.VISIBLE else View.GONE

        header.contentDescription = sectionTitle
        header.setOnClickListener(object : View.OnClickListener {
            private var opened = initialOpen

            override fun onClick(view: View) {
                opened = !opened
                if (opened) {
                    renderHidden = true
                    try {
                        runMonitors()
                    } finally {
                        renderHidden = false
                    }
                }
                Transition.fold(wrapper, opened)
                arrow.setDirection(
                    if (opened) Theme.FoldArrow.DIRECTION_DOWN else Theme.FoldArrow.DIRECTION_RIGHT
                )
                backend.saveSectionOpen(sectionTitle, opened)
            }
        })
        Press.attach(header)

        section.addView(header)
        section.addView(wrapper)
        layout.addView(section)
    }

    private fun addCategory(layout: LinearLayout, text: String) {
        if (layout === settingsContainer) {
            val title = Theme.createText(context, Html.fromHtml(text), Theme.DESC_SP, Theme.MUTED)
            title.setPadding(dp(4f), dp(12f), dp(4f), dp(2f))
            layout.addView(title)
            return
        }
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = Theme.sectionHeader(context)
        row.setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        val params = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        params.setMargins(0, dp(10f), 0, dp(2f))
        row.layoutParams = params

        val textView = Theme.createText(
            context,
            Html.fromHtml(text),
            Theme.SECTION_SP,
            Theme.TITLE_TEXT
        )
        textView.gravity = Gravity.CENTER
        textView.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        row.addView(textView)
        layout.addView(row)
    }

    private fun addText(layout: LinearLayout, text: String) {
        val textView = Theme.createText(context, Html.fromHtml(text), Theme.DESC_SP, Theme.MUTED)
        textView.setPadding(dp(10f), dp(4f), dp(10f), dp(2f))
        layout.addView(textView)
    }

    private fun addRichText(layout: LinearLayout, text: String) {
        val textView = Theme.createText(context, Html.fromHtml(text), Theme.DESC_SP, Theme.TEXT)
        textView.movementMethod = LinkMovementMethod.getInstance()
        textView.setLinkTextColor(Theme.ICON_BOX)
        textView.setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        layout.addView(textView)
    }

    private fun createRow(iconPattern: Array<String>, content: View, control: View?): LinearLayout {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = Theme.rowPress(context)
        row.minimumHeight = dp(Theme.TARGET_DP)
        row.setPadding(0, 0, dp(8f), 0)
        val params = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        params.setMargins(0, dp(4f), 0, dp(4f))
        row.layoutParams = params

        row.addView(
            FeatureIcon(context, iconPattern, true),
            LinearLayout.LayoutParams(dp(FeatureIcon.WIDTH_DP.toFloat()), MATCH_PARENT)
        )

        val fillParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        fillParams.setMargins(dp(12f), dp(6f), dp(8f), dp(6f))
        row.addView(content, fillParams)

        if (control != null) {
            row.addView(control, LinearLayout.LayoutParams(dp(52f), dp(Theme.TARGET_DP)))
        }
        return row
    }

    private fun createButton(text: CharSequence): Button {
        val button = Button(context)
        button.text = text
        button.setTextColor(Theme.TEXT)
        button.setTextSize(Theme.ROW_SP)
        button.typeface = Theme.font(context)
        button.setAllCaps(false)
        button.gravity = Gravity.CENTER
        button.background = null
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = 0
        button.minimumHeight = 0
        button.setPadding(dp(6f), 0, dp(6f), 0)
        button.setStateListAnimator(null)
        button.setElevation(0f)
        return button
    }

    private fun createButtonBox(iconPattern: Array<String>, content: View): LinearLayout {
        val box = LinearLayout(context)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = Theme.tanButton(context)
        box.setPadding(0, 0, dp(8f), 0)
        val params = LinearLayout.LayoutParams(MATCH_PARENT, dp(50f))
        params.setMargins(0, dp(4f), 0, dp(4f))
        box.layoutParams = params

        box.addView(
            FeatureIcon(context, iconPattern, true),
            LinearLayout.LayoutParams(dp(FeatureIcon.WIDTH_DP.toFloat()), MATCH_PARENT)
        )

        val fillParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
        box.addView(content, fillParams)

        box.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                content.performClick()
            }
        })
        Press.attach(box)
        Press.attach(content, box)
        return box
    }

    private fun installExplanation(view: View?, featureNumber: Int, featureName: String) {
        if (view == null) {
            return
        }
        view.setOnLongClickListener(object : View.OnLongClickListener {
            override fun onLongClick(view: View): Boolean {
                menuDialog.showExplanation(featureNumber, featureName)
                return true
            }
        })
    }

    private fun isMenuCollapsed(): Boolean = expandedPanel.visibility != View.VISIBLE

    private fun dp(value: Float): Int = Theme.dp(context, value).toInt()

    fun destroy() {
        isDestroyed = true
        isTickRunning = false
        tickHandler.removeCallbacksAndMessages(null)
        menuDialog.close()
        expandedPanel.animate().cancel()
        Transition.cancelMorph(expandedPanel)
        scrollView.animate().cancel()
        settingsScroll.animate().cancel()
        rail.animate().cancel()
        floatingIcon.release()
        detachFromActivity()
    }
}
