/*
 * MainActivity.kt
 * ------------------------------------------------------------------------------------------
 * LiquidPane 的入口 Activity，展示 3 个使用场景：
 *   1. 卡片示例（Card Example）：可拖动的背景与固定的玻璃卡片
 *   2. 悬浮按钮示例（Floating Action Button）：可在风景照上自由拖动的玻璃按钮
 *   3. 底部导航示例（Bottom Navigation）：横跨屏幕底部的玻璃导航栏
 *
 * 对应 liquid-glass-react README 里的 Card Example / Button Example 效果。
 * ------------------------------------------------------------------------------------------
 */

package com.example.liquidpane

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.liquidpane.liquidglass.LiquidGlassBackdrop
import com.example.liquidpane.liquidglass.LiquidGlassStyle
import com.example.liquidpane.liquidglass.liquidGlass
import com.example.liquidpane.liquidglass.liquidGlassSource
import com.example.liquidpane.liquidglass.rememberLiquidGlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                LiquidPaneApp()
            }
        }
    }
}

private val glassButtonSize = 92.dp

private val defaultSceneStyles = listOf(
    LiquidGlassStyle(
        cornerRadius = 28.dp,
        // Android 会将此半径换算为标准差，34dp 约等于参考页的 CSS blur(20px)。
        blurRadius = 34.dp,
        refractionHeight = 16.dp,
        refractionAmount = 18.dp,
        saturationBoost = 1.38f,
        tintColor = Color(0xFF0C1724),
        tintAlpha = 0.10f,
        highlightAlpha = 0.36f,
        borderWidth = 0.8.dp,
        dispersionStrength = 0.035f,
        mirrorBackdropAtBounds = true
    ),
    LiquidGlassStyle(
        cornerRadius = glassButtonSize / 2,
        blurRadius = 2.dp,
        refractionHeight = 26.dp,
        refractionAmount = 33.dp,
        saturationBoost = 1.3f,
        tintAlpha = 0.06f,
        highlightAlpha = 0.80f,
        borderWidth = 1.5.dp,
        dispersionStrength = 0.20f
    ),
    LiquidGlassStyle(
        cornerRadius = 36.dp,
        blurRadius = 6.dp,
        refractionHeight = 12.dp,
        refractionAmount = 16.dp,
        saturationBoost = 1.25f,
        tintColor = Color(0xFF0C1724),
        tintAlpha = 0.24f
    )
)

@Composable
fun LiquidPaneApp() {
    var selectedScene by rememberSaveable { mutableIntStateOf(0) }
    var controlsExpanded by rememberSaveable { mutableStateOf(false) }
    val styles = defaultSceneStyles.map { rememberGlassStyle(it) }
    var style by styles[selectedScene]

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF101014)) {
        Box(Modifier.fillMaxSize()) {
            when (selectedScene) {
                0 -> CardExampleScene(style)
                1 -> FloatingButtonScene(style)
                else -> BottomNavigationScene(style)
            }

            Column(
                Modifier.matchParentSize().windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                SceneSwitcher(
                    current = selectedScene,
                    onSwitchScene = { selectedScene = it },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val previewClearance = when (selectedScene) {
                        0 -> 12.dp
                        1 -> 56.dp
                        else -> 104.dp
                    }
                    // 先留出调参标题和至少一条滑条的高度，剩余空间再让给预览。
                    val minControlsHeight = if (controlsExpanded) 104.dp else 48.dp
                    val bottomPadding = previewClearance
                        .coerceAtMost((maxHeight - minControlsHeight).coerceAtLeast(0.dp))
                    val panelHeight = (maxHeight * 0.44f)
                        .coerceIn(104.dp, 344.dp)
                        .coerceAtMost(maxHeight - bottomPadding)

                    GlassControls(
                        style = style,
                        default = defaultSceneStyles[selectedScene],
                        expanded = controlsExpanded,
                        onExpandedChange = { controlsExpanded = it },
                        updateStyle = { transform -> style = transform(style) },
                        maxPanelHeight = panelHeight,
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .padding(start = 12.dp, end = 12.dp, bottom = bottomPadding)
                    )
                }
            }
        }
    }
}

// ============================================================================================
// 场景 1：卡片示例（Card Example）
// 拖动背景观察固定玻璃卡片的折射和色散。
// ============================================================================================

private const val CardHorizontalPanLimit = 0.24f
private val cardPhotos = listOf(
    R.drawable.landscape_lake_louise,
    R.drawable.landscape_banff,
    R.drawable.landscape_waterfall,
    R.drawable.landscape_canyon,
    R.drawable.landscape_coast
)

