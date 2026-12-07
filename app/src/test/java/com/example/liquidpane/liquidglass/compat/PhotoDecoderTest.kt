package com.example.liquidpane.liquidglass.compat

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoDecoderTest {
    private val heap48MiB = 48L * 1024 * 1024

    @Test
    fun preOreo48MiBHeapDownsamplesLargePhotoWithinCacheBudget() {
        val width = 1440
        val height = 1800

        val sample = computePhotoSampleSize(
            width = width,
            height = height,
            longEdgeLimit = 4096,
            sdkInt = Build.VERSION_CODES.M,
            maxHeapBytes = heap48MiB
        )

        val decodedBytes = (width.toLong() / sample) * (height / sample) * 4L
        assertEquals(2, sample)
        assertTrue(decodedBytes * PHOTO_CACHE_SIZE <= heap48MiB / 4)
    }

    @Test
    fun oreoAndLaterIgnoreJavaHeapCapWhenWithinLongEdgeLimit() {
        val sample = computePhotoSampleSize(
            width = 1440,
            height = 1800,
            longEdgeLimit = 2400,
            sdkInt = Build.VERSION_CODES.O,
            maxHeapBytes = heap48MiB
        )

        assertEquals(1, sample)
    }

    @Test
    fun longEdgeLimitAndMinimumSampleDoubleUntilWithinBounds() {
        val byEdge = computePhotoSampleSize(
            width = 3000,
            height = 2000,
            longEdgeLimit = 1000,
            minimumSample = 1,
            sdkInt = Build.VERSION_CODES.TIRAMISU
        )
        val byMinimum = computePhotoSampleSize(
            width = 800,
            height = 600,
            longEdgeLimit = 2000,
            minimumSample = 2,
            sdkInt = Build.VERSION_CODES.TIRAMISU
        )

        assertEquals(4, byEdge)
        assertEquals(2, byMinimum)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPositiveLongEdgeLimit() {
        computePhotoSampleSize(width = 100, height = 100, longEdgeLimit = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroMinimumSample() {
        computePhotoSampleSize(width = 100, height = 100, minimumSample = 0)
    }
}
