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
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils

/** Draws a category the way Cashew does: its own icon or emoji on a soft circle of its colour. */
object CategoryBadge {
    fun draw(context: Context, categoryName: String, sizeDp: Int): Bitmap {
        val size = (sizeDp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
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
        return bitmap
    }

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
