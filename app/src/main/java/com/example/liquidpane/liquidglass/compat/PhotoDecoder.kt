package com.example.liquidpane.liquidglass.compat

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build

internal const val PHOTO_CACHE_SIZE = 4
private const val ARGB_8888_BYTES_PER_PIXEL = 4L
private const val MAX_CACHE_HEAP_SHARE_DIVISOR = 4L

internal fun computePhotoSampleSize(
    width: Int,
    height: Int,
    longEdgeLimit: Int = Int.MAX_VALUE,
    minimumSample: Int = 1,
    sdkInt: Int = Build.VERSION.SDK_INT,
    maxHeapBytes: Long = Runtime.getRuntime().maxMemory()
): Int {
    require(longEdgeLimit > 0) { "longEdgeLimit must be positive: $longEdgeLimit" }
    require(minimumSample >= 1) { "minimumSample must be at least 1: $minimumSample" }
    if (width <= 0 || height <= 0) return minimumSample

    val pixelBudget = if (sdkInt < Build.VERSION_CODES.O) {
        maxHeapBytes / (MAX_CACHE_HEAP_SHARE_DIVISOR * PHOTO_CACHE_SIZE * ARGB_8888_BYTES_PER_PIXEL)
    } else {
        Long.MAX_VALUE
    }
    var sample = minimumSample
    while (maxOf(width, height) / sample > longEdgeLimit ||
        (width.toLong() / sample) * (height / sample) > pixelBudget
    ) {
        sample *= 2
    }
    return sample
}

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
    val sample = computePhotoSampleSize(
        width = bounds.outWidth,
        height = bounds.outHeight,
        longEdgeLimit = longEdgeLimit,
        minimumSample = minimumSample
    )
    val options = BitmapFactory.Options().apply {
        inScaled = false
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    var outOfMemory: OutOfMemoryError? = null
    fun decode(sampleSize: Int): Bitmap? {
        options.inSampleSize = sampleSize
        return try {
            BitmapFactory.decodeResource(resources, id, options)
        } catch (error: OutOfMemoryError) {
            outOfMemory = error
            null
        }
    }
    // 内存不足时有的系统抛出 OutOfMemoryError，有的直接返回 null。两种都再降一档采样。
    val bitmap = decode(sample) ?: decode(sample * 2)
    val failure = outOfMemory
    if (bitmap == null && failure != null) {
        throw IllegalStateException("内存不足，无法解码照片资源 $id", failure)
    }
    return checkNotNull(bitmap) { "无法解码照片资源 $id" }
}
