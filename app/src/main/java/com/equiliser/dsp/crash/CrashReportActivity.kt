package com.equiliser.dsp.crash

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.equiliser.dsp.MainActivity
import java.io.File

/**
 * Dependency-free crash recovery activity running in the isolated `:crash` process.
 * Uses pure Android Views without AppCompat, Compose, or custom XML themes so it
 * can always render and allow copying the stack trace.
 */
class CrashReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val internalCrashFile = File(filesDir, CrashReporter.CRASH_FILE_NAME)
        val reportText = intent?.getStringExtra(CrashReporter.EXTRA_CRASH_REPORT)
            ?.takeIf { it.isNotBlank() }
            ?: runCatching {
                internalCrashFile.takeIf { it.exists() }?.readText(Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "No crash details captured."

        val savedPath = intent?.getStringExtra(CrashReporter.EXTRA_CRASH_FILE_PATH)
            ?.takeIf { it.isNotBlank() }
            ?: internalCrashFile.absolutePath

        val sidePad = dp(16)
        val topBase = dp(20)
        val bottomBase = dp(16)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1017"))
            setPadding(sidePad, topBase, sidePad, bottomBase)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        root.setOnApplyWindowInsetsListener { view, insets ->
            val (topInset, bottomInset) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                bars.top to bars.bottom
            } else {
                legacyTopBottomInsets(insets)
            }
            view.setPadding(sidePad, topBase + topInset, sidePad, bottomBase + bottomInset)
            insets
        }

        val titleView = TextView(this).apply {
            text = "Equiliser Pro Startup Error"
            setTextColor(Color.parseColor("#FF6B6B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        root.addView(titleView)

        val subtitleView = TextView(this).apply {
            text = "Saved log: $savedPath"
            setTextColor(Color.parseColor("#9BA7B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6), 0, dp(12))
        }
        root.addView(subtitleView)

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

        val copyButton = Button(this).apply {
            text = "Copy Crash Log"
            setTextColor(Color.BLACK)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00E5FF"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                runCatching {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Equiliser Crash Log", reportText))
                    Toast.makeText(this@CrashReportActivity, "Crash log copied", Toast.LENGTH_SHORT).show()
                }
            }
        }
        buttonRow.addView(copyButton)

        val restartButton = Button(this).apply {
            text = "Restart App"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E2633"))
                setStroke(dp(1), Color.parseColor("#3B475C"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
            setOnClickListener {
                runCatching {
                    val restartIntent = Intent(this@CrashReportActivity, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    }
                    startActivity(restartIntent)
                }
                finish()
            }
        }
        buttonRow.addView(restartButton)
        root.addView(buttonRow)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141923"))
                setStroke(dp(1), Color.parseColor("#2A3242"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val stackView = TextView(this).apply {
            text = reportText
            setTextColor(Color.parseColor("#E6EDF5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scrollView.addView(stackView)
        root.addView(scrollView)

        setContentView(root)
    }

    @Suppress("DEPRECATION")
    private fun legacyTopBottomInsets(insets: WindowInsets): Pair<Int, Int> {
        return insets.systemWindowInsetTop to insets.systemWindowInsetBottom
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
