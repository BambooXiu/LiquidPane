package com.example.liquidpane

import android.os.Build
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.liquidpane.liquidglass.LiquidGlassBackdrop
import com.example.liquidpane.liquidglass.LiquidGlassStyle
import com.example.liquidpane.liquidglass.compat.GlassFrame
import com.example.liquidpane.liquidglass.compat.GlassStylePx
import com.example.liquidpane.liquidglass.compat.PhotoGlassView
import com.example.liquidpane.liquidglass.compat.PhotoPlacement
import com.example.liquidpane.liquidglass.compat.PhotoSceneFrame
import com.example.liquidpane.liquidglass.compat.PixelRect
import com.example.liquidpane.liquidglass.liquidGlass

internal enum class GlassBackend(val label: String) {
    Agsl("完整效果 · AGSL"),
    Gles("完整效果 · GLES"),
    SystemBlur("兼容模式 · 模糊与描边"),
    Overlay("兼容模式 · 染色与描边");

    val isCompatMode: Boolean
        get() = when (this) {
            Agsl, Gles -> false
            SystemBlur, Overlay -> true
        }

    val rendersBackdropInCompose: Boolean
        get() = when (this) {
            Gles -> false
            Agsl, SystemBlur, Overlay -> true
        }

    fun applies(parameter: GlassParameter): Boolean = when (this) {
        Agsl, Gles -> true
        SystemBlur -> when (parameter) {
            GlassParameter.RefractionHeight,
            GlassParameter.RefractionAmount,
            GlassParameter.DispersionStrength -> false
            GlassParameter.HighlightAlpha,
            GlassParameter.BorderWidth,
            GlassParameter.BlurRadius,
            GlassParameter.SaturationBoost,
            GlassParameter.BrightnessBoost,
            GlassParameter.TintAlpha -> true
        }
        Overlay -> when (parameter) {
            GlassParameter.HighlightAlpha,
            GlassParameter.BorderWidth,
            GlassParameter.TintAlpha -> true
            GlassParameter.DispersionStrength,
            GlassParameter.BlurRadius,
            GlassParameter.RefractionHeight,
            GlassParameter.RefractionAmount,
            GlassParameter.SaturationBoost,
            GlassParameter.BrightnessBoost -> false
        }
    }
}

internal class GlassSceneSession(
    debugBackend: String?,
    private val sdkInt: Int = Build.VERSION.SDK_INT
) {
    private val fallback = if (sdkInt >= Build.VERSION_CODES.S) {
        GlassBackend.SystemBlur
    } else {
        GlassBackend.Overlay
    }
    val simulateInitFailure = debugBackend == "fail-gles"
    private val requested = when {
        debugBackend == "gles" || simulateInitFailure -> GlassBackend.Gles
        debugBackend == "fallback" -> fallback
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> GlassBackend.Agsl
        else -> GlassBackend.Gles
    }
    var ready by mutableStateOf(false)
    var failed by mutableStateOf(false)
    val usePhotoRenderer: Boolean get() = requested == GlassBackend.Gles && !failed
    val backend: GlassBackend
        get() = when {
            failed -> fallback
            requested == GlassBackend.Gles && !ready -> fallback
            else -> requested
        }
    val cardBackdropMinimumSample: Int?
        get() = when {
            !backend.rendersBackdropInCompose -> null
            usePhotoRenderer || sdkInt < Build.VERSION_CODES.O -> 2
            else -> 1
        }

    var sceneBounds by mutableStateOf<PixelRect?>(null)
        private set
    private var glassBounds by mutableStateOf<PixelRect?>(null)

    fun positionScene(coordinates: LayoutCoordinates) {
        if (usePhotoRenderer) sceneBounds = coordinates.toPixelRect()
    }

    fun positionGlass(coordinates: LayoutCoordinates) {
        glassBounds = coordinates.toPixelRect()
    }

    fun frame(
        photos: (PixelRect) -> List<PhotoPlacement>,
        style: GlassStylePx,
        resources: List<Int>
    ): PhotoSceneFrame? {
        val bounds = sceneBounds ?: return null
        val glass = glassBounds ?: return null
        if (bounds.width <= 0 || bounds.height <= 0 || glass.width <= 0 || glass.height <= 0) return null
        val viewport = PixelRect(0f, 0f, bounds.width, bounds.height)
        val placements = photos(viewport)
        val index = placements.firstOrNull()?.let { resources.indexOf(it.resourceId) } ?: -1
        val nearby = if (index < 0) emptyList() else listOf(index + 1, index - 1, index + 2)
            .mapNotNull(resources::getOrNull)
        return PhotoSceneFrame(
            width = bounds.width.toInt(),
            height = bounds.height.toInt(),
            photos = placements,
            glass = GlassFrame(
                PixelRect(
                    glass.left - bounds.left, glass.top - bounds.top,
                    glass.right - bounds.left, glass.bottom - bounds.top
                ),
                style
            ),
            nearbyResources = nearby
        )
    }
}

