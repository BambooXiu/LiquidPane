# LiquidPane

[简体中文](README.md) · English

**Explore real-time Liquid Glass on Android 5.0 and later.**

LiquidPane is an interactive Android sample built with Kotlin and Jetpack Compose. Move the backdrop or the glass itself to see how Gaussian blur, refraction, and chromatic dispersion respond to the image behind the glass.

| Fixed glass card | Draggable floating button | Bottom navigation |
| :---: | :---: | :---: |
| <img src="docs/screenshots/card.png" alt="A glass card softens a sharp black-and-white transition in the backdrop" width="210"> | <img src="docs/screenshots/floating-button.png" alt="A circular glass button bends grid lines and shows colored fringes" width="210"> | <img src="docs/screenshots/bottom-navigation.png" alt="Color blocks show through the glass navigation bar with Settings selected" width="210"> |
| Pan the stitched images behind the card to inspect blur and the rim at a sharp edge. | Drag the button across grid lines and diagonals to see refraction and color fringing. Scroll the backdrop independently. | Scroll a continuous strip of images behind the bar to see how colors and icon contrast change. |

Screenshots captured on an Android 16 emulator.

## Tune the effect and take the settings with you

- **Nine sliders with live previews.** Tap the parameter button on any screen to adjust Gaussian blur, refraction band width, refraction displacement, chromatic dispersion, rim brightness, rim width, saturation, brightness offset, and tint opacity.
- **Copy the Kotlin style.** Copy the current screen's `LiquidGlassStyle(...)` into your project, or reset it to the screen's defaults.
- **Backdrops that reveal the differences.** Use hard grayscale edges to compare blur, a black-and-white grid to check refraction and dispersion, and fine text and color charts to check readability. Scroll to the canyon photo to see how the same settings look on natural textures.

## Why choose LiquidPane?

