package com.example.liquidpane.liquidglass.compat

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20.*
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor

private const val PHOTO_CACHE_SIZE = 4
private const val BLUR_ALIGNMENT = 16
private const val BLUR_LIMIT = 1024
private const val LENS_EDGE_PADDING = 1f

/** 所有方法都在同一个线程上调用，调用时该线程须持有对应的 EGL 上下文。 */
internal class PhotoGlassRenderer : AutoCloseable {
    val maximumPhotoTextureSize = readLimit(GL_MAX_TEXTURE_SIZE, 1)[0]
    private val viewportLimits = readLimit(GL_MAX_VIEWPORT_DIMS, 2)
    private val blurLimit = minOf(BLUR_LIMIT, maximumPhotoTextureSize, viewportLimits[0], viewportLimits[1])
        .let { it - it % BLUR_ALIGNMENT }

    private val programs = mutableListOf<Program>()
    private val copy: Program
    private val downsample: Program
    private val gaussian: Program
    private val lens: Program

    private val scene = RenderTarget()
    private val blurSourceLevels = mutableListOf<RenderTarget>()
    private val blurHorizontal = RenderTarget()
    private val blurVertical = RenderTarget()
    private val photoTextures = LinkedHashMap<Int, Int>(PHOTO_CACHE_SIZE, 0.75f, true)
    private val quad = ByteBuffer.allocateDirect(16 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private var renderedPhotos: List<PhotoPlacement>? = null
    private var renderedBlur: BlurPlan? = null

    init {
        try {
            check(blurLimit > BLUR_ALIGNMENT * 2) { "OpenGL viewport is too small for blur targets" }
            copy = createProgram(GlassShaders.textureFragment)
            downsample = createProgram(
                GlassShaders.blurSourceFragment, "uViewSize", "uRoi", "uMirror", "uTapOffset"
            )
            gaussian = createProgram(
                GlassShaders.gaussianBlurFragment, "uTextureSize", "uDirection", "uCenterWeight", "uTaps[0]"
            )
            lens = createProgram(
                GlassShaders.lensFragment,
                "uViewSize", "uRect", "uMirror", "uRoi", "uTextureSize", "uOptics", "uStyle", "uTint", "uRim"
            )
            glDisable(GL_DEPTH_TEST)
            glDisable(GL_STENCIL_TEST)
            glDisable(GL_CULL_FACE)
            glDisable(GL_DITHER)
            checkGl("Renderer initialization")
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun draw(frame: PhotoSceneFrame, bitmaps: Map<Int, Bitmap>) {
        val width = frame.width
        val height = frame.height
        check(width in 1..minOf(maximumPhotoTextureSize, viewportLimits[0]) &&
            height in 1..minOf(maximumPhotoTextureSize, viewportLimits[1])) {
            "Photo scene ${width}×$height exceeds OpenGL target limits"
        }
        val view = PixelRect(0f, 0f, width.toFloat(), height.toFloat())
        glActiveTexture(GL_TEXTURE0)
        glDisable(GL_BLEND)
        if (scene.resize(width, height) || renderedPhotos != frame.photos) {
            drawPhotos(frame, bitmaps)
            renderedPhotos = frame.photos.toList()
            renderedBlur = null
        }

        val glass = frame.glass?.takeIf { it.rect.width > 0f && it.rect.height > 0f }
        val lensBounds = glass?.rect?.expand(LENS_EDGE_PADDING)?.intersection(view)
        val mirror = if (glass?.style?.mirrorBackdropAtBounds == true) glass.rect else view
        val blur = if (glass != null && lensBounds != null) {
            prepareBlur(glass, lensBounds, mirror, view)
        } else {
            null
        }

        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, width, height)
        copy.use(scene.texture)
        drawQuad(copy, view, width, height)
        if (glass != null && lensBounds != null) {
            drawLens(glass, lensBounds, mirror, blur, view)
        }
        checkGl("Draw photo glass frame")
    }

    private fun drawPhotos(frame: PhotoSceneFrame, bitmaps: Map<Int, Bitmap>) {
        scene.bind()
        glClearColor(16f / 255f, 16f / 255f, 20f / 255f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        glEnable(GL_SCISSOR_TEST)
        try {
            for (photo in frame.photos) {
                val clip = photo.clip
                val left = scissorEdge(clip.left, frame.width)
                val top = scissorEdge(clip.top, frame.height)
                val right = scissorEdge(clip.right, frame.width)
                val bottom = scissorEdge(clip.bottom, frame.height)
                if (left >= right || top >= bottom) continue
                glScissor(left, frame.height - bottom, right - left, bottom - top)
                copy.use(photoTexture(photo.resourceId, bitmaps))
                // Bitmap 第一行上传到纹理的 y=0，帧缓冲生成的纹理则以左下角为原点。
                drawQuad(copy, photo.destination, frame.width, frame.height, bitmapTexture = true)
            }
        } finally {
            glDisable(GL_SCISSOR_TEST)
        }
    }

    private fun photoTexture(resourceId: Int, bitmaps: Map<Int, Bitmap>): Int {
        photoTextures[resourceId]?.let { return it }
        val bitmap = bitmaps.getValue(resourceId)
        check(bitmap.width <= maximumPhotoTextureSize && bitmap.height <= maximumPhotoTextureSize) {
            "Photo ${bitmap.width}×${bitmap.height} exceeds OpenGL texture limit $maximumPhotoTextureSize"
        }
        if (photoTextures.size == PHOTO_CACHE_SIZE) {
            val entries = photoTextures.entries.iterator()
            deleteTexture(entries.next().value)
            entries.remove()
        }
        val texture = generateTexture()
        try {
            configureTexture(texture)
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
            checkGl("Upload photo texture")
            photoTextures[resourceId] = texture
            return texture
        } catch (failure: Throwable) {
            deleteTexture(texture)
            throw failure
        }
    }

    private fun prepareBlur(glass: GlassFrame, bounds: PixelRect, mirror: PixelRect, view: PixelRect): BlurPlan? {
        val style = glass.style
        if (style.blurRadius <= 0f) return null
        // 采用与 Android 模糊半径相近的高斯标准差，保留约三个标准差的采样范围。
        val sigma = style.blurRadius * 0.5773503f + 0.5f
        val gaussianSupport = 3f * sigma
        val shift = if (style.refractionHeight > 0f) {
            abs(style.refractionAmount) * (1f + style.dispersion())
        } else {
            0f
        }
        val padding = gaussianSupport + shift
        val roiSpan = maxOf(bounds.width, bounds.height) + 2f * padding
        val minimumStep = maxOf(
            gaussianSupport / (2 * GlassShaders.tapPairs),
            roiSpan / (blurLimit - BLUR_ALIGNMENT - 6)
        )
        // 使用二的幂作为步长，先对原图分块取平均，再做相邻纹素的双线性采样。
        var step = 1f
        while (step < minimumStep) step *= 2f
        // 折射位移、色散与卷积都需要额外像素，降采样时对这些区域做镜像延拓。
        val margin = padding + 2f * step
        val left = floor((bounds.left - margin) / step) * step
        val top = floor((bounds.top - margin) / step) * step
        val width = alignBlurSize(ceil((bounds.right + margin - left) / step).toInt())
        val height = alignBlurSize(ceil((bounds.bottom + margin - top) / step).toInt())
        val roi = PixelRect(left, top, left + width * step, top + height * step)
        val plan = BlurPlan(roi, mirror, width, height, step, sigma)
        if (plan == renderedBlur) return plan

        val target = PixelRect(0f, 0f, width.toFloat(), height.toFloat())
        val sigmaInTexels = sigma / step
        val support = ceil(gaussianSupport / step).toInt().coerceAtMost(2 * GlassShaders.tapPairs)
        val weights = FloatArray(support + 1) { index ->
            val distance = index / sigmaInTexels
            exp(-0.5f * distance * distance)
        }
        val weightSum = 2f * weights.sum() - weights[0]
        val taps = FloatArray(GlassShaders.tapPairs * 2)
        for (offset in 1..support step 2) {
            val firstWeight = weights[offset]
            val secondWeight = weights.getOrElse(offset + 1) { 0f }
            val pairWeight = firstWeight + secondWeight
            if (pairWeight == 0f) continue
            val tap = offset - 1
            taps[tap] = offset + secondWeight / pairWeight
            taps[tap + 1] = pairWeight / weightSum
        }

        val source = prepareBlurSource(plan, view)
        blurHorizontal.resize(width, height)
        blurHorizontal.bind()
        gaussian.use(source.texture)
        gaussian.vec2("uTextureSize", target.width, target.height)
        gaussian.vec2("uDirection", 1f, 0f)
        gaussian.kernel(weights[0] / weightSum, taps)
        drawQuad(gaussian, target, width, height)

        blurVertical.resize(width, height)
        blurVertical.bind()
        gaussian.use(blurHorizontal.texture)
        gaussian.vec2("uDirection", 0f, 1f)
        drawQuad(gaussian, target, width, height)
        renderedBlur = plan
        return plan
    }

    private fun prepareBlurSource(plan: BlurPlan, view: PixelRect): RenderTarget {
        // 第一遍最多缩小四倍，之后每遍用 GL_LINEAR 把 2×2 纹素平均成一个。
        val firstStep = minOf(plan.step, 4f)
        var ratio = (plan.step / firstStep).toInt()
        var width = plan.width * ratio
        var height = plan.height * ratio
        var level = 0
        var source = blurSourceTarget(level)
        source.resize(width, height)
        source.bind()
        downsample.use(scene.texture)
        downsample.vec2("uViewSize", view.width, view.height)
        downsample.rect("uRoi", plan.roi)
        downsample.rect("uMirror", plan.mirror)
        downsample.scalar("uTapOffset", if (firstStep == 4f) 1f else 0f)
        drawQuad(downsample, PixelRect(0f, 0f, width.toFloat(), height.toFloat()), width, height)

        while (ratio > 1) {
            ratio /= 2
            width /= 2
            height /= 2
            val destination = blurSourceTarget(++level)
            destination.resize(width, height)
            destination.bind()
            copy.use(source.texture)
            drawQuad(copy, PixelRect(0f, 0f, width.toFloat(), height.toFloat()), width, height)
            source = destination
        }
        return source
    }

    private fun blurSourceTarget(level: Int): RenderTarget =
        blurSourceLevels.getOrElse(level) { RenderTarget().also(blurSourceLevels::add) }

    private fun drawLens(glass: GlassFrame, bounds: PixelRect, mirror: PixelRect, blur: BlurPlan?, view: PixelRect) {
        val style = glass.style
        val rect = glass.rect
        val target = if (blur == null) scene else blurVertical
        lens.use(target.texture)
        lens.vec2("uViewSize", view.width, view.height)
        lens.vec2("uTextureSize", target.width.toFloat(), target.height.toFloat())
        lens.rect("uRect", rect)
        lens.rect("uMirror", mirror)
        lens.rect("uRoi", blur?.roi ?: view)
        lens.vec4(
            "uOptics", style.cornerRadius.coerceIn(0f, minOf(rect.width, rect.height) / 2f),
            style.refractionHeight, style.refractionAmount, style.dispersion()
        )
        lens.vec4(
            "uStyle", if (style.depthEffect) 1f else 0f, style.saturationBoost, style.brightnessBoost,
            if (blur == null) 1f else 0f
        )
        val tint = style.tintColor
        lens.vec4(
            "uTint", Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f,
            Color.alpha(tint) / 255f * style.tintAlpha.coerceIn(0f, 1f)
        )
        lens.vec2("uRim", style.borderWidth, style.highlightAlpha.coerceIn(0f, 1f))
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        drawQuad(lens, bounds, view.width.toInt(), view.height.toInt())
        glDisable(GL_BLEND)
    }

    private fun drawQuad(
        program: Program,
        destination: PixelRect,
        viewportWidth: Int,
        viewportHeight: Int,
        bitmapTexture: Boolean = false
    ) {
        val left = 2f * destination.left / viewportWidth - 1f
        val right = 2f * destination.right / viewportWidth - 1f
        val top = 1f - 2f * destination.top / viewportHeight
        val bottom = 1f - 2f * destination.bottom / viewportHeight
        val vTop = if (bitmapTexture) 0f else 1f
        val vBottom = 1f - vTop
        quad.position(0)
        quad.put(left).put(top).put(0f).put(vTop)
        quad.put(left).put(bottom).put(0f).put(vBottom)
        quad.put(right).put(top).put(1f).put(vTop)
        quad.put(right).put(bottom).put(1f).put(vBottom)
        quad.position(0)
        glVertexAttribPointer(program.position, 2, GL_FLOAT, false, 4 * Float.SIZE_BYTES, quad)
        glEnableVertexAttribArray(program.position)
        if (program.uv >= 0) {
            quad.position(2)
            glVertexAttribPointer(program.uv, 2, GL_FLOAT, false, 4 * Float.SIZE_BYTES, quad)
            glEnableVertexAttribArray(program.uv)
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glDisableVertexAttribArray(program.position)
        if (program.uv >= 0) glDisableVertexAttribArray(program.uv)
    }

    private fun createProgram(fragment: String, vararg uniforms: String): Program =
        Program(fragment, uniforms).also(programs::add)

    override fun close() {
        glUseProgram(0)
        scene.close()
        blurSourceLevels.forEach(RenderTarget::close)
        blurSourceLevels.clear()
        blurHorizontal.close()
        blurVertical.close()
        photoTextures.values.forEach(::deleteTexture)
        photoTextures.clear()
        programs.forEach(Program::close)
        programs.clear()
    }
}

private data class BlurPlan(
    val roi: PixelRect,
    val mirror: PixelRect,
    val width: Int,
    val height: Int,
    val step: Float,
    val sigma: Float
)

private fun PixelRect.expand(padding: Float): PixelRect =
    PixelRect(left - padding, top - padding, right + padding, bottom + padding)

private fun PixelRect.intersection(other: PixelRect): PixelRect? {
    val intersection = PixelRect(
        maxOf(left, other.left), maxOf(top, other.top),
        minOf(right, other.right), minOf(bottom, other.bottom)
    )
    return intersection.takeIf { it.width > 0f && it.height > 0f }
}

private fun GlassStylePx.dispersion(): Float =
    if (chromaticAberration) dispersionStrength.coerceIn(0f, 1f) else 0f

/** 将裁剪边界转成以像素中心判定的整数像素范围。 */
private fun scissorEdge(edge: Float, limit: Int): Int = ceil(edge - 0.5f).toInt().coerceIn(0, limit)

private fun alignBlurSize(size: Int): Int =
    ((size + BLUR_ALIGNMENT - 1) / BLUR_ALIGNMENT) * BLUR_ALIGNMENT

private class RenderTarget {
    var texture = 0
        private set
    var width = 0
        private set
    var height = 0
        private set
    private var framebuffer = 0

    fun resize(width: Int, height: Int): Boolean {
        if (this.width == width && this.height == height) return false
        if (texture == 0) {
            texture = generateTexture()
            configureTexture(texture)
        } else {
            glBindTexture(GL_TEXTURE_2D, texture)
        }
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        checkGl("Allocate ${width}×$height render texture")
        if (framebuffer == 0) {
            val ids = IntArray(1)
            glGenFramebuffers(1, ids, 0)
            framebuffer = ids[0]
            check(framebuffer != 0) { "Unable to create OpenGL framebuffer" }
        }
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        val status = glCheckFramebufferStatus(GL_FRAMEBUFFER)
        check(status == GL_FRAMEBUFFER_COMPLETE) { "Incomplete OpenGL framebuffer: 0x${status.toString(16)}" }
        this.width = width
        this.height = height
        return true
    }

    fun bind() {
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
        glViewport(0, 0, width, height)
    }

    fun close() {
        if (framebuffer != 0) glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        if (texture != 0) deleteTexture(texture)
        framebuffer = 0
        texture = 0
        width = 0
        height = 0
    }
}

private class Program(fragment: String, names: Array<out String>) {
    private val id = linkProgram(fragment)
    val position = glGetAttribLocation(id, "aPosition")
    val uv = glGetAttribLocation(id, "aUv")
    private val uniforms: Map<String, Int>

    init {
        try {
            check(position >= 0) { "OpenGL shader is missing aPosition" }
            uniforms = (listOf("uTexture") + names).associateWith { name ->
                val location = glGetUniformLocation(id, name)
                check(location >= 0) { "OpenGL shader is missing $name" }
                location
            }
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun use(texture: Int) {
        glUseProgram(id)
        glBindTexture(GL_TEXTURE_2D, texture)
        glUniform1i(uniforms.getValue("uTexture"), 0)
    }

    fun scalar(name: String, value: Float) = glUniform1f(uniforms.getValue(name), value)

    fun vec2(name: String, x: Float, y: Float) = glUniform2f(uniforms.getValue(name), x, y)

    fun vec4(name: String, x: Float, y: Float, z: Float, w: Float) =
        glUniform4f(uniforms.getValue(name), x, y, z, w)

    fun rect(name: String, rect: PixelRect) = vec4(name, rect.left, rect.top, rect.width, rect.height)

    fun kernel(centerWeight: Float, taps: FloatArray) {
        glUniform1f(uniforms.getValue("uCenterWeight"), centerWeight)
        glUniform2fv(uniforms.getValue("uTaps[0]"), GlassShaders.tapPairs, taps, 0)
    }

    fun close() = glDeleteProgram(id)
}

private fun linkProgram(fragmentSource: String): Int {
    val vertex = compileShader(GL_VERTEX_SHADER, GlassShaders.quadVertex)
    try {
        val fragment = compileShader(GL_FRAGMENT_SHADER, fragmentSource)
        try {
            val program = glCreateProgram()
            check(program != 0) { "Unable to create OpenGL program" }
            glAttachShader(program, vertex)
            glAttachShader(program, fragment)
            glLinkProgram(program)
            val linked = IntArray(1)
            glGetProgramiv(program, GL_LINK_STATUS, linked, 0)
            if (linked[0] == 0) {
                val info = glGetProgramInfoLog(program)
                glDeleteProgram(program)
                error("OpenGL program link failed: $info")
            }
            return program
        } finally {
            glDeleteShader(fragment)
        }
    } finally {
        glDeleteShader(vertex)
    }
}

private fun compileShader(type: Int, source: String): Int {
    val shader = glCreateShader(type)
    check(shader != 0) { "Unable to create OpenGL shader" }
    glShaderSource(shader, source)
    glCompileShader(shader)
    val status = IntArray(1)
    glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
    if (status[0] == 0) {
        val info = glGetShaderInfoLog(shader)
        glDeleteShader(shader)
        error("OpenGL shader compile failed: $info")
    }
    return shader
}

private fun generateTexture(): Int {
    val ids = IntArray(1)
    glGenTextures(1, ids, 0)
    check(ids[0] != 0) { "Unable to create OpenGL texture" }
    return ids[0]
}

private fun configureTexture(texture: Int) {
    glBindTexture(GL_TEXTURE_2D, texture)
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
}

private fun deleteTexture(texture: Int) = glDeleteTextures(1, intArrayOf(texture), 0)

private fun readLimit(name: Int, count: Int): IntArray {
    val values = IntArray(count)
    glGetIntegerv(name, values, 0)
    checkGl("Read OpenGL limits")
    check(values.all { it > 0 }) { "OpenGL returned an invalid render limit" }
    return values
}

private fun checkGl(operation: String) {
    val error = glGetError()
    check(error == GL_NO_ERROR) { "$operation failed: OpenGL error 0x${error.toString(16)}" }
}
