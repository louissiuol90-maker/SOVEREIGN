package com.arlo.sovereign

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Notification
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var scoreView: TextView
    private lateinit var bandView: TextView
    private lateinit var gauge: ProgressBar
    private lateinit var findingsBox: LinearLayout
    private lateinit var settingsBox: LinearLayout
    private lateinit var towerBox: LinearLayout
    private lateinit var stingrayBox: LinearLayout
    private var lastCell: StingrayWatch.Cell? = null
    private var lastStingray: StingrayWatch.Result? = null
    private lateinit var runButton: Button

    private val expanded = mutableMapOf<String, Boolean>()
    private var lastReport: Report? = null
    private var towerStatus: String = ""

    // Colours
    private val bg = Color.parseColor("#101418")
    private val card = Color.parseColor("#1B222B")
    private val textCol = Color.parseColor("#ECEFF1")
    private val muted = Color.parseColor("#90A4AE")
    private val accent = Color.parseColor("#26A69A")
    private val red = Color.parseColor("#E53935")
    private val orange = Color.parseColor("#FB8C00")
    private val grey = Color.parseColor("#78909C")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun cardBg(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(14).toFloat()
        setColor(color)
    }

    private fun label(
        s: String, size: Float, color: Int, bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setLineSpacing(0f, 1.25f)
    }

    private fun smallButton(s: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = s
            textSize = 13f
            setTextColor(Color.WHITE)
            background = cardBg(Color.parseColor("#37474F"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)
            ).apply { topMargin = dp(8); rightMargin = dp(8) }
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { onClick() }
        }

    /** Collapsible card: tap header to expand/collapse body. */
    private fun collapsible(
        key: String,
        title: String,
        dotColor: Int?,
        summary: String,
        defaultExpanded: Boolean,
        buildBody: (LinearLayout) -> Unit
    ): LinearLayout {
        val isOpen = expanded.getOrPut(key) { defaultExpanded }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(card)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(14))
            visibility = if (isOpen) View.VISIBLE else View.GONE
        }
        val chevron = label(if (isOpen) "▾" else "▸", 18f, muted, bold = true)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val nowOpen = body.visibility != View.VISIBLE
                body.visibility = if (nowOpen) View.VISIBLE else View.GONE
                expanded[key] = nowOpen
                chevron.text = if (nowOpen) "▾" else "▸"
            }
        }
        if (dotColor != null) {
            header.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                }
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(12))
                    .apply { rightMargin = dp(10) }
            })
        }
        header.addView(label(title, 16f, textCol, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        if (summary.isNotEmpty()) {
            header.addView(label(summary, 13f, muted).apply {
                setPadding(dp(8), 0, dp(8), 0)
            })
        }
        header.addView(chevron)
        buildBody(body)
        outer.addView(header)
        outer.addView(body)
        return outer
    }

    // ---------- persisted user control ----------
    private fun disabledCategories(): Set<Category> {
        val names = prefs.getStringSet("disabled_categories", emptySet())
            ?: emptySet()
        return names.mapNotNull {
            try {
                Category.valueOf(it)
            } catch (e: Exception) {
                null
            }
        }.toSet()
    }

    private fun setCategoryEnabled(cat: Category, enabled: Boolean) {
        val names = (prefs.getStringSet("disabled_categories", emptySet())
            ?: emptySet()).toMutableSet()
        if (enabled) names.remove(cat.name) else names.add(cat.name)
        prefs.edit().putStringSet("disabled_categories", names).apply()
    }

    private fun trustedPackages(): Set<String> =
        prefs.getStringSet("trusted_packages", emptySet()) ?: emptySet()

    private fun setTrusted(pkg: String, trusted: Boolean) {
        val set = trustedPackages().toMutableSet()
        if (trusted) set.add(pkg) else set.remove(pkg)
        prefs.edit().putStringSet("trusted_packages", set).apply()
    }

    private fun trackingOn(): Boolean =
        prefs.getBoolean("tower_tracking", false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("sovereign", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }
        root.addView(label("Sovereign", 30f, textCol, bold = true))
        root.addView(label(
            "Phone interception tip-off check. Runs entirely on this " +
                "device — no data leaves your phone, no accounts, no " +
                "analytics, no network calls.",
            14f, muted
        ).apply { setPadding(0, dp(4), 0, dp(16)) })

        runButton = Button(this).apply {
            text = "Run check"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = cardBg(Color.parseColor("#00695C"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)
            )
            setOnClickListener { runCheck() }
        }
        root.addView(runButton)

        val scoreCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(card)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        scoreView = label("—%", 56f, textCol, bold = true).apply {
            gravity = Gravity.CENTER
        }
        bandView = label("Tap Run check", 16f, muted).apply {
            gravity = Gravity.CENTER
        }
        gauge = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14)
            ).apply { topMargin = dp(12) }
            progressDrawable?.setTint(accent)
        }
        scoreCard.addView(scoreView)
        scoreCard.addView(bandView)
        scoreCard.addView(gauge)
        scoreCard.addView(label(
            "Probability indicator of compromise signs — not proof of " +
                "interception.",
            12f, muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })
        root.addView(scoreCard)

        stingrayBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(stingrayBox)

        findingsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(findingsBox)

        towerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(towerBox)

        settingsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(settingsBox)

        root.addView(collapsible(
            "scoring", "How scoring works", null, "", false
        ) { body ->
            body.addView(label(Checks.SCORING_TEXT, 13f, muted))
            body.addView(label(StingrayWatch.SCORING_TEXT, 13f, muted).apply { setPadding(0, dp(12), 0, 0) })
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })

        renderStingray()
        renderTower()
        renderSettings()
        runCheck()
    }

    private fun runCheck() {
        runButton.isEnabled = false
        runButton.text = "Checking…"
        bandView.text = "Running checks on-device…"
        val disabled = disabledCategories()
        val trusted = trustedPackages()
        executor.execute {
            val report = try {
                Checks.run(applicationContext, disabled, trusted)
            } catch (e: Exception) {
                Report(
                    0, "Low",
                    listOf(
                        Finding(
                            Severity.UNKNOWN, "Check failed",
                            "Couldn't complete the check: " +
                                "${e.javaClass.simpleName} — ${e.message}. " +
                                "Scored 0.", 0
                        )
                    )
                )
            }
            runOnUiThread {
                lastReport = report
                show(report)
            }
        }
    }

    private fun severityColor(s: Severity?): Int = when (s) {
        Severity.RED -> red
        Severity.WARN -> orange
        Severity.OK -> accent
        else -> grey
    }

    private fun worstOf(items: List<Finding>): Severity? = when {
        items.any { it.severity == Severity.RED } -> Severity.RED
        items.any { it.severity == Severity.WARN } -> Severity.WARN
        items.any { it.severity == Severity.OK } -> Severity.OK
        items.isNotEmpty() -> Severity.UNKNOWN
        else -> null
    }

    private fun show(report: Report) {
        runButton.isEnabled = true
        runButton.text = "Rescan"
        scoreView.text = "${report.score}%"
        bandView.text = "${report.band} — probability indicator"
        val bandColor = when (report.band) {
            "High" -> red
            "Medium" -> orange
            else -> accent
        }
        scoreView.setTextColor(bandColor)
        gauge.progress = report.score
        gauge.progressDrawable?.setTint(bandColor)

        val disabled = disabledCategories()
        findingsBox.removeAllViews()
        for (cat in Category.values()) {
            val items = report.findings.filter { it.category == cat }
            val isOff = cat in disabled
            if (items.isEmpty() && !isOff) continue
            val points = items.sumOf { it.points }
            val worst = worstOf(items)
            val summary = when {
                isOff -> "off"
                else -> "${items.size} finding" +
                    (if (items.size == 1) "" else "s") +
                    if (points > 0) " · +$points" else ""
            }
            val defaultOpen = !isOff &&
                (worst == Severity.RED || worst == Severity.WARN)
            findingsBox.addView(collapsible(
                "cat_${cat.name}", cat.label,
                if (isOff) grey else severityColor(worst),
                summary, defaultOpen
            ) { body ->
                if (isOff) {
                    body.addView(label(
                        "This check is off (Settings below). It is " +
                            "skipped and adds no points.",
                        13f, muted
                    ))
                }
                for (finding in items) {
                    body.addView(label(
                        finding.title +
                            if (finding.points > 0)
                                "  (+${finding.points})" else "",
                        15f, textCol, bold = true
                    ).apply { setPadding(0, dp(10), 0, 0) })
                    body.addView(label(finding.detail, 13f, muted)
                        .apply { setPadding(0, dp(3), 0, 0) })
                    val pkg = finding.packageName
                    if (pkg != null) {
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                        row.addView(smallButton("Trust this app") {
                            setTrusted(pkg, true)
                            renderSettings()
                            runCheck()
                        })
                        if (finding.uninstallable) {
                            row.addView(smallButton("Uninstall") {
                                requestUninstall(pkg)
                            }.apply {
                                background = cardBg(red)
                            })
                        }
                        body.addView(row)
                    }
                }
            })
        }
    }

    /** Ask Android to uninstall a sideloaded app. Android shows its
     *  own confirmation; Sovereign cannot delete silently. */
    private fun requestUninstall(pkg: String) {
        try {
            val intent = Intent(
                Intent.ACTION_DELETE, Uri.parse("package:$pkg")
            ).putExtra(Intent.EXTRA_RETURN_RESULT, true)
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_UNINSTALL)
        } catch (e: Exception) {
            // Fall back to the app's system settings page.
            try {
                startActivity(Intent(
                    android.provider.Settings
                        .ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$pkg")
                ))
            } catch (e2: Exception) { /* nothing else to offer */ }
        }
    }

    @Deprecated("framework Activity result")
    override fun onActivityResult(
        requestCode: Int, resultCode: Int, data: Intent?
    ) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_UNINSTALL) {
            // Rescan either way: gone, cancelled, or failed.
            renderSettings()
            runCheck()
        }
    }

    // ---------- Settings ----------
    private fun renderSettings() {
        settingsBox.removeAllViews()
        settingsBox.addView(collapsible(
            "settings", "Settings", null, "", false
        ) { body ->
            body.addView(label(
                "Turn check categories on or off. Off categories are " +
                    "skipped and excluded from the score. Changes rescan " +
                    "automatically and are saved on this device.",
                13f, muted
            ).apply { setPadding(0, dp(4), 0, dp(8)) })
            val disabled = disabledCategories()
            for (cat in Category.values()) {
                if (cat == Category.UNKNOWN) continue
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(label(cat.label, 15f, textCol).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                })
                row.addView(Switch(this).apply {
                    isChecked = cat !in disabled
                    setOnCheckedChangeListener { _, checked ->
                        setCategoryEnabled(cat, checked)
                        runCheck()
                    }
                })
                body.addView(row)
            }

            body.addView(label(
                "Trusted apps", 16f, textCol, bold = true
            ).apply { setPadding(0, dp(16), 0, dp(4)) })
            val trusted = trustedPackages().sorted()
            if (trusted.isEmpty()) {
                body.addView(label(
                    "None. Use \"Trust this app\" on a finding to exclude " +
                        "an app you vouch for from scoring.",
                    13f, muted
                ))
            } else {
                for (pkg in trusted) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    row.addView(label(pkg, 13f, textCol).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    })
                    row.addView(smallButton("Un-trust") {
                        setTrusted(pkg, false)
                        renderSettings()
                        runCheck()
                    })
                    body.addView(row)
                }
            }
        })
    }

    // ---------- Tower tracking ----------
    private val towerPoll = object : Runnable {
        override fun run() {
            if (!trackingOn()) return
            pollTowerOnce()
            handler.postDelayed(this, 10_000)
        }
    }

    private fun hasTowerPermissions(): Boolean =
        checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun pollTowerOnce() {
        if (!hasTowerPermissions()) {
            towerStatus = "Couldn't read tower: phone-state/location " +
                "permission not granted. Score unaffected."
            renderTower()
            return
        }
        executor.execute {
            try {
                val snap = TowerTracker.snapshot(applicationContext)
                val appended = TowerTracker.appendIfChanged(
                    applicationContext, snap
                )
                val cell = StingrayWatch.snapshot(applicationContext)
                StingrayWatch.recordPoll(applicationContext, cell)
                val sting = StingrayWatch.evaluate(applicationContext, cell)
                runOnUiThread {
                    towerStatus = "Tracking… current: ${snap.operator} " +
                        "${snap.networkType}, cell ${snap.cellId}, " +
                        "${snap.signalDbm} dBm" +
                        if (snap.roaming) ", ROAMING" else ""
                    lastCell = cell
                    lastStingray = sting
                    renderStingray()
                    maybeAlertHigh(sting)
                    if (appended) renderTower() else updateTowerStatus()
                }
            } catch (e: SecurityException) {
                runOnUiThread {
                    towerStatus = "Couldn't read tower: permission " +
                        "denied by Android. Score unaffected."
                    renderTower()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    towerStatus = "Couldn't read tower: " +
                        "${e.javaClass.simpleName}. Score unaffected."
                    renderTower()
                }
            }
        }
    }

    private var towerStatusView: TextView? = null
    private fun updateTowerStatus() {
        towerStatusView?.text = towerStatus
    }

    private fun startTracking() {
        if (!hasTowerPermissions()) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ),
                REQ_TOWER
            )
            return
        }
        prefs.edit().putBoolean("tower_tracking", true).apply()
        handler.removeCallbacks(towerPoll)
        handler.post(towerPoll)
        renderTower()
    }

    private fun stopTracking() {
        prefs.edit().putBoolean("tower_tracking", false).apply()
        handler.removeCallbacks(towerPoll)
        towerStatus = "Tracking off."
        renderStingray()
        renderTower()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY) { renderStingray(); return }
        if (requestCode != REQ_TOWER) return
        if (hasTowerPermissions()) {
            startTracking()
        } else {
            prefs.edit().putBoolean("tower_tracking", false).apply()
            towerStatus = "Couldn't read tower: permission denied. " +
                "Tracking stays off; score unaffected. You can grant " +
                "Phone + Location in system Settings if you change " +
                "your mind."
            renderTower()
        }
    }

    // ---------- Stingray watch ----------
    private fun renderStingray() {
        stingrayBox.removeAllViews()
        val result = lastStingray
        val cell = lastCell
        val active = trackingOn() && result != null && cell != null
        val summary = if (active) "${result!!.score}% · ${result.band}" else "—"
        val dot = when {
            !active -> grey
            result!!.band == "High" -> red
            result.band == "Medium" -> orange
            else -> accent
        }
        stingrayBox.addView(collapsible(
            "stingray", "Stingray watch", dot, summary,
            active && result!!.band != "Low"
        ) { body ->
            body.addView(label(StingrayWatch.HONESTY_TEXT, 13f, muted)
                .apply { setPadding(0, dp(4), 0, dp(6)) })
            if (!active) {
                body.addView(label(
                    "Score: — (not 0). Stingray watch runs off tower " +
                        "tracking: turn tracking on in the Tower tracking " +
                        "card below and grant Phone + Location when asked. " +
                        "It polls every 10 seconds while Sovereign is open " +
                        "and builds a baseline of your normal cells.",
                    13f, textCol
                ))
            } else {
                val r = result!!
                val c = cell!!
                body.addView(label(
                    "${r.score}% — ${r.band} (separate from compromise score)",
                    20f, dot, bold = true
                ).apply { setPadding(0, dp(4), 0, dp(4)) })
                val bar = ProgressBar(
                    this, null, android.R.attr.progressBarStyleHorizontal
                ).apply {
                    max = 100; progress = r.score
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(12)
                    )
                    progressDrawable?.setTint(dot)
                }
                body.addView(bar)
                body.addView(label("Current cell: ${c.summary()}", 13f, textCol)
                    .apply { setPadding(0, dp(8), 0, 0) })
                if (c.neighbours.isNotEmpty()) {
                    body.addView(label(
                        "Neighbours: " + c.neighbours.joinToString("; ") {
                            "cell ${it.id} PCI ${it.pci ?: "—"} ${it.dbm ?: "—"} dBm"
                        }, 12f, muted
                    ).apply { setPadding(0, dp(4), 0, 0) })
                }
                body.addView(label(
                    "Baseline: ${r.baselineKnown} known cell(s), " +
                        "${r.baselineSeen} seen" +
                        if (r.learning) " — still learning (5+ known needed " +
                            "before unknown cells score)" else "",
                    13f, muted
                ).apply { setPadding(0, dp(6), 0, 0) })
                for (f in r.findings) {
                    body.addView(label(
                        f.title + if (f.points > 0) "  (+${f.points})" else "",
                        15f, textCol, bold = true
                    ).apply { setPadding(0, dp(10), 0, 0) })
                    body.addView(label(f.detail, 13f, muted)
                        .apply { setPadding(0, dp(3), 0, 0) })
                }
            }

            // Alert toggle
            val alertRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(14), 0, dp(4))
            }
            alertRow.addView(label("Alert me on High", 15f, textCol).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            alertRow.addView(Switch(this).apply {
                isChecked = prefs.getBoolean("stingray_alert", false)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean("stingray_alert", checked).apply()
                    if (checked && Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(
                            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                            REQ_NOTIFY
                        )
                    }
                }
            })
            body.addView(alertRow)
            body.addView(label(
                "Local notification if Stingray watch hits High while " +
                    "tracking (max once per 30 min). Notification permission " +
                    "asked only when you turn this on.",
                12f, muted
            ))

            // Baseline management
            val baseline = StingrayWatch.loadBaseline(applicationContext)
                .values.sortedWith(
                    compareByDescending<StingrayWatch.BaselineEntry> { it.known }
                        .thenByDescending { it.lastSeen }
                )
            body.addView(label(
                "Known / seen cells", 16f, textCol, bold = true
            ).apply { setPadding(0, dp(16), 0, dp(4)) })
            if (baseline.isEmpty()) {
                body.addView(label(
                    "None yet — baseline builds while tower tracking is on.",
                    13f, muted
                ))
            } else {
                for (e in baseline.take(20)) {
                    body.addView(label(
                        "${e.key} · ${e.operatorName} · " +
                            if (e.known) "KNOWN" else "seen" +
                            " · ${e.days.size} day(s), ${e.pollCount} polls" +
                            " · signal ${e.minDbm ?: "—"}…${e.maxDbm ?: "—"} dBm" +
                            if (e.trusted) " · trusted" else "",
                        12f, textCol
                    ).apply { setPadding(0, dp(8), 0, 0) })
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    row.addView(smallButton(
                        if (e.trusted) "Un-trust cell" else "Trust cell"
                    ) {
                        StingrayWatch.setCellTrusted(
                            applicationContext, e.key, !e.trusted
                        )
                        lastCell?.let {
                            lastStingray = StingrayWatch.evaluate(
                                applicationContext, it
                            )
                        }
                        renderStingray()
                    })
                    row.addView(smallButton("Forget cell") {
                        StingrayWatch.forgetCell(applicationContext, e.key)
                        renderStingray()
                    })
                    body.addView(row)
                }
                if (baseline.size > 20) {
                    body.addView(label(
                        "…and ${baseline.size - 20} more cells in baseline.",
                        12f, muted
                    ).apply { setPadding(0, dp(6), 0, 0) })
                }
                body.addView(smallButton("Clear baseline") {
                    StingrayWatch.clearBaseline(applicationContext)
                    renderStingray()
                })
            }
            body.addView(label(
                "Full tower log is in the Tower tracking card below.",
                12f, muted
            ).apply { setPadding(0, dp(10), 0, 0) })
        })
    }

    private fun maybeAlertHigh(result: StingrayWatch.Result) {
        if (result.band != "High") return
        if (!prefs.getBoolean("stingray_alert", false)) return
        val now = System.currentTimeMillis()
        val last = prefs.getLong("stingray_last_alert", 0L)
        if (now - last < 30 * 60_000L) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    "stingray", "Stingray watch alerts",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
            val notif = Notification.Builder(this, "stingray")
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Sovereign: Stingray watch HIGH (${result.score}%)")
                .setContentText(
                    "Fake-base-station tip-offs detected. Open Sovereign " +
                        "to see which rules triggered. Indicator, not proof."
                )
                .setAutoCancel(true)
                .build()
            nm.notify(1001, notif)
            prefs.edit().putLong("stingray_last_alert", now).apply()
        } catch (e: Exception) { /* alert is best-effort */ }
    }

    private fun renderTower() {
        towerBox.removeAllViews()
        val entries = TowerTracker.readLog(applicationContext)
        val summary = when {
            trackingOn() -> "on · ${entries.size} entries"
            entries.isNotEmpty() -> "${entries.size} entries"
            else -> "off"
        }
        towerBox.addView(collapsible(
            "tower", "Tower tracking",
            if (trackingOn()) accent else grey,
            summary, trackingOn()
        ) { body ->
            body.addView(label(TowerTracker.HONESTY_TEXT, 13f, muted)
                .apply { setPadding(0, dp(4), 0, dp(6)) })
            body.addView(label(
                "Needs Phone + precise Location permission, asked only " +
                    "when you turn tracking on — Android requires them " +
                    "to read serving-cell info. The log never leaves " +
                    "this device unless you share it.",
                13f, muted
            ))
            val status = label(
                towerStatus.ifEmpty {
                    if (trackingOn()) "Tracking…" else "Tracking off."
                },
                13f, textCol
            ).apply { setPadding(0, dp(8), 0, 0) }
            towerStatusView = status
            body.addView(status)

            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            buttons.addView(smallButton(
                if (trackingOn()) "Stop tracking" else "Start tracking"
            ) {
                if (trackingOn()) stopTracking() else startTracking()
            })
            if (entries.isNotEmpty()) {
                buttons.addView(smallButton("Share log") { shareLog() })
                buttons.addView(smallButton("Clear log") {
                    TowerTracker.clearLog(applicationContext)
                    renderTower()
                })
            }
            body.addView(buttons)

            if (entries.isEmpty()) {
                body.addView(label(
                    "No tower entries yet.", 13f, muted
                ).apply { setPadding(0, dp(10), 0, 0) })
            } else {
                body.addView(label(
                    "Latest entries (newest first):",
                    13f, textCol, bold = true
                ).apply { setPadding(0, dp(12), 0, dp(4)) })
                for (line in entries.takeLast(30).reversed()) {
                    body.addView(label(line, 12f, muted)
                        .apply { setPadding(0, dp(2), 0, 0) })
                }
                if (entries.size > 30) {
                    body.addView(label(
                        "…and ${entries.size - 30} earlier entries " +
                            "(Share log for the full file).",
                        12f, muted
                    ).apply { setPadding(0, dp(6), 0, 0) })
                }
            }
        })
    }

    private fun shareLog() {
        val entries = TowerTracker.readLog(applicationContext)
        if (entries.isEmpty()) return
        val text = "Sovereign tower log\n" +
            TowerTracker.HONESTY_TEXT + "\n\n" +
            entries.joinToString("\n")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Sovereign tower log")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "Share tower log"))
    }

    override fun onResume() {
        super.onResume()
        if (trackingOn()) {
            handler.removeCallbacks(towerPoll)
            handler.post(towerPoll)
        }
    }

    override fun onPause() {
        handler.removeCallbacks(towerPoll)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(towerPoll)
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val REQ_TOWER = 42
        private const val REQ_NOTIFY = 43
        private const val REQ_UNINSTALL = 44
    }
}
