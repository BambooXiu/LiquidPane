# LiquidPane

LiquidPane 为 Android 提供液态玻璃（Liquid Glass）效果，当前使用 Jetpack Compose 实现，包含卡片、悬浮按钮和底部导航三个示例。

- **卡片**。以灰阶硬边开场。玻璃内灰阶过渡越宽，模糊越强。上下拖动可切换到细字、线对和其他测试图，横向可平移对准边缘。
- **悬浮按钮**。以黑白网格开场。把按钮拖过粗直线和斜线，观察玻璃边缘的线条位移与色边。从按钮以外滑动可切换背景。
- **底部导航**。以明暗和饱和色块开场。滚动条带和色块穿过底栏，用来比较描边、颜色变化和图标可读性。

四张几何测试图以无损 PNG 提供。每页保留一张峡谷照片，用于复核自然纹理下的观感。做逐项对比时，先固定背景位置，再单独调整一个滑条。检查折射或色散时可以先将高斯模糊调到 0 dp，让线条和色边更易辨认。

[Compose 兼容候选版复测步骤](docs/superpowers/plans/2026-12-01-Android低版本液态玻璃项目进度表.md#compose-兼容候选版复测) 包含构建、安装、三页核对和降级路径。

## 如何打开

1. 用 Android Studio（建议 2024.2 / "Ladybug" 及以上版本）选择 "Open" 打开本文件夹（`LiquidPane/`，即包含 `settings.gradle.kts` 的那一层）。
2. 等待 Gradle Sync；如果提示 Gradle wrapper 缺失 jar 文件，用 IDE 的 "Sync Project with Gradle Files" 按钮自动补全，或手动执行一次 `gradle wrapper`。
3. 选择一台 **Android 11（API 30）及以上**的真机或模拟器。Android 13 起默认使用 AGSL，Android 11–12L 的三个照片场景使用 OpenGL ES 2.0。
4. 运行 `app` 这个 Run Configuration。

API 31–32 的 GLES 后端不可用时，回退到系统模糊和描边。API 30 回退到染色和描边。参数面板显示当前渲染模式，并禁用该模式下不起作用的控件。

调试包支持在同一台设备上对照。以下命令分别启动 GLES 和系统兼容模式，省略 `glass_backend` 时使用设备默认路径。

```sh
adb shell am start -S -n com.example.liquidpane/.MainActivity --es glass_backend gles
adb shell am start -S -n com.example.liquidpane/.MainActivity --es glass_backend fallback
```

将 `glass_backend` 设为 `fail-gles` 可在调试包触发初始化失败，验证自动回退。

## 工程结构

```
LiquidPane/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── app/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/example/liquidpane/
        │   ├── MainActivity.kt                 <- 3 个使用场景示例
        │   ├── liquidglass/LiquidGlass.kt       <- Compose AGSL、系统模糊与静态叠层
        │   └── liquidglass/compat/              <- GLES 照片场景、纹理渲染与着色器
        └── res/values/{strings.xml, themes.xml}
```

## 如何把效果移植到你自己的项目

只需要复制 `app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt`
这一个文件到你自己项目里（按需调整 package 名），并确保：

- 完整折射需要 Android 13（API 33）及以上。移植到 API 31–32 时保留模糊和调色，API 30 及以下显示染色与描边。三个照片示例的完整旧版效果还需要 `liquidglass/compat/` 下的渲染器和照片输入。
- Compose BOM 版本 `>= 2024.09.00`（`GraphicsLayer` 系列 API 需要 Compose UI 1.7+）。

详细参数说明、算法原理、以及与 `liquid-glass-react` / `Kyant0/AndroidLiquidGlass` 的对应关系，
请参阅项目根目录的《liquid_glass_调研报告.md》。


## 风景照片

项目中保存的 WebP 照片均来自 [Unsplash](https://unsplash.com/license)。

- 路易斯湖。[Thore Derlien](https://unsplash.com/photos/5pvyaxwMwP8)
- 班夫山湖。[Deep Doshi](https://unsplash.com/photos/FGzU-xqz1rw)
- 冰岛斯科加瀑布。[Piotr Musioł](https://unsplash.com/photos/PkmNfqop-Ro)
- 美国犹他州 Capitol Reef 国家公园。[K. K.](https://unsplash.com/photos/0jcq5VPTNXc)
- 葡萄牙马德拉海岸。[Martin Katler](https://unsplash.com/photos/dvux6VQS21A)
