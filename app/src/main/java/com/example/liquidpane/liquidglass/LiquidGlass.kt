/*
 * LiquidGlass.kt
 * ------------------------------------------------------------------------------------------
 * 可独立复制移植的 Jetpack Compose "液态玻璃"（Liquid Glass）效果组件。
 *
 * 设计思路参考并改编自 Kyant0/AndroidLiquidGlass（backdrop 库，Apache-2.0 协议）的公开源码，
 * 核心算法为：
 *   1. 用 Compose 的 GraphicsLayer 把"玻璃背后的内容"录制成一张离屏纹理（背景快照）；
 *   2. 用 AGSL（Android Graphics Shading Language）RuntimeShader 实时计算玻璃元素所在
 *      圆角矩形的"有符号距离场"（SDF）与法线方向，据此对第 1 步的背景纹理做位移采样，
 *      模拟凸透镜在边缘处的光学折射；
 *   3. 用 android.graphics.RenderEffect 把高斯模糊和折射着色器连成一条 GPU 合成管线。
 *      饱和度和亮度在乘上覆盖率之前写入折射着色器；没有折射时才额外串一个调色矩阵，
 *      避免亮度偏移污染圆角外 alpha 为 0 的像素。
 *
 * 重要前提：AGSL RuntimeShader 要求 Build.VERSION.SDK_INT >= 33（Android 13 / Tiramisu）。
 * 移植到 API 31–32 时可用 RenderEffect 模糊与调色；API 30 及以下绘制静态染色与描边。
 *
 * 使用方法（简化示意，完整示例见 MainActivity.kt）：
 *
 *   val backdrop = rememberLiquidGlassBackdrop()
 *
 *   Box(Modifier.liquidGlassSource(backdrop)) {
 *       // 背景内容：图片、渐变、可滚动列表等
 *   }
 *
 *   Box(
 *       Modifier
 *           .size(200.dp, 120.dp)
 *           .liquidGlass(
 *               backdrop = backdrop,
 *               style = LiquidGlassStyle(cornerRadius = 24.dp)
 *           )
 *   ) {
 *       Text("Hello Glass")
 *   }
 *
 * 注意：本文件为了方便直接复制到任意 Android 项目使用，采用了"基于普通 Modifier 组合 +
 * 状态持有"的实现方式，而不是 Kyant0 原库里更底层的自定义 Modifier.Node 实现；
 * 这牺牲了一部分性能优化空间（比如按需重绘的精细控制），但大幅降低了代码理解和迁移成本，
 * 非常适合作为"学习/二次开发起点"。如果你的 App 需要在大量玻璃元素场景下做极致性能优化，
 * 建议改为直接依赖官方 Maven 库 io.github.kyant0:backdrop。
 * ------------------------------------------------------------------------------------------
 */

package com.example.liquidpane.liquidglass

import android.graphics.RuntimeShader
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.composed
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// ============================================================================================
// 1. 参数样式：LiquidGlassStyle
//    每个字段都对应 liquid-glass-react / Kyant0 backdrop 库里的一个可调参数，
//    中文注释里标注了"物理含义"和"调参建议"。
// ============================================================================================

