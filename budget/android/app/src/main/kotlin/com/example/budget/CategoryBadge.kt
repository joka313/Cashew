package com.budget.tracker_app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils

/** Draws a category the way Cashew does: its own icon or emoji on a soft circle of its colour. */
object CategoryBadge {
    fun draw(context: Context, categoryName: String, sizeDp: Int, selected: Boolean = false): Bitmap {
        val size = px(context, sizeDp)
        val look = CashewNativeStore.getCategoryLook(context, categoryName)
        val base = look?.color ?: ContextCompat.getColor(context, R.color.cashew_notif_chip_selected_bg)
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.color = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(base, if (night) Color.BLACK else Color.WHITE, 0.55f),
            255
        )
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)

        val icon = if (look?.emoji == null) loadIcon(context, look?.iconName) else null
        if (icon != null) {
            val inset = size * 0.2f
            canvas.drawBitmap(icon, null, RectF(inset, inset, size - inset, size - inset), paint)
        } else {
            val text = look?.emoji ?: categoryName.trim().take(1).uppercase()
            paint.color = if (night) Color.WHITE else Color.BLACK
            paint.textSize = size * 0.5f
            paint.textAlign = Paint.Align.CENTER
            val bounds = Rect()
            paint.getTextBounds(text, 0, text.length, bounds)
            canvas.drawText(text, size / 2f, size / 2f - bounds.exactCenterY(), paint)
        }
        if (selected) drawRing(context, canvas, size)
        return bitmap
    }

    /** The same circle in grey, for choices that are not a category. */
    fun drawSymbol(context: Context, @DrawableRes symbol: Int, sizeDp: Int, selected: Boolean = false): Bitmap {
        val size = px(context, sizeDp)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = ContextCompat.getColor(context, R.color.cashew_notif_well)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        ContextCompat.getDrawable(context, symbol)?.run {
            val inset = size / 4
            setBounds(inset, inset, size - inset, size - inset)
            draw(canvas)
        }
        if (selected) drawRing(context, canvas, size)
        return bitmap
    }

    /** Where you are among the pages: the current one is a longer dot. */
    fun drawPageDots(context: Context, page: Int, pages: Int): Bitmap {
        val dot = px(context, 7).toFloat()
        val gap = px(context, 5)
        val current = px(context, 18)
        val bitmap = Bitmap.createBitmap(
            current + (pages - 1) * (dot.toInt() + gap), dot.toInt(), Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val ink = ContextCompat.getColor(context, R.color.cashew_notif_title)
        var x = 0f
        for (i in 0 until pages) {
            val width = if (i == page) current.toFloat() else dot
            paint.color = if (i == page) ink else ColorUtils.setAlphaComponent(ink, 90)
            canvas.drawRoundRect(RectF(x, 0f, x + width, dot), dot / 2, dot / 2, paint)
            x += width + gap
        }
        return bitmap
    }

    private fun drawRing(context: Context, canvas: Canvas, size: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * context.resources.displayMetrics.density
        paint.color = ContextCompat.getColor(context, R.color.cashew_notif_title)
        canvas.drawCircle(size / 2f, size / 2f, (size - paint.strokeWidth) / 2f, paint)
    }

    private fun px(context: Context, dp: Int): Int =
        (dp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun loadIcon(context: Context, iconName: String?): Bitmap? {
        if (iconName.isNullOrBlank()) return null
        return try {
            context.assets.open("flutter_assets/assets/categories/$iconName")
                .use { BitmapFactory.decodeStream(it) }
        } catch (_: java.io.IOException) {
            null
        }
    }
}
