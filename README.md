# LiquidPane

简体中文 · [English](README.en.md)

**在 Android 5.0 及以上设备上实时体验液态玻璃（Liquid Glass）。**

LiquidPane 是一个用 Kotlin 和 Jetpack Compose 构建的交互示例。背景和玻璃任一方移动时，玻璃会实时采样背后的图像，让你直接看到高斯模糊、折射和色散如何随内容变化。

| 固定卡片 | 可拖动悬浮按钮 | 底部导航 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/card.png" alt="固定玻璃卡片横跨黑白背景，呈现由暗到亮的模糊过渡" width="210"> | <img src="docs/screenshots/floating-button.png" alt="圆形悬浮按钮对黑白网格产生折射和红蓝色边" width="210"> | <img src="docs/screenshots/bottom-navigation.png" alt="色块透过玻璃底栏，设置标签处于选中状态" width="210"> |
| 拖动拼接背景穿过卡片，观察黑白边界的模糊和描边。 | 把按钮拖过网格和斜线，观察线条弯折与色边。也可以独立滚动背景。 | 滚动底栏背后连续拼接的图片，观察颜色与图标对比度的变化。 |

截图来自 Android 16 模拟器。

## 调参后直接带回项目

- **九项实时滑条**。在任意一页点击「调节参数」，即可调节高斯模糊、折射带宽、折射位移、色散、描边亮度、描边宽度、饱和度、亮度偏移和染色强度。
- **复制 Kotlin 样式**。用「复制」导出当前页的 `LiquidGlassStyle(...)`，用「恢复默认」回到该页的起始参数。
- **背景图便于看出差异**。灰阶硬边用来对照模糊，黑白网格用来观察折射和色散，细字与彩色测试图用来检查可读性。也可以滑到峡谷照片，看看同一套参数在自然纹理上的效果。

## 为什么选择 LiquidPane？

LiquidPane 的目标是在 Android 5.0–12L 上也能实时观察照片背景的模糊、折射和色散，并和新版 Android 上的效果用同一套参数对照。Backdrop 2.0.1 在 Android 上的模糊依赖 API 31，透镜折射和色散依赖 API 33。为覆盖旧系统，LiquidPane 在仓库内维护两套渲染器，由同一个 `LiquidGlassStyle` 驱动。构建应用时无需引入 `io.github.kyant0:backdrop`。 [上游版本与最低 SDK](https://github.com/Kyant0/AndroidLiquidGlass/blob/2.0.1/backdrop/build.gradle.kts) · [上游 Android 效果说明](https://kyant.gitbook.io/backdrop/api/backdrop-effects) · [LiquidPane 构建配置](app/build.gradle.kts)

`LiquidGlass.kt` 参考并改编了 Kyant0 的 Backdrop（Apache-2.0），沿用 Compose 图层采样背景、基于圆角矩形的有符号距离场（SDF）计算边缘折射的思路。两者都在 Android 13 及以上使用系统的 AGSL 能力。 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) · [上游许可证](docs/licenses/Backdrop-LICENSE.txt)

| 对比项 | Kyant0 Backdrop 2.0.1 | LiquidPane |
| --- | --- | --- |
| 主要用途 | Compose Multiplatform 通用效果库，可接入和组合多个 Compose 背景图层 | Android 交互示例，提供固定卡片、可拖动按钮、底部导航，以及实时调参和 Kotlin 样式导出 |
| Android 版本与效果 | 库的 `minSdk` 为 21。模糊从 API 31 起生效，透镜折射和色散从 API 33 起生效 | 应用的 `minSdk` 为 21。API 21–32 用 GLES 渲染照片场景的模糊、折射和色散。API 33 起默认使用 AGSL |
| 折射与色散 | 折射位移按圆弧曲线衰减。开启色散时，透镜从 7 个位置采样并按权重混色 | 折射位移用 `smoothstep` 平滑衰减。开启色散时，分别采样 R、G、B 三个通道，滑条直接控制它们的位移差 |
| 接入范围 | 支持自定义、组合及导出背景图层，适合构建可复用的 Compose 效果 | Compose 路径集中在单个 Kotlin 文件。旧系统 GLES 路径接收照片、裁剪区域和玻璃位置，适用于照片背景场景 |

