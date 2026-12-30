package com.example.liquidpane.liquidglass.compat

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class PixelRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

internal data class PhotoPlacement(
    val resourceId: Int,
    val destination: PixelRect,
    val clip: PixelRect
)

internal data class PhotoSceneFrame(
    val width: Int,
    val height: Int,
    val photos: List<PhotoPlacement>,
    val glass: GlassFrame?,
    val nearbyResources: List<Int> = emptyList()
)

internal data class GlassFrame(val rect: PixelRect, val style: GlassStylePx)

internal data class GlassStylePx(
    val cornerRadius: Float,
    val blurRadius: Float,
    val refractionHeight: Float,
    val refractionAmount: Float,
    val depthEffect: Boolean,
    val chromaticAberration: Boolean,
    val saturationBoost: Float,
    val brightnessBoost: Float,
    val tintColor: Int,
    val tintAlpha: Float,
    val highlightAlpha: Float,
    val borderWidth: Float,
    val dispersionStrength: Float,
    val mirrorBackdropAtBounds: Boolean
)

internal data class PhotoSize(val width: Int, val height: Int)

/** 对齐 Compose 中居中裁剪的位图尺寸和舍入顺序。 */
internal fun centerCrop(imageWidth: Int, imageHeight: Int, bounds: PixelRect): PixelRect {
    val scale = maxOf(bounds.width / imageWidth, bounds.height / imageHeight)
    val drawWidth = (imageWidth * scale).roundToInt()
    val drawHeight = (imageHeight * scale).roundToInt()
    val left = bounds.left + ((bounds.width.roundToInt() - drawWidth) / 2f).roundToInt()
    val top = bounds.top + ((bounds.height.roundToInt() - drawHeight) / 2f).roundToInt()
    return PixelRect(left, top, left + drawWidth, top + drawHeight)
}

/** 已加载尺寸按照片列表下标存放，距离相同时沿用加载映射的迭代顺序。 */
internal fun cardPhotoPlacements(
    viewport: PixelRect,
    resourceIds: List<Int>,
    loadedPhotoSizes: Map<Int, PhotoSize>,
    panX: Float,
    panY: Float,
    horizontalPanLimit: Float
): List<PhotoPlacement> {
    val width = viewport.width
    val height = viewport.height
    if (loadedPhotoSizes.isEmpty() || width <= 0f || height <= 0f) {
        return emptyList()
    }
    val panelHeight = height.roundToInt().coerceAtLeast(1)
    val coverWidth = width * (1f + 2f * horizontalPanLimit)
    val scrollPx = (panY * panelHeight).roundToInt()
    val first = scrollPx / panelHeight
    val last = minOf(first + 1, resourceIds.lastIndex)

    return buildList {
        for (index in first..last) {
            val panelTop = index * panelHeight - scrollPx
            val clipTop = maxOf(viewport.top, viewport.top + panelTop)
            val clipBottom = minOf(viewport.bottom, viewport.top + (panelTop + panelHeight))
            if (clipBottom <= clipTop) continue

            val sourceIndex = if (index in loadedPhotoSizes) index else {
                loadedPhotoSizes.keys.minBy { abs(it - index) }
            }
            val photo = loadedPhotoSizes.getValue(sourceIndex)
            if (photo.width <= 0 || photo.height <= 0) continue
            val scale = maxOf(coverWidth / photo.width, panelHeight.toFloat() / photo.height)
            val drawWidth = ceil(photo.width * scale).toInt()
            val drawHeight = ceil(photo.height * scale).toInt()
            val left = (width - drawWidth) / 2f + panX * width
            val top = panelTop + (panelHeight - drawHeight) / 2f
            val drawLeft = viewport.left + left.roundToInt()
            val drawTop = viewport.top + top.roundToInt()
            add(
                PhotoPlacement(
                    resourceId = resourceIds[sourceIndex],
                    destination = PixelRect(
                        drawLeft, drawTop, drawLeft + drawWidth, drawTop + drawHeight
                    ),
                    clip = PixelRect(viewport.left, clipTop, viewport.right, clipBottom)
                )
            )
        }
    }
}