/**
 * 液态玻璃效果的可调参数集合。
 *
 * @param cornerRadius 玻璃元素的圆角半径。对应 CSS 的 border-radius / Kyant0 的 shape 参数。
 *                      折射计算（SDF）会以这个圆角几何为基准，所以修改它不需要重新生成任何贴图资源。
 *
 * @param blurRadius Android RenderEffect 的背景模糊半径（dp）。系统将半径换算为
 *                   高斯标准差。CSS `blur()` 的参数直接表示标准差。
 *
 * @param refractionHeight 折射带宽度（dp）。决定"玻璃边缘往内多宽的区域会发生弯曲"，
 *                          超出这个宽度的中心区域被视为"玻璃是平的"，直接显示背景不做位移。
 *                          建议取值为元素最短边的 10% ~ 25%，太大会让整块玻璃都变形走样。
 *
 * @param refractionAmount 折射的最大位移像素量（dp）。决定"弯曲的夸张程度"，
 *                          数值越大，边缘处的背景内容被拉伸/压缩得越明显。
 *                          建议取值 8dp ~ 40dp，取决于元素大小。
 *
 * @param depthEffect 是否叠加"深度/桶形"凸起效果。打开后会让法线方向额外叠加一个
 *                     从元素中心向外的径向分量，制造更强的"鱼眼凸透镜"立体感，
 *                     对应 Kyant0 的 `lens(depthEffect = true)`。
 *
 * @param chromaticAberration 是否开启色差/色散效果。打开后边缘会出现轻微的红蓝分离，
 *                             模拟光线通过棱镜边缘时不同波长偏折角度不同的物理现象，
 *                             对应 liquid-glass-react 的 `chromaticAberration` 参数。
 *
 * @param saturationBoost 背景饱和度提升倍数（1.0 = 不变，> 1.0 = 更艳丽）。
 *                         对应 CSS `backdrop-filter: saturate()`，iOS 原生液态玻璃通常会
 *                         把背景饱和度略微提升，让玻璃"看起来更有生气"。常用 1.1 ~ 1.5。
 *
 * @param brightnessBoost 背景亮度偏移（-1.0 ~ 1.0，0 = 不变）。用于模拟玻璃对光的
 *                         轻微增亮/减暗效果，一般配合 tint 使用。
 *
 * @param tintColor 玻璃内部叠加的染色颜色。对应 liquid-glass-react 的 `tintColor`，
 *                   常用白色模拟"磨砂玻璃"质感，也可以用品牌色做彩色玻璃。
 *
 * @param tintAlpha 染色透明度（0 = 完全不染色，1 = 完全被该颜色覆盖）。建议 0.05 ~ 0.25，
 *                   过大会让背景完全看不见，失去"透明"的意义。
 *
 * @param highlightAlpha 边缘高光描边的强度（0 ~ 1）。模拟玻璃边缘因为折射和反光产生的
 *                        一条亮边，让玻璃的"厚度感"更明显。
 *
 * @param borderWidth 边缘高光描边的宽度。
 * @param dispersionStrength 色散相对折射位移的比例，取值从 0 到 1。
 * @param mirrorBackdropAtBounds 在玻璃的矩形边界镜像延拓背景，限制模糊和折射的采样范围。
 */
data class LiquidGlassStyle(
    val cornerRadius: Dp = 24.dp,
    val blurRadius: Dp = 12.dp,
    val refractionHeight: Dp = 16.dp,
    val refractionAmount: Dp = 24.dp,
    val depthEffect: Boolean = true,
    val chromaticAberration: Boolean = true,
    val saturationBoost: Float = 1.25f,
    val brightnessBoost: Float = 0f,
    val tintColor: Color = Color.White,
    val tintAlpha: Float = 0.12f,
    val highlightAlpha: Float = 0.5f,
    val borderWidth: Dp = 1.2.dp,
    val dispersionStrength: Float = 0.18f,
    val mirrorBackdropAtBounds: Boolean = false
)

// ============================================================================================
// 2. 背景快照状态：LiquidGlassBackdrop
//    负责持有一个 GraphicsLayer，把"身后的内容"录制下来供玻璃元素采样。
// ============================================================================================

/**
 * 持有一个 [GraphicsLayer] 快照，以及该快照所在容器的屏幕坐标信息。
 * 通过 [Modifier.liquidGlassSource] 挂到背景容器上来驱动它完成录制。
 */
class LiquidGlassBackdrop internal constructor(
    internal val graphicsLayer: GraphicsLayer
) {
    /** 背景容器在屏幕/根坐标系中的位置信息，用于计算玻璃元素相对偏移。 */
    internal var sourceOrigin: Offset? by mutableStateOf(null)
}

/**
 * 在 Composable 中创建并记住一个 [LiquidGlassBackdrop]。
 * 该函数内部使用 androidx.compose.ui.graphics.layer.GraphicsLayer（Compose UI 1.7+ API），
 * 如果你的 Compose 版本过低，IDE 会在这里报找不到符号的错误，请升级 Compose BOM。
 */
