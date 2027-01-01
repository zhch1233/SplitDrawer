package com.splitdrawer.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.splitdrawer.app.model.HandleConfig
import kotlin.math.abs

/**
 * Translucent edge trigger bar pinned to the left or right edge of the screen.
 * Tap or swipe inward to open the Split Drawer; drag vertically to reposition.
 */
@SuppressLint("ClickableViewAccessibility")
class EdgeHandleView(
    private val context: Context,
    private val windowManager: WindowManager,
    initialConfig: HandleConfig,
    private val onOpenDrawer: () -> Unit,
    private val onConfigChanged: (HandleConfig) -> Unit
) {
    private var config: HandleConfig = initialConfig
    private var attached = false

    private val density = context.resources.displayMetrics.density
    private val screenHeight = context.resources.displayMetrics.heightPixels

    private val badgeText = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        gravity = Gravity.CENTER
        text = ""
    }

    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.argb(210, 56, 189, 248))
            cornerRadius = 12f * density
            setStroke((1f * density).toInt(), Color.argb(140, 255, 255, 255))
        }
        addView(badgeText)
    }

    private val root = FrameLayout(context).apply {
        val pillW = (18 * density).toInt()
        val pillH = (config.heightDp * density).toInt().coerceIn((64 * density).toInt(), (180 * density).toInt())
        val lp = FrameLayout.LayoutParams(pillW, pillH, Gravity.CENTER)
        addView(pill, lp)
        alpha = config.alpha.coerceIn(0.2f, 0.95f)
    }

    private val layoutParams = WindowManager.LayoutParams(
        (26 * density).toInt(),
        ((config.heightDp + 12) * density).toInt(),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = (if (config.rightSide) Gravity.END else Gravity.START) or Gravity.TOP
        x = 0
        y = (screenHeight * config.verticalBias.coerceIn(0.1f, 0.85f)).toInt()
    }

    init {
        var downRawX = 0f
        var downRawY = 0f
        var startY = 0
        var dragged = false

        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startY = layoutParams.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    // Inward swipe triggers drawer immediately
                    val inwardSwipe = if (config.rightSide) dx < -24f * density else dx > 24f * density
                    if (inwardSwipe && abs(dx) > abs(dy)) {
                        dragged = true
                        onOpenDrawer()
                        return@setOnTouchListener true
                    }
                    if (abs(dy) > 8f * density) {
                        dragged = true
                        val maxY = (screenHeight - layoutParams.height).coerceAtLeast(100)
                        layoutParams.y = (startY + dy.toInt()).coerceIn(60, maxY)
                        if (attached) {
                            runCatching { windowManager.updateViewLayout(root, layoutParams) }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        onOpenDrawer()
                    } else {
                        val newBias = (layoutParams.y.toFloat() / screenHeight.coerceAtLeast(1)).coerceIn(0.08f, 0.85f)
                        config = config.copy(verticalBias = newBias)
                        onConfigChanged(config)
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun attach() {
        if (attached) return
        runCatching {
            windowManager.addView(root, layoutParams)
            attached = true
        }
    }

    fun detach() {
        if (!attached) return
        runCatching { windowManager.removeViewImmediate(root) }
        attached = false
    }

    fun updateTaskCount(count: Int) {
        badgeText.text = if (count > 0) count.toString() else ""
    }

    fun updateConfig(newConfig: HandleConfig) {
        config = newConfig
        root.alpha = config.alpha.coerceIn(0.2f, 0.95f)
        layoutParams.gravity = (if (config.rightSide) Gravity.END else Gravity.START) or Gravity.TOP
        layoutParams.y = (screenHeight * config.verticalBias.coerceIn(0.08f, 0.85f)).toInt()
        layoutParams.height = ((config.heightDp + 12) * density).toInt()
        pill.layoutParams = FrameLayout.LayoutParams(
            (18 * density).toInt(),
            (config.heightDp * density).toInt().coerceIn((64 * density).toInt(), (180 * density).toInt()),
            Gravity.CENTER
        )
        if (attached) {
            runCatching { windowManager.updateViewLayout(root, layoutParams) }
        }
    }
}
