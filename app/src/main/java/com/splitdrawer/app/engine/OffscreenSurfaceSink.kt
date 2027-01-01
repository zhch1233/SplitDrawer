package com.splitdrawer.app.engine

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight offscreen Surface sink backed by ImageReader.
 *
 * When a virtual display is tucked into the side drawer ("background keep-alive mode"),
 * swapping the VirtualDisplay's Surface to this sink prevents the target app's BufferQueue
 * from filling up and blocking RenderThread/eglSwapBuffers, keeping videos/tasks alive
 * while occupying zero screen space.
 */
class OffscreenSurfaceSink(
    width: Int,
    height: Int,
    tag: String = "sink"
) {
    private val closed = AtomicBoolean(false)
    private val framesDrained = AtomicLong(0L)
    private val handlerThread = HandlerThread("OffscreenSink-$tag").apply { start() }
    private val handler = Handler(handlerThread.looper)

    private val imageReader: ImageReader = ImageReader.newInstance(
        width.coerceIn(240, 2400),
        height.coerceIn(240, 3200),
        PixelFormat.RGBA_8888,
        2
    ).apply {
        setOnImageAvailableListener({ reader ->
            if (closed.get()) return@setOnImageAvailableListener
            runCatching {
                reader.acquireLatestImage()?.use {
                    framesDrained.incrementAndGet()
                }
            }
        }, handler)
    }

    val surface: Surface
        get() = imageReader.surface

    fun drainedFrameCount(): Long = framesDrained.get()

    fun release() {
        if (closed.compareAndSet(false, true)) {
            runCatching { imageReader.setOnImageAvailableListener(null, null) }
            runCatching { imageReader.close() }
            runCatching { handlerThread.quitSafely() }
        }
    }
}