@Composable
private fun CardExampleScene(style: LiquidGlassStyle) {
    val backdrop = rememberLiquidGlassBackdrop()
    // 横坐标以视口宽度为单位，纵坐标以一张照片的高度为单位。
    var pan by remember { mutableStateOf(Offset(0f, 0.42f)) }
    val textShadow = Shadow(Color.Black.copy(alpha = 0.8f), offset = Offset(0f, 1f), blurRadius = 5f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    pan = Offset(
                        x = (pan.x + dragAmount.x / size.width)
                            .coerceIn(-CardHorizontalPanLimit, CardHorizontalPanLimit),
                        y = (pan.y - dragAmount.y / size.height)
                            .coerceIn(0f, cardPhotos.lastIndex.toFloat())
                    )
                }
            }
    ) {
        CardBackdrop(
            backdrop = backdrop,
            pan = { pan },
            modifier = Modifier.matchParentSize()
        )

        // ---- 玻璃卡片：叠加在背景之上 ----
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .shadow(12.dp, RoundedCornerShape(style.cornerRadius), clip = false)
                .liquidGlass(backdrop, style)
                .padding(24.dp)
        ) {
            Text(
                text = "液态玻璃卡片",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall.copy(shadow = textShadow)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "拖动连续风景照，观察画面经过玻璃边缘时的折射和色散。",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium.copy(shadow = textShadow)
            )
        }
    }
}

@Composable
private fun CardBackdrop(
    backdrop: LiquidGlassBackdrop,
    pan: () -> Offset,
    modifier: Modifier
) {
    val resources = LocalContext.current.resources
    val firstPhoto by remember(pan) { derivedStateOf { pan().y.toInt() } }
    var photos by remember(resources) { mutableStateOf<Map<Int, ImageBitmap>>(emptyMap()) }

    LaunchedEffect(resources, firstPhoto) {
        val nearby = listOf(firstPhoto, firstPhoto + 1, firstPhoto - 1, firstPhoto + 2)
            .filter { it in cardPhotos.indices }
        val retained = photos.filterKeys { it in nearby }.toMutableMap()
        if (retained.isNotEmpty()) photos = retained.toMap()
        for (index in nearby) {
            if (index in retained) continue
            retained[index] = withContext(Dispatchers.IO) {
                ImageBitmap.imageResource(resources, cardPhotos[index])
            }
            photos = retained.toMap()
        }
    }

    Box(
        modifier
            .liquidGlassSource(backdrop)
            .drawWithCache {
                val panelHeight = size.height.roundToInt().coerceAtLeast(1)
                val coverWidth = size.width * (1f + 2f * CardHorizontalPanLimit)
                val loadedPhotos = photos
                val drawSizes = loadedPhotos.mapValues { (_, photo) ->
                    val scale = maxOf(coverWidth / photo.width, panelHeight.toFloat() / photo.height)
                    IntSize(ceil(photo.width * scale).toInt(), ceil(photo.height * scale).toInt())
                }

                onDrawBehind {
                    val position = pan()
                    val scrollPx = (position.y * panelHeight).roundToInt()
                    val first = scrollPx / panelHeight
                    val last = minOf(first + 1, cardPhotos.lastIndex)
                    clipRect {
                        for (index in first..last) {
                            val panelTop = index * panelHeight - scrollPx
                            // 快速拖到尚未载入的照片时，先显示最近的已载入照片。
                            val sourceIndex = if (index in loadedPhotos) index else {
                                loadedPhotos.keys.minByOrNull { abs(it - index) } ?: continue
                            }
                            val photoSize = drawSizes.getValue(sourceIndex)
                            val left = (size.width - photoSize.width) / 2f + position.x * size.width
                            val top = panelTop + (panelHeight - photoSize.height) / 2f
                            // 只绘制可见的两张照片，按照整数像素裁剪接缝。
                            clipRect(top = panelTop.toFloat(), bottom = (panelTop + panelHeight).toFloat()) {
                                drawImage(
                                    image = loadedPhotos.getValue(sourceIndex),
                                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                                    dstSize = photoSize,
                                    filterQuality = FilterQuality.Medium
                                )
                            }
                        }
                    }
                }
            }
    )
}

// ============================================================================================
// 场景 2：悬浮按钮可以沿任意方向拖动，背景可以独立上下滚动。
// ============================================================================================

