# LiquidPane

LiquidPane 为 Android 提供液态玻璃（Liquid Glass）效果，当前使用 Jetpack Compose 实现，包含卡片、悬浮按钮和底部导航三个示例。

- **卡片**。拖动连续排列的风景照。向上或向下移动可查看下一张或上一张，横向也可平移背景。
- **悬浮按钮**。从圆形玻璃按钮上开始拖动即可移动按钮，从周围照片上开始滑动可滚动背景。
- **底部导航**。滚动连续风景照，观察照片经过固定玻璃导航栏时的变化。

> LiquidPane 已通过 Java 21 下的 Gradle 调试版资源处理和 Kotlin 编译。可在项目根目录运行 `./gradlew :app:processDebugResources :app:compileDebugKotlin` 复查。

## 如何打开

1. 用 Android Studio（建议 2024.2 / "Ladybug" 及以上版本）选择 "Open" 打开本文件夹（`LiquidPane/`，即包含 `settings.gradle.kts` 的那一层）。
2. 等待 Gradle Sync；如果提示 Gradle wrapper 缺失 jar 文件，用 IDE 的 "Sync Project with Gradle Files" 按钮自动补全，或手动执行一次 `gradle wrapper`。
3. 选择一台 **Android 13（API 33）及以上**的真机或模拟器运行（`minSdk` 已设为 33，低于此版本无法运行完整折射效果）。
4. 运行 `app` 这个 Run Configuration。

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
        │   └── liquidglass/LiquidGlass.kt       <- 核心可移植组件（只需复制这一个文件）
        └── res/values/{strings.xml, themes.xml}
```

## 如何把效果移植到你自己的项目

只需要复制 `app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt`
这一个文件到你自己项目里（按需调整 package 名），并确保：

- 完整折射需要 Android 13（API 33）及以上。移植到 API 31–32 时保留模糊和调色，API 30 及以下直接显示原始内容。
- Compose BOM 版本 `>= 2024.09.00`（`GraphicsLayer` 系列 API 需要 Compose UI 1.7+）。

详细参数说明、算法原理、以及与 `liquid-glass-react` / `Kyant0/AndroidLiquidGlass` 的对应关系，
请参阅项目根目录的《liquid_glass_调研报告.md》。


## 风景照片

以下照片以 WebP 格式随应用提供，均来自 [Unsplash](https://unsplash.com/license)。

- 路易斯湖。[Thore Derlien](https://unsplash.com/photos/5pvyaxwMwP8)
- 班夫山湖。[Deep Doshi](https://unsplash.com/photos/FGzU-xqz1rw)
- 冰岛斯科加瀑布。[Piotr Musioł](https://unsplash.com/photos/PkmNfqop-Ro)
- 美国犹他州 Capitol Reef 国家公园。[K. K.](https://unsplash.com/photos/0jcq5VPTNXc)
- 葡萄牙马德拉海岸。[Martin Katler](https://unsplash.com/photos/dvux6VQS21A)