LiquidPane brings live blur, refraction, and dispersion to photo-backed scenes on Android 5.0–12L, with the same controls available on newer releases for comparison. On Android, Backdrop 2.0.1 uses platform blur from API 31 and shader-based lens refraction and dispersion from API 33. To cover older releases, LiquidPane ships two renderers in this repository and drives both with the same `LiquidGlassStyle`. The app builds without the `io.github.kyant0:backdrop` dependency. [Upstream build and minimum SDK](https://github.com/Kyant0/AndroidLiquidGlass/blob/2.0.1/backdrop/build.gradle.kts) · [Upstream Android effect requirements](https://kyant.gitbook.io/backdrop/api/backdrop-effects) · [LiquidPane build configuration](app/build.gradle.kts)

`LiquidGlass.kt` adapts ideas from Kyant0's Backdrop (Apache-2.0), including sampling a Compose graphics layer and using a rounded-rectangle signed distance field (SDF) for edge refraction. Both projects use the system's AGSL support on Android 13 and later. [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) · [Upstream license](docs/licenses/Backdrop-LICENSE.txt)

| | Kyant0 Backdrop 2.0.1 | LiquidPane |
| --- | --- | --- |
| Primary use | General-purpose effect library for Compose Multiplatform, with composable backdrop sources | Interactive Android sample with a fixed card, a draggable button, bottom navigation, live controls, and Kotlin style export |
| Android versions and effects | Library `minSdk` of 21. Blur takes effect from API 31, and lens refraction and dispersion from API 33 | App `minSdk` of 21. GLES renders blur, refraction, and dispersion in the photo scenes on API 21–32. AGSL is the default from API 33 |
| Refraction and dispersion | Refraction falls off along a circular curve. With dispersion enabled, the lens blends seven weighted samples | Refraction falls off with `smoothstep`. With dispersion enabled, the renderer samples R, G, and B separately and the slider sets their displacement difference |
| Integration | Custom, combined, and exported backdrop layers for building reusable Compose effects | The Compose path is contained in a single Kotlin file. The older Android GLES path takes photos, crop bounds, and the glass position |

[Upstream backdrop APIs](https://kyant.gitbook.io/backdrop/api/backdrops) · [Upstream refraction shaders](https://github.com/Kyant0/AndroidLiquidGlass/blob/2.0.1/backdrop/src/commonMain/kotlin/com/kyant/backdrop/internal/Shaders.kt) · [LiquidPane Compose implementation](app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt)

### Rendering optimizations for photo scenes

- **Local Gaussian blur.** GLES blurs only the region around the glass. It downsamples by averaging blocks when needed, then blurs horizontally and vertically. This reduces sampling for large blur radii and fixes vertical streaks caused by missed fine lines in the earlier implementation. The card supports mirrored sampling at the glass boundary, with separate controls for rim brightness and width. [GLES renderer](app/src/main/java/com/example/liquidpane/liquidglass/compat/PhotoGlassRenderer.kt) · [Visual regression results in Chinese](docs/superpowers/plans/2026-12-01-Android低版本液态玻璃项目进度表.md)
- **On-demand redraws and bounded caches.** GLES renders the latest scene state and reuses the background and blur results when their inputs are unchanged. Photos decode in the background, and the renderer caches decoded bitmaps and GPU textures. On Android 5.0–7.1, the app limits decoded image dimensions based on its heap size. [Render scheduling](app/src/main/java/com/example/liquidpane/liquidglass/compat/PhotoGlassView.kt) · [Photo decoding](app/src/main/java/com/example/liquidpane/liquidglass/compat/PhotoDecoder.kt)

In an Android 16 emulator, LiquidPane's AGSL and GLES backends used the same APK, grayscale backdrop, and 34 dp blur. The 10–90% edge transition measured 133.63 px with AGSL and 132.81 px with GLES, a 0.61% difference. This measures blur consistency between LiquidPane's two backends in that scene. [Measurement record in Chinese](docs/superpowers/plans/2026-12-01-Android低版本液态玻璃项目进度表.md)

## Android compatibility

| Android version | Default renderer | Fallback |
| --- | --- | --- |
| Android 13 and later (API 33+) | Android Graphics Shading Language (AGSL) and `RenderEffect` | System blur, color adjustments, tint, and rim when the refraction shader fails to initialize |
| Android 12–12L (API 31–32) | Real-time compositing with OpenGL ES 2.0 (GLES) | System blur, color adjustments, tint, and rim |
| Android 5.0–11 (API 21–30) | Real-time compositing with OpenGL ES 2.0 (GLES) | Tint and rim |

The GLES backend on older Android versions renders the three photo-backed scenes in the app. The parameter panel shows the active renderer and disables sliders it cannot apply. Android Studio emulator tests on Android 5.0 and 5.1 covered all three scenes, copying styles, rotation, and renderer fallback.

## Run locally

Open the repository root in Android Studio, sync Gradle, and run `app` on a device or emulator running Android 5.0 (API 21) or later. Command-line builds use **JDK 17** and **Android SDK Platform 35**. The repository includes the Gradle Wrapper.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.liquidpane/.MainActivity
```

On Windows, use `gradlew.bat`. If multiple devices are connected, add `-s <device-serial>` after `adb`.

### Compare AGSL and GLES on the same device

Install the debug build on Android 13 or later. Run the commands below to switch between the default backend and GLES. For a fair visual comparison, use the same scene, backdrop position, and slider values.

```sh
adb shell am start -S -n com.example.liquidpane/.MainActivity
adb shell am start -S -n com.example.liquidpane/.MainActivity --es glass_backend gles
```

Replace `gles` with `fallback` to preview compatibility mode, or with `fail-gles` to simulate a GLES initialization failure.

## Reuse in a Compose project

Copy `LiquidGlass.kt` into a project that uses Compose UI 1.7 or later and adjust its package name. Add `liquidGlassSource(backdrop)` to the background container and `liquidGlass(backdrop, style)` to the component layered above it. Use the style copied from the parameter panel. [Compose renderer source](app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt)

The single-file component provides refraction on Android 13 and later, system blur on Android 12–12L, and tint and rim on Android 5.0–11. To reuse the full photo-backed effect on older Android versions, integrate the GLES renderer and photo inputs. [GLES renderer source](app/src/main/java/com/example/liquidpane/liquidglass/compat/) · [Photo scene integration](app/src/main/java/com/example/liquidpane/CompatPhotoScene.kt) · [Compatibility research in Chinese](Android_13以下液态玻璃兼容性调研.md) · [Rendering notes in Chinese](liquid_glass_调研报告.md)

## Photo credits

The canyon photo in the sample was taken by K. K. in Capitol Reef National Park, Utah. [Original photo](https://unsplash.com/photos/0jcq5VPTNXc) · [Unsplash License](https://unsplash.com/license)

The repository also keeps four reference photos. Lake Louise, Banff, Skógafoss, and the Madeira coast were photographed by Thore Derlien, Deep Doshi, Piotr Musioł, and Martin Katler, respectively. [Lake Louise](https://unsplash.com/photos/elevated-view-of-a-vibrant-turquoise-lake-surrounded-by-mountains-5pvyaxwMwP8) · [Banff](https://unsplash.com/photos/FGzU-xqz1rw) · [Skógafoss](https://unsplash.com/photos/PkmNfqop-Ro) · [Madeira](https://unsplash.com/photos/dvux6VQS21A)
