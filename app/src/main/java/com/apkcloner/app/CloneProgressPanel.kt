package com.apkcloner.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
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
    private val ui = NeonUi(context, preferences)
    private val frame = ui.column().apply {
        setPadding(ui.dp(11), ui.dp(9), ui.dp(11), ui.dp(10))
    }
    private val phases = mutableMapOf<ClonePhase, PhaseRow>()
    private val icon = ImageView(context).apply {
        setImageResource(R.drawable.dashboard_brand)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5))
        background = ui.panel(16)
    }
    private val ring = PhaseRing(context, ui.accent)
    private val name = ui.text("", 19, bold = true).apply { gravity = Gravity.CENTER }
    private val pkg = ui.text("", 11, secondary = true).apply { gravity = Gravity.CENTER }
    private val percent = ui.text("", 22, bold = true).apply { gravity = Gravity.CENTER }
    private val detail = ui.text("", 12, secondary = true)
    private val ratio = ui.text("", 11, secondary = true)
    private val bar = LinearProgressIndicator(context).apply {
        max = 100
        trackThickness = ui.dp(7)
        trackCornerRadius = ui.dp(3)
        setIndicatorColor(ui.accent)
        trackColor = 0xff173753.toInt()
    }
    private lateinit var version: TextView
    private lateinit var size: TextView
    private lateinit var minimum: TextView
    private lateinit var cancelButton: View
    private lateinit var dialog: AlertDialog
    private var artwork: Job? = null
    private var iconPackage: String? = null

    fun show() {
        buildHeader()
        buildHero()
        buildTimeline()
        buildFooter()
        val container = ScrollView(context).apply {
            clipToPadding = false
            isFillViewport = false
            addView(frame)
        }
        dialog = neonDialog(context).setView(container).setCancelable(false).create()
        dialog.setOnDismissListener { artwork?.cancel() }
        dialog.show()
        dialog.window?.setDimAmount(.23f)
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
        ratio.text = context.getString(R.string.clone_progress_ratio, stageProgress)
        ring.progress = stageProgress
        bar.setProgressCompat(stageProgress, true)
        detail.text = if (progress.cancelling) "Cancelando al terminar la etapa…" else progress.stage
        cancelButton.isEnabled = !progress.cancelling && progress.phase != ClonePhase.SAVE
        cancelButton.alpha = if (cancelButton.isEnabled) 1f else .5f
        pkg.text = if (progress.version.isBlank()) progress.packageName else "${progress.packageName}  ·  v${progress.version}"
        version.text = if (progress.version.isBlank()) "—" else "v${progress.version}"
        size.text = if (progress.size > 0) Formatter.formatShortFileSize(context, progress.size) else "—"
        minimum.text = androidVersion(progress.minSdk)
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
                17, when { done -> 0xff56e477.toInt(); current -> ui.accent; else -> NEON_MUTED }
            ))
            row.status.text = when {
                skipped -> "Omitida"
                current -> "En curso"
                done -> progress.phaseTimes[phase]?.let {
                    context.getString(R.string.clone_progress_duration, it / 1000.0)
                } ?: "Lista"
                else -> "Pendiente"
            }
            row.root.background = ui.panel(8, active = current)
        }
    }

    private fun buildHeader() {
        val header = FrameLayout(context)
        header.addView(NeonBackdrop(context, ui.accent), FrameLayout.LayoutParams(-1, -1))
        header.addView(ui.row().apply {
            setPadding(ui.dp(4), ui.dp(4), 0, ui.dp(6))
            addView(ImageView(context).apply { setImageResource(R.drawable.dashboard_brand) },
                LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)))
            addView(ui.column().apply {
                addView(ui.text("Clonando app", 20, bold = true))
                addView(ui.text("Creando una copia independiente", 11, secondary = true))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(6) })
            addView(ui.iconButton(Glyph.CLOSE, "Continuar en segundo plano", onBackground))
        }, FrameLayout.LayoutParams(-1, -2))
        frame.addView(header)
    }

    private fun buildHero() {
        frame.addView(ui.column().apply {
            background = ui.panel(18)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ui.dp(7), ui.dp(5), ui.dp(7), ui.dp(6))
            val circle = FrameLayout(context)
            circle.addView(ring, FrameLayout.LayoutParams(-1, -1))
            circle.addView(icon, FrameLayout.LayoutParams(ui.dp(73), ui.dp(73), Gravity.CENTER))
            addView(circle, LinearLayout.LayoutParams(ui.dp(126), ui.dp(126)))
            addView(name, LinearLayout.LayoutParams(-1, -2))
            addView(pkg, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) })
            addView(percent, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(5) })
            addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(7) })
            addView(ui.row().apply {
                addView(detail, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ratio)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(5) })
        })
    }

    private fun buildTimeline() {
        frame.addView(ui.column().apply {
            background = ui.panel(14)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(5))
            ClonePhase.entries.forEach { phase ->
                val symbol = ui.row().apply { gravity = Gravity.CENTER }
                val status = ui.text("", 10, secondary = true)
                val row = ui.row().apply {
                    minimumHeight = ui.dp(35)
                    setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
                    addView(symbol, LinearLayout.LayoutParams(ui.dp(23), -2))
                    addView(ui.column().apply {
                        addView(ui.text(phase.title, 12, bold = true))
                        addView(ui.text(phase.detail, 10, secondary = true))
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(4) })
                    addView(status)
                }
                phases[phase] = PhaseRow(row, symbol, status)
                addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }, spaced())
    }

    private fun buildFooter() {
        frame.addView(ui.row().apply {
            version = metric(this, Glyph.SETTINGS, "Versión")
            size = metric(this, Glyph.BOX, "Tamaño")
            minimum = metric(this, Glyph.ANDROID, "Android mín.")
            metric(this, Glyph.LOCK, "Entorno").text = "Aislado"
        }, spaced())
        frame.addView(ui.row().apply {
            addView(ui.button("En segundo plano", Glyph.COPY, active = true, action = onBackground),
                LinearLayout.LayoutParams(0, -2, 1.35f))
            cancelButton = ui.button("Cancelar", Glyph.CLOSE, action = onCancel)
            addView(cancelButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(6) })
        }, spaced())
    }

    private fun metric(row: LinearLayout, glyph: Glyph, title: String): TextView {
        val value = ui.text("—", 11, bold = true).apply { gravity = Gravity.CENTER }
        row.addView(ui.column().apply {
            gravity = Gravity.CENTER
            this.background = ui.panel(8)
            setPadding(ui.dp(2), ui.dp(5), ui.dp(2), ui.dp(5))
            addView(ui.icon(glyph, 17, ui.accent))
            addView(value)
            addView(ui.text(title, 9, secondary = true))
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = ui.dp(3); marginEnd = ui.dp(3) })
        return value
    }

    private fun spaced() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) }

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

private class PhaseRing(context: Context, private val accent: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bounds = RectF()
    var progress = 0
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        bounds.set(d * 9, d * 9, width - d * 9, height - d * 9)
        paint.strokeWidth = d * 2
        paint.color = 0xff164e80.toInt()
        canvas.drawOval(bounds, paint)
        paint.strokeWidth = d * 4
        for (step in 0 until 36) {
            paint.color = if (step < progress * 36 / 100) accent else 0xff194575.toInt()
            canvas.drawArc(bounds, -90f + 10f * step, 7f, false, paint)
        }
        paint.strokeWidth = d * 9
        paint.color = 0x2835ceff
        canvas.drawArc(bounds, -90f, progress * 3.6f, false, paint)
        paint.strokeWidth = d * 4
        paint.color = accent
        canvas.drawArc(bounds, -90f, progress * 3.6f, false, paint)
    }
}
