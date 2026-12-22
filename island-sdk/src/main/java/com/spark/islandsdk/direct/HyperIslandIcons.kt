package com.spark.islandsdk.direct

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import androidx.core.content.ContextCompat

/**
 * 超级岛图片位工具（完整对齐原版实况通知 `HyperIslandIcons`）：
 * - 大岛头像：160px 圆角矩形（0.22 圆角比）；
 * - 胶囊/小岛：88px 不透明正方形，避免圆角透明边在部分机型缩小态被绘成空白。
 */
object HyperIslandIcons {
    const val SIZE_BIG = 160
    const val SIZE_CAPSULE = 88
    private const val CORNER_RATIO = 0.22f

    fun resourceBitmap(context: Context, resId: Int, size: Int = SIZE_BIG): Bitmap? {
        if (resId == 0) return null
        val drawable = runCatching { ContextCompat.getDrawable(context, resId) }.getOrNull() ?: return null
        return drawableToBitmap(drawable, size)
    }

    fun appLauncherBitmap(context: Context, size: Int = SIZE_BIG): Bitmap? {
        val drawable = runCatching { context.packageManager.getApplicationIcon(context.packageName) }.getOrNull()
            ?: return null
        return drawableToBitmap(drawable, size)
    }

    fun profileIcon(context: Context, bitmap: Bitmap?, size: Int = SIZE_BIG): Icon {
        val src = bitmap?.takeIf { !it.isRecycled } ?: appLauncherBitmap(context, size)
        val scaled = src?.let { scaleRoundRect(it, size) }
        return if (scaled != null) {
            Icon.createWithBitmap(scaled)
        } else {
            Icon.createWithResource(context, context.applicationInfo.icon)
        }
    }

    fun opaqueSmallIcon(context: Context, bitmap: Bitmap?, size: Int = SIZE_CAPSULE): Icon {
        val src = bitmap?.takeIf { !it.isRecycled } ?: appLauncherBitmap(context, size)
        val scaled = src?.let { scale(it, size) }
        return if (scaled != null) {
            Icon.createWithBitmap(scaled)
        } else {
            Icon.createWithResource(context, context.applicationInfo.icon)
        }
    }

    fun scaleRoundRect(source: Bitmap, size: Int): Bitmap {
        val scaled = scale(source, size)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        val radius = size * CORNER_RATIO
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        return output
    }

    fun scale(source: Bitmap, size: Int): Bitmap {
        if (source.width == size && source.height == size) return source
        return Bitmap.createScaledBitmap(source, size, size, true)
    }

    private fun drawableToBitmap(drawable: Drawable, size: Int): Bitmap? = runCatching {
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            return scale(drawable.bitmap, size)
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        bitmap
    }.getOrNull()
}
