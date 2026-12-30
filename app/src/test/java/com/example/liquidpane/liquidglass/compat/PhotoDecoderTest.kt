package com.example.liquidpane.liquidglass.compat

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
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

    @Test
    fun decodeWithFallbackReturnsFirstSuccessfulResultWithoutRetrying() {
        val samples = mutableListOf<Int>()

        val result = decodeWithFallbackSample(initialSample = 2, resourceId = 42) { sample ->
            samples += sample
            "bitmap@$sample"
        }

        assertEquals("bitmap@2", result)
        assertEquals(listOf(2), samples)
    }

    @Test
    fun decodeWithFallbackRetriesAtDoubleSampleAfterOutOfMemoryError() {
        val samples = mutableListOf<Int>()

        val result = decodeWithFallbackSample(initialSample = 2, resourceId = 42) { sample ->
            samples += sample
            if (sample == 2) throw OutOfMemoryError("heap exhausted")
            "bitmap@$sample"
        }

        assertEquals("bitmap@4", result)
        assertEquals(listOf(2, 4), samples)
    }

    @Test
    fun decodeWithFallbackRetriesAtDoubleSampleAfterNullReturn() {
        val samples = mutableListOf<Int>()

        val result = decodeWithFallbackSample(initialSample = 1, resourceId = 42) { sample ->
            samples += sample
            if (sample == 1) null else "bitmap@$sample"
        }

        assertEquals("bitmap@2", result)
        assertEquals(listOf(1, 2), samples)
    }

    @Test
    fun decodeWithFallbackWrapsOutOfMemoryCauseWhenRetryAlsoFails() {
        val firstOom = OutOfMemoryError("first")
        val secondOom = OutOfMemoryError("second")

        val bothOom = assertThrows(IllegalStateException::class.java) {
            decodeWithFallbackSample<String>(initialSample = 2, resourceId = 7) { sample ->
                throw if (sample == 2) firstOom else secondOom
            }
        }
        assertSame(secondOom, bothOom.cause)

        val oomThenNull = assertThrows(IllegalStateException::class.java) {
            decodeWithFallbackSample<String>(initialSample = 2, resourceId = 7) { sample ->
                if (sample == 2) throw firstOom else null
            }
        }
        assertSame(firstOom, oomThenNull.cause)

        val nullThenOom = assertThrows(IllegalStateException::class.java) {
            decodeWithFallbackSample<String>(initialSample = 2, resourceId = 7) { sample ->
                if (sample == 2) null else secondOom.let { throw it }
            }
        }
        assertSame(secondOom, nullThenOom.cause)
    }

    @Test
    fun decodeWithFallbackThrowsWithoutCauseWhenBothAttemptsReturnNull() {
        val samples = mutableListOf<Int>()

        val failure = assertThrows(IllegalStateException::class.java) {
            decodeWithFallbackSample<String>(initialSample = 2, resourceId = 9) { sample ->
                samples += sample
                null
            }
        }

        assertEquals(listOf(2, 4), samples)
        assertNull(failure.cause)
    }

    @Test
    fun decodeWithFallbackRejectsNonPositiveSampleAndAvoidsOverflow() {
        assertThrows(IllegalArgumentException::class.java) {
            decodeWithFallbackSample<String>(initialSample = 0, resourceId = 9) { "ok" }
            Unit
        }

        val samples = mutableListOf<Int>()
        assertThrows(IllegalStateException::class.java) {
            decodeWithFallbackSample<String>(initialSample = Int.MAX_VALUE, resourceId = 9) { sample ->
                samples += sample
                null
            }
        }
        assertEquals(listOf(Int.MAX_VALUE), samples)
    }
}