internal fun Modifier.sceneGlass(
    session: GlassSceneSession,
    backdrop: LiquidGlassBackdrop,
    style: LiquidGlassStyle,
    backdropAvailable: Boolean = true
): Modifier {
    val positioned = if (session.usePhotoRenderer) onGloballyPositioned(session::positionGlass) else this
    return when (session.backend) {
        GlassBackend.Gles -> positioned
        GlassBackend.Agsl -> positioned.liquidGlass(backdrop, style) { session.failed = true }
        GlassBackend.Overlay -> positioned.liquidGlass(backdrop, style)
        GlassBackend.SystemBlur -> if (backdropAvailable) {
            positioned.liquidGlass(backdrop, style.copy(refractionAmount = 0.dp))
        } else {
            positioned
        }
    }
}

@Composable
internal fun BoxScope.CompatPhotoLayer(
    session: GlassSceneSession,
    style: LiquidGlassStyle,
    resources: List<Int>,
    photos: (PixelRect) -> List<PhotoPlacement>
) {
    if (!session.usePhotoRenderer) return
    val pixelStyle = with(LocalDensity.current) {
        GlassStylePx(
            cornerRadius = style.cornerRadius.toPx(),
            blurRadius = style.blurRadius.toPx(),
            refractionHeight = style.refractionHeight.toPx(),
            refractionAmount = style.refractionAmount.toPx(),
            depthEffect = style.depthEffect,
            chromaticAberration = style.chromaticAberration,
            saturationBoost = style.saturationBoost,
            brightnessBoost = style.brightnessBoost,
            tintColor = style.tintColor.toArgb(),
            tintAlpha = style.tintAlpha,
            highlightAlpha = style.highlightAlpha,
            borderWidth = style.borderWidth.toPx(),
            dispersionStrength = style.dispersionStrength,
            mirrorBackdropAtBounds = style.mirrorBackdropAtBounds
        )
    }
    val currentStyle by rememberUpdatedState(pixelStyle)
    val currentPhotos by rememberUpdatedState(photos)
    var view by remember { mutableStateOf<PhotoGlassView?>(null) }

    AndroidView(
        modifier = Modifier.matchParentSize(),
        factory = { context ->
            PhotoGlassView(
                context,
                onReady = { session.ready = it },
                onFailure = { session.failed = true },
                simulateInitFailure = session.simulateInitFailure
            )
        },
        onRelease = PhotoGlassView::dispose,
        update = { view = it }
    )
    LaunchedEffect(view) {
        val target = view ?: return@LaunchedEffect
        snapshotFlow { session.frame(currentPhotos, currentStyle, resources) }.collect { frame ->
            if (frame != null && frame.photos.isNotEmpty()) target.submit(frame)
        }
    }
}

private fun LayoutCoordinates.toPixelRect(): PixelRect {
    val origin = positionInRoot()
    return PixelRect(origin.x, origin.y, origin.x + size.width, origin.y + size.height)
}