[上游背景 API](https://kyant.gitbook.io/backdrop/api/backdrops) · [上游折射着色器](https://github.com/Kyant0/AndroidLiquidGlass/blob/2.0.1/backdrop/src/commonMain/kotlin/com/kyant/backdrop/internal/Shaders.kt) · [LiquidPane Compose 实现](app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt)

### 针对照片场景的渲染优化

- **局部高斯模糊。** GLES 只处理玻璃附近的采样区域，按需要做分块平均降采样，再依次做横向和纵向卷积，减少大半径模糊的采样量，并修复早期实现中细线漏采产生的竖纹。卡片可在玻璃边界镜像取样，描边亮度和宽度独立可调。 [GLES 渲染器](app/src/main/java/com/example/liquidpane/liquidglass/compat/PhotoGlassRenderer.kt) · [画质复测记录](docs/superpowers/plans/2026-12-01-Android低版本液态玻璃项目进度表.md)
- **按变化重绘和有界缓存。** GLES 只处理最新一帧的场景状态，按需复用背景及模糊结果。照片在后台解码，并缓存已解码照片和 GPU 纹理。Android 5.0–7.1 根据应用堆大小限制照片解码尺寸。 [渲染调度](app/src/main/java/com/example/liquidpane/liquidglass/compat/PhotoGlassView.kt) · [图片解码](app/src/main/java/com/example/liquidpane/liquidglass/compat/PhotoDecoder.kt)

在 Android 16 模拟器上，用同一 APK、同一灰阶背景和 34 dp 模糊对照 LiquidPane 自身的 AGSL 与 GLES 路径，灰阶亮度从 10% 到 90% 的过渡宽度分别为 133.63 px 和 132.81 px，相差 0.61%。这项数据衡量该场景下两套后端的模糊一致性。 [测量记录](docs/superpowers/plans/2026-12-01-Android低版本液态玻璃项目进度表.md)

## Android 兼容性

| Android 版本 | 默认渲染 | 渲染失败时 |
| --- | --- | --- |
| Android 13 及以上（API 33+） | Android 图形着色语言（AGSL）和 `RenderEffect` | 折射着色器初始化失败时保留系统模糊、调色、染色和描边 |
| Android 12–12L（API 31–32） | OpenGL ES 2.0（GLES）实时合成 | 系统模糊、调色、染色和描边 |
| Android 5.0–11（API 21–30） | OpenGL ES 2.0（GLES）实时合成 | 染色和描边 |

旧版 Android 的 GLES 后端用于应用内的三个照片场景。参数面板显示当前渲染模式，并禁用该模式不支持的滑条。Android 5.0 和 5.1 已在 Android Studio 模拟器上验证三页交互、样式复制、旋转和渲染降级。

## 本地运行

用 Android Studio 打开仓库根目录，完成 Gradle 同步后，将 `app` 运行到 Android 5.0（API 21）及以上的真机或模拟器。命令行构建使用 **JDK 17** 和 **Android SDK Platform 35**，Gradle Wrapper 已包含在仓库中。

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.liquidpane/.MainActivity
```

Windows 使用 `gradlew.bat` 运行 Gradle。连接多台设备时，在 `adb` 后加上 `-s <设备序列号>`。

### 同机比较 AGSL 与 GLES

在 Android 13 及以上设备安装调试包。依次执行下面的命令，可以在同一台设备上切换默认路径和 GLES。拍摄对照时使用同一页、相同的背景位置和滑条数值。

```sh
adb shell am start -S -n com.example.liquidpane/.MainActivity
adb shell am start -S -n com.example.liquidpane/.MainActivity --es glass_backend gles
```

用 `fallback` 替换 `gles` 可直接查看兼容模式，用 `fail-gles` 可模拟 GLES 初始化失败。

## 在 Compose 项目中复用

将 `LiquidGlass.kt` 放进自己的 Compose 项目，按需调整包名。使用 Compose UI 1.7 或更高版本。在背景容器上添加 `liquidGlassSource(backdrop)`，再在覆盖其上的组件添加 `liquidGlass(backdrop, style)`，并传入从调参面板复制的样式。[Compose 渲染源码](app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt)

单文件组件在 Android 13 及以上提供折射，在 Android 12–12L 提供系统模糊，在 Android 5.0–11 提供染色和描边。复用旧系统的完整照片效果时，需要一起接入 GLES 渲染器和照片输入。[GLES 兼容渲染](app/src/main/java/com/example/liquidpane/liquidglass/compat/) · [照片场景接入](app/src/main/java/com/example/liquidpane/CompatPhotoScene.kt) · [兼容性调研](Android_13以下液态玻璃兼容性调研.md) · [渲染原理](liquid_glass_调研报告.md)

## 背景照片署名

示例中的峡谷照片由 K. K. 拍摄于美国 Capitol Reef 国家公园。[照片原址](https://unsplash.com/photos/0jcq5VPTNXc) · [Unsplash 许可](https://unsplash.com/license)

仓库还保留了四张风景参考图。路易斯湖、班夫山湖、冰岛斯科加瀑布和马德拉海岸依次由 Thore Derlien、Deep Doshi、Piotr Musioł 和 Martin Katler 拍摄。[路易斯湖](https://unsplash.com/photos/elevated-view-of-a-vibrant-turquoise-lake-surrounded-by-mountains-5pvyaxwMwP8) · [班夫山湖](https://unsplash.com/photos/FGzU-xqz1rw) · [斯科加瀑布](https://unsplash.com/photos/PkmNfqop-Ro) · [马德拉海岸](https://unsplash.com/photos/dvux6VQS21A)
