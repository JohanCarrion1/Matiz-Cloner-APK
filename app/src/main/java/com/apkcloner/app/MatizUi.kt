package com.apkcloner.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

internal const val MATIZ_BACKGROUND = 0xff1b1511.toInt()
internal const val MATIZ_SURFACE = 0xff28201a.toInt()
internal const val MATIZ_SOFT = 0xff362a21.toInt()
internal const val MATIZ_OUTLINE = 0xff503c2f.toInt()
internal const val MATIZ_INK = 0xfff7eee3.toInt()
internal const val MATIZ_MUTED = 0xffc8b6a5.toInt()

internal enum class Glyph {
    APPS, COPY, DOWNLOAD, UPLOAD, SETTINGS, SEARCH, BELL, MORE, ADD, TOOLS, LIST,
    BOX, DISK, CLOCK, CHECK, PLAY, PAUSE, WARNING, BROOM, REFRESH, SHARE, TRASH,
    STAR, FILTER, SORT, CHEVRON, BACK, INFO, SHIELD, KEY, LOCK, PERSON, GLOBE, PAINT,
    ACCESS, EXIT, FOLDER, ANDROID, SLIDERS, MIC, CLOUD, CLOSE
}

internal class MatizUi(private val context: Context, preferences: DashboardPreferences) {
    val accent = when (preferences.colors) {
        "Arena" -> 0xffeccc9e.toInt()
        "Arcilla" -> 0xffeca27f.toInt()
        else -> 0xffe6ad79.toInt()
    }
    val onAccent = 0xff28180e.toInt()
    val activeSurface = 0xff4a3425.toInt()
    private val scale = if (preferences.largeText) 1.13f else 1f
    private val muted = if (preferences.highContrast) Color.WHITE else MATIZ_MUTED

    fun dp(size: Int) = (size * context.resources.displayMetrics.density + .5f).toInt()

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    fun text(value: CharSequence, size: Int, bold: Boolean = false, secondary: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size * scale
            includeFontPadding = false
            setTextColor(if (secondary) muted else MATIZ_INK)
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }

    fun icon(glyph: Glyph, size: Int, tint: Int = MATIZ_MUTED): View =
        GlyphView(context, glyph, tint).apply { layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)) }

    fun panel(radius: Int = 12, active: Boolean = false, alert: Boolean = false,
              color: Int = MATIZ_SURFACE) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(when {
            alert -> 0xff38221c.toInt()
            active -> accent
            else -> color
        })
    }

    fun divider() = View(context).apply {
        setBackgroundColor(MATIZ_OUTLINE)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
    }

    fun click(view: View, action: () -> Unit) {
        view.isFocusable = true
        view.foreground = RippleDrawable(ColorStateList.valueOf(0x26f5d7b8), null, null)
        view.setOnClickListener { action() }
    }

    fun button(label: String, glyph: Glyph, active: Boolean = false, vertical: Boolean = false,
               available: Boolean = true, alert: Boolean = false, action: () -> Unit): LinearLayout =
        (if (vertical) column() else row()).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(if (vertical) 48 else 36)
            setPadding(dp(if (vertical) 3 else 8), dp(4), dp(if (vertical) 3 else 8), dp(4))
            background = panel(if (vertical) 13 else 16, active, alert)
            val iconSize = if (vertical) 23 else 17
            addView(icon(glyph, iconSize, if (active) onAccent else if (alert) 0xffffac9a.toInt() else MATIZ_MUTED).apply {
                val params = layoutParams as LinearLayout.LayoutParams
                if (label.isNotBlank()) {
                    if (vertical) params.bottomMargin = dp(4) else params.marginEnd = dp(5)
                }
                layoutParams = params
            })
            if (label.isNotBlank()) addView(text(label, 12, active || vertical).apply {
                gravity = Gravity.CENTER
                if (active) setTextColor(onAccent)
                maxLines = if (vertical) 2 else 1
                ellipsize = TextUtils.TruncateAt.END
            })
            isEnabled = available
            alpha = if (available) 1f else .55f
            if (available) click(this, action)
        }

    fun iconButton(glyph: Glyph, description: String, action: () -> Unit) = row().apply {
        gravity = Gravity.CENTER
        contentDescription = description
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(48))
        addView(icon(glyph, 21))
        click(this, action)
    }
}

