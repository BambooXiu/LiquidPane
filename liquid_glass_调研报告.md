# Android "Liquid Glass"（液态玻璃）效果技术调研报告

> 调研日期：2026-11-30
> 参考起点：[rdev/liquid-glass-react](https://github.com/rdev/liquid-glass-react)（Web/React 实现）
> 核心对标目标：[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（库名 `backdrop`，Compose Multiplatform）
> 备选对比：[Mortd3kay/liquid-glass-android](https://github.com/Mortd3kay/liquid-glass-android)

---

## 0. 结论先行（TL;DR）

| 维度 | 结论 |
|---|---|
| 推荐方案 | **Kyant0/AndroidLiquidGlass（backdrop 库）**，理由见第 3 节 |
| 技术路线 | Jetpack Compose `GraphicsLayer` 快照背景 + `RuntimeShader`（AGSL）做 SDF 法线折射采样，`RenderEffect` 链式叠加模糊/色彩/色散 |
| 最低系统要求 | **Android 13（API 33, Tiramisu）** 才能使用 AGSL `RuntimeShader`；API 31-32 可退化为纯模糊，API 31 以下需要渐变模拟方案 |
| Demo 产出 | 一个可独立编译的 Android Gradle 工程，内含可直接复制移植的单文件 `LiquidGlass.kt` Compose 组件，含卡片 / 悬浮按钮 / 底部导航三个示例场景 |
| 验证状态 | LiquidPane 已通过 Java 21 下的调试版资源处理和 Kotlin 编译，复查命令见项目 README。 |

---

## 1. 两种技术路线的算法原理对比

### 1.1 liquid-glass-react（Web）的原理

`rdev/liquid-glass-react` 本质上是用两种 CSS/SVG 能力的组合来"伪造"折射感：

1. **`backdrop-filter: blur(...) saturate(...)`**：对元素背后的真实渗透背景做模糊和饱和度提升，这是 CSS 原生合成器能力，直接作用于屏幕像素，不需要开发者自己截图背景。
2. **SVG `<feDisplacementMap>` 位移贴图**：库会预先生成（或程序化绘制）一张"位移贴图"（displacement map），贴图里每个像素的 R/G 通道编码了该位置在 X/Y 方向应该偏移多少像素去采样背景。把这张贴图喂给 SVG filter 的 `feDisplacementMap`，再配合 `feColorMatrix` 之类节点，就能让边缘区域的背景内容产生"向内凹陷再向外凸起"的类玻璃折射视觉，同时该库通过多通道偏移模拟色差（chromatic aberration）。
3. **`elasticity`** 则是纯 JS 层面的弹性形变动画（鼠标/触摸交互时整体 scale/transform 带一点阻尼弹簧），和折射渲染本身无关，是交互层的"糖"。

这条路线的本质局限：**位移贴图是静态生成的近似形状**（通常是一个预渲染的凸透镜灰度图），并不是真正根据元素的圆角几何实时计算的"法线场"，所以형状变化（比如圆角大小、长宽比变化）时需要重新生成贴图，且边缘的折射曲线是固定造型，不能做到物理上精确的凸透镜效果；优点是实现成本极低，纯 CSS/SVG 即可落地，兼容所有支持 SVG filter 的浏览器。

### 1.2 Kyant0/AndroidLiquidGlass（backdrop）的原理

Android 端没有 CSS `backdrop-filter`，也没有现成的 SVG filter 管线，但 Android 13 起提供了 **AGSL（Android Graphics Shading Language，GLSL 的子集）**，可以通过 `android.graphics.RuntimeShader` 在 GPU 上对任意 `shader`（包括另一个图层的像素采样结果）做逐像素运算，并通过 `RenderEffect.createRuntimeShaderEffect` 挂到 Compose 的 `graphicsLayer` 上。backdrop 库正是利用这套管线，**用解析几何实时计算"圆角矩形的有符号距离场（SDF）+ 法线方向"，然后据此对背景纹理做位移采样**，从而得到比静态位移贴图更真实、且对任意圆角参数都自适应的折射效果。下面逐步拆解其关键源码（均来自仓库 `kmp` 分支 `backdrop/src/commonMain/kotlin/com/kyant/backdrop/` 目录，经实际抓取确认）。

#### (1) SDF 怎么算：`sdRoundedRect`

核心文件 `backdrop/src/commonMain/kotlin/com/kyant/backdrop/internal/Shaders.kt` 里有一段共享的 AGSL 代码片段 `RoundedRectSDF`，定义了圆角矩形的距离场函数：

```glsl
float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}
```

思路是经典的"圆角矩形 SDF"写法：先把坐标系平移到矩形中心并取绝对值（利用四象限对称性只需处理一个角），减去"考虑圆角半径收缩后的半边长"得到 `cornerCoord`；若该点落在圆角的"外凸起"区域（`cornerCoord` 两个分量都为正），距离就是到圆心的欧氏距离减半径（`outside` 项）；若点落在矩形内部靠边的直线段区域，则用 `inside`（取两分量较大者，再与 0 取较小者）得到"到最近边的有符号距离"的负值。两项相加即可得到对任意圆角矩形都成立的统一 SDF：**负值表示在矩形内部（越负越深），正值表示在外部**。

值得注意的是该库还针对四个角做了"非对称圆角"支持（`radiusAt` 函数依据 `centeredCoord` 所在象限从 `cornerRadii`（一个 `float4`，分别对应左上/右上/右下/左下）里选取对应角的半径），这比 Web 端的位移贴图更进一步——**圆角可以四个角各自不同**，而 SDF 实时重算完全不受影响。

#### (2) 法线怎么推导：`gradSdRoundedRect`

```glsl
float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}
```

这是 SDF 函数的（近似）**梯度场**，也就是法线方向：在圆角弧线区域，梯度方向就是从圆心指向当前点的归一化向量（`normalize(max(cornerCoord, 0.0))`），在直边区域梯度退化为轴对齐的单位向量（用 `step` 判断离哪条边更近），最后用 `sign(coord)` 把方向翻转回四个象限各自正确的朝向。**这个梯度就是"玻璃表面在该点的法线"**——物理直觉上，光线穿过凸透镜边缘时会朝法线方向发生弯曲位移，这正是本库做"折射位移采样"的关键几何量。

#### (3) 位移采样怎么做：`RoundedRectRefractionShaderString`

```glsl
uniform shader content;      // 背景快照纹理（由上一层 Compose graphicsLayer 提供）
uniform float2 size;         // 玻璃元素尺寸
uniform float2 offset;       // 内边距偏移
uniform float4 cornerRadii;  // 四角圆角半径
uniform float refractionHeight;  // 折射带宽度（多靠近边缘才开始弯曲）
uniform float refractionAmount;  // 最大位移像素量
uniform float depthEffect;       // 是否叠加"深度/桶形"效果

float circleMap(float x) { return 1.0 - sqrt(1.0 - x * x); }  // 1/4圆弧映射，制造非线性过渡

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);
    float sd = sdRoundedRect(centeredCoord, halfSize, radius);

    if (-sd >= refractionHeight) {
        return content.eval(coord);     // 远离边缘：直接采样，不做任何位移（即"平的玻璃中心"）
    }

    sd = min(sd, 0.0);
    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;  // 越靠近边缘，位移量越大
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(
        gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord)
    );
    float2 refractedCoord = coord + d * grad;   // 沿法线方向位移采样坐标
    return content.eval(refractedCoord);        // 用位移后的坐标去采样背景，得到"弯曲"的视觉
}
```

算法流程总结为四步：
1. 用 `sd`（SDF）判断当前像素离玻璃边缘有多远；超出"折射带宽度 `refractionHeight`"的中心区域直接原样采样背景（对应真实玻璃中间是"平的"，几乎不折射）。
2. 对折射带内的像素，用 `circleMap` 把 `sd` 归一化后的线性比例映射成一个 1/4 圆弧曲线，这样位移量从边缘到 `refractionHeight` 处是非线性衰减的——**模拟真实凸透镜边缘"陡峭"、中段"平缓"的折射轮廓**，而不是线性渐变，这是比简单径向模糊更接近真实光学的关键细节。
3. 用第(2)步推导的法线 `grad` 确定位移方向，再乘以上一步算出的位移量 `d`，得到新的采样坐标 `refractedCoord`。
4. 用新坐标对 `content`（也就是背景快照纹理）重新采样，输出的颜色即为"被折射"的背景像素。

`depthEffect` 参数会把法线和"径向方向（`normalize(centeredCoord)`，即从矩形中心指向当前点的方向）"做混合，制造一种类似"鱼眼/桶形"的额外凸起感，对应 Kyant0 文档里 "depth" 维度的效果，近似于对标 iOS Liquid Glass 更强的凸起立体感。

#### (4) 色散（chromatic aberration）怎么叠加：`RoundedRectRefractionWithDispersionShaderString`

该 shader 在折射逻辑之上，额外引入了 `chromaticAberration` 这个 uniform，计算出一个"色散强度" `dispersionIntensity`（与像素在矩形内的归一化坐标乘积相关，越靠近角越强），再对 R/G/B 三个通道（实际拆得更细，模拟了 7 个光谱色：红、橙、黄、绿、青、蓝、紫）分别用略有差异的偏移量重新采样 `content`，再按权重叠加回一个 RGBA 输出。本质上是把"同一次折射位移"按色散系数在 7 个子采样点分别算一次颜色再混合，模拟棱镜分光——这与 `liquid-glass-react` 里对红/蓝通道分别做轻微不同位移的色差模拟思路相通，只是 Android 版因为是实时 shader，可以做得更精细（7 色而不是 2 色）。

#### (5) 模糊、色彩怎么叠加：`RenderEffect` 链

AGSL `RuntimeShader` 本身只是"根据一个 `uniform shader content` 输入算出一个新图像"的函数，**它不包含模糊**。Android 的模糊（高斯模糊）走的是另一套原生 API `android.graphics.RenderEffect.createBlurEffect(radiusX, radiusY, tileMode)`，是 GPU 合成器层面完成的独立效果。backdrop 库把两者通过 `RenderEffect.createChainEffect(outer, inner)` **串联**起来：

- `backdrop/src/commonMain/kotlin/com/kyant/backdrop/effects/Blur.kt`：
  ```kotlin
  fun BackdropEffectScope.blur(radius: Float, edgeTreatment: TileMode = TileMode.Clamp) {
      renderEffect = BlurEffect(renderEffect, radius, radius, edgeTreatment)
  }
  ```
  这里 `BlurEffect(...)` 是 Compose 对 `RenderEffect.createBlurEffect` 的封装，第一个参数 `renderEffect` 是"已经叠加过的上一级效果"，新效果会包住它，形成链条。

- `backdrop/src/commonMain/kotlin/com/kyant/backdrop/effects/ColorFilter.kt` 里的 `colorControls(brightness, contrast, saturation)` / `vibrancy()` 等函数，用一个标准的饱和度/对比度 `ColorMatrix` 构造 `ColorMatrixColorFilter`，再用 `android.graphics.RenderEffect.createColorFilterEffect` 包到链条最外层，对应 CSS `backdrop-filter: saturate(...)`.

- `backdrop/src/androidMain/kotlin/com/kyant/backdrop/internal/RenderEffect.kt` 里 Android 平台实现的三个底层函数，分别对应"链接两个 effect"、"把 RuntimeShader 包成 RenderEffect"、"把 ColorFilter 包成 RenderEffect"：
  ```kotlin
  internal actual fun RenderEffect?.chain(other: RenderEffect): RenderEffect {
      return if (this != null) {
          android.graphics.RenderEffect.createChainEffect(
              other.asAndroidRenderEffect(), this.asAndroidRenderEffect()
          ).asComposeRenderEffect()
      } else other
  }

  internal actual fun RuntimeShaderEffect(
      runtimeShader: RuntimeShader, uniformShaderName: String
  ): RenderEffect {
      return android.graphics.RenderEffect.createRuntimeShaderEffect(
          runtimeShader.asAndroidRuntimeShader(), uniformShaderName
      ).asComposeRenderEffect()
  }

  internal actual fun ColorFilterEffect(
      renderEffect: RenderEffect?, colorFilter: ColorFilter
  ): RenderEffect {
      return if (renderEffect != null) {
          android.graphics.RenderEffect.createColorFilterEffect(
              colorFilter.asAndroidColorFilter(), renderEffect.asAndroidRenderEffect()
          ).asComposeRenderEffect()
      } else {
          android.graphics.RenderEffect.createColorFilterEffect(colorFilter.asAndroidColorFilter())
              .asComposeRenderEffect()
      }
  }
  ```
  可以看到完整链条通常是：**折射 shader（RuntimeShaderEffect） → 高斯模糊（BlurEffect） → 饱和度/亮度调色（ColorFilterEffect）**，三者通过 `createChainEffect` 层层嵌套成一个 `RenderEffect`，最终整体赋给承载背景快照的 `GraphicsLayer.renderEffect`，由 GPU 一次合成完成，性能上远优于"CPU 逐像素处理再回传"的方案。

### 1.3 两条路线的异同小结

| 维度 | liquid-glass-react（Web） | Kyant0/AndroidLiquidGlass（Android） |
|---|---|---|
| 背景获取 | 浏览器合成器原生支持 `backdrop-filter`，无需开发者截图 | Compose `GraphicsLayer`/`RenderNode` 主动录制背景内容为纹理 |
| 折射几何 | 预生成的静态位移贴图（SVG `<feDisplacementMap>`），近似凸透镜形状 | 实时 AGSL 计算圆角矩形 **SDF + 法线场**，位移量按非线性曲线随 SDF 变化 |
| 圆角自适应 | 差，改圆角要重新生成贴图 | 好，shader 里直接用 `cornerRadii` uniform，支持四角不同半径 |
| 色差/色散 | 2～3 通道近似偏移 | 多达 7 个光谱采样点叠加，更接近棱镜分光 |
| 模糊实现 | CSS `blur()`，合成器原生 | `RenderEffect.createBlurEffect`，GPU 原生，可与 shader 链式组合 |
| 性能模型 | 合成器硬件加速，非常轻 | GPU shader + RenderEffect 链，Android 13+ 硬件加速，仍需注意层数 |
| 真实感上限 | 受限于静态贴图精度 | 更高，因为是解析几何实时求值，理论上可做到任意分辨率下都精确 |

**结论**：Android 用 shader 做法线采样位移，本质上是把 Web 端"用一张图片近似描述位移场"这件事，换成了"用几道数学公式实时算出位移场"，因此在任意尺寸、任意圆角、任意刷新率下都不会因为贴图分辨率不足而出现锯齿或失真，且可以叠加更精细的非线性过渡曲线（`circleMap`）和更丰富的色散通道，真实感上限更高；代价是必须要求运行在支持 AGSL 的设备上（Android 13+），且每个"玻璃元素"都是一次独立的 shader 求值 + GraphicsLayer 合成，元素数量多时要注意性能。

---

## 2. 工程实现要点

### 2.1 背景快照捕获：`GraphicsLayer` / `RenderNode`

Android 端若想让"玻璃"元素显示出"背后内容被折射"的效果，必须先把背景内容单独渲染到一张离屏纹理（而不能像 CSS 一样直接声明式地说"给我身后的像素"）。Compose 的做法是：

1. 用 `rememberGraphicsLayer()`（`androidx.compose.ui.graphics.layer.GraphicsLayer`，Compose UI 1.7+ 引入，底层对应 Android `RenderNode`）在背景容器上创建一个图层。
2. 在 `Modifier.drawWithContent { ... }` 里，先调用 `graphicsLayer.record(density, layoutDirection, size) { drawContent() }` 把背景正常绘制一遍并录制进图层，然后再 `drawLayer(graphicsLayer)` 把图层内容画到真实画布上（这样背景本身仍然正常可见）。
3. 这个 `GraphicsLayer` 被保存下来（例如放进一个"Backdrop"状态对象里），供后续所有"玻璃"元素读取、复用——backdrop 库里对应 `backdrops/LayerBackdrop.kt` + `Modifier.layerBackdrop(backdrop)`，其内部用 `com.kyant.backdrop.internal.recordLayer` 这个辅助函数封装了 `record` 调用。
4. 玻璃元素在自己的 `DrawModifierNode.draw()` 里，先确定自己相对背景图层的位置偏移（通过 `GlobalPositionAwareModifierNode.onGloballyPositioned` 记录 `LayoutCoordinates`，再用 `backdropCoordinates.localPositionOf(myCoordinates, Offset.Zero)` 算出相对偏移），据此把背景图层"按偏移量平移后裁剪绘制"到自己的区域，再把折射/模糊/调色 `RenderEffect` 挂到自己的图层上。

### 2.2 多个 `RenderEffect` 的链接

核心 API 是 `android.graphics.RenderEffect`（Compose 侧用 `androidx.compose.ui.graphics.RenderEffect` 包装，经 `.asAndroidRenderEffect()` / `.asComposeRenderEffect()` 互转）：

- `RenderEffect.createRuntimeShaderEffect(runtimeShader, "content")`：把一个 AGSL `RuntimeShader`（其 `uniform shader content` 对应输入图像）包装成可挂到图层上的效果；
- `RenderEffect.createBlurEffect(rx, ry, tileMode)`：高斯模糊；
- `RenderEffect.createColorFilterEffect(colorFilter, [input])`：颜色矩阵调色（用于实现饱和度、亮度、对比度，也可以用来做"玻璃内部染色 tint"）；
- `RenderEffect.createChainEffect(outer, inner)`：把 `inner` 的输出作为 `outer` 的输入串联起来，多次调用即可叠出任意长度的效果管线。

最终只需要把串联好的 `RenderEffect` 赋值给承载该元素渲染内容的 `GraphicsLayer.renderEffect`（或老式 View 的 `setRenderEffect`），系统合成时会在 GPU 上一次性跑完整条管线，不需要应用层手动做多次离屏绘制。

### 2.3 Android 版本兼容性要求

| API Level | 对应系统版本 | 支持程度 |
|---|---|---|
| ≥ 33（Tiramisu） | Android 13+ | **完整支持**：`RuntimeShader`/AGSL 折射 shader + `RenderEffect` 链可用 |
| 31～32（S / Sv2） | Android 12 / 12L | `RenderEffect`（模糊、颜色矩阵）可用，但 **`RuntimeShader` 不可用**，只能做"纯模糊玻璃"，没有折射效果 |
| ≤ 30 | Android 11 及以下 | `RenderEffect` 整体不可用，需要完全退化为"半透明渐变 + 高光描边"的静态近似（Mortd3kay 的库专门为此做了降级方案，见第 3 节） |

因此，一个健壮的生产级实现通常需要做**三级能力探测**（`Build.VERSION.SDK_INT >= 33 / >= 31 / else`），并在运行时选择对应的渲染路径，这也是 backdrop 库里 `isRuntimeShaderSupported()` / `isRenderEffectSupported()` 这类工具函数存在的原因。本次 Demo 把 `minSdk` 直接设为 33，简化了演示，但在文档第 6 节会说明如何做兼容降级。

### 2.4 性能注意事项

1. **每个玻璃元素一个离屏图层**：`GraphicsLayer`/`RenderNode` 本身有内存与合成开销，玻璃卡片数量多（比如一个列表里每一行都套玻璃）会显著增加 GPU 负担，建议对列表场景做视口裁剪或共享同一个背景快照图层。
2. **Shader 编译与缓存**：`RuntimeShader` 对象在首次构造时需要编译 AGSL 代码，backdrop 库用 `RuntimeShaderCache` 做了全局缓存复用（同一段 shader 源码只编译一次），避免每次重组都重新 `new RuntimeShader(...)`。
3. **避免在 `onDraw`/`drawWithContent` 里做字符串拼接生成 shader 源码**：uniform 值应该用 `setFloatUniform`/`setColorUniform` 等 API 动态设置，而不是把参数拼进 shader 源码字符串后重新编译，否则每次参数变化都要重新编译 shader，代价很高。
4. **`refractionHeight`/`refractionAmount` 过大 + 元素尺寸很小**：会导致 SDF 计算出的"折射带"覆盖了整个元素，产生失真的"糊状"效果，调参时建议 `refractionHeight` 控制在元素最短边的 10%～25% 之间。
5. **背景快照的刷新时机**：若背景在滚动/动画，需要在每一帧让 `GraphicsLayer.record` 重新录制，这本身有绘制成本，建议结合 `Modifier.graphicsLayer` 的脏区机制，只在确实变化时重新录制（Compose 的 `ObserverModifierNode`/`observeReads` 机制可以做到按需刷新，backdrop 库的 `DrawBackdropModifier.kt` 正是这样实现的）。

---

## 3. 方案选型建议

### 3.1 候选方案一览

| 项目 | 技术路线 | 维护活跃度 | API 易用性 | 效果真实度 | 兼容性 |
|---|---|---|---|---|---|
| **Kyant0/AndroidLiquidGlass**（backdrop） | AGSL SDF 折射 + RenderEffect 链 | 非常活跃（持续有 Issue/PR，近期从单 Android 库升级为 Compose Multiplatform，支持桌面/iOS/Wasm） | 中等：需要理解 `Backdrop`/`BackdropEffectScope`/`drawBackdrop` 几个核心概念，但一旦理解后 API 组合非常灵活，且官方自带多种示例组件（按钮/开关/滑块/底部导航） | 高：真实的凸透镜 SDF 折射 + 7 色色散 + 可选深度效果，被 issue 区大量下游项目引用为"最像 iOS 26 原生效果"的实现 | minSdk 实际要求 Android 12+（`RenderEffect`），完整折射效果要 Android 13+；Compose Multiplatform 结构对纯 Android 项目略显"过重" |
| Mortd3kay/liquid-glass-android | 同样基于 AGSL RuntimeShader | 活跃，但社区规模小于 Kyant0 | 较友好：`GlassBox` 单组件 + 扁平化参数（blur/distortion/shadows/tint/darkness/warpEdges） | 中高：思路与 Kyant0 接近，但未抓取到其折射 shader 的具体数学实现细节，公开资料显示参数命名更贴近普通开发者直觉 | **优势明显**：官方为 Android 5.0～12 做了"渐变模拟、无模糊"的降级方案，低版本设备也能有一个近似效果 |
| QmDeve/AndroidLiquidGlassView | 未知/传统 View 体系封装 | 一般 | 一般 | 未抓取到源码细节，无法评估 | 未知 |
| Abdullajon1881/LiquidGlass | 号称"独立重新设计"，同样基于 AGSL SDF | 较新，社区规模尚小 | 支持 Compose/经典 View/React Native，覆盖面广 | 宣称基于真实光学与"液态形状合并"，细节未逐一验证 | 覆盖面广是优点，但作为较新项目需观察长期维护 |
| saratlse/LiquidGlassAndroid | 直接依赖 Kyant0 的 backdrop 库做二次封装 | 依附于 Kyant0 的更新节奏 | 更"开箱即用"，针对折射/色散/弹性按压做了封装 | 等同于 Kyant0（因为底层直接复用其 shader） | 等同于 Kyant0 |

### 3.2 推荐结论

**推荐优先采用 Kyant0/AndroidLiquidGlass（backdrop）作为参照和移植基础**，理由：

1. **社区认可度和下游引用量最高**：从 Issue 区可以看到大量下游项目（音乐播放器换肤、刷机工具 UI、聊天应用等）直接依赖该库，说明其 API 设计经过了较广泛的实战检验；项目近期还完成了从"纯 Android 库"到"Compose Multiplatform 库"的升级，说明维护者有持续投入的意愿和能力。
2. **效果真实度最高**：本报告第 1.2 节逐行分析过的 SDF + 法线折射 + 非线性过渡曲线 + 7 色色散，是目前公开资料中对"液态玻璃"物理直觉还原度最高的实现路径之一。
3. **参数体系与 `liquid-glass-react` 的映射关系清晰**：`refractionHeight`/`refractionAmount` 对应 Web 版的"位移贴图强度"，`chromaticAberration` 直接对应同名概念，`blur()` 对应 `backdrop-filter: blur()`，`colorControls(saturation=...)` 对应 `backdrop-filter: saturate()`，移植时心智负担小。

**但同时建议**：由于 Kyant0 库目前的仓库结构是**完整的 Compose Multiplatform 项目**（`backdrop` 模块面向多平台发布为 Maven 库，`app`/`androidApp` 是独立的目录），直接把整个仓库拖进一个普通 Android 单工程会引入大量用不到的多平台构建脚本和 iOS/Desktop 相关文件，**不是最优的"拿来即用"方式**。更推荐两种落地路径（二选一）：

- **路径 A（推荐，省心）**：直接在 Gradle 里声明 Maven 依赖 `io.github.kyant0:backdrop:<version>`（Maven Central 已发布，截至调研时最新版本为 `2.0.1`），复用官方维护的、已编译测试过的实现，只需按官方 API 写自己的 `drawBackdrop{}` 调用。
- **路径 B（本 Demo 采用，便于学习和自由移植）**：**提炼其核心 AGSL shader 与 RenderEffect 链接逻辑，自行实现一个单文件 Compose 组件**，不引入整个多平台库，方便你把这一个 `.kt` 文件直接复制到任何其他 Android 项目里，没有额外依赖负担，也便于你按自己的产品需求继续裁剪/调参。本次交付的 Demo App 正是走这条路径，详见第 4、5 节。

---

## 4. 移植指南

### 4.1 方式一：作为 Maven 依赖直接引入官方库

适合追求稳定性、不想自己维护 shader 代码的场景。

**步骤：**

1. 在项目根 `settings.gradle.kts` 确保 `mavenCentral()` 在仓库列表里（新建项目默认已有）。
2. 在模块级 `build.gradle.kts` 加入依赖：
   ```kotlin
   dependencies {
       implementation("io.github.kyant0:backdrop:2.0.1")
       // 若该库用到了 Kyant 自己的形状扩展库，还需要：
       implementation("io.github.kyant0:shapes:1.2.1")
   }
   ```
3. 确认 `minSdk` 不低于你的目标（库内部已经做了 API 分级判断，但若希望折射效果生效，业务层仍需 `minSdk = 31` 起步，`33` 起才有完整折射）。
4. 调用方式（简化示意，具体以官方文档为准）：
   ```kotlin
   val backdrop = rememberLayerBackdrop()

   Box(Modifier.layerBackdrop(backdrop)) {
       // 背景内容（图片、滚动列表等）
   }

   Box(
       Modifier.drawBackdrop(
           backdrop = backdrop,
           shape = { RoundedCornerShape(24.dp) },
           effects = {
               blur(8f)
               lens(refractionHeight = 24f, refractionAmount = 40f, chromaticAberration = true)
               vibrancy()
           }
       )
   ) {
       // 玻璃卡片/按钮内容
   }
   ```

### 4.2 方式二：复制本 Demo 的单文件 `LiquidGlass.kt`

适合你想要**零额外依赖**、希望自己掌控和微调 shader 参数的场景（本 Demo 采用此法）。

**步骤：**

1. 把 `LiquidPane/app/src/main/java/.../liquidglass/LiquidGlass.kt` 整个文件复制到你自己项目的任意包路径下。
2. 确认你的项目 `minSdk ≥ 33`（若要支持更低版本，需要按本报告 2.3 节的思路自行加运行时判断分支，低于 33 时跳过 `rememberRuntimeShader` 相关调用，只保留 `blur`）。
3. 确认 `build.gradle.kts` 里启用了 Jetpack Compose，并且 Kotlin/Compose 编译器版本支持 `androidx.compose.ui.graphics.layer.GraphicsLayer`（Compose UI **1.7.0 及以上**，对应 Compose BOM `2024.09.00` 及以上）。
4. 在界面代码里：
   - 用 `val backdropState = rememberLiquidGlassBackdrop()` 创建一个背景捕获状态；
   - 给承载背景内容的容器加 `Modifier.liquidGlassSource(backdropState)`；
   - 给需要玻璃效果的卡片/按钮/导航栏加 `Modifier.liquidGlass(backdropState, style = LiquidGlassStyle(...))`。
5. 按需调整 `LiquidGlassStyle` 里的各参数（详见第 5.3 节的参数表），该文件内对每个参数都配有中文注释说明其物理含义及与 `liquid-glass-react`/Kyant0 对应参数的映射关系。

### 4.3 两种方式的取舍建议

- 如果你的 App 会在多处大量使用玻璃效果，且追求长期维护质量（获得上游 bugfix、性能优化），**优先用方式一**。
- 如果你只是想要一两个点缀性的玻璃效果、或者公司合规要求尽量少引入第三方依赖、或者你希望深入理解并自定义折射数学，**用方式二**，并持续关注 Kyant0 仓库后续更新以便手动同步改进点。

---

## 5. LiquidPane 示例应用设计说明

详见随附工程 `LiquidPane/`，这里概述设计思路，具体参数与代码见工程内注释。

### 5.1 工程结构

```
LiquidPane/
├── build.gradle.kts              # 根项目构建脚本
├── settings.gradle.kts           # 模块声明
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── app/
    ├── build.gradle.kts          # app 模块构建脚本（minSdk=33, Compose 开启）
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/example/liquidpane/
        │   ├── MainActivity.kt           # 应用入口 + 3 个示例场景
        │   └── liquidglass/
        │       └── LiquidGlass.kt        # 核心可移植组件（唯一需要复制的文件）
        └── res/values/
            ├── strings.xml
            └── themes.xml
```

### 5.2 三个示例场景（对应 liquid-glass-react README 的 Card/Button 示例）

1. **卡片示例（Card Example）**：一张渐变背景图上叠加一张带玻璃效果的信息卡片，演示 `refractionHeight`/`refractionAmount`/`chromaticAberration`/`blur` 的综合效果。
2. **悬浮按钮示例（Floating Action Button）**：一个悬浮在可滚动内容之上的圆形玻璃按钮，演示按压时的"弹性形变"（`elasticity`，用 `animateFloatAsState` 实现 scale 回弹）。
3. **底部导航示例（Bottom Navigation）**：一个横跨屏幕底部、背后是可滚动列表的玻璃导航栏，演示玻璃效果在"长条形、大面积"场景下的表现，以及选中态的高亮渲染。

### 5.3 核心参数对照表

| Demo 里的参数名 | 中文含义 | 对应 Kyant0/backdrop 概念 | 对应 liquid-glass-react 概念 |
|---|---|---|---|
| `blurRadius` | 背景模糊半径（dp） | `BackdropEffectScope.blur(radius)` | `backdrop-filter: blur()` |
| `refractionHeight` | 折射带宽度，越大则边缘弯曲区域越宽 | `lens(refractionHeight=...)` | 位移贴图的"边缘宽度" |
| `refractionAmount` | 最大位移像素量，越大折射越夸张 | `lens(refractionAmount=...)` | 位移贴图的强度系数 |
| `depthEffect` | 是否叠加径向凸起（桶形畸变）增强立体感 | `lens(depthEffect=true)` | 无直接对应，近似于额外的 3D 高光 |
| `chromaticAberration` | 是否开启色散（边缘出现红蓝分离） | `lens(chromaticAberration=true)` | `chromaticAberration` |
| `saturationBoost` | 背景饱和度提升倍数 | `colorControls(saturation=...)` / `vibrancy()` | `backdrop-filter: saturate()` |
| `tintColor` / `tintAlpha` | 玻璃内部叠加的染色及透明度 | 自定义叠加的半透明 `Box`（本 Demo 简化实现） | `tintColor`/`tintOpacity` |
| `cornerRadius` | 玻璃元素圆角半径 | `shape = { RoundedCornerShape(...) }` | CSS `border-radius` |
| `highlightAlpha` | 边缘高光描边强度 | `highlight = { Highlight.Default }` | CSS 内阴影/高光模拟 |
| `elasticity` | 按压时的弹性回弹幅度 | 无直接对应（示例组件自行实现，如 `LiquidButton.kt`） | `elasticity` |

---

## 6. 编译与调试注意事项（重要，务必阅读）

> LiquidPane 的 Gradle 编译验证见 [README](README.md)。以下注意事项供在设备上调试液态玻璃效果时参考。

1. **Compose BOM / Kotlin 编译器版本**：`androidx.compose.ui.graphics.layer.GraphicsLayer`、`rememberGraphicsLayer()`、`drawLayer()` 这组 API 是 Compose UI **1.7.0**（对应 Compose BOM 2024.09 及以后、Kotlin 2.0+ 配合新版 Compose 编译器插件）才正式引入的，如果 Android Studio 自动生成的模板 Compose BOM 版本偏旧，需要手动升级 `app/build.gradle.kts` 里的 `composeBom`/`kotlin` 版本号。
2. **AGP / Gradle 版本**：本工程 `gradle-wrapper.properties` 里指定的 Gradle 版本需要与你本机 Android Studio 内置的 AGP 版本匹配，若 Android Studio 提示"Gradle 版本过低/过高"，请让 IDE 自动升级 wrapper。
3. **`minSdk = 33` 的硬性要求**：AGSL `RuntimeShader` 要求 `Build.VERSION.SDK_INT >= 33`；本 Demo 直接把 `minSdk` 设为 `33` 以避免处理兼容分支的复杂度，如果你需要支持更低版本的真机，请参照第 2.3 节自行添加版本判断分支（并在低版本上仅保留模糊、跳过折射 shader）。
4. **AGSL 字符串字面量语法**：Kotlin 里用三引号字符串 `"""..."""` 内嵌 AGSL 源码是官方做法（`@Language("AGSL")` 注解只是给 IDE 做语法高亮提示，没有编译期强制校验），**请务必在 Android Studio 里打开该文件，确认没有报红/语法错误**，尤其注意 AGSL 对分号、类型声明（`float2`/`half4` 等）的要求与普通 GLSL 略有差异。
5. **`RuntimeShader` 的 uniform 名称拼写**：`setFloatUniform("size", ...)` 等调用的字符串参数必须与 AGSL 源码里 `uniform float2 size;` 的变量名**完全一致**（大小写敏感），如果你修改了 shader 源码里的变量名，务必同步修改 Kotlin 侧设置 uniform 的调用。
6. **图标与资源**：本 Demo 为了保持工程最小化，未提供自定义 App 图标文件（`mipmap` 系列 png/webp），`AndroidManifest.xml` 省略了 `android:icon` 属性，使用系统默认图标；如果 Android Studio 因此报 lint 警告，可以自行在 "Image Asset" 向导里生成一套图标。
7. **真机优先于模拟器**：AGSL RuntimeShader 的 GPU 驱动实现因厂商而异，建议优先用真机验证效果（尤其是折射/色散的视觉细节），部分低端模拟器的 GPU 虚拟化可能对 `RenderEffect` 支持不完整。

---

## 7. 参考资料

- rdev/liquid-glass-react：<https://github.com/rdev/liquid-glass-react>
- Kyant0/AndroidLiquidGlass（backdrop 库，`kmp` 分支，调研时抓取的真实源码文件）：
  - `backdrop/src/commonMain/kotlin/com/kyant/backdrop/internal/Shaders.kt`（SDF + 折射 + 色散 shader 源码）
  - `backdrop/src/commonMain/kotlin/com/kyant/backdrop/effects/Lens.kt`（折射效果的 Kotlin 封装）
  - `backdrop/src/commonMain/kotlin/com/kyant/backdrop/effects/Blur.kt`
  - `backdrop/src/commonMain/kotlin/com/kyant/backdrop/effects/ColorFilter.kt`
  - `backdrop/src/commonMain/kotlin/com/kyant/backdrop/DrawBackdropModifier.kt`
  - `backdrop/src/commonMain/kotlin/com/kyant/backdrop/backdrops/LayerBackdropModifier.kt`
  - `backdrop/src/androidMain/kotlin/com/kyant/backdrop/internal/RenderEffect.kt`
  - `gradle/libs.versions.toml`、`README.md`
- Mortd3kay/liquid-glass-android：<https://github.com/Mortd3kay/liquid-glass-android>
- 其他参考项目：QmDeve/AndroidLiquidGlassView、Abdullajon1881/LiquidGlass、saratlse/LiquidGlassAndroid
- Maven Central 发布信息：`io.github.kyant0:backdrop`（最新 `2.0.1`），`io.github.kyant0:shapes`（最新 `1.2.1`）
