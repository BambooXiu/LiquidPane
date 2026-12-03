package com.example.liquidpane

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.liquidpane.liquidglass.LiquidGlassStyle
import java.util.Locale
import kotlin.math.roundToInt

private class GlassParameter(
    val label: String,
    val property: String,
    val range: ClosedFloatingPointRange<Float>,
    val stepsPerUnit: Int,
    val inDp: Boolean,
    val read: (LiquidGlassStyle) -> Float,
    val write: (LiquidGlassStyle, Float) -> LiquidGlassStyle
) {
    val sliderSteps = ((range.endInclusive - range.start) * stepsPerUnit).roundToInt() - 1

    fun snap(value: Float): Float =
        ((value * stepsPerUnit).roundToInt().toFloat() / stepsPerUnit).coerceIn(range)

    fun display(value: Float): String {
        val displayValue = if (inDp) value else value * 100f
        val number = String.format(Locale.ROOT, "%.1f", displayValue).removeSuffix(".0")
        return number + if (inDp) " dp" else "%"
    }

    fun kotlinValue(value: Float): String =
        if (inDp) "${value.toString().removeSuffix(".0")}.dp" else "${value}f"
}

private val glassParameters = listOf(
    GlassParameter("描边亮度", "highlightAlpha", 0f..1f, 100, false, { it.highlightAlpha }) {
        style, value -> style.copy(highlightAlpha = value)
    },
    GlassParameter("描边宽度", "borderWidth", 0f..6f, 10, true, { it.borderWidth.value }) {
        style, value -> style.copy(borderWidth = value.dp)
    },
    GlassParameter("色散程度", "dispersionStrength", 0f..1f, 200, false, { it.dispersionStrength }) {
        style, value -> style.copy(dispersionStrength = value)
    },
    GlassParameter("高斯模糊", "blurRadius", 0f..48f, 1, true, { it.blurRadius.value }) {
        style, value -> style.copy(blurRadius = value.dp)
    },
    GlassParameter("折射带宽", "refractionHeight", 0f..40f, 1, true, { it.refractionHeight.value }) {
        style, value -> style.copy(refractionHeight = value.dp)
    },
    GlassParameter("折射位移", "refractionAmount", 0f..52f, 1, true, { it.refractionAmount.value }) {
        style, value -> style.copy(refractionAmount = value.dp)
    },
    GlassParameter("饱和度", "saturationBoost", 0f..2.5f, 100, false, { it.saturationBoost }) {
        style, value -> style.copy(saturationBoost = value)
    },
    GlassParameter("亮度偏移", "brightnessBoost", -0.35f..0.35f, 100, false, { it.brightnessBoost }) {
        style, value -> style.copy(brightnessBoost = value)
    },
    GlassParameter("染色强度", "tintAlpha", 0f..1f, 100, false, { it.tintAlpha }) {
        style, value -> style.copy(tintAlpha = value)
    }
)

@Composable
internal fun rememberGlassStyle(default: LiquidGlassStyle): MutableState<LiquidGlassStyle> {
    val saver = listSaver<LiquidGlassStyle, Float>(
        save = { style -> glassParameters.map { it.read(style) } },
        restore = { values ->
            glassParameters.zip(values).fold(default) { style, (parameter, value) ->
                parameter.write(style, parameter.snap(value))
            }
        }
    )
    return rememberSaveable(stateSaver = saver) { mutableStateOf(default) }
}

private fun LiquidGlassStyle.toKotlin(): String = buildString {
    appendLine("LiquidGlassStyle(")
    appendLine("    cornerRadius = ${cornerRadius.value.toString().removeSuffix(".0")}.dp,")
    for (parameter in glassParameters) {
        appendLine("    ${parameter.property} = ${parameter.kotlinValue(parameter.read(this@toKotlin))},")
    }
    val tintArgb = tintColor.toArgb().toUInt().toString(16).uppercase(Locale.ROOT).padStart(8, '0')
    appendLine("    tintColor = Color(0x$tintArgb),")
    appendLine("    depthEffect = $depthEffect,")
    appendLine("    chromaticAberration = $chromaticAberration,")
    appendLine("    mirrorBackdropAtBounds = $mirrorBackdropAtBounds,")
    append(")")
}

@Composable
internal fun GlassControls(
    style: LiquidGlassStyle,
    backend: GlassBackend,
    default: LiquidGlassStyle,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    updateStyle: ((LiquidGlassStyle) -> LiquidGlassStyle) -> Unit,
    maxPanelHeight: Dp,
    modifier: Modifier = Modifier
) {
    val panelColor = Color(0xF2141D2B)
    val accent = Color(0xFFB9D8FF)

    if (!expanded) {
        Surface(
            onClick = { onExpandedChange(true) },
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(24.dp),
            color = panelColor,
            contentColor = Color.White
        ) {
            Text(
                if (backend == GlassBackend.SystemBlur || backend == GlassBackend.Overlay) {
                    "调节参数 · 兼容模式"
                } else {
                    "调节参数"
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                style = MaterialTheme.typography.labelLarge
            )
        }
        return
    }

    val scrollState = rememberScrollState()
    // 空间不足时让标题也能滚动，为完整滑条让出空间。
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val scrollWholePanel = maxPanelHeight < 144.dp * fontScale
    val clipboard = LocalContext.current.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val actions = ButtonDefaults.textButtonColors(
        contentColor = accent,
        disabledContentColor = Color(0xFF8090A4)
    )
    Surface(
        modifier = modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(max = maxPanelHeight),
        shape = RoundedCornerShape(20.dp),
        color = panelColor,
        contentColor = Color.White
    ) {
        Column(if (scrollWholePanel) Modifier.verticalScroll(scrollState) else Modifier) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "玻璃参数",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall
                )
                TextButton(
                    onClick = { updateStyle { default } },
                    enabled = style != default,
                    colors = actions
                ) { Text("恢复默认") }
                TextButton(
                    onClick = {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("LiquidGlassStyle", style.toKotlin()))
                    },
                    enabled = clipboard != null,
                    colors = actions
                ) { Text("复制") }
                TextButton(onClick = { onExpandedChange(false) }, colors = actions) { Text("收起") }
            }
            Text(
                backend.label,
                modifier = Modifier.padding(start = 14.dp, bottom = 6.dp),
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
            HorizontalDivider(color = Color(0xFF374559))
            val sliderColors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = Color(0xFF40536E),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            )
            val slidersModifier = if (scrollWholePanel) {
                Modifier
            } else {
                Modifier.weight(1f, fill = false).verticalScroll(scrollState)
            }
            Column(slidersModifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                for (parameter in glassParameters) {
                    val value = parameter.read(style)
                    val displayValue = parameter.display(value)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            parameter.label,
                            modifier = Modifier.width(70.dp),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Slider(
                            value = value,
                            enabled = backend.applies(parameter.property),
                            onValueChange = { raw ->
                                val next = parameter.snap(raw)
                                updateStyle { current ->
                                    if (next == parameter.read(current)) current else parameter.write(current, next)
                                }
                            },
                            valueRange = parameter.range,
                            steps = parameter.sliderSteps,
                            colors = sliderColors,
                            modifier = Modifier.weight(1f).semantics {
                                contentDescription = parameter.label
                                stateDescription = displayValue
                            }
                        )
                        Text(
                            displayValue,
                            modifier = Modifier.width(60.dp),
                            textAlign = TextAlign.End,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}