@Composable
private fun FloatingButtonScene(style: LiquidGlassStyle) {
    val backdrop = rememberLiquidGlassBackdrop()
    var position by remember { mutableStateOf(Offset(0.55f, 0.37f)) }
    var pressed by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LandscapeBackdrop(backdrop)
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xB8101723)
        ) {
            Text(
                text = "拖动按钮，或上下滑动背景",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium
            )
        }

        BoxWithConstraints(
            Modifier
                .matchParentSize()
                .statusBarsPadding()
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 72.dp, bottom = 12.dp)
        ) {
            val density = LocalDensity.current
            val travel = with(density) {
                Offset(
                    (maxWidth - glassButtonSize).toPx().coerceAtLeast(0f),
                    (maxHeight - glassButtonSize).toPx().coerceAtLeast(0f)
                )
            }
            val buttonFrame = Modifier
                .absoluteOffset {
                    IntOffset(
                        (position.x * travel.x).roundToInt(),
                        (position.y * travel.y).roundToInt()
                    )
                }
                .size(glassButtonSize)
            LiquidGlassFab(
                backdrop = backdrop,
                style = style,
                pressed = pressed,
                modifier = buttonFrame
            )

            // 独立裁剪触摸层。玻璃图层仍可在按钮外取样，透明圆角也能开始滚动照片。
            Box(
                buttonFrame.clip(CircleShape)
                    .pointerInput(travel) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            pressed = true
                            try {
                                drag(down.id) { change ->
                                    val delta = change.positionChange()
                                    change.consume()
                                    position = Offset(
                                        (position.x + delta.x / travel.x.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                        (position.y + delta.y / travel.y.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    )
                                }
                            } finally {
                                pressed = false
                            }
                        }
                    }
            )
        }

    }
}

@Composable
private fun LiquidGlassFab(
    backdrop: LiquidGlassBackdrop,
    style: LiquidGlassStyle,
    pressed: Boolean,
    modifier: Modifier
) {
    val iconScale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "glass_button_press"
    )

    val renderedStyle = if (pressed) {
        style.copy(highlightAlpha = (style.highlightAlpha * (0.93f / 0.80f)).coerceAtMost(1f))
    } else {
        style
    }
    Box(
        modifier = modifier
            .shadow(10.dp, CircleShape, clip = false)
            .liquidGlass(backdrop, renderedStyle),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = "拖动液态玻璃按钮",
            modifier = Modifier.scale(iconScale),
            tint = Color.White
        )
    }
}

// ============================================================================================
// 场景 3：底部导航示例（Bottom Navigation）
// 一条横跨屏幕底部的玻璃导航栏，背后是无间距拼接的风景照。
// ============================================================================================

private data class NavItem(val label: String, val icon: ImageVector)

private val navItems = listOf(
    NavItem("首页", Icons.Filled.Home),
    NavItem("消息", Icons.Filled.Notifications),
    NavItem("我的", Icons.Filled.Person),
    NavItem("设置", Icons.Filled.Settings)
)

private val galleryPhotos = listOf(
    R.drawable.landscape_banff,
    R.drawable.landscape_waterfall,
    R.drawable.landscape_canyon,
    R.drawable.landscape_coast
)

@Composable
private fun BottomNavigationScene(style: LiquidGlassStyle) {
    val backdrop = rememberLiquidGlassBackdrop()
    var selectedTab by remember { mutableIntStateOf(0) }

    Box(modifier = Modifier.fillMaxSize()) {
        LandscapeBackdrop(backdrop)

        // ---- 底部玻璃导航栏 ----
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .height(72.dp)
                .liquidGlass(backdrop, style)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            navItems.forEachIndexed { index, item ->
                val selected = index == selectedTab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = selected,
                            onClick = { selectedTab = index },
                            role = Role.Tab
                        )
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = if (selected) Color.White else Color.White.copy(alpha = 0.55f)
                    )
                    Text(
                        text = item.label,
                        color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun LandscapeBackdrop(backdrop: LiquidGlassBackdrop) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .liquidGlassSource(backdrop)
    ) {
        items(galleryPhotos, key = { it }) { photo ->
            Image(
                painter = painterResource(photo),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().fillParentMaxHeight(),
                contentScale = ContentScale.Crop
            )
        }
    }
}

private val sceneNames = listOf("卡片", "悬浮按钮", "底部导航")

@Composable
private fun SceneSwitcher(current: Int, onSwitchScene: (Int) -> Unit, modifier: Modifier) {
    Surface(
        modifier = modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(28.dp),
        color = Color(0xE6101723)
    ) {
        Row(
            modifier = Modifier
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sceneNames.forEachIndexed { index, label ->
                val selected = index == current
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (selected) Color(0xFFE7F1FF) else Color.Transparent)
                        .selectable(
                            selected = selected,
                            onClick = { onSwitchScene(index) },
                            role = Role.Tab
                        )
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) Color(0xFF172536) else Color.White,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
