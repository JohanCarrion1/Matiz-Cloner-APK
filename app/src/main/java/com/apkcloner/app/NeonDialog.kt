package com.apkcloner.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal fun neonDialog(context: Context, title: CharSequence? = null): MaterialAlertDialogBuilder {
    val ui = NeonUi(context, DashboardPreferences(context))
    return MaterialAlertDialogBuilder(context)
        .setBackground(NeonWindowFrame(ui.accent, ui.dp(24).toFloat(), ui.dp(1).toFloat()))
        .setBackgroundInsetStart(ui.dp(12))
        .setBackgroundInsetEnd(ui.dp(12))
        .setBackgroundInsetTop(ui.dp(12))
        .setBackgroundInsetBottom(ui.dp(12))
        .apply { title?.let { setTitle(it) } }
}

internal class NeonWindowFrame(
    private val accent: Int,
    private val corner: Float,
    private val unit: Float
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val frame = RectF()
    private var background: Shader? = null
    private var highlight: Shader? = null

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.isEmpty) return
        frame.set(bounds)
        frame.inset(unit * 4, unit * 4)
        background = LinearGradient(frame.left, frame.top, frame.right, frame.bottom,
            intArrayOf(0xff0a2444.toInt(), 0xff030b18.toInt(), 0xff071a31.toInt()),
            floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
        highlight = RadialGradient(frame.left + frame.width() * .56f, frame.top,
            (frame.width() * .4f).coerceAtLeast(1f),
            intArrayOf(ColorUtils.setAlphaComponent(accent, 110), ColorUtils.setAlphaComponent(accent, 24), 0x0029aaff),
            floatArrayOf(0f, .36f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        paint.style = Paint.Style.FILL
        paint.color = 0xffffffff.toInt()
        paint.shader = background
        canvas.drawRoundRect(frame, corner, corner, paint)
        paint.shader = highlight
        canvas.drawRoundRect(frame, corner, corner, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        for (width in 6 downTo 2 step 2) {
            paint.strokeWidth = unit * width
            paint.color = ColorUtils.setAlphaComponent(accent, 20 + (6 - width) * 10)
            canvas.drawRoundRect(frame, corner, corner, paint)
        }
        paint.strokeWidth = unit * 1.1f
        paint.color = accent
        canvas.drawRoundRect(frame, corner, corner, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Suppress("DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
