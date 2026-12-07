package com.example.liquidpane.liquidglass.compat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

// 此视图始终由 AndroidView 创建，回调由宿主传入。
@SuppressLint("ViewConstructor")
internal class PhotoGlassView(
    context: Context,
    private val onReady: (Boolean) -> Unit,
    private val onFailure: () -> Unit,
    private val simulateInitFailure: Boolean
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val workerThread = HandlerThread("PhotoGlass").apply { start() }
    private val worker = Handler(workerThread.looper)
    private val decoder = Executors.newSingleThreadExecutor()
    private val latest = AtomicReference<PhotoSceneFrame?>()
    private val renderScheduled = AtomicBoolean()
    private var disposed = false
    private var failed = false
    @Volatile
    private var activeTexture: SurfaceTexture? = null
    @Volatile
    private var presentedTexture: SurfaceTexture? = null
    private var readyNotified = false

    // 以下状态只在渲染线程上读写。
    private var window: PhotoGlassWindow? = null
    private var renderWidth = 0
    private var renderHeight = 0
    private var drawnFrame: PhotoSceneFrame? = null
    private var recoveredContext = false
    private var decoding = false
    private val photos = LinkedHashMap<Int, Bitmap>(PHOTO_CACHE_SIZE, 0.75f, true)

    init {
        isOpaque = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        surfaceTextureListener = this
    }

    fun submit(frame: PhotoSceneFrame) {
        if (disposed || failed || latest.getAndSet(frame) == frame) return
        requestDraw()
    }

    private fun requestDraw() {
        if (renderScheduled.compareAndSet(false, true)) {
            worker.post {
                renderScheduled.set(false)
                window?.let { target -> guard(target.texture) { drawLatest() } }
            }
        }
    }

    private fun drawLatest() {
        val target = window ?: return
        val frame = latest.get() ?: return
        if (frame.width != renderWidth || frame.height != renderHeight) return
        val visible = frame.photos.map { it.resourceId }.distinct()
        val next = (visible + frame.nearbyResources).firstOrNull { !photos.containsKey(it) }
        if (next != null) decodeNext(next, target, frame)

        val reserveId = visible.firstOrNull { photos.containsKey(it) } ?: photos.keys.lastOrNull() ?: return
        val reserve = photos.getValue(reserveId)
        val displayed = frame.copy(
            photos = frame.photos.map { photo ->
                if (photos[photo.resourceId] != null) photo else photo.copy(
                    resourceId = reserveId,
                    destination = centerCrop(reserve.width, reserve.height, photo.destination)
                )
            }
        )
        if (displayed == drawnFrame) return
        target.draw(displayed, photos) { presentedTexture = target.texture }
        drawnFrame = displayed
    }

    private fun decodeNext(id: Int, target: PhotoGlassWindow, frame: PhotoSceneFrame) {
        if (decoding) return
        decoding = true
        val limit = minOf(target.textureLimit, maxOf(frame.width, frame.height) * 3 / 2)
        decoder.execute {
            val result = runCatching { decodePhotoResource(resources, id, longEdgeLimit = limit) }
            val posted = worker.post {
                decoding = false
                val current = window
                if (current == null || current.texture !== activeTexture || current.texture !== target.texture) {
                    result.getOrNull()?.recycle()
                    if (current != null) guard(current.texture) { drawLatest() }
                    return@post
                }
                guard(current.texture) {
                    photos[id] = result.getOrThrow()
                    trimDecodedPhotos()
                    drawLatest()
                }
            }
            if (!posted) result.getOrNull()?.recycle()
        }
    }

    private fun trimDecodedPhotos() {
        val visible = latest.get()?.photos.orEmpty().map { it.resourceId }.toSet()
        val iterator = photos.entries.iterator()
        while (photos.size > PHOTO_CACHE_SIZE && iterator.hasNext()) {
            val photo = iterator.next()
            if (photo.key !in visible) {
                photo.value.recycle()
                iterator.remove()
            }
        }
    }

    private fun releaseDecodedPhotos() {
        // 图片只在本线程同步上传到纹理，回收后 GPU 仍可读取已上传的纹理。
        photos.values.forEach(Bitmap::recycle)
        photos.clear()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        readyNotified = false
        activeTexture = texture
        worker.post {
            guard(texture) {
                window?.close()
                window = null
                presentedTexture = null
                check(!simulateInitFailure) { "调试：模拟 GLES 初始化失败" }
                window = PhotoGlassWindow(texture)
                recoveredContext = false
                renderWidth = width
                renderHeight = height
                drawnFrame = null
                drawLatest()
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        worker.post {
            guard(texture) {
                renderWidth = width
                renderHeight = height
                drawnFrame = null
                drawLatest()
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE || disposed || failed) return
        val texture = activeTexture ?: return
        worker.post {
            guard(texture) {
                // 系统可能在后台丢弃已呈现的帧，回到前台时即使场景没变也要重画。
                drawnFrame = null
                drawLatest()
            }
        }
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (!disposed && !failed && !readyNotified && texture === activeTexture && texture === presentedTexture) {
            readyNotified = true
            onReady(true)
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        if (activeTexture === texture) {
            activeTexture = null
            readyNotified = false
            if (!disposed) onReady(false)
        }
        val accepted = worker.post {
            try {
                if (window?.texture === texture) {
                    window?.close()
                    window = null
                    drawnFrame = null
                    releaseDecodedPhotos()
                }
            } finally {
                if (presentedTexture === texture) presentedTexture = null
                texture.release()
            }
        }
        return !accepted
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        activeTexture = null
        latest.set(null)
        worker.post {
            try {
                window?.close()
            } finally {
                window = null
                releaseDecodedPhotos()
                decoder.shutdown()
                workerThread.quitSafely()
            }
        }
    }

    private fun guard(texture: SurfaceTexture, render: () -> Unit) {
        if (texture !== activeTexture) return
        try {
            render()
        } catch (error: Throwable) {
            if (error !is RuntimeException && error !is OutOfMemoryError) throw error
            val previous = window
            window = null
            presentedTexture = null
            if (error is PhotoGlassEglException && error.code == EGL14.EGL_CONTEXT_LOST &&
                previous != null && !recoveredContext) {
                previous.close()
                recoveredContext = true
                guard(texture) {
                    window = PhotoGlassWindow(previous.texture)
                    drawnFrame = null
                    drawLatest()
                }
                return
            }
            releaseDecodedPhotos()
            previous?.close(releaseGlObjects = error !is OutOfMemoryError)
            Log.w("PhotoGlass", "图形渲染失败，将切换到兼容叠层", error)
            post {
                if (!disposed && !failed && texture === activeTexture) {
                    failed = true
                    onFailure()
                }
            }
        }
    }
}

private class PhotoGlassWindow(val texture: SurfaceTexture) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var initialized = false
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var renderer: PhotoGlassRenderer? = null
    val textureLimit: Int get() = checkNotNull(renderer).maximumPhotoTextureSize

    init {
        try {
            // Android 6 的 EGL JNI 要求提供主、次版本号输出数组。
            requireEgl(
                display != EGL14.EGL_NO_DISPLAY &&
                    EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0),
                "初始化"
            )
            initialized = true
            val configs = arrayOfNulls<EGLConfig>(1)
            val configCount = IntArray(1)
            val attributes = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE
            )
            requireEgl(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, configCount, 0) &&
                configCount[0] > 0, "选择颜色格式")
            val config = checkNotNull(configs[0])
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            requireEgl(context != EGL14.EGL_NO_CONTEXT, "创建上下文")
            surface = EGL14.eglCreateWindowSurface(display, config, texture, intArrayOf(EGL14.EGL_NONE), 0)
            requireEgl(surface != EGL14.EGL_NO_SURFACE, "创建窗口")
            requireEgl(EGL14.eglMakeCurrent(display, surface, surface, context), "绑定上下文")
            renderer = PhotoGlassRenderer()
        } catch (failure: Throwable) {
            close(releaseGlObjects = failure !is OutOfMemoryError)
            throw failure
        }
    }

    fun draw(frame: PhotoSceneFrame, bitmaps: Map<Int, Bitmap>, beforeSwap: () -> Unit) {
        checkNotNull(renderer).draw(frame, bitmaps)
        beforeSwap()
        requireEgl(EGL14.eglSwapBuffers(display, surface), "提交画面")
    }

    fun close(releaseGlObjects: Boolean = true) {
        // 只归还当前实例成功取得的初始化引用。
        if (!initialized) return
        initialized = false
        if (context != EGL14.EGL_NO_CONTEXT && EGL14.eglGetCurrentContext() == context) {
            // 内存不足时销毁独立的 EGL 上下文即可回收它持有的 GPU 资源。
            if (releaseGlObjects) renderer?.close()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        renderer = null
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
        EGL14.eglReleaseThread()
        surface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
    }

    private fun requireEgl(success: Boolean, operation: String) {
        if (!success) throw PhotoGlassEglException(operation, EGL14.eglGetError())
    }
}

private class PhotoGlassEglException(operation: String, val code: Int) :
    IllegalStateException("EGL $operation 失败，错误码 $code")
