package com.arlo.sovereign

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.app.Activity
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var scoreView: TextView
    private lateinit var bandView: TextView
    private lateinit var gauge: ProgressBar
    private lateinit var findingsBox: LinearLayout
    private lateinit var runButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val bg = Color.parseColor("#101418")
        val card = Color.parseColor("#1B222B")
        val text = Color.parseColor("#ECEFF1")
        val muted = Color.parseColor("#90A4AE")
        val accent = Color.parseColor("#26A69A")

        fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

        fun cardBg(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(color)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }

        root.addView(TextView(this).apply {
            this.text = "Sovereign"
            textSize = 30f
            setTextColor(text)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            this.text = "Phone interception tip-off check. Runs entirely " +
                "on this device — no data leaves your phone, no accounts, " +
                "no analytics, no network calls."
            textSize = 14f
            setTextColor(muted)
            setPadding(0, dp(4), 0, dp(16))
        })

        runButton = Button(this).apply {
            this.text = "Run check"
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
        scoreView = TextView(this).apply {
            this.text = "—%"
            textSize = 56f
            gravity = Gravity.CENTER
            setTextColor(text)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        bandView = TextView(this).apply {
            this.text = "Tap Run check"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(muted)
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
        scoreCard.addView(TextView(this).apply {
            this.text = "Probability indicator of compromise signs — " +
                "not proof of interception."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, dp(8), 0, 0)
        })
        root.addView(scoreCard)

        findingsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(findingsBox)

        val scoringCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(card)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        scoringCard.addView(TextView(this).apply {
            this.text = Checks.SCORING_TEXT
            textSize = 13f
            setTextColor(muted)
            setLineSpacing(0f, 1.25f)
        })
        root.addView(scoringCard)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })
    }

    private fun runCheck() {
        runButton.isEnabled = false
        runButton.text = "Checking…"
        bandView.text = "Running checks on-device…"
        executor.execute {
            val report = try {
                Checks.run(applicationContext)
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
            runOnUiThread { show(report) }
        }
    }

    private fun show(report: Report) {
        fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
        val card = Color.parseColor("#1B222B")
        val text = Color.parseColor("#ECEFF1")
        val muted = Color.parseColor("#90A4AE")

        runButton.isEnabled = true
        runButton.text = "Run check again"
        scoreView.text = "${report.score}%"
        bandView.text = "${report.band} — probability indicator"
        val bandColor = when (report.band) {
            "High" -> Color.parseColor("#E53935")
            "Medium" -> Color.parseColor("#FB8C00")
            else -> Color.parseColor("#26A69A")
        }
        scoreView.setTextColor(bandColor)
        gauge.progress = report.score
        gauge.progressDrawable?.setTint(bandColor)

        findingsBox.removeAllViews()
        val groups = listOf(
            Severity.RED to "🔴 Red flags",
            Severity.WARN to "🟠 Warnings",
            Severity.OK to "🟢 OK",
            Severity.UNKNOWN to "⚪ Couldn't read"
        )
        for ((severity, heading) in groups) {
            val items = report.findings.filter { it.severity == severity }
            if (items.isEmpty()) continue
            findingsBox.addView(TextView(this).apply {
                this.text = heading
                textSize = 18f
                setTextColor(text)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(0, dp(20), 0, dp(8))
            })
            for (finding in items) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(12).toFloat()
                        setColor(card)
                    }
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                }
                box.addView(TextView(this).apply {
                    this.text = finding.title +
                        if (finding.points > 0) "  (+${finding.points})" else ""
                    textSize = 15f
                    setTextColor(text)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                })
                box.addView(TextView(this).apply {
                    this.text = finding.detail
                    textSize = 13f
                    setTextColor(muted)
                    setLineSpacing(0f, 1.25f)
                    setPadding(0, dp(4), 0, 0)
                })
                findingsBox.addView(box)
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