@Composable
fun rememberLiquidGlassBackdrop(): LiquidGlassBackdrop {
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    return remember(layer) { LiquidGlassBackdrop(layer) }
}

/**
 * 挂载在"背景内容容器"上的 Modifier：
 * 1. 正常绘制背景内容（所以背景本身仍然可见）；
 * 2. 同时把绘制结果录制进 [backdrop] 持有的 GraphicsLayer，供后续玻璃元素采样；
 * 3. 记录自身在根坐标系里的位置，供玻璃元素计算相对偏移。
 */
fun Modifier.liquidGlassSource(backdrop: LiquidGlassBackdrop): Modifier =
    this
        .onGloballyPositioned { coordinates ->
            backdrop.sourceOrigin = coordinates.positionInRoot()
        }
        .drawWithContent {
            // 使用 DrawScope 的 record 扩展，将 drawContent 的画布重定向到背景图层。
            backdrop.graphicsLayer.record {
                this@drawWithContent.drawContent()
            }
            // 把录制好的图层正常画出来，这样背景内容本身依然可见。
            drawLayer(backdrop.graphicsLayer)
        }

// ============================================================================================
// 3. AGSL 折射着色器。距离场提供边缘方向，色散为红蓝通道使用不同的采样位置。
// ============================================================================================

private const val REFRACTION_SHADER_AGSL = """
    uniform shader content;
    uniform float2 glassSize;
    uniform float sampleInset;
    uniform float cornerRadius;
    uniform float refractionHeight;
    uniform float refractionAmount;
    uniform float depthEffect;
    uniform float dispersionStrength;
    uniform float mirrorBackdropAtBounds;
    uniform float saturationBoost;
    uniform float brightnessBoost;

    half4 sampleBackdrop(float2 position) {
        if (mirrorBackdropAtBounds > 0.5) {
            float2 reflected = glassSize - abs(mod(position, 2.0 * glassSize) - glassSize);
            position = clamp(reflected, float2(0.5), glassSize - float2(0.5));
        }
        return content.eval(position);
    }

    half3 applyColorControls(half3 color) {
        half luminance = dot(color, half3(0.213, 0.715, 0.072));
        half3 adjusted = mix(half3(luminance), color, half(saturationBoost)) + half(brightnessBoost);
        return clamp(adjusted, half3(0.0), half3(1.0));
    }

    half4 main(float2 coord) {
        float2 halfSize = glassSize * 0.5;
        float2 centered = coord - float2(sampleInset) - halfSize;
        float2 corner = abs(centered) - (halfSize - float2(cornerRadius));
        float2 outside = max(corner, 0.0);
        float outsideLength = length(outside);
        float distance = outsideLength + min(max(corner.x, corner.y), 0.0) - cornerRadius;
        float coverage = 1.0 - smoothstep(-0.65, 0.65, distance);
        if (coverage <= 0.0) {
            return half4(0.0);
        }

        half4 sampled;
        if (-distance >= refractionHeight) {
            sampled = content.eval(coord);
        } else {
            float2 normal;
            if (outsideLength > 0.0) {
                normal = outside / outsideLength;
            } else {
                float horizontal = step(corner.y, corner.x);
                normal = float2(horizontal, 1.0 - horizontal);
            }
            normal *= sign(centered);
            float2 radial = centered / max(length(centered), 0.0001);
            float2 direction = normal + depthEffect * radial;
            float edge = 1.0 - max(-distance, 0.0) / refractionHeight;
            float bend = refractionAmount * smoothstep(0.0, 1.0, edge);
            float2 shift = bend * direction / max(length(direction), 0.0001);

            half4 center = sampleBackdrop(coord + shift);
            if (dispersionStrength <= 0.0) {
                sampled = center;
            } else {
                half4 red = sampleBackdrop(coord + shift * (1.0 - dispersionStrength));
                half4 blue = sampleBackdrop(coord + shift * (1.0 + dispersionStrength));
                sampled = half4(red.r, center.g, blue.b, max(center.a, max(red.a, blue.a)));
            }
        }

        half3 color = applyColorControls(sampled.rgb);
        return half4(color * sampled.a, sampled.a) * half(coverage);
    }
"""

