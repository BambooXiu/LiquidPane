# LiquidPane · Android 13 以下液态玻璃兼容性调研

调研日期为 2026 年 12 月 1 日。本文以 LiquidPane 的卡片、悬浮按钮和底部导航为对象，补充[原液态玻璃技术调研](./liquid_glass_调研报告.md)中的低版本方案。

## 结论

Android 13 以下也能实现实时背景变形、边缘色散和内部模糊。建议保留 Android 13 及以上的 Android 图形着色语言（AGSL）实现，为旧系统增加 OpenGL ES 2.0 渲染后端（GLES）。现有三页使用应用自带的照片，可以直接将照片作为纹理输入。这套渲染器也可以由未来的传统 View 版本复用。[Android OpenGL ES 文档](https://developer.android.com/develop/ui/views/graphics/opengl/about-opengl)

当前应用的最低版本仍为 Android 13（API 33）。[构建配置](./app/build.gradle.kts)

## 版本与方案

| 方案 | 可保留的效果 | 适用场景 |
| --- | --- | --- |
| API 33 及以上使用现有 `RuntimeShader + RenderEffect` | 实时高斯模糊、折射、色散、调色和描边 | 现有主路径，也作为视觉对比基准 |
| API 31–32 使用系统 `RenderEffect` | 实时背景模糊、调色、染色和描边 | Android 12 / 12L 的轻量模式 |
| API 31–32 或 API 30 及以下使用 GLES | 可实现相同的折射模型和分通道色散，并支持模糊、调色与描边 | 现有照片场景的完整兼容路线；最低支持版本和性能需真机验证 |
| 使用 `Canvas.drawBitmapMesh()` | 边缘几何变形；可另加模糊与描边 | 低成本近似方案。一次网格绘制共享 RGB 位移，无法还原现有色散滑条 |

Android 12 的 `createShaderEffect(Shader)` 使用传入着色器的输出作为图像。把当前渲染节点作为着色器输入、再按偏移坐标取样，需要 API 33 的 `createRuntimeShaderEffect()`。因此，单独降低 `minSdk` 不会让现有着色器在 Android 12 上工作。当前组件移植到 API 31–32 时走模糊和调色分支，API 30 及以下显示原始内容。[RenderEffect 文档](https://developer.android.com/reference/android/graphics/RenderEffect) · [Canvas 位图网格接口](https://developer.android.com/reference/android/graphics/Canvas#drawBitmapMesh(android.graphics.Bitmap,int,int,float[],int,int[],int,android.graphics.Paint)) · [LiquidPane 现有版本分支](./app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt#L276)

## 接入 LiquidPane

1. **统一照片与玻璃的坐标。** 复用照片资源、屏幕裁剪、拖动和滚动偏移，以及玻璃区域的位置与尺寸。使用同一帧的坐标绘制照片和计算玻璃采样，避免玻璃内外错位。照片进入可见范围时上传纹理，拖动时更新坐标。文字、图标、无障碍和手势继续交给 Compose 或传统 View。[三个场景及照片实现](./app/src/main/java/com/example/liquidpane/MainActivity.kt)
2. **先合成，再模糊和折射。** 按屏幕实际显示位置合成玻璃覆盖区域及周围采样余量，执行横向与纵向高斯模糊，再用圆角矩形有符号距离场（SDF）和边缘法线计算折射。红、绿、蓝分别取样，之后应用饱和度、亮度、染色和边缘高光。两张照片的接缝进入玻璃时需要一起模糊，避免逐张预模糊后仍留下硬缝。[现有 AGSL 着色器](./app/src/main/java/com/example/liquidpane/liquidglass/LiquidGlass.kt#L207)
3. **复用九项参数与两种边界策略。** 保持 `LiquidGlassStyle` 的参数定义和各页预设。第一页的 `blurRadius = 34.dp` 是 Android 模糊半径，GL 高斯核应先按屏幕密度换算像素，再按 Android 的半径到标准差公式与纹理缩放校准。第一页按卡片矩形镜像取样，悬浮按钮和底栏继续补齐真实背景边界。GLES 2.0 的非二次幂纹理（NPOT）在缺少相应扩展时不能使用 `GL_MIRRORED_REPEAT`，可在着色器里计算镜像坐标，再通过 `CLAMP_TO_EDGE` 取样。[Android 高斯标准差换算源码](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/master/libs/hwui/utils/Blur.cpp) · [OpenGL ES 2.0 纹理规范](https://registry.khronos.org/OpenGL/specs/es/2.0/es_full_spec_2.0.pdf#page=93)

兼顾旧设备性能时，优先降低模糊缓冲区的分辨率，保留最终玻璃轮廓和文字的分辨率。先测同场景帧时间，再决定是否需要进一步减少模糊采样或关闭色散。

### 扩展到任意动态背景

风景照片可以直接作为输入。任意 Compose 列表或传统 View 需要一个由调用方明确指定的背景图层。Compose `GraphicsLayer` 支持录制、绘制和导出位图，公开接口没有可直接交给 GLES 的纹理编号。逐帧导出位图再上传会增加拷贝与同步开销；窗口级 `PixelCopy` 取的是最近提交的合成内容，可能把已经显示的玻璃再次采入。需要通用动态背景时，可另行验证 API 29 及以上的 `RenderNode + HardwareRenderer + SurfaceTexture` 路线，重点测背景重绘、缓冲区消费和滚动同步。[GraphicsLayer](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/layer/GraphicsLayer) · [PixelCopy](https://developer.android.com/reference/android/view/PixelCopy) · [HardwareRenderer](https://developer.android.com/reference/android/graphics/HardwareRenderer#setSurface(android.view.Surface))

### 开源参考

Prismal 的库模块设置了 `minSdk = 25`，包含 GLES 2.0 折射、分通道色散和横纵两遍高斯模糊。它默认把背景 View 绘制到 Bitmap 后上传，适合参考渲染流程。LiquidPane 的照片场景已有原始图像输入，可以直接复用照片纹理。[Prismal 构建配置](https://github.com/styropyr0/Prismal/blob/master/Prismal/build.gradle.kts) · [渲染技术说明](https://github.com/styropyr0/Prismal/blob/master/TECHNICAL.md)

## 验证结果与后续验收

已将项目中的 AGSL 折射着色器转换为 GLES 2.0 着色语言（GLSL ES 1.00），在主机的 SwiftShader EGL 离屏环境中绘制 32 × 32 合成图。测试检测到折射和色散，圆角外的 Alpha 为 0，镜像越界采样读到了预期灰度。测试以 GLES 2.0 接口运行，驱动实际报告 GLES 3.0。这个结果验证了核心算法的可移植性，完整高斯模糊、旧系统整页效果、帧率和拖动延迟仍待实测。本机现有模拟器系统镜像为 API 36。

建议先在 **API 30 和 API 32** 验证卡片，使用与 Android 13 及以上版本相同的照片、裁剪、玻璃位置和参数。验收覆盖以下场景。

- **卡片**。对比湖岸模糊宽度、照片接缝划过卡片边界时的过渡、细描边与文字清晰度。
- **悬浮按钮**。拖到四边和四角，检查动态取样、色散，以及有无透明缺口或异常彩边。
- **底部导航**。快速滚动背景，检查照片、折射区域和导航栏的位置是否同步。记录帧时间与掉帧情况，并与静止状态区分。

覆盖 API 21–22 时，需要审查应用层的版本调用。LiquidPane 的调参面板通过 `Context.CLIPBOARD_SERVICE` 获取剪贴板服务，兼容 Android 5.x。GLES API 可用、项目依赖最低版本允许安装以及设备实际能流畅呈现，是三个独立的验收条件。[参数面板](./app/src/main/java/com/example/liquidpane/GlassControls.kt#L165) · [Android Context API](https://developer.android.com/reference/android/content/Context#getSystemService(java.lang.Class))
