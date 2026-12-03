package com.example.liquidpane.liquidglass.compat

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build

internal fun decodePhotoResource(
    resources: Resources,
    id: Int,
    longEdgeLimit: Int = Int.MAX_VALUE,
    minimumSample: Int = 1
): Bitmap {
    val bounds = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        inScaled = false
    }
    BitmapFactory.decodeResource(resources, id, bounds)
    // Android 8.0 之前的位图像素占用应用堆。四张缓存图合计最多约用四分之一的堆。
    val pixelBudget = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        Runtime.getRuntime().maxMemory() / 16 / 4
    } else {
        Long.MAX_VALUE
    }
    var sample = minimumSample
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > longEdgeLimit ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight / sample) > pixelBudget
    ) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply {
        inScaled = false
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bitmap = try {
        BitmapFactory.decodeResource(resources, id, options)
    } catch (_: OutOfMemoryError) {
        options.inSampleSize *= 2
        try {
            BitmapFactory.decodeResource(resources, id, options)
        } catch (error: OutOfMemoryError) {
            throw IllegalStateException("内存不足，无法解码照片资源 $id", error)
        }
    }
    return checkNotNull(bitmap) { "无法解码照片资源 $id" }
}
