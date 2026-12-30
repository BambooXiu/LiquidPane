package com.example.liquidpane.liquidglass.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSceneFrameTest {
    private val portrait = PhotoSize(1560, 2000)
    private val landscape = PhotoSize(1440, 1080)
    private val viewport = PixelRect(13f, -29f, 613f, 671f)
    private val resourceIds = listOf(11, 22, 33, 44, 55)

    @Test
    fun centerCropMatchesBitmapSizingWithOddOverflow() {
        assertEquals(
            PixelRect(-356f, -215f, 771f, 630f),
            centerCrop(landscape.width, landscape.height, PixelRect(11f, -215f, 403f, 630f))
        )
        assertEquals(
            PixelRect(7f, -338f, 848f, 740f),
            centerCrop(portrait.width, portrait.height, PixelRect(7f, 5f, 848f, 396f))
        )
    }

    @Test
    fun cardPanPreservesDestinationsAndIntegerSeamInTranslatedViewport() {
        val placements = cardPhotoPlacements(
            viewport, resourceIds, mapOf(0 to portrait, 1 to landscape),
            panX = 0.17f, panY = 0.421f, horizontalPanLimit = 0.24f
        )

        assertEquals(
            listOf(
                // 竖图的浮点宽度略大于 888，沿用原版向上取整到 889 像素。
                PhotoPlacement(
                    11, PixelRect(-29f, -543f, 860f, 596f), PixelRect(13f, -29f, 613f, 376f)
                ),
                PhotoPlacement(
                    22, PixelRect(-52f, 376f, 882f, 1076f), PixelRect(13f, 376f, 613f, 671f)
                )
            ),
            placements
        )
    }

    @Test
    fun cardSwitchesRowsAtRoundedPixelBoundary() {
        val loaded = mapOf(0 to portrait, 1 to landscape)
        val justBefore = cardPhotoPlacements(
            viewport, resourceIds, loaded, panX = 0f, panY = 0.9992f, horizontalPanLimit = 0.24f
        )
        val atBoundary = cardPhotoPlacements(
            viewport, resourceIds, loaded, panX = 0f, panY = 0.9997f, horizontalPanLimit = 0.24f
        )

        assertEquals(listOf(11, 22), justBefore.map { it.resourceId })
        assertEquals(1f, justBefore.first().clip.height, 0f)
        assertEquals(justBefore.first().clip.bottom, justBefore.last().clip.top, 0f)
        assertEquals(22, atBoundary.single().resourceId)
        assertEquals(viewport, atBoundary.single().clip)
    }

    @Test
    fun unloadedRowUsesNearestResourceWithTheOriginalTieOrder() {
        val atTie = cardPhotoPlacements(
            viewport, resourceIds, linkedMapOf(2 to landscape, 0 to portrait),
            panX = 0f, panY = 1.45f, horizontalPanLimit = 0.24f
        )
        val atLastRow = cardPhotoPlacements(
            viewport, resourceIds, linkedMapOf(0 to portrait, 2 to landscape),
            panX = 0f, panY = 4f, horizontalPanLimit = 0.24f
        )

        assertEquals(listOf(33, 33), atTie.map { it.resourceId })
        assertEquals(33, atLastRow.single().resourceId)
    }

    @Test
    fun nonPositivePhotoSizeIsSkippedInsteadOfInvertingTheQuad() {
        assertTrue(
            cardPhotoPlacements(
                viewport, resourceIds, mapOf(0 to PhotoSize(0, 2000), 1 to PhotoSize(-1, 1080)),
                panX = 0f, panY = 0.5f, horizontalPanLimit = 0.24f
            ).isEmpty()
        )
        val placements = cardPhotoPlacements(
            viewport, resourceIds, mapOf(0 to PhotoSize(0, 10), 1 to landscape),
            panX = 0f, panY = 0.5f, horizontalPanLimit = 0.24f
        )

        assertEquals(listOf(22), placements.map { it.resourceId })
        assertTrue(placements.single().destination.width > 0f)
        assertTrue(placements.single().destination.height > 0f)
    }

    @Test
    fun emptyLoadProducesNoPlacements() {
        assertTrue(
            cardPhotoPlacements(
                viewport, resourceIds, emptyMap(), panX = 0f, panY = 0.42f,
                horizontalPanLimit = 0.24f
            ).isEmpty()
        )
    }
}