private class GlyphView(context: Context, private val glyph: Glyph, color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24 * size) / 2, (height - 24 * size) / 2)
        canvas.scale(size, size)
        fun line(vararg points: Float) {
            path.reset()
            path.moveTo(points[0], points[1])
            for (index in 2 until points.size step 2) path.lineTo(points[index], points[index + 1])
            canvas.drawPath(path, paint)
        }
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float = 2f) =
            canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint)
        fun circle(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, paint)
        fun arc(x: Float, y: Float, w: Float, h: Float, start: Float, sweep: Float) =
            canvas.drawArc(x, y, x + w, y + h, start, sweep, false, paint)
        when (glyph) {
            Glyph.APPS -> { box(3f, 3f, 7f, 7f, 1f); box(14f, 3f, 7f, 7f, 1f); box(3f, 14f, 7f, 7f, 1f); box(14f, 14f, 7f, 7f, 1f) }
            Glyph.COPY -> { box(3f, 8f, 13f, 13f, 2.5f); line(8f, 5f, 8f, 3f, 19f, 3f, 21f, 5f, 21f, 16f, 19f, 16f) }
            Glyph.DOWNLOAD, Glyph.UPLOAD -> {
                line(3f, 15f, 3f, 21f, 21f, 21f, 21f, 15f)
                line(12f, 3f, 12f, 16f)
                if (glyph == Glyph.DOWNLOAD) line(7f, 11f, 12f, 16f, 17f, 11f)
                else line(7f, 8f, 12f, 3f, 17f, 8f)
            }
            Glyph.SEARCH -> { circle(10f, 10f, 6.5f); line(15f, 15f, 22f, 22f) }
            Glyph.BELL -> { arc(5f, 4f, 14f, 12f, 180f, 180f); line(5f, 10f, 5f, 15f, 3f, 18f, 21f, 18f, 19f, 15f, 19f, 10f); arc(9f, 17f, 6f, 6f, 0f, 180f) }
            Glyph.MORE -> { circle(12f, 5f, .85f); circle(12f, 12f, .85f); circle(12f, 19f, .85f) }
            Glyph.ADD -> { box(3f, 3f, 18f, 18f, 3f); line(7f, 12f, 17f, 12f); line(12f, 7f, 12f, 17f) }
            Glyph.LIST, Glyph.SLIDERS -> {
                for (y in listOf(5f, 12f, 19f)) line(3f, y, 21f, y)
                if (glyph == Glyph.SLIDERS) { circle(7f, 5f, 2f); circle(16f, 12f, 2f); circle(10f, 19f, 2f) }
            }
            Glyph.BOX -> { line(12f, 2f, 21f, 7f, 21f, 17f, 12f, 22f, 3f, 17f, 3f, 7f, 12f, 2f); line(3f, 7f, 12f, 12f, 21f, 7f); line(12f, 12f, 12f, 22f) }
            Glyph.DISK -> { canvas.drawOval(4f, 2f, 20f, 8f, paint); line(4f, 5f, 4f, 19f); line(20f, 5f, 20f, 19f); for (y in listOf(9f, 14f, 16f)) arc(4f, y, 16f, 6f, 0f, 180f) }
            Glyph.CLOCK -> { circle(12f, 12f, 9f); line(12f, 6f, 12f, 12f, 16f, 15f) }
            Glyph.CHECK -> line(4f, 12f, 9f, 17f, 20f, 6f)
            Glyph.PLAY -> line(7f, 3f, 21f, 12f, 7f, 21f, 7f, 3f)
            Glyph.PAUSE -> { circle(12f, 12f, 9f); line(9f, 8f, 9f, 16f); line(15f, 8f, 15f, 16f) }
            Glyph.WARNING -> { line(12f, 3f, 22f, 21f, 2f, 21f, 12f, 3f); line(12f, 8f, 12f, 14f); circle(12f, 17.5f, .4f) }
            Glyph.REFRESH -> { arc(4f, 4f, 16f, 16f, 195f, 140f); arc(4f, 4f, 16f, 16f, 15f, 140f); line(20f, 4f, 20f, 9f, 15f, 9f); line(4f, 20f, 4f, 15f, 9f, 15f) }
            Glyph.SHARE -> { circle(5f, 12f, 2.5f); circle(18f, 5f, 2.5f); circle(18f, 19f, 2.5f); line(7f, 11f, 15.5f, 6f); line(7f, 13f, 15.5f, 18f) }
            Glyph.TRASH -> { line(3f, 6f, 21f, 6f); line(9f, 6f, 9f, 3f, 15f, 3f, 15f, 6f); line(5f, 6f, 7f, 21f, 17f, 21f, 19f, 6f); line(10f, 10f, 10f, 17f); line(14f, 10f, 14f, 17f) }
            Glyph.STAR -> line(12f, 2f, 15f, 8f, 22f, 9f, 17f, 14f, 18f, 21f, 12f, 18f, 6f, 21f, 7f, 14f, 2f, 9f, 9f, 8f, 12f, 2f)
            Glyph.FILTER -> line(3f, 4f, 21f, 4f, 15f, 12f, 15f, 20f, 9f, 17f, 9f, 12f, 3f, 4f)
            Glyph.SORT -> { line(7f, 4f, 7f, 20f, 3f, 16f); line(7f, 20f, 11f, 16f); line(17f, 20f, 17f, 4f, 13f, 8f); line(17f, 4f, 21f, 8f) }
            Glyph.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            Glyph.CHEVRON -> line(9f, 5f, 16f, 12f, 9f, 19f)
            Glyph.BACK -> { line(13f, 5f, 6f, 12f, 13f, 19f); line(6f, 12f, 21f, 12f) }
            Glyph.INFO -> { circle(12f, 12f, 9f); circle(12f, 7f, .65f); line(12f, 11f, 12f, 17f) }
            Glyph.SHIELD -> { line(12f, 2f, 21f, 6f, 20f, 15f, 16f, 20f, 12f, 22f, 8f, 20f, 4f, 15f, 3f, 6f, 12f, 2f); line(8f, 12f, 11f, 15f, 16f, 9f) }
            Glyph.KEY -> { circle(8f, 15f, 5f); line(11.5f, 11.5f, 20f, 3f, 22f, 5f, 19f, 8f, 17f, 6f) }
            Glyph.LOCK -> { box(5f, 10f, 14f, 11f); arc(8f, 2f, 8f, 10f, 180f, 180f); line(8f, 7f, 8f, 10f); line(16f, 7f, 16f, 10f); line(12f, 14f, 12f, 17f) }
            Glyph.PERSON -> { circle(12f, 7f, 4f); arc(4f, 12f, 16f, 15f, 180f, 180f); line(4f, 19.5f, 20f, 19.5f) }
            Glyph.GLOBE -> { circle(12f, 12f, 9f); canvas.drawOval(8f, 3f, 16f, 21f, paint); line(3f, 12f, 21f, 12f) }
            Glyph.EXIT -> { line(10f, 4f, 4f, 4f, 4f, 20f, 10f, 20f); line(9f, 12f, 21f, 12f); line(16f, 7f, 21f, 12f, 16f, 17f) }
            Glyph.FOLDER -> { line(3f, 20f, 3f, 5f, 9f, 5f, 12f, 8f, 21f, 8f, 21f, 20f, 3f, 20f); line(7f, 11f, 17f, 11f) }
            Glyph.ANDROID -> { arc(5f, 4f, 14f, 12f, 180f, 180f); line(5f, 10f, 19f, 10f); box(5f, 12f, 14f, 8f); line(6f, 3f, 8f, 6f); line(18f, 3f, 16f, 6f); circle(9f, 8f, .4f); circle(15f, 8f, .4f) }
            Glyph.MIC -> { box(9f, 2f, 6f, 13f, 3f); arc(5f, 6f, 14f, 13f, 0f, 180f); line(12f, 19f, 12f, 22f) }
            Glyph.ACCESS -> { circle(12f, 4f, 2f); line(4f, 8f, 12f, 10f, 20f, 8f); line(12f, 10f, 12f, 15f, 7f, 21f); line(12f, 15f, 17f, 21f) }
            Glyph.CLOUD -> { arc(2f, 9f, 9f, 9f, 90f, 235f); arc(7f, 4f, 11f, 13f, 185f, 160f); arc(15f, 9f, 7f, 9f, 270f, 180f); line(6f, 18f, 18f, 18f); line(12f, 22f, 12f, 11f, 8f, 15f); line(12f, 11f, 16f, 15f) }
            Glyph.BROOM -> { line(13f, 12f, 19f, 3f, 21f, 4f, 16f, 14f); line(10f, 10f, 17f, 15f, 14f, 21f, 3f, 17f, 10f, 10f); line(8f, 15f, 6f, 18f) }
            Glyph.TOOLS, Glyph.PAINT -> { line(4f, 21f, 2f, 19f, 12f, 8f, 14f, 3f, 19f, 2f, 16f, 6f, 18f, 8f, 22f, 5f, 21f, 10f, 16f, 12f, 5f, 22f, 4f, 21f); if (glyph == Glyph.TOOLS) line(14f, 15f, 20f, 21f, 22f, 19f, 16f, 13f) }
            Glyph.SETTINGS -> {
                circle(12f, 12f, 4f)
                line(9f, 3f, 9f, 1.5f, 15f, 1.5f, 15f, 4f, 18f, 6f, 20f, 5f, 23f, 10f, 21f, 12f, 21f, 14f, 23f, 16f, 20f, 21f, 17f, 19f, 15f, 21f, 15f, 23f, 9f, 23f, 9f, 21f, 6f, 19f, 4f, 21f, 1f, 16f, 3f, 14f, 3f, 10f, 1f, 9f, 4f, 5f, 6f, 6f, 9f, 3f)
            }
        }
        canvas.restore()
    }
}
