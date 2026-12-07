package com.example.liquidpane

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
