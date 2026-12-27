package com.apkcloner.app

import android.content.Context
import android.graphics.Color
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class CloneProgressPanel(
    private val context: Context,
    private val scope: CoroutineScope,
    preferences: DashboardPreferences,
    private val onBackground: () -> Unit,
    private val onCancel: () -> Unit
) {
    private val ui = MatizUi(context, preferences)
    private val frame = ui.column().apply {
        setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(16))
    }
    private val phases = mutableMapOf<ClonePhase, PhaseRow>()
    private val icon = ImageView(context).apply {
        setImageResource(R.drawable.dashboard_brand)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5))
        background = ui.panel(10, color = MATIZ_SOFT)
    }
    private val name = ui.text("", 16, bold = true)
    private val pkg = ui.text("", 12, secondary = true)
    private val percent = ui.text("", 13, bold = true).apply { setTextColor(ui.accent) }
    private val detail = ui.text("", 12, secondary = true)
    private val metadata = ui.text("", 12, secondary = true)
    private val bar = LinearProgressIndicator(context).apply {
        max = 100
        trackThickness = ui.dp(5)
        trackCornerRadius = ui.dp(2)
        setIndicatorColor(ui.accent)
        trackColor = MATIZ_SOFT
    }
    private lateinit var cancelButton: View
    private lateinit var dialog: AlertDialog
    private var artwork: Job? = null
    private var iconPackage: String? = null

    fun show() {
        buildHeader()
        buildAppProgress()
        buildTimeline()
        buildFooter()
        val container = ScrollView(context).apply {
            clipToPadding = false
            isFillViewport = false
            addView(frame)
        }
        dialog = matizDialog(context).setView(container).setCancelable(false).create()
        dialog.setOnDismissListener { artwork?.cancel() }
        dialog.show()
    }

    fun dismiss() {
        if (::dialog.isInitialized) dialog.dismiss()
    }

    fun update(label: String, status: String, progress: CloneProgress?) {
        name.text = label
        if (progress == null) {
            detail.text = status
            cancelButton.isEnabled = false
            cancelButton.alpha = .5f
            return
        }
        val stageProgress = progress.percent
        percent.text = context.getString(R.string.clone_progress_percent, stageProgress)
        bar.setProgressCompat(stageProgress, true)
        detail.text = if (progress.cancelling) "Cancelando al terminar la etapa…" else progress.stage
        cancelButton.isEnabled = !progress.cancelling && progress.phase != ClonePhase.SAVE
        cancelButton.alpha = if (cancelButton.isEnabled) 1f else .5f
        pkg.text = progress.packageName
        metadata.text = listOfNotNull(
            progress.version.takeIf(String::isNotBlank)?.let { "v$it" },
            progress.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) },
            progress.minSdk.takeIf { it > 0 }?.let(::androidVersion)
        ).joinToString(" · ")
        metadata.visibility = if (metadata.text.isBlank()) View.GONE else View.VISIBLE
        if (iconPackage != progress.packageName) {
            iconPackage = progress.packageName
            artwork?.cancel()
            artwork = scope.launch {
                AppIcons.load(context.applicationContext, progress.packageName)?.let(icon::setImageDrawable)
            }
        }
        phases.forEach { (phase, row) ->
            val skipped = phase == ClonePhase.ADAPT && !progress.adaptCode
            val done = phase < progress.phase && !skipped
            val current = phase == progress.phase
            row.icon.removeAllViews()
            row.icon.addView(ui.icon(
                when { done -> Glyph.CHECK; current -> Glyph.REFRESH; else -> Glyph.CLOCK },
                17, if (done || current) ui.accent else MATIZ_MUTED
            ))
            row.status.text = when {
                skipped -> "Omitida"
                current -> "En curso"
                done -> progress.phaseTimes[phase]?.let {
                    context.getString(R.string.clone_progress_duration, it / 1000.0)
                } ?: "Lista"
                else -> "Pendiente"
            }
            row.root.setBackgroundColor(if (current) ui.activeSurface else Color.TRANSPARENT)
        }
    }

    private fun buildHeader() {
        frame.addView(ui.row().apply {
            addView(ui.text("Clonando app", 20, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.iconButton(Glyph.CLOSE, "Continuar en segundo plano", onBackground))
        })
    }

    private fun buildAppProgress() {
        frame.addView(ui.row().apply {
            addView(icon, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))
            addView(ui.column().apply {
                addView(name)
                addView(pkg)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(10) })
        }, spaced())
        frame.addView(ui.row().apply {
            addView(detail, LinearLayout.LayoutParams(0, -2, 1f))
            addView(percent)
        }, spaced(14))
        frame.addView(bar, spaced())
    }

    private fun buildTimeline() {
        frame.addView(ui.column().apply {
            ClonePhase.entries.forEach { phase ->
                val symbol = ui.row().apply { gravity = Gravity.CENTER }
                val status = ui.text("", 10, secondary = true)
                val row = ui.row().apply {
                    minimumHeight = ui.dp(38)
                    setPadding(ui.dp(4), ui.dp(5), ui.dp(4), ui.dp(5))
                    addView(symbol, LinearLayout.LayoutParams(ui.dp(23), -2))
                    addView(ui.text(phase.title, 13), LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginStart = ui.dp(6)
                        marginEnd = ui.dp(6)
                    })
                    addView(status)
                }
                phases[phase] = PhaseRow(row, symbol, status)
                addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }, spaced())
    }

    private fun buildFooter() {
        frame.addView(metadata, spaced())
        frame.addView(ui.row().apply {
            addView(ui.button("En segundo plano", Glyph.COPY, active = true, action = onBackground),
                LinearLayout.LayoutParams(0, -2, 1.35f))
            cancelButton = ui.button("Cancelar", Glyph.CLOSE, action = onCancel)
            addView(cancelButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(6) })
        }, spaced())
    }

    private fun spaced(top: Int = 8) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = ui.dp(top)
    }

    private fun androidVersion(api: Int): String = when (api) {
        0 -> "—"
        26, 27 -> "Android 8+"
        28 -> "Android 9+"
        29 -> "Android 10+"
        30 -> "Android 11+"
        31, 32 -> "Android 12+"
        33 -> "Android 13+"
        34 -> "Android 14+"
        35 -> "Android 15+"
        36 -> "Android 16+"
        else -> "API $api+"
    }

    private data class PhaseRow(val root: LinearLayout, val icon: LinearLayout, val status: TextView)
}