internal sealed interface GlassColorStage {
    data object None : GlassColorStage

    data class RefractionShader(
        val saturation: Float,
        val brightness: Float
    ) : GlassColorStage

    data class ExternalColorMatrix(
        val saturation: Float,
        val brightness: Float
    ) : GlassColorStage
}

internal data class GlassRenderPipeline(
    val blurRadiusPx: Float,
    val mirrorAtBounds: Boolean,
    val colorStage: GlassColorStage
)

internal fun planGlassRenderPipeline(
    hasRefraction: Boolean,
    blurRadiusPx: Float,
    mirrorAtBounds: Boolean,
    saturation: Float,
    brightness: Float
): GlassRenderPipeline {
    val colorStage = when {
        hasRefraction -> GlassColorStage.RefractionShader(saturation, brightness)
        saturation != 1f || brightness != 0f -> GlassColorStage.ExternalColorMatrix(saturation, brightness)
        else -> GlassColorStage.None
    }
    return GlassRenderPipeline(
        blurRadiusPx = blurRadiusPx.coerceAtLeast(0f),
        mirrorAtBounds = mirrorAtBounds,
        colorStage = colorStage
    )
}

// ============================================================================================
// 4. 核心 Modifier：Modifier.liquidGlass(...)
// ============================================================================================

/**
 * 给任意 Composable 添加"液态玻璃"效果的 Modifier。
 *
 * @param backdrop 通过 [rememberLiquidGlassBackdrop] 创建、并已用 [Modifier.liquidGlassSource]
 *                 挂到背景容器上的背景快照状态。
 * @param style 效果参数，见 [LiquidGlassStyle] 各字段注释。
 */
fun Modifier.liquidGlass(
    backdrop: LiquidGlassBackdrop,
    style: LiquidGlassStyle = LiquidGlassStyle()
): Modifier = liquidGlass(backdrop, style, onRefractionFailure = null)

