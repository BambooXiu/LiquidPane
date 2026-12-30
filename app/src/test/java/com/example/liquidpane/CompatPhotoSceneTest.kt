package com.example.liquidpane

import android.os.Build
import com.example.liquidpane.liquidglass.compat.PhotoPlacement
import com.example.liquidpane.liquidglass.compat.PixelRect
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatPhotoSceneTest {
    @Test
    fun api33DefaultsToAgslAndFallsBackToSystemBlurOnFailure() {
        val session = GlassSceneSession(debugBackend = null, sdkInt = Build.VERSION_CODES.TIRAMISU)

        assertEquals(GlassBackend.Agsl, session.backend)
        assertFalse(session.usePhotoRenderer)

        session.failed = true

        assertEquals(GlassBackend.SystemBlur, session.backend)
        assertFalse(session.usePhotoRenderer)
    }

    @Test
    fun api31To32UsesGlesWhenReadyAndFallsBackToSystemBlur() {
        for (sdk in listOf(Build.VERSION_CODES.S, Build.VERSION_CODES.S_V2)) {
            val session = GlassSceneSession(debugBackend = null, sdkInt = sdk)

            assertTrue(session.usePhotoRenderer)
            assertEquals(GlassBackend.SystemBlur, session.backend)

            session.ready = true
            assertEquals(GlassBackend.Gles, session.backend)

            session.failed = true
            assertFalse(session.usePhotoRenderer)
            assertEquals(GlassBackend.SystemBlur, session.backend)
        }
    }

    @Test
    fun api21To30UsesGlesWhenReadyAndFallsBackToOverlay() {
        for (sdk in listOf(Build.VERSION_CODES.LOLLIPOP, Build.VERSION_CODES.M, Build.VERSION_CODES.R)) {
            val session = GlassSceneSession(debugBackend = null, sdkInt = sdk)

            assertTrue(session.usePhotoRenderer)
            assertEquals(GlassBackend.Overlay, session.backend)

            session.ready = true
            assertEquals(GlassBackend.Gles, session.backend)

            session.failed = true
            assertFalse(session.usePhotoRenderer)
            assertEquals(GlassBackend.Overlay, session.backend)
        }
    }

    @Test
    fun debugBackendOverridesRoutingAndSimulatedFailure() {
        val forcedGles = GlassSceneSession(debugBackend = "gles", sdkInt = Build.VERSION_CODES.TIRAMISU)
        assertTrue(forcedGles.usePhotoRenderer)
        assertFalse(forcedGles.simulateInitFailure)
        assertEquals(GlassBackend.SystemBlur, forcedGles.backend)
        forcedGles.ready = true
        assertEquals(GlassBackend.Gles, forcedGles.backend)

        val simulatedFailure = GlassSceneSession(debugBackend = "fail-gles", sdkInt = Build.VERSION_CODES.R)
        assertTrue(simulatedFailure.usePhotoRenderer)
        assertTrue(simulatedFailure.simulateInitFailure)
        assertEquals(GlassBackend.Overlay, simulatedFailure.backend)

        val forcedFallbackApi31 = GlassSceneSession(debugBackend = "fallback", sdkInt = Build.VERSION_CODES.S)
        assertFalse(forcedFallbackApi31.usePhotoRenderer)
        assertEquals(GlassBackend.SystemBlur, forcedFallbackApi31.backend)

        val forcedFallbackApi21 = GlassSceneSession(debugBackend = "fallback", sdkInt = Build.VERSION_CODES.LOLLIPOP)
        assertFalse(forcedFallbackApi21.usePhotoRenderer)
        assertEquals(GlassBackend.Overlay, forcedFallbackApi21.backend)
    }

    @Test
    fun backendCapabilityMatrixMatchesSupportedControls() {
        val allParameters = GlassParameter.entries.toSet()

        assertFalse(GlassBackend.Agsl.isCompatMode)
        assertFalse(GlassBackend.Gles.isCompatMode)
        assertTrue(GlassBackend.SystemBlur.isCompatMode)
        assertTrue(GlassBackend.Overlay.isCompatMode)

        assertEquals(allParameters, allParameters.filter(GlassBackend.Agsl::applies).toSet())
        assertEquals(allParameters, allParameters.filter(GlassBackend.Gles::applies).toSet())
        assertEquals(
            allParameters - setOf(
                GlassParameter.RefractionHeight,
                GlassParameter.RefractionAmount,
                GlassParameter.DispersionStrength
            ),
            allParameters.filter(GlassBackend.SystemBlur::applies).toSet()
        )
        assertEquals(
            setOf(
                GlassParameter.HighlightAlpha,
                GlassParameter.BorderWidth,
                GlassParameter.TintAlpha
            ),
            allParameters.filter(GlassBackend.Overlay::applies).toSet()
        )
    }

    @Test
    fun composeBackdropBitmapsAreReleasedOnceGlesIsReadyAndRestoredOnFallback() {
        assertFalse(GlassBackend.Gles.rendersBackdropInCompose)
        assertTrue(GlassBackend.Agsl.rendersBackdropInCompose)
        assertTrue(GlassBackend.SystemBlur.rendersBackdropInCompose)
        assertTrue(GlassBackend.Overlay.rendersBackdropInCompose)

        val agsl = GlassSceneSession(debugBackend = null, sdkInt = Build.VERSION_CODES.TIRAMISU)
        assertEquals(1, agsl.cardBackdropMinimumSample)

        val api32 = GlassSceneSession(debugBackend = null, sdkInt = Build.VERSION_CODES.S_V2)
        assertEquals(2, api32.cardBackdropMinimumSample)
        api32.ready = true
        assertNull(api32.cardBackdropMinimumSample)
        api32.ready = false
        assertEquals(2, api32.cardBackdropMinimumSample)
        api32.failed = true
        assertEquals(1, api32.cardBackdropMinimumSample)

        val preOreo = GlassSceneSession(debugBackend = null, sdkInt = Build.VERSION_CODES.M)
        assertEquals(2, preOreo.cardBackdropMinimumSample)
        preOreo.ready = true
        assertNull(preOreo.cardBackdropMinimumSample)
        preOreo.failed = true
        assertEquals(2, preOreo.cardBackdropMinimumSample)

        val oreo = GlassSceneSession(debugBackend = null, sdkInt = Build.VERSION_CODES.O)
        assertEquals(2, oreo.cardBackdropMinimumSample)
        oreo.ready = true
        assertNull(oreo.cardBackdropMinimumSample)
        oreo.failed = true
        assertEquals(1, oreo.cardBackdropMinimumSample)
    }

    @Test
    fun backdropPhotoDecodeSwallowsOomAndRuntimeErrorsButRethrowsCancellationAndFatalErrors() {
        assertEquals("decoded", runBackdropPhotoDecode { "decoded" })

        val reported = mutableListOf<Throwable>()
        val oom = OutOfMemoryError("low heap")
        assertNull(runBackdropPhotoDecode(onFailure = reported::add) { throw oom })

        val runtime = IllegalStateException("corrupt drawable")
        assertNull(runBackdropPhotoDecode(onFailure = reported::add) { throw runtime })
        assertEquals(listOf<Throwable>(oom, runtime), reported)

        val cancelled = CancellationException("left scene")
        val thrownCancel = assertThrows(CancellationException::class.java) {
            runBackdropPhotoDecode(onFailure = reported::add) { throw cancelled }
        }
        assertSame(cancelled, thrownCancel)

        val fatal = AssertionError("bug")
        val thrownFatal = assertThrows(AssertionError::class.java) {
            runBackdropPhotoDecode(onFailure = reported::add) { throw fatal }
        }
        assertSame(fatal, thrownFatal)
        assertEquals(2, reported.size)
    }

    @Test
    fun availableBackdropPhotosSkipMissingEntriesWithoutThrowing() {
        val rect = PixelRect(0f, 0f, 100f, 100f)
        val placements = listOf(
            PhotoPlacement(resourceId = 11, destination = rect, clip = rect),
            PhotoPlacement(resourceId = 22, destination = rect, clip = rect),
            PhotoPlacement(resourceId = 33, destination = rect, clip = rect)
        )
        val drawn = mutableListOf<Pair<String, Int>>()

        forEachAvailableBackdropPhoto(
            placements = placements,
            photosByResource = mapOf(11 to "first", 33 to "third")
        ) { photo, placement ->
            drawn += photo to placement.resourceId
        }

        assertEquals(listOf("first" to 11, "third" to 33), drawn)
    }
}
