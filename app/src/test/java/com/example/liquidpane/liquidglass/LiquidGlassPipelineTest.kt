package com.example.liquidpane.liquidglass

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassPipelineTest {
    @Test
    fun refractionShaderAdjustsColorBeforeCoverage() {
        val shader = REFRACTION_SHADER_AGSL

        assertTrue(shader.contains("uniform float saturationBoost;"))
        assertTrue(shader.contains("uniform float brightnessBoost;"))
        assertTrue(shader.contains("half3 applyColorControls(half3 color)"))
        assertTrue(shader.contains("return half4(color * pixel.a, pixel.a) * half(coverage);"))
        assertTrue(shader.contains("return shade(content.eval(coord), coverage);"))
        assertTrue(shader.contains("return shade(center, coverage);"))
        assertTrue(shader.contains("return shade(mixed, coverage);"))
        assertFalse(shader.contains("content.eval(coord) * half(coverage)"))
        assertFalse(shader.contains("return center * half(coverage);"))
    }

    @Test
    fun externalColorMatrixStaysOffWhileTheRefractionShaderOwnsColor() {
        assertFalse(glassUsesExternalColorMatrix(hasRefraction = true, saturation = 1.38f, brightness = 0.2f))
        assertFalse(glassUsesExternalColorMatrix(hasRefraction = true, saturation = 1f, brightness = 0f))

        assertTrue(glassUsesExternalColorMatrix(hasRefraction = false, saturation = 1.38f, brightness = 0f))
        assertTrue(glassUsesExternalColorMatrix(hasRefraction = false, saturation = 1f, brightness = -0.1f))
        assertFalse(glassUsesExternalColorMatrix(hasRefraction = false, saturation = 1f, brightness = 0f))
    }
}
