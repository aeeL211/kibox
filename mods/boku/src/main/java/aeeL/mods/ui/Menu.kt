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
import aeeL.mods.domain.Player
import aeeL.mods.domain.PlayerRole
import aeeL.mods.domain.RoomController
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
import android.view.ViewConfiguration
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

        private const val BUTTON_SMALL_INSET_DP = 9f

        private const val WORLD_STAGGER_MS = 55L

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

    private var followButton: Button? = null
    private var auraButton: Button? = null

    private var auraTap: Runnable? = null

    private val displayResetters = ArrayList<Runnable>()

    private val tickHandler = Handler(Looper.getMainLooper())
    private val monitors = ArrayList<Runnable>()
    private var isTickRunning = false

    private var renderHidden = false

    private var pageSwapping = false

    private val worldOptionViews = ArrayList<View>()
    private var isWorldLocalOn = false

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
        cancelAuraTap()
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
        cancelAuraTap()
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
                        val firstWorld = layout.childCount
                        addText(layout, entry.name)
                        addSpinner(layout, entry)
                        if (entry.number == FeatureIds.WORLD_BACKGROUND ||
                            entry.number == FeatureIds.WORLD_TIME ||
                            entry.number == FeatureIds.WORLD_WEATHER
                        ) {
                            for (child in firstWorld until layout.childCount) {
                                worldOptionViews.add(layout.getChildAt(child))
                            }
                            applyWorldOptionVisibility(false)
                        }
                    }

                    is FeatureEntry.TextInput -> addTextInput(layout, entry)

                    is FeatureEntry.NumberInput -> addNumberInput(layout, entry)

                    is FeatureEntry.CheckBox -> addCheckBox(layout, entry)

                    is FeatureEntry.Radio -> addRadioButton(layout, entry)

                    is FeatureEntry.Section -> addSection(layout, entry)

                    is FeatureEntry.Link -> addLinkButton(layout, entry)

                    is FeatureEntry.Category -> addCategory(layout, entry.title)

                    is FeatureEntry.PlayerList -> addPlayerList(layout, entry.name)

                    is FeatureEntry.Position -> addPositionRow(layout, entry.name)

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
        if (featureNumber == FeatureIds.WORLD_LOCAL) {
            worldOptionViews.clear()
        }
        toggle.isChecked = backend.toggleValue(entry)
        if (featureNumber == FeatureIds.WORLD_LOCAL) {
            isWorldLocalOn = toggle.isChecked
            applyWorldOptionVisibility(false)
        }
        toggle.setOnCheckedChangeListener(object : CompoundButton.OnCheckedChangeListener {
            override fun onCheckedChanged(buttonView: CompoundButton, isChecked: Boolean) {
                backend.saveToggle(entry, isChecked)
                if (featureNumber == FeatureIds.WORLD_LOCAL) {
                    isWorldLocalOn = isChecked
                    applyWorldOptionVisibility(true)
                }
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

    private fun applyWorldOptionVisibility(animate: Boolean) {
        for (i in 0 until worldOptionViews.size) {
            Transition.reveal(
                worldOptionViews[i],
                isWorldLocalOn,
                (i / 2) * WORLD_STAGGER_MS,
                animate
            )
        }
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
        if (featureNumber == 23 || featureNumber == 24) {
            return "x"
        }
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
                when (featureNumber) {
                    FeatureIds.FORCE_LOAD ->
                        skipLibraryWait = true

                    FeatureIds.REFRESH_KICK -> {
                        backend.triggerFlag(entry)
                        spinIcon(box)
                        flashConfirm(box)
                        return
                    }

                    FeatureIds.REFRESH_KEY -> {
                        backend.triggerFlag(entry)
                        flashConfirm(box)
                        return
                    }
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

    private fun spinIcon(box: ViewGroup) {
        if (box.childCount == 0) {
            return
        }
        val icon = box.getChildAt(0)
        if (icon is FeatureIcon) {
            icon.spin()
        }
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

    private class PlayerCard(val player: Player, val view: LinearLayout)

    private class PlayerListState {
        val card = LinkedHashMap<String, PlayerCard>()
        var data: List<Player>? = null
        var empty: TextView? = null
    }

    @SuppressLint("SetTextI18n")
    private fun addPlayerList(layout: LinearLayout, featureName: String) {
        val container = LinearLayout(context)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(dp(2f), dp(2f), dp(2f), dp(4f))

        val titleRow = LinearLayout(context)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        titleRow.background = Theme.createRow(context)
        titleRow.setPadding(0, 0, dp(5f), 0)
        titleRow.minimumHeight = dp(Theme.TARGET_DP)
        val paramsTitle = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        paramsTitle.setMargins(0, dp(4f), 0, dp(4f))
        titleRow.layoutParams = paramsTitle

        titleRow.addView(
            FeatureIcon(context, IconPattern.PEMAIN, true),
            LinearLayout.LayoutParams(dp(FeatureIcon.WIDTH_DP.toFloat()), MATCH_PARENT)
        )

        val columnTitle = LinearLayout(context)
        columnTitle.orientation = LinearLayout.VERTICAL
        columnTitle.gravity = Gravity.CENTER_VERTICAL
        columnTitle.setPadding(0, dp(4f), 0, dp(4f))
        val title = Theme.createText(context, featureName, Theme.ROW_SP, Theme.TEXT)
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        columnTitle.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val count = Theme.createText(context, "", Theme.DESC_SP, Theme.MUTED)
        count.setSingleLine(true)
        columnTitle.addView(count, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val paramsColumn = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        paramsColumn.setMargins(dp(12f), 0, dp(8f), 0)
        titleRow.addView(columnTitle, paramsColumn)
        container.addView(titleRow)

        val list = LinearLayout(context)
        list.orientation = LinearLayout.VERTICAL
        container.addView(list)

        val visit = createButton("Kunjungi pemain")
        val visitBox = createButtonBox(IconPattern.PINDAH, visit)
        visit.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                if (backend.room.selected == null) {
                    Toast.makeText(context, "Pilih pemain dulu", Toast.LENGTH_SHORT).show()
                    return
                }
                if (backend.room.visit()) {
                    flashConfirm(visitBox)
                } else {
                    Toast.makeText(
                        context,
                        "Antrean penuh. Coba lagi",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
        visit.contentDescription = "Kunjungi pemain yang dipilih"
        (visitBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10f)
        container.addView(visitBox)

        val follow = createButton("Ikuti pemain")
        val followBox = createButtonBox(IconPattern.SENSOR, follow)
        followButton = follow
        follow.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                if (backend.room.selected == null) {
                    Toast.makeText(context, "Pilih pemain dulu", Toast.LENGTH_SHORT).show()
                    return
                }
                if (backend.room.toggleFollow()) {
                    updateFollowButton()
                    flashConfirm(followBox)
                } else {
                    Toast.makeText(
                        context,
                        "Antrean penuh. Coba lagi",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
        follow.contentDescription = "Ikuti pemain yang dipilih dengan kamera bebas"
        (followBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6f)
        container.addView(followBox)
        updateFollowButton()

        val aura = createButton("Aura ledakan")
        val auraBox = createButtonBox(IconPattern.LEDAKAN, aura)
        auraButton = aura
        aura.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                val player = backend.room.selected
                if (player == null) {
                    Toast.makeText(context, "Pilih pemain dulu", Toast.LENGTH_SHORT).show()
                    return
                }
                val key = player.key
                val pending = auraTap
                if (pending != null) {
                    tickHandler.removeCallbacks(pending)
                    auraTap = null
                    confirmHeavyAura(key, auraBox)
                    return
                }
                val tap = object : Runnable {
                    override fun run() {
                        if (auraTap !== this) {
                            return
                        }
                        auraTap = null
                        if (backend.room.selected?.key != key) {
                            return
                        }
                        if (backend.room.auraTargetKey == key) {
                            stopAura(auraBox)
                        } else {
                            startAura(key, backend.room.selected?.name ?: key, false, auraBox)
                        }
                    }
                }
                auraTap = tap
                tickHandler.postDelayed(tap, ViewConfiguration.getDoubleTapTimeout().toLong())
            }
        })
        aura.contentDescription = "Ketuk untuk aura ringan, ketuk dua kali untuk aura merusak"
        (auraBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6f)
        container.addView(auraBox)
        updateAuraButtons()

        val reload = createButton("Muat ulang pemain")
        val reloadBox = createButtonBox(IconPattern.ULANG, reload)
        reload.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                val state = list.tag as PlayerListState?
                if (state != null) {
                    state.data = null
                }
                spinIcon(reloadBox)
                renderPlayerList(list, count)
                flashConfirm(reloadBox)
            }
        })
        reload.contentDescription = "Muat ulang daftar pemain"
        (reloadBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10f)
        container.addView(reloadBox)

        val disband = createButton("Tutup room")
        val disbandBox = createButtonBox(IconPattern.LEDAKAN, disband)
        disband.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                confirmAction(
                    "Tutup room",
                    "Mod akan mengambil alih host lebih dulu, lalu " +
                        "menendang semua pemain lain. Setelah kamu sendirian, mod menutup " +
                        "room. Lanjutkan?",
                    "Tutup",
                    object : Runnable {
                        override fun run() {
                            if (!backend.room.disband()) {
                                Toast.makeText(
                                    context,
                                    "Antrean penuh. Coba lagi",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                )
            }
        })
        disband.contentDescription = "Tutup room"
        (disbandBox.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6f)
        container.addView(disbandBox)
        installExplanation(disbandBox, FeatureIds.FORCE_LOAD, "Tutup room")
        installExplanation(disband, FeatureIds.FORCE_LOAD, "Tutup room")
        installExplanation(visitBox, FeatureIds.FORCE_LOAD, "Kunjungi pemain")
        installExplanation(visit, FeatureIds.FORCE_LOAD, "Kunjungi pemain")
        installExplanation(followBox, FeatureIds.FORCE_LOAD, "Ikuti pemain")
        installExplanation(follow, FeatureIds.FORCE_LOAD, "Ikuti pemain")
        installExplanation(auraBox, FeatureIds.FORCE_LOAD, "Aura ledakan")
        installExplanation(aura, FeatureIds.FORCE_LOAD, "Aura ledakan")
        installExplanation(reloadBox, FeatureIds.FORCE_LOAD, "Muat ulang pemain")
        installExplanation(reload, FeatureIds.FORCE_LOAD, "Muat ulang pemain")
        installExplanation(titleRow, FeatureIds.FORCE_LOAD, featureName)

        layout.addView(container)
        renderPlayerList(list, count)

        registerMonitor(object : Runnable {
            override fun run() {
                if (renderHidden || list.isShown) {
                    renderPlayerList(list, count)
                }
            }
        })
    }

    @SuppressLint("SetTextI18n")
    private fun renderPlayerList(list: LinearLayout, count: TextView) {
        var state = list.tag as PlayerListState?
        if (state == null) {
            state = PlayerListState()
            list.removeAllViews()
            list.tag = state
        }
        val players = backend.players()
        if (players == state.data) {
            return
        }
        val animate = state.data != null && list.isShown
        state.data = players
        backend.room.sync(players)

        val byKey = players.associateBy { it.key }
        val iterator = state.card.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!byKey.containsKey(entry.key)) {
                list.removeView(entry.value.view)
                iterator.remove()
            }
        }

        if (state.empty != null) {
            list.removeView(state.empty)
            state.empty = null
        }

        var index = 0
        for (player in players) {
            val card = state.card[player.key]
            if (card != null && card.player == player) {
                if (list.getChildAt(index) !== card.view) {
                    list.removeView(card.view)
                    list.addView(card.view, Math.min(index, list.childCount))
                }
            } else {
                val cardView = createPlayerCard(state, player, card?.player?.watch ?: 0)
                val joined = card == null && animate
                if (card != null) {
                    list.removeView(card.view)
                }
                if (joined) {
                    cardView.visibility = View.GONE
                }
                list.addView(cardView, Math.min(index, list.childCount))
                state.card[player.key] = PlayerCard(player, cardView)
                if (joined) {
                    Transition.reveal(cardView, true, 0L, true)
                }
            }
            index++
        }

        updateFollowButton()
        updateAuraButtons()

        count.text = if (index == 0) "" else "$index pemain"
        if (index == 0) {
            val emptyLabel = Theme.createText(
                context,
                "Tidak ada pemain di room ini",
                Theme.DESC_SP,
                Theme.MUTED
            )
            emptyLabel.gravity = Gravity.CENTER
            emptyLabel.setPadding(0, dp(14f), 0, dp(14f))
            list.addView(emptyLabel)
            state.empty = emptyLabel
            if (animate) {
                Transition.appear(emptyLabel, 1f)
            }
        }
    }

    private fun createPlayerCard(
        state: PlayerListState,
        player: Player,
        previousWatch: Int
    ): LinearLayout {
        val card = LinearLayout(context)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        val cardParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        cardParams.setMargins(0, 0, 0, dp(6f))
        card.layoutParams = cardParams
        card.background = Theme.card(context)

        val nameRow = LinearLayout(context)
        nameRow.orientation = LinearLayout.HORIZONTAL
        nameRow.gravity = Gravity.CENTER_VERTICAL

        val nameLabel = Theme.createText(context, player.name, Theme.ROW_SP, Theme.TEXT)
        nameLabel.setSingleLine(true)
        nameLabel.ellipsize = TextUtils.TruncateAt.END
        nameLabel.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        nameRow.addView(nameLabel)
        nameRow.addView(createRoleBadge(player.role.label))
        if (player.skinCopied) {
            nameRow.addView(
                createWatchBadge("skin", (previousWatch and Player.WATCH_SKIN) == 0, 40L)
            )
        }
        if (player.portraitCopied) {
            nameRow.addView(
                createWatchBadge(
                    "potret",
                    (previousWatch and Player.WATCH_PORTRAIT) == 0,
                    120L
                )
            )
        }
        card.addView(nameRow)

        card.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                cancelAuraTap()
                backend.room.select(player)
                refreshPlayerSelection(state)
                updateFollowButton()
                updateAuraButtons()
            }
        })
        Press.attach(card)
        setCardSelected(card, isSelected(player), false)

        if (player.role == PlayerRole.SELF) {
            return card
        }

        val actionRow = LinearLayout(context)
        actionRow.orientation = LinearLayout.HORIZONTAL
        val actionParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        actionParams.setMargins(0, dp(6f), 0, 0)
        actionRow.layoutParams = actionParams
        actionRow.addView(
            createSmallButton(
                "Copy potret",
                object : View.OnClickListener {
                    override fun onClick(view: View) {
                        if (!backend.room.copyAvatar(player)) {
                            Toast.makeText(
                                context,
                                "Antrean penuh. Coba lagi",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            )
        )
        actionRow.addView(
            createSmallButton(
                "Copy skin",
                object : View.OnClickListener {
                    override fun onClick(view: View) {
                        if (!backend.room.copySkin(player)) {
                            Toast.makeText(
                                context,
                                "Antrean penuh. Coba lagi",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            )
        )
        if (player.role == PlayerRole.HOST) {
            actionRow.addView(
                createSmallButton(
                    "Ambil alih",
                    object : View.OnClickListener {
                        override fun onClick(view: View) {
                            confirmTakeover(player.name)
                        }
                    }
                )
            )
        } else if (player.role == PlayerRole.GUEST) {
            val kickButton = createSmallButton(
                "Kick",
                object : View.OnClickListener {
                    override fun onClick(view: View) {
                        if (!backend.room.kick(player, false)) {
                            Toast.makeText(
                                context,
                                "Antrean penuh. Coba lagi",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            )
            kickButton.contentDescription = "Kick sementara untuk " + player.name
            kickButton.setOnLongClickListener(object : View.OnLongClickListener {
                override fun onLongClick(view: View): Boolean {
                    val accepted = backend.room.kick(player, true)
                    Toast.makeText(
                        context,
                        if (accepted) {
                            "Kick permanen masuk antrean"
                        } else {
                            "Antrean penuh. Coba lagi"
                        },
                        Toast.LENGTH_SHORT
                    ).show()
                    return true
                }
            })
            actionRow.addView(kickButton)
        }
        card.addView(actionRow)
        return card
    }

    private fun setCardSelected(card: LinearLayout, selected: Boolean, animate: Boolean) {
        if (!Press.setOn(card, selected, animate)) {
            card.background = if (selected) Theme.cardSelected(context) else Theme.card(context)
        }
    }

    private fun isSelected(player: Player): Boolean = backend.room.selected?.key == player.key

    private fun confirmTakeover(name: String) {
        confirmAction(
            "Ambil alih",
            "Perangkat ini akan meminta server memindahkan master client " +
                "room ke kamu. Host lama turun menjadi tamu biasa dan tidak ditendang. Kamu " +
                "menjadi host room. Lanjutkan?",
            "Ambil alih",
            object : Runnable {
                override fun run() {
                    if (!backend.room.takeover(name)) {
                        Toast.makeText(
                            context,
                            "Antrean penuh. Coba lagi",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    private fun confirmAction(title: String, message: String, label: String, action: Runnable) {
        menuDialog.show(
            title,
            message,
            null,
            null,
            MenuDialog.DialogAction(label, action),
            null,
            MenuDialog.DialogAction("Batal", null),
            true
        )
    }

    private fun refreshPlayerSelection(state: PlayerListState) {
        for (card in state.card.values) {
            setCardSelected(card.view, isSelected(card.player), true)
        }
    }

    private fun updateFollowButton() {
        val button = followButton ?: return
        button.text = if (backend.room.isFollowingSelected()) {
            "Berhenti mengikuti"
        } else {
            "Ikuti pemain"
        }
    }

    private fun updateAuraButtons() {
        val button = auraButton ?: return
        val onSelected = backend.room.isAuraOnSelected()
        button.text = when {
            onSelected && backend.room.aura == RoomController.Aura.HEAVY -> "Hentikan aura merusak"
            onSelected -> "Hentikan aura ringan"
            else -> "Aura ledakan"
        }
    }

    private fun confirmHeavyAura(key: String, box: View) {
        if (backend.room.auraTargetKey == key && backend.room.aura == RoomController.Aura.HEAVY) {
            stopAura(box)
            return
        }
        val name = backend.room.selected?.name ?: key
        confirmAction(
            "Aura merusak",
            "Ledakan ini menghapus petak dan objek di " +
                "sekitar pemain yang dipilih. Lanjutkan?",
            "Mulai",
            object : Runnable {
                override fun run() {
                    startAura(key, name, true, box)
                }
            }
        )
    }

    private fun cancelAuraTap() {
        val tap = auraTap ?: return
        auraTap = null
        tickHandler.removeCallbacks(tap)
    }

    private fun startAura(key: String, name: String, heavy: Boolean, box: View) {
        cancelAuraTap()
        if (backend.room.startAura(key, name, heavy)) {
            updateAuraButtons()
            flashConfirm(box)
        } else {
            Toast.makeText(context, "Antrean penuh. Coba lagi", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopAura(box: View) {
        cancelAuraTap()
        if (backend.room.stopAura()) {
            updateAuraButtons()
            flashConfirm(box)
        } else {
            Toast.makeText(context, "Antrean penuh. Coba lagi", Toast.LENGTH_SHORT).show()
        }
    }

    private fun createSmallButton(text: String, listener: View.OnClickListener): Button {
        val button = Button(context)
        button.text = text
        button.setTextSize(13f)
        button.setAllCaps(false)
        button.setTextColor(Theme.TEXT)
        button.typeface = Theme.font(context)
        button.background = Theme.createSmallButton(context, BUTTON_SMALL_INSET_DP)
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = dp(Theme.TARGET_DP)
        button.minimumHeight = dp(Theme.TARGET_DP)
        button.setPadding(dp(8f), 0, dp(8f), 0)
        button.setSingleLine(true)
        button.ellipsize = TextUtils.TruncateAt.END
        button.setStateListAnimator(null)
        button.setElevation(0f)
        val weight = button.paint.measureText(text) + dp(18f)
        val params = LinearLayout.LayoutParams(0, WRAP_CONTENT, weight)
        params.setMargins(0, 0, dp(6f), 0)
        button.layoutParams = params
        button.setOnClickListener(listener)
        Press.attach(button, button, 0f, BUTTON_SMALL_INSET_DP, Theme.RADIUS_SMALL)
        return button
    }

    @SuppressLint("SetTextI18n")
    private fun createRoleBadge(role: String): TextView {
        val color: Int
        if ("host" == role) {
            color = Theme.ACCENT
        } else if ("kamu" == role) {
            color = Theme.ICON_BOX
        } else {
            color = Theme.TRACK
        }

        val textColor = if (color == Theme.ACCENT) Theme.TEXT else Theme.ACTIVE_BORDER
        val badge = Theme.createText(context, role, 12f, textColor)
        badge.gravity = Gravity.CENTER
        badge.setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
        badge.background = Theme.badge(context, color)
        val params = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        params.setMargins(dp(6f), 0, 0, 0)
        badge.layoutParams = params
        return badge
    }

    private fun createWatchBadge(kind: String, animate: Boolean, delay: Long): TextView {
        val badge = Theme.createText(context, kind, 12f, Theme.TEXT)
        badge.gravity = Gravity.CENTER
        badge.setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
        badge.background = Theme.badge(context, Theme.SWITCH_ON_TRACK)
        val params = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        params.setMargins(dp(6f), 0, 0, 0)
        badge.layoutParams = params
        if (animate) {
            Transition.appear(badge, 1f, delay)
        }
        return badge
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

    private fun addPositionRow(layout: LinearLayout, featureName: String) {
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL

        val title = Theme.createText(context, featureName, Theme.ROW_SP, Theme.TEXT)
        val value = Theme.createText(
            context,
            "Menunggu posisi...",
            Theme.DESC_SP,
            Theme.ICON_BOX
        )
        column.addView(title)
        column.addView(value)

        val row = createRow(IconPattern.POSISI, column, null)
        installExplanation(row, FeatureIds.FORCE_LOAD, featureName)
        layout.addView(row)

        registerMonitor(object : Runnable {
            override fun run() {
                if (renderHidden || row.isShown) {
                    value.text = formatPosition()
                }
            }
        })
    }

    private fun formatPosition(): String {
        val position = backend.position() ?: return "Posisi belum terbaca"
        return "Koor X: " + position.x + " - Koor Y: " + position.y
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
        cancelAuraTap()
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
