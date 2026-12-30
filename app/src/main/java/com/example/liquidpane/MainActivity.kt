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

import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.util.Log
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
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.liquidpane.liquidglass.LiquidGlassBackdrop
import com.example.liquidpane.liquidglass.LiquidGlassStyle
import com.example.liquidpane.liquidglass.compat.PhotoPlacement
import com.example.liquidpane.liquidglass.compat.PhotoSize
import com.example.liquidpane.liquidglass.compat.PixelRect
import com.example.liquidpane.liquidglass.compat.cardPhotoPlacements
import com.example.liquidpane.liquidglass.compat.centerCrop
import com.example.liquidpane.liquidglass.compat.decodePhotoResource
import com.example.liquidpane.liquidglass.liquidGlassSource
import com.example.liquidpane.liquidglass.rememberLiquidGlassBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val debugBackend = if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            intent.getStringExtra("glass_backend")
        } else {
            null
        }
        setContent {
            MaterialTheme {
                LiquidPaneApp(debugBackend)
            }
        }
    }
}

private val glassButtonSize = 92.dp
private val normalizedOffsetSaver = listSaver<Offset, Float>(
    save = { listOf(it.x, it.y) },
    restore = { Offset(it[0], it[1]) }
)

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
fun LiquidPaneApp(debugBackend: String? = null) {
    var selectedScene by rememberSaveable { mutableIntStateOf(0) }
    var controlsExpanded by rememberSaveable { mutableStateOf(false) }
    val styles = defaultSceneStyles.map { rememberGlassStyle(it) }
    var style by styles[selectedScene]
    val session = remember(selectedScene, debugBackend) { GlassSceneSession(debugBackend) }
    val sceneStates = rememberSaveableStateHolder()

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF101014)) {
        Box(Modifier.fillMaxSize()) {
            sceneStates.SaveableStateProvider(selectedScene) {
                when (selectedScene) {
                    0 -> CardExampleScene(style, session)
                    1 -> FloatingButtonScene(style, session)
                    else -> BottomNavigationScene(style, session)
                }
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
                    val minControlsHeight = if (controlsExpanded) {
                        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                        (104.dp * fontScale).coerceAtMost(344.dp)
                    } else {
                        48.dp
                    }
                    val bottomPadding = previewClearance
                        .coerceAtMost((maxHeight - minControlsHeight).coerceAtLeast(0.dp))
                    val panelHeight = (maxHeight * 0.44f)
                        .coerceIn(minControlsHeight, 344.dp)
                        .coerceAtMost(maxHeight - bottomPadding)

                    GlassControls(
                        style = style,
                        backend = session.backend,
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
private val cardBackgrounds = listOf(
    R.drawable.glass_test_gray,
    R.drawable.glass_test_detail,
    R.drawable.glass_test_grid,
    R.drawable.glass_test_color,
    R.drawable.landscape_canyon
)

@Composable
private fun CardExampleScene(style: LiquidGlassStyle, session: GlassSceneSession) {
    val backdrop = rememberLiquidGlassBackdrop()
    // 横坐标以视口宽度为单位，纵坐标以一张照片的高度为单位。
    var pan by rememberSaveable(stateSaver = normalizedOffsetSaver) {
        mutableStateOf(Offset(0f, 0.42f))
    }
    val firstPhoto by remember { derivedStateOf { pan.y.toInt() } }
    val showComposeBackdrop = session.backend.rendersBackdropInCompose
    val cardBackdropSample = session.cardBackdropMinimumSample
    val photos = if (cardBackdropSample != null) {
        rememberCardPhotos(firstPhoto, minimumSample = cardBackdropSample)
    } else {
        emptyMap()
    }
    val resourceSizes = if (session.usePhotoRenderer) rememberPhotoSizes(cardBackgrounds) else emptyMap()
    val photoSizes = remember(photos) { photos.mapValues { (_, photo) -> PhotoSize(photo.width, photo.height) } }
    val placements: (PixelRect) -> List<PhotoPlacement> = { viewport ->
        val current = pan
        cardPhotoPlacements(viewport, cardBackgrounds, photoSizes, current.x, current.y, CardHorizontalPanLimit)
    }
    val resourceSizesByIndex = remember(resourceSizes) {
        cardBackgrounds.mapIndexedNotNull { index, id -> resourceSizes[id]?.let { index to it } }.toMap()
    }
    val renderPlacements: (PixelRect) -> List<PhotoPlacement> = { viewport ->
        val current = pan
        cardPhotoPlacements(viewport, cardBackgrounds, resourceSizesByIndex, current.x, current.y, CardHorizontalPanLimit)
    }
    val textShadow = Shadow(Color.Black.copy(alpha = 0.8f), offset = Offset(0f, 1f), blurRadius = 5f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned(session::positionScene)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    pan = Offset(
                        x = (pan.x + dragAmount.x / size.width)
                            .coerceIn(-CardHorizontalPanLimit, CardHorizontalPanLimit),
                        y = (pan.y - dragAmount.y / size.height)
                            .coerceIn(0f, cardBackgrounds.lastIndex.toFloat())
                    )
                }
            }
    ) {
        if (showComposeBackdrop) {
            CardBackdrop(backdrop, photos, placements, Modifier.matchParentSize())
        }
        CompatPhotoLayer(session, style, cardBackgrounds, renderPlacements)

        // ---- 玻璃卡片：叠加在背景之上 ----
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .then(
                    if (session.backend == GlassBackend.Gles) Modifier
                    else Modifier.shadow(12.dp, RoundedCornerShape(style.cornerRadius), clip = false)
                )
                // 系统模糊需要在有照片可采样后再初始化。
                .sceneGlass(session, backdrop, style, backdropAvailable = photos.isNotEmpty())
                .padding(24.dp)
        ) {
            Text(
                text = "液态玻璃卡片",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall.copy(shadow = textShadow)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "拖动灰阶、网格和细字测试图，观察玻璃的模糊和折射。",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium.copy(shadow = textShadow)
            )
        }
    }
}

private data class CardPhoto(val image: ImageBitmap, val minimumSample: Int)

@Composable
private fun rememberCardPhotos(firstPhoto: Int, minimumSample: Int): Map<Int, ImageBitmap> {
    val resources = LocalContext.current.resources
    var photos by remember(resources) { mutableStateOf<Map<Int, CardPhoto>>(emptyMap()) }
    LaunchedEffect(resources, firstPhoto, minimumSample) {
        val nearby = listOf(firstPhoto, firstPhoto + 1, firstPhoto - 1, firstPhoto + 2)
            .filter { it in cardBackgrounds.indices }
        val retained = photos.filterKeys { it in nearby }.toMutableMap()
        if (retained.isNotEmpty()) photos = retained.toMap()
        for (index in nearby) {
            if (retained[index]?.minimumSample == minimumSample) continue
            val photo = loadBackdropPhoto(
                resources, cardBackgrounds[index], minimumSample = minimumSample
            ) ?: continue
            retained[index] = CardPhoto(photo, minimumSample)
            photos = retained.toMap()
        }
    }
    return remember(photos) { photos.mapValues { (_, photo) -> photo.image } }
}

internal inline fun <T> runBackdropPhotoDecode(
    onFailure: (Throwable) -> Unit = {},
    decode: () -> T
): T? = try {
    decode()
} catch (error: CancellationException) {
    throw error
} catch (error: OutOfMemoryError) {
    onFailure(error)
    null
} catch (error: RuntimeException) {
    onFailure(error)
    null
}

private suspend fun loadBackdropPhoto(
    resources: Resources,
    id: Int,
    minimumSample: Int = 1
): ImageBitmap? = withContext(Dispatchers.IO) {
    runBackdropPhotoDecode(onFailure = { Log.w("LiquidPane", "背景照片加载失败：$id", it) }) {
        decodePhotoResource(resources, id, minimumSample = minimumSample).asImageBitmap()
    }
}

internal inline fun <T> forEachAvailableBackdropPhoto(
    placements: List<PhotoPlacement>,
    photosByResource: Map<Int, T>,
    draw: (photo: T, placement: PhotoPlacement) -> Unit
) {
    for (placement in placements) {
        val photo = photosByResource[placement.resourceId] ?: continue
        draw(photo, placement)
    }
}

@Composable
private fun CardBackdrop(
    backdrop: LiquidGlassBackdrop,
    photos: Map<Int, ImageBitmap>,
    placements: (PixelRect) -> List<PhotoPlacement>,
    modifier: Modifier
) {
    val byResource = remember(photos) { photos.mapKeys { (index, _) -> cardBackgrounds[index] } }
    Box(
        modifier
            .liquidGlassSource(backdrop)
            .drawWithCache {
                val viewport = PixelRect(0f, 0f, size.width, size.height)
                onDrawBehind {
                    forEachAvailableBackdropPhoto(placements(viewport), byResource) { photo, placement ->
                        val image = placement.destination
                        clipRect(top = placement.clip.top, bottom = placement.clip.bottom) {
                            drawImage(
                                image = photo,
                                dstOffset = IntOffset(image.left.roundToInt(), image.top.roundToInt()),
                                dstSize = IntSize(image.width.roundToInt(), image.height.roundToInt()),
                                filterQuality = FilterQuality.Medium
                            )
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
private fun FloatingButtonScene(style: LiquidGlassStyle, session: GlassSceneSession) {
    val backdrop = rememberLiquidGlassBackdrop()
    var position by rememberSaveable(stateSaver = normalizedOffsetSaver) {
        mutableStateOf(Offset(0.55f, 0.37f))
    }
    var pressed by remember { mutableStateOf(false) }

    val list = rememberLazyListState()
    val renderedStyle = if (pressed) {
        style.copy(highlightAlpha = (style.highlightAlpha * (0.93f / 0.80f)).coerceAtMost(1f))
    } else {
        style
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned(session::positionScene)) {
        CompatGalleryLayer(session, renderedStyle, list, buttonBackgrounds)
        GalleryBackdrop(backdrop, list, buttonBackgrounds, session.backend.rendersBackdropInCompose)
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
                style = renderedStyle,
                session = session,
                pressed = pressed,
                modifier = buttonFrame
            )

            // 独立裁剪触摸层。玻璃图层仍可在按钮外取样，透明圆角也能开始滚动背景。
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
    session: GlassSceneSession,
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

    Box(
        modifier = modifier
            .then(
                if (session.backend == GlassBackend.Gles) Modifier
                else Modifier.shadow(10.dp, CircleShape, clip = false)
            )
            .sceneGlass(session, backdrop, style),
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
// 一条横跨屏幕底部的玻璃导航栏，背后是无间距拼接的测试图。
// ============================================================================================

private data class NavItem(val label: String, val icon: ImageVector)

private val navItems = listOf(
    NavItem("首页", Icons.Filled.Home),
    NavItem("消息", Icons.Filled.Notifications),
    NavItem("我的", Icons.Filled.Person),
    NavItem("设置", Icons.Filled.Settings)
)

private val buttonBackgrounds = listOf(
    R.drawable.glass_test_grid,
    R.drawable.glass_test_color,
    R.drawable.glass_test_detail,
    R.drawable.landscape_canyon
)

private val navigationBackgrounds = listOf(
    R.drawable.glass_test_color,
    R.drawable.glass_test_gray,
    R.drawable.glass_test_detail,
    R.drawable.glass_test_grid,
    R.drawable.landscape_canyon
)

@Composable
private fun BottomNavigationScene(style: LiquidGlassStyle, session: GlassSceneSession) {
    val backdrop = rememberLiquidGlassBackdrop()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().onGloballyPositioned(session::positionScene)) {
        CompatGalleryLayer(session, style, list, navigationBackgrounds)
        GalleryBackdrop(backdrop, list, navigationBackgrounds, session.backend.rendersBackdropInCompose)

        // ---- 底部玻璃导航栏 ----
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .height(72.dp)
                .sceneGlass(session, backdrop, style)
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
private fun GalleryBackdrop(
    backdrop: LiquidGlassBackdrop,
    list: LazyListState,
    backgrounds: List<Int>,
    showImages: Boolean
) {
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().then(
            if (showImages) Modifier.liquidGlassSource(backdrop) else Modifier
        )
    ) {
        items(backgrounds, key = { it }) { image ->
            val item = Modifier.fillMaxWidth().fillParentMaxHeight()
            if (!showImages) {
                Spacer(item)
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                val resources = LocalContext.current.resources
                var bitmap by remember(resources, image) { mutableStateOf<ImageBitmap?>(null) }
                LaunchedEffect(resources, image) {
                    bitmap = loadBackdropPhoto(resources, image)
                }
                val loaded = bitmap
                if (loaded == null) Spacer(item)
                else Image(loaded, null, item, contentScale = ContentScale.Crop)
            } else {
                Image(painterResource(image), null, item, contentScale = ContentScale.Crop)
            }
        }
    }
}

@Composable
private fun BoxScope.CompatGalleryLayer(
    session: GlassSceneSession,
    style: LiquidGlassStyle,
    list: LazyListState,
    backgrounds: List<Int>
) {
    if (!session.usePhotoRenderer) return
    val sizes = rememberPhotoSizes(backgrounds)
    CompatPhotoLayer(session, style, backgrounds) { viewport ->
        list.layoutInfo.visibleItemsInfo.mapNotNull { item ->
            val id = backgrounds[item.index]
            val size = sizes[id] ?: return@mapNotNull null
            val top = item.offset.toFloat()
            val bottom = top + item.size
            val clip = PixelRect(0f, top.coerceAtLeast(0f), viewport.width, bottom.coerceAtMost(viewport.height))
            if (clip.height <= 0f || size.width <= 0 || size.height <= 0) return@mapNotNull null
            val row = PixelRect(0f, top, viewport.width, bottom)
            PhotoPlacement(id, centerCrop(size.width, size.height, row), clip)
        }
    }
}

@Composable
private fun rememberPhotoSizes(ids: List<Int>): Map<Int, PhotoSize> {
    val resources = LocalContext.current.resources
    var sizes by remember(resources) { mutableStateOf<Map<Int, PhotoSize>>(emptyMap()) }
    LaunchedEffect(resources, ids) {
        sizes = withContext(Dispatchers.IO) {
            ids.associateWith { id ->
                val bounds = BitmapFactory.Options().apply {
                    inScaled = false
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeResource(resources, id, bounds)
                PhotoSize(bounds.outWidth, bounds.outHeight)
            }
        }
    }
    return sizes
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
