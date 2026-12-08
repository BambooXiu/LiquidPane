package com.example.liquidpane.liquidglass.compat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassShaderSourceTest {
    @Test
    fun gaussianBlurSamplesEachTapWithAConstantIndex() {
        val shader = GlassShaders.gaussianBlurFragment

        assertTrue(shader.contains("uniform vec2 uTaps[${GlassShaders.tapPairs}];"))
        for (index in 0 until GlassShaders.tapPairs) {
            assertTrue(shader.contains("vec2 tap$index = uTaps[$index];"))
            assertTrue(shader.contains("vec2 offset$index = tap$index.x * uDirection / uTextureSize;"))
            assertTrue(
                shader.contains(
                    "(sampleBlur(vUv - offset$index) + sampleBlur(vUv + offset$index)) * tap$index.y"
                )
            )
        }
        assertFalse(shader.contains("uTaps[i]"))
        assertFalse(shader.contains("for ("))
    }
}
