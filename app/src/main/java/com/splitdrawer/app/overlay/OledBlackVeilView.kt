package com.splitdrawer.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Pure-black OLED keep-alive veil with FLAG_KEEP_SCREEN_ON and minimal brightness.
 * Prevents accidental pocket touches while allowing videos/tasks in virtual displays
 * to keep running without the device entering deep sleep.
 */
@SuppressLint("ClickableViewAccessibility")
class OledBlackVeilView(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onUnlock: () -> Unit
) {
    private var attached = false
    private var lastTapMs = 0L

    private val hintText = TextView(context).apply {
        setTextColor(Color.argb(95, 148, 163, 184))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        gravity = Gravity.CENTER
        text = "OLED 黑屏省电挂机中\n快速双击屏幕解锁"
    }

    private val root = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        addView(
            hintText,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                val now = SystemClock.uptimeMillis()
                if (now - lastTapMs <= 420L) {
                    lastTapMs = 0L
                    onUnlock()
                } else {
                    lastTapMs = now
                }
            }
            true
        }
    }

    private val layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.OPAQUE
    ).apply {
        screenBrightness = 0.01f
    }

    fun show(activeTaskCount: Int) {
        hintText.text = "OLED 黑屏省电挂机中（$activeTaskCount 个虚拟屏运行中）\n快速双击屏幕解锁"
        if (!attached) {
            runCatching {
                windowManager.addView(root, layoutParams)
                attached = true
            }
        }
    }

    fun hide() {
        if (!attached) return
        runCatching { windowManager.removeViewImmediate(root) }
        attached = false
    }
}
