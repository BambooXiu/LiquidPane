package com.example.liquidpane.liquidglass.compat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
    private val photos = LinkedHashMap<Int, Bitmap>(4, 0.75f, true)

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
            val result = runCatching { decodePhoto(id, limit) }
            worker.post {
                decoding = false
                val current = window ?: return@post
                guard(current.texture) {
                    if (current.texture === target.texture) {
                        photos[id] = result.getOrThrow()
                        trimDecodedPhotos()
                    }
                    drawLatest()
                }
            }
        }
    }

    private fun trimDecodedPhotos() {
        val visible = latest.get()?.photos.orEmpty().map { it.resourceId }.toSet()
        val iterator = photos.keys.iterator()
        while (photos.size > 4 && iterator.hasNext()) {
            if (iterator.next() !in visible) iterator.remove()
        }
    }

    private fun decodePhoto(id: Int, limit: Int): Bitmap {
        val info = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inScaled = false
        }
        BitmapFactory.decodeResource(resources, id, info)
        var sample = 1
        while (maxOf(info.outWidth, info.outHeight) / sample > limit) sample *= 2
        return checkNotNull(
            BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply {
                inScaled = false
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        ) { "无法解码照片资源 $id" }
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
        if (!disposed && !failed && !readyNotified && texture === presentedTexture) {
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
                    photos.clear()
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
                photos.clear()
                decoder.shutdown()
                workerThread.quitSafely()
            }
        }
    }

    private fun guard(texture: SurfaceTexture, render: () -> Unit) {
        if (texture !== activeTexture) return
        try {
            render()
        } catch (error: RuntimeException) {
            val previous = window
            window = null
            presentedTexture = null
            previous?.close()
            if (error is PhotoGlassEglException && error.code == EGL14.EGL_CONTEXT_LOST &&
                previous != null && !recoveredContext) {
                recoveredContext = true
                guard(texture) {
                    window = PhotoGlassWindow(previous.texture)
                    drawnFrame = null
                    drawLatest()
                }
                return
            }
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
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var renderer: PhotoGlassRenderer? = null
    val textureLimit: Int get() = checkNotNull(renderer).maximumPhotoTextureSize

    init {
        try {
            requireEgl(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, null, 0, null, 0), "初始化")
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
        } catch (failure: RuntimeException) {
            close()
            throw failure
        }
    }

    fun draw(frame: PhotoSceneFrame, bitmaps: Map<Int, Bitmap>, beforeSwap: () -> Unit) {
        checkNotNull(renderer).draw(frame, bitmaps)
        beforeSwap()
        requireEgl(EGL14.eglSwapBuffers(display, surface), "提交画面")
    }

    fun close() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        if (context != EGL14.EGL_NO_CONTEXT && EGL14.eglGetCurrentContext() == context) {
            renderer?.close()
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