internal fun Modifier.liquidGlass(
    backdrop: LiquidGlassBackdrop,
    style: LiquidGlassStyle,
    onRefractionFailure: (() -> Unit)?
): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return liquidGlassOverlay(style)
    return liquidGlassElement(backdrop, style, onRefractionFailure)
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Modifier.liquidGlassElement(
    backdrop: LiquidGlassBackdrop,
    style: LiquidGlassStyle,
    onRefractionFailure: (() -> Unit)?
): Modifier = composed {
    var glassOrigin by remember { mutableStateOf<Offset?>(null) }
    val glassLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val lens = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        style.refractionHeight.value > 0f && style.refractionAmount.value != 0f
    ) {
        val refraction = remember {
            try {
                GlassLens()
            } catch (error: RuntimeException) {
                Log.w("LiquidGlass", "折射着色器初始化失败，将使用系统模糊", error)
                null
            }
        }
        if (refraction == null && onRefractionFailure != null) {
            SideEffect { onRefractionFailure() }
        }
        refraction
    } else {
        null
    }

    this
        .onGloballyPositioned { glassOrigin = it.positionInRoot() }
        .drawWithCache {
            val glassSize = size
            val radiusPx = style.cornerRadius.toPx().coerceIn(0f, glassSize.minDimension / 2f)
            val radius = CornerRadius(radiusPx)
            val heightPx = style.refractionHeight.toPx()
            val amountPx = style.refractionAmount.toPx()
            val blurPx = style.blurRadius.toPx().coerceAtLeast(0f)
            val dispersion = if (style.chromaticAberration) {
                style.dispersionStrength.coerceIn(0f, 1f)
            } else {
                0f
            }
            val hasRefraction = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                lens != null && heightPx > 0f && amountPx != 0f
            val pipeline = planGlassRenderPipeline(
                hasRefraction = hasRefraction,
                blurRadiusPx = blurPx,
                mirrorAtBounds = style.mirrorBackdropAtBounds,
                saturation = style.saturationBoost,
                brightness = style.brightnessBoost
            )

            // 镜像模式以卡片矩形作为模糊边界。其余样式录制外侧像素供折射和模糊采样。
            val maxShift = if (hasRefraction) kotlin.math.abs(amountPx) * (1f + dispersion) else 0f
            val inset = if (pipeline.mirrorAtBounds) 0 else ceil(maxShift + 3f * pipeline.blurRadiusPx).toInt()
            val insetPx = inset.toFloat()
            val layerSize = IntSize(
                glassSize.width.roundToInt() + inset * 2,
                glassSize.height.roundToInt() + inset * 2
            )

            var effect = if (pipeline.blurRadiusPx > 0f) {
                val tileMode = if (pipeline.mirrorAtBounds) Shader.TileMode.MIRROR else Shader.TileMode.CLAMP
                AndroidRenderEffect.createBlurEffect(pipeline.blurRadiusPx, pipeline.blurRadiusPx, tileMode)
            } else {
                null
            }
            when (val stage = pipeline.colorStage) {
                GlassColorStage.None -> Unit
                is GlassColorStage.RefractionShader -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && lens != null) {
                        val refraction = lens.effect(
                            glassSize, insetPx, radiusPx, heightPx, amountPx, dispersion, style, stage
                        )
                        effect = effect?.let { AndroidRenderEffect.createChainEffect(refraction, it) } ?: refraction
                    }
                }
                is GlassColorStage.ExternalColorMatrix -> {
                    val filter = buildColorControlsFilter(stage.saturation, stage.brightness)
                    effect = effect?.let { AndroidRenderEffect.createColorFilterEffect(filter, it) }
                        ?: AndroidRenderEffect.createColorFilterEffect(filter)
                }
            }
            glassLayer.clip = true
            glassLayer.topLeft = IntOffset(-inset, -inset)
            glassLayer.renderEffect = effect?.asComposeRenderEffect()

            val outline = Path().apply {
                addRoundRect(RoundRect(Rect(Offset.Zero, glassSize), radius))
            }
            val borderPx = style.borderWidth.toPx()
            val highlight = style.highlightAlpha.coerceIn(0f, 1f)
            val rimLight = glassRimLight(glassSize, highlight)

            onDrawWithContent {
                val sourceOrigin = backdrop.sourceOrigin
                val elementOrigin = glassOrigin
                if (sourceOrigin != null && elementOrigin != null) {
                    val relativeOrigin = elementOrigin - sourceOrigin
                    glassLayer.record(
                        density = this,
                        layoutDirection = layoutDirection,
                        size = layerSize
                    ) {
                        drawMirroredBackdrop(backdrop.graphicsLayer, Offset(insetPx, insetPx) - relativeOrigin)
                    }
                    if (hasRefraction) {
                        // 由着色器裁剪。画布提前裁剪会将折射所需的外侧像素排除。
                        drawLayer(glassLayer)
                    } else {
                        clipPath(outline) { drawLayer(glassLayer) }
                    }
                    if (style.tintAlpha > 0f) {
                        clipPath(outline) { drawRect(style.tintColor, alpha = style.tintAlpha) }
                    }
                }

                if (highlight > 0f) drawGlassRim(rimLight, radiusPx, borderPx)
                drawContent()
            }
        }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class GlassLens {
    private val shader = RuntimeShader(REFRACTION_SHADER_AGSL)

    fun effect(
        size: Size,
        inset: Float,
        radius: Float,
        height: Float,
        amount: Float,
        dispersion: Float,
        style: LiquidGlassStyle,
        colorStage: GlassColorStage.RefractionShader
    ): AndroidRenderEffect {
        shader.setFloatUniform("glassSize", size.width, size.height)
        shader.setFloatUniform("sampleInset", inset)
        shader.setFloatUniform("cornerRadius", radius)
        shader.setFloatUniform("refractionHeight", height)
        shader.setFloatUniform("refractionAmount", amount)
        shader.setFloatUniform("depthEffect", if (style.depthEffect) 1f else 0f)
        shader.setFloatUniform("dispersionStrength", dispersion)
        shader.setFloatUniform("mirrorBackdropAtBounds", if (style.mirrorBackdropAtBounds) 1f else 0f)
        shader.setFloatUniform("saturationBoost", colorStage.saturation)
        shader.setFloatUniform("brightnessBoost", colorStage.brightness)
        return AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
    }
}

