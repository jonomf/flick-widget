package com.jono.flick

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Setup screen (also the widget's long-press "settings" entry): how to use it, the menu editor,
 * settings, your widget sizes, updates.
 */
class MainActivity : Activity() {
    private lateinit var menu: Slot.Folder
    private var editPath = listOf<Int>()
    private lateinit var crumb: TextView
    private lateinit var grid: GridLayout
    private lateinit var sizes: TextView
    private lateinit var updateStatus: TextView
    private lateinit var updaterButton: Button
    private lateinit var dwellButton: Button
    private lateinit var ringDelayButton: Button
    private lateinit var ringStayButton: Button
    private lateinit var spotSwitch: Switch
    private lateinit var quadSwitch: Switch
    private lateinit var quadClearSwitch: Switch
    private lateinit var peopleButton: Button
    private lateinit var zoneAppsButton: Button
    private lateinit var spotStatus: TextView
    private lateinit var spotSizeButton: Button
    private lateinit var spotHomeSwitch: Switch
    private lateinit var spotAutoSwitch: Switch
    private lateinit var pairSwitch: Switch
    private lateinit var pairGapButton: Button
    private lateinit var lockButton: Button
    private lateinit var a11yButton: Button
    private lateinit var dotButton: Button
    private lateinit var outerSwitch: Switch
    private lateinit var undoReplaceButton: Button
    private lateinit var usageStatus: TextView
    private lateinit var usageButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        }
        menu = load()

        val pad = dp(24)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        col.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 28f
            setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(body(
            "Tap the widget, then flick. Each straight stroke picks the item in that direction; " +
                "turn sharply after pointing at a folder (›) to go into it, so one zigzag can go " +
                "several levels deep. Hold still to see the menu. Tap instead of flicking to get " +
                "the menu to tap on. Tap outside or wait to close.",
        ))
        col.addView(Button(this).apply {
            text = "Map apps (A–Z): hold an app, draw where it goes"
            setOnClickListener { startActivity(Intent(this@MainActivity, MapActivity::class.java)) }
        })
        col.addView(Button(this).apply { text = "Try it here"; setOnClickListener { startActivity(FlickActivity.intent(this@MainActivity)) } })
        col.addView(Button(this).apply { text = "Add the widget"; setOnClickListener { pinWidget(FlickWidget::class.java) } })

        addZones(col)

        // --- Menu editor ---
        col.addView(heading("Wheels"))
        col.addView(body("Pick a wheel, then tap a direction to change what's there. The middle goes back up. " +
            "Or do it right on the ring: tap a corner to open it, drag things around, and tap an empty dot to fill it."))
        wheelButton = Button(this).apply {
            setOnClickListener {
                val all = listOf<Zone?>(null) + Wheels.EDITABLE
                editZone = all[(all.indexOf(editZone) + 1) % all.size]
                editPath = emptyList()
                menu = load()
                drawGrid()
            }
        }
        col.addView(wheelButton)
        crumb = TextView(this).apply { textSize = 15f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(4), 0, dp(8)) }
        col.addView(crumb)
        grid = GridLayout(this).apply { columnCount = 3; rowCount = 3 }
        col.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        wheelReset = Button(this).apply {
            text = "Back to its own arrangement"
            setOnClickListener {
                val z = editZone ?: return@setOnClickListener
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("Undo all your changes to the ${z.title} wheel?")
                    .setPositiveButton("Reset") { _, _ ->
                        Store.setWheel(this@MainActivity, z, null)
                        menu = load()
                        editPath = emptyList()
                        drawGrid()
                        WidgetRenderer.renderAll(this@MainActivity)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        col.addView(wheelReset)
        col.addView(Button(this).apply {
            text = "Paste links (one or a list) and place them in apps"
            setOnClickListener { pasteLinks() }
        })
        col.addView(Button(this).apply {
            text = "Reset apps to the sample menu"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("Replace your whole menu with the sample one? (You can undo this.)")
                    .setPositiveButton("Replace") { _, _ ->
                        Store.snapshot(this@MainActivity)
                        editZone = null
                        menu = Store.sampleMenu(this@MainActivity)
                        editPath = emptyList()
                        save()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })

        // --- Backup ---
        col.addView(heading("Backup"))
        col.addView(body("Save your whole menu (with people's and links' pictures) to a file, e.g. in Drive, and bring it back any time."))
        col.addView(Button(this).apply {
            text = "Back up the menu to a file…"
            setOnClickListener {
                val name = "flick-menu-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json"
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, name)
                @Suppress("DEPRECATION") startActivityForResult(i, REQ_EXPORT)
            }
        })
        col.addView(Button(this).apply {
            text = "Share a backup (Drive, email…)"
            setOnClickListener { shareBackup() }
        })
        col.addView(Button(this).apply {
            text = "Restore the menu from a file…"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                @Suppress("DEPRECATION") startActivityForResult(i, REQ_IMPORT)
            }
        })
        undoReplaceButton = Button(this).apply {
            text = "Undo the last reset or restore"
            setOnClickListener {
                if (Store.undoReplace(this@MainActivity)) {
                    editZone = null
                    menu = load()
                    editPath = emptyList()
                    Icons.clear()
                    drawGrid()
                    WidgetRenderer.renderAll(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Menu put back", Toast.LENGTH_SHORT).show()
                }
            }
        }
        col.addView(undoReplaceButton)

        // --- Settings ---
        // --- Touch spot ---
        col.addView(heading("Touch spot (no tap first)"))
        spotStatus = body("")
        col.addView(spotStatus)
        spotSwitch = Switch(this).apply {
            text = "Show the touch spot"
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, on -> setSpot(on) }
        }
        col.addView(spotSwitch)
        quadSwitch = Switch(this).apply {
            text = "Five zones, each its own ring: media, apps, Momma, Now, and feeling in the middle"
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(quadSwitch)
        quadClearSwitch = Switch(this).apply {
            text = "No background: just white lines between the zones"
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(quadClearSwitch)
        peopleButton = Button(this).apply {
            text = "People's pictures…"
            setOnClickListener { choosePerson() }
        }
        col.addView(peopleButton)
        zoneAppsButton = Button(this).apply {
            text = "Which recent apps the Apps zone shows…"
            setOnClickListener { chooseZoneApps() }
        }
        col.addView(zoneAppsButton)
        pairSwitch = Switch(this).apply {
            text = "Two spots, one above the other: Now's wheel on top, apps below"
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(pairSwitch)
        pairGapButton = Button(this).apply {
            setOnClickListener {
                val gaps = Store.PAIR_GAPS
                Store.setPairGapDp(this@MainActivity, gaps[(gaps.indexOf(Store.pairGapDp(this@MainActivity)) + 1) % gaps.size])
                SpotService.sync(this@MainActivity)
                showSpotState()
            }
        }
        col.addView(pairGapButton)
        col.addView(Button(this).apply {
            text = "Move the spot, or both (drag, then let go)"
            setOnClickListener {
                if (!Store.spotOn(this@MainActivity)) setSpot(true)
                SpotService.sync(this@MainActivity, SpotService.ACTION_MOVE)
                moveTaskToBack(true) // show the home screen, where it usually goes
            }
        })
        spotAutoSwitch = Switch(this).apply {
            text = "Keep the spot on the Flick widget's centre"
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, on -> setSpotAuto(on) }
        }
        col.addView(spotAutoSwitch)
        spotSizeButton = Button(this).apply {
            setOnClickListener {
                if (Store.spotQuad(this@MainActivity)) {
                    val sizes = Store.QUAD_SIZES
                    Store.setQuadSizeDp(this@MainActivity, sizes[(sizes.indexOf(Store.quadSizeDp(this@MainActivity)) + 1) % sizes.size])
                } else {
                    val sizes = Store.SPOT_SIZES
                    Store.setSpotSizeDp(this@MainActivity, sizes[(sizes.indexOf(Store.spotSizeDp(this@MainActivity)) + 1) % sizes.size])
                }
                SpotService.sync(this@MainActivity)
                showSpotState()
            }
        }
        col.addView(spotSizeButton)
        spotHomeSwitch = Switch(this).apply {
            text = "Only on the home screen"
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, on ->
                Store.setSpotHomeOnly(this@MainActivity, on)
                if (on && !RecentApps.hasAccess(this@MainActivity)) RecentApps.openSettings(this@MainActivity)
                SpotService.sync(this@MainActivity)
                showSpotState()
            }
        }
        col.addView(spotHomeSwitch)
        a11yButton = Button(this).apply {
            setOnClickListener {
                if (FlickAccessibility.enabled(this@MainActivity)) {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Exact home-screen detection")
                        .setMessage(
                            "Without it, Flick checks which app is in front about twice a second (usage access). " +
                                "With Flick's accessibility option, Android tells it the moment an app opens, " +
                                "so the spot is never late or wrong.\n\nAndroid's warning says it can see your " +
                                "screen and act for you; Flick asks for neither. It only gets the name of the app " +
                                "in front.\n\nIn Accessibility, find \"Flick: touch spot on home screen only\". " +
                                "If it's greyed out (restricted setting): App info → ⋮ → Allow restricted settings, " +
                                "then try again.",
                        )
                        .setPositiveButton("Open Accessibility") { _, _ ->
                            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                        .setNeutralButton("App info") { _, _ ->
                            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        }
                        .setNegativeButton("Not now", null)
                        .show()
                }
            }
        }
        col.addView(a11yButton)
        lockButton = Button(this).apply { setOnClickListener { cycleLock() } }
        col.addView(lockButton)
        col.addView(body(
            "Lock screen pad: when the screen wakes, the ring comes up over the lock screen. Pick where " +
                "you're going first, then Android asks for your pattern and only that app opens. Or: " +
                "unlock as usual and the ring comes straight up. Tap outside it to skip.",
        ))

        col.addView(heading("Settings"))
        usageStatus = body("")
        col.addView(usageStatus)
        usageButton = Button(this).apply { setOnClickListener { RecentApps.openSettings(this@MainActivity) } }
        col.addView(usageButton)
        col.addView(Button(this).apply {
            text = "App info (if Android says it's a restricted setting)"
            setOnClickListener {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })
        col.addView(Switch(this).apply {
            text = "Practice mode: show what you picked instead of opening it"
            isChecked = Store.practice(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Store.setPractice(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        col.addView(Switch(this).apply {
            text = "Open a widget's pop-up panel instead of its app, when it has one (e.g. Repos)"
            isChecked = Store.preferPanels(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Store.setPreferPanels(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        col.addView(Switch(this).apply {
            text = "Ask before calling someone (off: calls start right away)"
            isChecked = Store.confirmCalls(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Store.setConfirmCalls(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        col.addView(Switch(this).apply {
            text = "Always start with the Now wheel, then your apps (widget and its folders, touch spot, lock screen)"
            isChecked = Store.askDoing(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Store.setAskDoing(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        col.addView(Switch(this).apply {
            text = "Vibrate on each direction and folder"
            isChecked = Store.haptics(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Store.setHaptics(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        dwellButton = Button(this).apply { setOnClickListener { cycleDwell() } }
        col.addView(dwellButton)
        ringDelayButton = Button(this).apply { setOnClickListener { cycleRingDelay() } }
        col.addView(ringDelayButton)
        ringStayButton = Button(this).apply {
            setOnClickListener {
                val steps = Store.RING_STAY
                Store.setRingStayMs(this@MainActivity, steps[(steps.indexOf(Store.ringStayMs(this@MainActivity)) + 1) % steps.size])
                showSettings()
            }
        }
        col.addView(ringStayButton)
        outerSwitch = Switch(this).apply {
            text = "Show deeper layers around a tapped-open ring"
            isChecked = Store.outerRings(this@MainActivity) > 0
            setOnCheckedChangeListener { _, on -> Store.setOuterRings(this@MainActivity, if (on) 1 else 0) }
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(outerSwitch)
        dotButton = Button(this).apply {
            setOnClickListener {
                Store.setDotStyle(this@MainActivity, (Store.dotStyle(this@MainActivity) + 1) % Store.DOT_NAMES.size)
                showSettings()
                WidgetRenderer.renderAll(this@MainActivity)
            }
        }
        col.addView(dotButton)

        // --- Widgets ---
        col.addView(heading("Your widgets"))
        sizes = body("")
        col.addView(sizes)

        // --- Updates ---
        col.addView(heading("Updates"))
        updateStatus = body("")
        col.addView(updateStatus)
        updaterButton = Button(this).apply { setOnClickListener { openUpdater() } }
        col.addView(updaterButton)
        col.addView(Button(this).apply {
            text = "Get the latest build in the browser"
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))) }
        })

        ClaudeLink.addTopButton(this, col)
        ClaudeLink.addSection(this, col) { WidgetRenderer.renderAll(this) }

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        Icons.clear()
        menu = load() // Map apps may have changed it
        if (menu.at(editPath) == null) editPath = emptyList()
        drawGrid()
        showSettings()
        undoReplaceButton.visibility = if (Store.hasSnapshot(this)) View.VISIBLE else View.GONE
        SpotService.sync(this)
        showSpotState()
        showZones()
        val usage = RecentApps.hasAccess(this)
        usageStatus.text = if (usage) {
            "✓ Usage access is on: the app picker starts with the 3 apps you used last."
        } else {
            "Recent apps in the app picker: right now only apps opened through Flick. With usage access, " +
                "the picker starts with the 3 apps you used last on your phone. Android warns that usage access " +
                "lets an app see which apps you use and how often; Flick only reads the last few, on the phone, " +
                "to fill that row. If Android says it's a restricted setting: App info → ⋮ → Allow restricted settings."
        }
        usageButton.text = if (usage) "Usage access settings" else "Allow usage access"
        sizes.text = WidgetRenderer.describeSizes(this)
        WidgetRenderer.renderAll(this)
        val build = UpdateStatus.currentBuild(this)
        val hasUpdater = UpdateStatus.updaterIntent(this) != null
        val latest = UpdateStatus.latest(this)
        updateStatus.text = when {
            !hasUpdater -> "You're on build $build. Install Widget Updater to get an update symbol on " +
                "the widget and one-tap updates for all your widgets."
            latest > build -> "Build $latest is available (you're on $build)."
            else -> "You're on build $build. Widget Updater keeps this up to date; the widget shows " +
                "a small ↑ symbol when there's a new build."
        }
        updaterButton.text = when {
            !hasUpdater -> "Get Widget Updater"
            latest > build -> "Update now"
            else -> "Open Widget Updater"
        }
    }

    // ---------------------------------------------------------------- zones

    private lateinit var zoneStatus: TextView
    private lateinit var zoneSwitch: Switch
    private lateinit var zoneOrder: LinearLayout

    private fun addZones(col: LinearLayout) {
        col.addView(heading("Zones"))
        col.addView(body(
            "A widget for most of a home screen: Now, feeling, Momma, media, apps and everything. Each zone shows how " +
                "it stands; the dots around it are the directions you can go. Tap one, then flick, for that zone's own ring.",
        ))
        col.addView(Button(this).apply {
            text = "Add the zones widget"
            setOnClickListener { pinWidget(ZonesWidget::class.java) }
        })
        zoneSwitch = Switch(this).apply {
            text = "Swipe on the zones without tapping first"
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(zoneSwitch)
        zoneStatus = body("")
        col.addView(zoneStatus)
        col.addView(body("Order (top left first; tap one to move it up):"))
        zoneOrder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(zoneOrder)
    }

    private fun setZoneSwipe(on: Boolean) {
        Store.setZoneSwipe(this, on)
        if (on && !android.provider.Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("Let Flick feel swipes on the zones")
                .setMessage(
                    "Widgets only get taps, never swipes. So Flick lays an unseen touch layer over the zones widget. " +
                        "Android calls this \"Display over other apps\". It's there only while the home screen is showing, " +
                        "and goes away when you touch anything outside the zones.\n\n" +
                        "To stay instant, Flick keeps running quietly, with a silent notification you can hide.",
                )
                .setPositiveButton("Open setting") { _, _ -> startActivity(SpotService.overlaySettings(this)) }
                .setNegativeButton("Not now") { _, _ -> Store.setZoneSwipe(this, false); showZones() }
                .show()
        } else if (on && !RecentApps.hasAccess(this) && !FlickAccessibility.enabled(this)) {
            RecentApps.openSettings(this)
        }
        SpotService.sync(this)
        showZones()
    }

    private fun showZones() {
        val on = Store.zoneSwipe(this)
        zoneSwitch.setOnCheckedChangeListener(null)
        zoneSwitch.isChecked = on
        zoneSwitch.setOnCheckedChangeListener { _, v -> setZoneSwipe(v) }
        zoneStatus.text = when {
            !on -> "Off: tap a zone, then flick. On: the first touch already counts, like the touch spot."
            !android.provider.Settings.canDrawOverlays(this) -> "Needs \"Display over other apps\" for Flick. Turn the switch off and on to open the setting."
            !RecentApps.hasAccess(this) && !FlickAccessibility.enabled(this) ->
                "Needs usage access (or the accessibility option under Touch spot) to know when the home screen is showing. Until then: tap, then flick."
            Store.zoneGrid(this) == null -> "✓ On. Tap any zone once, so Flick learns where the widget is."
            else -> "✓ On. Swipe starting on a zone. After you change page or open the app drawer, the first go is tap, then flick; " +
                "after that it's swipes again. To turn pages, or to long-press the widget, touch outside the zones first."
        }
        zoneOrder.removeAllViews()
        val order = Store.zoneOrder(this)
        order.forEachIndexed { i, z ->
            zoneOrder.addView(Button(this).apply {
                text = "${i + 1}. ${z.title}"
                isAllCaps = false
                isEnabled = i > 0
                setOnClickListener {
                    val next = order.toMutableList()
                    next.add(i - 1, next.removeAt(i))
                    Store.setZoneOrder(this@MainActivity, next)
                    // Same places, new zones in them.
                    Store.zoneGrid(this@MainActivity)?.let { g ->
                        Store.setZoneGrid(this@MainActivity, g.copy(zones = Zones.shown(next, g.cols * g.rows)))
                    }
                    ZonesWidget.renderAll(this@MainActivity)
                    SpotService.sync(this@MainActivity)
                    showZones()
                }
            })
        }
    }

    // ---------------------------------------------------------------- menu editor

    /** The wheel being edited here; null: the apps. */
    private var editZone: Zone? = null
    private lateinit var wheelButton: Button
    private lateinit var wheelReset: Button

    private fun load(): Slot.Folder = editZone?.let { ZoneLink.wheel(this, it) ?: Slot.Folder(it.title) } ?: Store.menu(this)

    private fun folder(): Slot.Folder = menu.at(editPath) ?: menu.also { editPath = emptyList() }

    private fun drawGrid() {
        val f = folder()
        val heard = editZone?.let { ZoneLink.options(this, it).isNotEmpty() } ?: true
        wheelButton.text = "Wheel: ${editZone?.title ?: "Apps"} (tap to change)" + if (heard) "" else ". Open its app once first"
        wheelReset.visibility = if (editZone?.let { Store.wheel(this, it) } != null) View.VISIBLE else View.GONE
        crumb.text = (listOf(menu.name) + menu.names(editPath)).joinToString("  ›  ")
        grid.removeAllViews()
        val order = listOf(7, 0, 1, 6, -1, 2, 5, 4, 3)
        val cellW = (resources.displayMetrics.widthPixels - dp(48)) / 3
        order.forEachIndexed { pos, i ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                background = getDrawable(android.R.drawable.list_selector_background)
            }
            val icon = ImageView(this)
            val label = TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 12f
                maxLines = 2
            }
            val dir = TextView(this).apply { gravity = Gravity.CENTER; textSize = 10f; alpha = 0.55f }
            if (i == -1) {
                label.text = if (editPath.isEmpty()) "(top)" else "‹ Back up"
                label.setTypeface(label.typeface, Typeface.BOLD)
                icon.setImageResource(R.drawable.ic_hub)
                cell.setOnClickListener { if (editPath.isNotEmpty()) { editPath = editPath.dropLast(1); drawGrid() } }
            } else {
                val s = f.slots[i]
                dir.text = Slot.DIRECTIONS[i]
                if (s == null) {
                    label.text = "+"
                    label.alpha = 0.5f
                } else {
                    icon.setImageBitmap(Icons.bitmap(this, s, dp(44)))
                    label.text = s.label + if (s is Slot.Folder) " ›" else ""
                }
                cell.setOnClickListener { if (heard) editSlot(i) }
            }
            cell.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))
            cell.addView(label)
            cell.addView(dir)
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(pos / 3), GridLayout.spec(pos % 3)).apply {
                width = cellW
            })
        }
    }

    private fun editSlot(i: Int) {
        val f = folder()
        val s = f.slots[i]
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun opt(label: String, action: () -> Unit) { options += label to action }
        if (s is Slot.Folder && s.live == null) {
            opt("Open folder") { editPath = editPath + i; drawGrid() }
            opt("Rename folder") { renameFolder(s) }
        }
        if (s is Slot.Link) {
            opt("Edit link or picture…") {
                Dialogs.link(this, s.url, s.name, s.photo, open = s.open) { l -> f.slots[i] = l; Icons.clear(); save() }
            }
        }
        if (s is Slot.Contact) {
            opt("Change picture…") {
                PickContactActivity.pickPhoto(this) { photo ->
                    if (photo != null) {
                        f.slots[i] = Slot.Contact(s.name, s.number, s.action, photo)
                        Icons.clear()
                        save()
                    }
                }
            }
        }
        editZone?.let { z ->
            opt("Choose from ${z.title}…") {
                lateinit var dialog: AlertDialog
                val grid = WheelPicker(this, ZoneLink.options(this, z), menu, onNewFolder = {
                    dialog.dismiss()
                    Dialogs.folderName(this, "Folder") { name -> f.slots[i] = Slot.Folder(name); save() }
                }, onMore = { dialog.dismiss(); chooseOther(f, i) }) { p ->
                    f.slots[i] = p
                    save()
                    dialog.dismiss()
                }
                val box = android.widget.FrameLayout(this).apply {
                    setPadding(dp(12), dp(4), dp(12), 0)
                    addView(grid, android.widget.FrameLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.6f).toInt()))
                }
                dialog = AlertDialog.Builder(this).setTitle("Choose from ${z.title}").setView(box)
                    .setNegativeButton("Cancel", null).create()
                dialog.show()
            }
        }
        opt("Choose app, person, link or folder…") { chooseOther(f, i) }
        if (s !is Slot.Folder) {
            opt("Make a folder here") {
                val nf = Slot.Folder("Folder")
                f.slots[i] = nf
                save()
                renameFolder(nf)
            }
        }
        if (s != null) opt("Clear") {
            if (s is Slot.Folder && s.live == null && s.slots.any { it != null }) {
                AlertDialog.Builder(this)
                    .setMessage("Clear the folder \"${s.name}\" and everything in it?")
                    .setPositiveButton("Clear") { _, _ -> f.slots[i] = null; save() }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                f.slots[i] = null
                save()
            }
        }
        AlertDialog.Builder(this)
            .setTitle("${Slot.DIRECTIONS[i]}: ${s?.label ?: "empty"}")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .show()
    }

    /** Anything the apps ring can hold, for spot [i] of [f]. */
    private fun chooseOther(f: Slot.Folder, i: Int) {
        pickApp(
            onFolder = {
                Dialogs.folderName(this, "Folder") { name ->
                    f.slots[i] = Slot.Folder(name)
                    save()
                }
            },
            onPerson = {
                PickContactActivity.start(this) { p -> if (p != null) { f.slots[i] = p; save() } }
            },
            onLink = { Dialogs.link(this) { l -> f.slots[i] = l; save() } },
        ) { app -> f.slots[i] = app; save() }
    }

    private fun renameFolder(f: Slot.Folder) {
        Dialogs.folderName(this, f.name) { name ->
            f.name = name
            save()
        }
    }

    /** Same picker as everywhere: last 3 apps, then all apps A–Z. */
    private fun pickApp(
        onFolder: (() -> Unit)? = null, onPerson: (() -> Unit)? = null, onLink: (() -> Unit)? = null,
        onPick: (Slot.App) -> Unit,
    ) {
        lateinit var dialog: AlertDialog
        val newFolder: ((View) -> Unit)? = onFolder?.let { f -> { _: View -> dialog.dismiss(); f() } }
        val newPerson: ((View) -> Unit)? = onPerson?.let { f -> { _: View -> dialog.dismiss(); f() } }
        val newLink: ((View) -> Unit)? = onLink?.let { f -> { _: View -> dialog.dismiss(); f() } }
        val picker = AppPicker(this, newFolder, newPerson, newLink) { app, _ ->
            onPick(app)
            dialog.dismiss()
        }.apply {
            menu = this@MainActivity.menu
            setPadding(dp(12), dp(4), dp(12), 0)
        }
        val box = android.widget.FrameLayout(this).apply {
            addView(picker, android.widget.FrameLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.7f).toInt()))
        }
        dialog = AlertDialog.Builder(this).setTitle("Choose an app").setView(box)
            .setNegativeButton("Cancel", null).create()
        dialog.show()
    }

    private fun save() {
        val z = editZone
        if (z != null) Store.setWheel(this, z, menu) else Store.saveMenu(this, menu)
        drawGrid()
        WidgetRenderer.renderAll(this)
    }

    // ---------------------------------------------------------------- settings

    private fun setSpot(on: Boolean) {
        Store.setSpotOn(this, on)
        if (on && !android.provider.Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("Let Flick draw its spot")
                .setMessage(
                    "The touch spot is a small Flick button that Flick draws on screen itself, so you can " +
                        "start drawing on it straight away, with no app to open. Android calls this " +
                        "\"Display over other apps\". Flick only uses it for the spot and the ring.\n\n" +
                        "To stay instant, Flick keeps running quietly, with a silent notification you can hide.",
                )
                .setPositiveButton("Open setting") { _, _ -> startActivity(SpotService.overlaySettings(this)) }
                .setNegativeButton("Not now") { _, _ -> Store.setSpotOn(this, false); showSpotState() }
                .show()
        }
        SpotService.sync(this)
        showSpotState()
    }

    private fun cycleLock() {
        val next = (Store.lockMode(this) + 1) % Store.LOCK_NAMES.size
        Store.setLockMode(this, next)
        if (next != Store.LOCK_OFF && !android.provider.Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("Let Flick show over the lock screen")
                .setMessage(
                    "To bring up the ring when the screen wakes (or right after you unlock), Flick needs " +
                        "\"Display over other apps\", and keeps running quietly with a silent notification.\n\n" +
                        "Your pattern stays Android's: Flick never sees it, and nothing opens until you unlock.",
                )
                .setPositiveButton("Open setting") { _, _ -> startActivity(SpotService.overlaySettings(this)) }
                .setNegativeButton("Not now") { _, _ -> Store.setLockMode(this, Store.LOCK_OFF); showSpotState() }
                .show()
        }
        SpotService.sync(this)
        showSpotState()
    }

    /** Two spots or one. Turning it on shows them (and asks for Android's permission if needed). */
    private fun setPair(on: Boolean) {
        Store.setSpotPair(this, on)
        // Back to one: on the widget's centre again, if that's where it's kept.
        if (!on && Store.spotAuto(this)) WidgetSpot.snap(this)
        if (on && !(Store.spotOn(this) && android.provider.Settings.canDrawOverlays(this))) {
            setSpot(true)
            return
        }
        SpotService.sync(this)
        showSpotState()
    }

    private fun setSpotAuto(on: Boolean) {
        Store.setSpotAuto(this, on)
        if (on) Store.setQuadPos(this, null)
        if (on && !WidgetSpot.snap(this)) {
            Toast.makeText(this, "Tap your Flick widget once (anywhere on it) and the spot will move there", Toast.LENGTH_LONG).show()
        }
        SpotService.sync(this)
        showSpotState()
    }

    /** Recently used apps, ticked when the Apps zone may show them. */
    private fun chooseZoneApps() {
        val chosen = Store.zoneApps(this).toMutableMap()
        val all = Store.launchableApps(this)
        val apps = (RecentApps.get(this, all, 40) + all.filter { it.pkg in chosen }).distinctBy { it.pkg }
        if (apps.isEmpty()) {
            Toast.makeText(this, "No recent apps yet", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Recent apps the Apps zone may show")
            .setMultiChoiceItems(
                apps.map { it.label }.toTypedArray(), BooleanArray(apps.size) { ZoneApps.shows(apps[it].pkg, chosen) },
            ) { _, i, on -> chosen[apps[i].pkg] = on }
            .setPositiveButton("Save") { _, _ ->
                Store.setZoneApps(this, chosen)
                SpotService.instance?.ringChanged()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The people Now has named: tap one to choose the picture the touch spot shows for them. */
    private fun choosePerson() {
        val set = Store.people(this)
        val names = (Store.met(this) + set.keys).distinctBy { People.key(it) }
        if (names.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("People's pictures")
                .setMessage("Nobody yet. Once Now says who you're with, they appear here. People on your wheels already use the picture they have there.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val have = SceneLoader.pictures(this).keys
        AlertDialog.Builder(this)
            .setTitle("People's pictures")
            .setItems(names.map { (if (People.match(it, have) != null) "✓ " else "") + it }.toTypedArray()) { _, i ->
                val name = names[i]
                fun pick() = PickContactActivity.pickPhoto(this) { photo ->
                    if (photo != null) {
                        Store.setPerson(this, name, photo)
                        SpotService.instance?.ringChanged()
                    }
                }
                if (set.keys.none { People.key(it) == People.key(name) }) pick()
                else AlertDialog.Builder(this)
                    .setTitle(name)
                    .setPositiveButton("Choose another") { _, _ -> pick() }
                    .setNeutralButton("Remove") { _, _ ->
                        Store.setPerson(this, name, null)
                        SpotService.instance?.ringChanged()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .show()
    }

    private fun showSpotState() {
        spotAutoSwitch.setOnCheckedChangeListener(null)
        spotAutoSwitch.isChecked = Store.spotAuto(this)
        spotAutoSwitch.setOnCheckedChangeListener { _, v -> setSpotAuto(v) }
        val quad = Store.spotQuad(this)
        quadClearSwitch.visibility = if (quad) View.VISIBLE else View.GONE
        peopleButton.visibility = quadClearSwitch.visibility
        zoneAppsButton.visibility = quadClearSwitch.visibility
        quadClearSwitch.setOnCheckedChangeListener(null)
        quadClearSwitch.isChecked = Store.quadClear(this)
        quadClearSwitch.setOnCheckedChangeListener { _, v ->
            Store.setQuadClear(this, v)
            SpotService.instance?.ringChanged() // redraws it
        }
        quadSwitch.setOnCheckedChangeListener(null)
        quadSwitch.isChecked = quad
        quadSwitch.setOnCheckedChangeListener { _, v ->
            Store.setSpotQuad(this, v)
            SpotService.sync(this)
            showSpotState()
        }
        pairSwitch.visibility = if (quad) View.GONE else View.VISIBLE
        val pair = Store.spotPair(this) && !quad
        pairSwitch.setOnCheckedChangeListener(null)
        pairSwitch.isChecked = pair
        pairSwitch.setOnCheckedChangeListener { _, v -> setPair(v) }
        pairGapButton.visibility = if (pair) View.VISIBLE else View.GONE
        pairGapButton.text = "Space between them: ${Store.pairGapDp(this)} dp (tap to change)"
        spotAutoSwitch.visibility = if (pair) View.GONE else View.VISIBLE // two spots stay where you put them
        val on = Store.spotOn(this)
        val allowed = android.provider.Settings.canDrawOverlays(this)
        spotSwitch.setOnCheckedChangeListener(null)
        spotSwitch.isChecked = on
        spotSwitch.setOnCheckedChangeListener { _, v -> setSpot(v) }
        spotHomeSwitch.setOnCheckedChangeListener(null)
        spotHomeSwitch.isChecked = Store.spotHomeOnly(this)
        spotHomeSwitch.setOnCheckedChangeListener { _, v ->
            Store.setSpotHomeOnly(this, v)
            if (v && !RecentApps.hasAccess(this)) RecentApps.openSettings(this)
            SpotService.sync(this)
            showSpotState()
        }
        spotSizeButton.text = "Spot size: ${if (quad) Store.quadSizeDp(this) else Store.spotSizeDp(this)} dp (tap to change)"
        a11yButton.text = if (FlickAccessibility.enabled(this)) "✓ Exact home-screen detection is on (accessibility)"
        else "Make home-screen detection exact (optional, accessibility)…"
        a11yButton.visibility = if (Store.spotHomeOnly(this)) View.VISIBLE else View.GONE
        lockButton.text = "Lock screen pad: ${Store.LOCK_NAMES[Store.lockMode(this)]} (tap to change)"
        spotStatus.text = when {
            on && allowed && quad -> "✓ On. Top left media, top right apps, bottom left Momma, bottom right Now, feeling in the middle. The zone you start in " +
                "picks the ring: draw from it, or tap it. Tap a zone to open its ring, then drag things around or tap an empty dot to change it. Now's centre opens its full panel. " +
                "Hold still for about a second to drag it somewhere else." +
                if (Store.spotHomeOnly(this) && !RecentApps.hasAccess(this)) " (Only-on-home needs usage access.)" else ""
            on && allowed && pair -> "✓ On. Top: what are you doing (it shows what's on), then your apps. Bottom: straight to your apps. " +
                "Put a finger on one and draw, or tap it for its ring. Hold either still for about a second to drag both." +
                if (Store.spotHomeOnly(this) && !RecentApps.hasAccess(this)) " (Only-on-home needs usage access.)" else ""
            on && allowed -> "✓ On. Put a finger on the spot and draw: flicks and zigzags start right away. " +
                "Tap it for the ring. Hold it still for about a second to drag it somewhere else " +
                "(that turns off keeping it on the widget)." +
                if (Store.spotHomeOnly(this) && !RecentApps.hasAccess(this)) " (Only-on-home needs usage access.)" else ""
            on -> "Needs \"Display over other apps\" for Flick. Turn the switch off and on to open the setting."
            else -> "A floating Flick spot you draw from directly, no widget tap first, and no wait for Flick to start."
        }
    }

    private fun showSettings() {
        dwellButton.text = "Hold to show the menu: ${Store.dwellMs(this)} ms (tap to change)"
        val stay = Store.ringStayMs(this)
        ringStayButton.text = "An open ring closes by itself: " +
            (if (stay == 0L) "never (tap outside to close)" else "after ${stay / 1000} s untouched") + " (tap to change)"
        val rd = Store.ringDelayMs(this)
        ringDelayButton.text = if (rd == 0L) "After tapping the widget: wait for a flick (ring never shows by itself)"
        else "After tapping the widget: show the ring after $rd ms (tap to change)"
        dotButton.text = "Empty spots: ${Store.DOT_NAMES[Store.dotStyle(this)]} (tap to change)"
    }

    private fun shareBackup() {
        val dir = java.io.File(cacheDir, "backup").apply { mkdirs() }
        val f = java.io.File(dir, "flick-menu.json")
        f.writeText(Store.exportJson(this))
        val uri = BackupProvider.uriFor(this, f.name)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Save Flick menu backup",
        ))
    }

    @Deprecated("Activity result API without androidx")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_EXPORT -> runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Store.exportJson(this).toByteArray()) }
            }.onSuccess { Toast.makeText(this, "Menu backed up", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(this, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show() }
            REQ_IMPORT -> {
                val text = runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull()
                AlertDialog.Builder(this)
                    .setMessage("Replace your menu with the one in this backup? (You can undo this.)")
                    .setPositiveButton("Restore") { _, _ ->
                        runCatching { Store.importJson(this, text ?: error("Couldn't read the file")) }
                            .onSuccess {
                                editZone = null
                                menu = it
                                editPath = emptyList()
                                Icons.clear()
                                drawGrid()
                                WidgetRenderer.renderAll(this)
                                undoReplaceButton.visibility = View.VISIBLE
                                Toast.makeText(this, "Menu restored", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure { Toast.makeText(this, "That isn't a Flick menu backup", Toast.LENGTH_LONG).show() }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    /** Links from the clipboard: one → a link, several → a folder of them; then tap where it goes. */
    private fun pasteLinks() {
        val clip = runCatching {
            getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        }.getOrNull()
        val links = Dialogs.findLinks(clip)
        val place = { s: Slot -> startActivity(FlickActivity.assignSlotIntent(this, s)) }
        when {
            links.size >= 2 -> Dialogs.linkFolder(this, links) { place(it) }
            links.size == 1 -> Dialogs.link(this, links[0].second, links[0].first) { place(it) }
            else -> Toast.makeText(this, "Copy some links first (one per line, with names if you like)", Toast.LENGTH_LONG).show()
        }
    }

    private fun cycleRingDelay() {
        val steps = listOf(300L, 500L, 700L, 1000L, 1500L, 0L)
        val i = steps.indexOf(Store.ringDelayMs(this))
        Store.setRingDelayMs(this, steps[(i + 1) % steps.size])
        showSettings()
    }

    private fun cycleDwell() {
        val steps = listOf(200L, 250L, 300L, 400L, 500L, 700L)
        val next = steps.firstOrNull { it > Store.dwellMs(this) } ?: steps.first()
        Store.setDwellMs(this, next)
        dwellButton.text = "Hold to show the menu: $next ms (tap to change)"
    }

    private fun pinWidget(widget: Class<*>) {
        val mgr = getSystemService(AppWidgetManager::class.java)
        if (mgr.isRequestPinAppWidgetSupported) {
            mgr.requestPinAppWidget(ComponentName(this, widget), null, null)
        } else {
            Toast.makeText(this, "Long-press your home screen → Widgets → Flick", Toast.LENGTH_LONG).show()
        }
    }

    private fun openUpdater() {
        val intent = UpdateStatus.updaterIntent(this)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(UpdateStatus.UPDATER_RELEASES))
        startActivity(intent)
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(24), 0, dp(6))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_EXPORT = 41
        private const val REQ_IMPORT = 42
        const val RELEASES_URL = "https://github.com/jonomf/flick-widget/releases/latest"
    }
}