private fun Modifier.liquidGlassOverlay(style: LiquidGlassStyle): Modifier = drawWithCache {
    val radius = style.cornerRadius.toPx().coerceIn(0f, size.minDimension / 2f)
    val borderWidth = style.borderWidth.toPx()
    val highlight = style.highlightAlpha.coerceIn(0f, 1f)
    val rimLight = glassRimLight(size, highlight)
    onDrawWithContent {
        if (style.tintAlpha > 0f) {
            drawRoundRect(style.tintColor, cornerRadius = CornerRadius(radius), alpha = style.tintAlpha)
        }
        if (highlight > 0f) drawGlassRim(rimLight, radius, borderWidth)
        drawContent()
    }
}

private fun glassRimLight(size: Size, highlight: Float): Brush = Brush.linearGradient(
    0f to Color.White.copy(alpha = highlight),
    0.30f to Color.White.copy(alpha = highlight * 0.28f),
    0.56f to Color.White.copy(alpha = highlight * 0.08f),
    0.83f to Color.White.copy(alpha = highlight * 0.62f),
    1f to Color.White.copy(alpha = highlight * 0.8f),
    end = Offset(size.width, size.height)
)

private fun DrawScope.drawGlassRim(brightness: Brush, radius: Float, width: Float) {
    if (width <= 0f || size.minDimension <= width) return
    drawRoundRect(
        brush = brightness,
        topLeft = Offset(width / 2f, width / 2f),
        size = Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius((radius - width / 2f).coerceAtLeast(0f)),
        style = Stroke(width = width)
    )
}

// 以真实背景边缘镜像延拓采样层，再做模糊和折射，避免插入透明像素。
private fun DrawScope.drawMirroredBackdrop(layer: GraphicsLayer, origin: Offset) {
    val width = layer.size.width.toFloat()
    val height = layer.size.height.toFloat()
    if (width <= 0f || height <= 0f) return

    val firstColumn = floor(-origin.x / width).toInt()
    val lastColumn = ceil((size.width - origin.x) / width).toInt() - 1
    val firstRow = floor(-origin.y / height).toInt()
    val lastRow = ceil((size.height - origin.y) / height).toInt() - 1
    val tileCenter = Offset(width / 2f, height / 2f)

    for (row in firstRow..lastRow) {
        val scaleY = if (row % 2 == 0) 1f else -1f
        for (column in firstColumn..lastColumn) {
            val scaleX = if (column % 2 == 0) 1f else -1f
            withTransform({
                translate(origin.x + column * width, origin.y + row * height)
                scale(scaleX, scaleY, pivot = tileCenter)
            }) {
                clipRect(right = width, bottom = height) { drawLayer(layer) }
            }
        }
    }
}

/**
 * 构建一个"饱和度 + 亮度"调色用的 ColorFilter，等价于 Kyant0 backdrop 库
 * effects/ColorFilter.kt 里的 colorControls() 实现思路：用标准的饱和度矩阵
 * （基于 ITU-R BT.601 亮度权重 0.213/0.715/0.072）叠加一个亮度偏移。
 */
private fun buildColorControlsFilter(
    saturation: Float,
    brightness: Float
): android.graphics.ColorFilter {
    val invSat = 1f - saturation
    val r = 0.213f * invSat
    val g = 0.715f * invSat
    val b = 0.072f * invSat
    val brightnessOffset = brightness * 255f

    val matrix = floatArrayOf(
        r + saturation, g, b, 0f, brightnessOffset,
        r, g + saturation, b, 0f, brightnessOffset,
        r, g, b + saturation, 0f, brightnessOffset,
        0f, 0f, 0f, 1f, 0f
    )
    return android.graphics.ColorMatrixColorFilter(matrix)
}
