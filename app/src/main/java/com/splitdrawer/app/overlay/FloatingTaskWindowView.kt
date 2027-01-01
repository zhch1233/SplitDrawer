package com.splitdrawer.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.splitdrawer.app.engine.KeepAliveMath
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.model.VirtualTask

/**
 * Draggable & resizable overlay window displaying an active VirtualDisplay via TextureView,
 * routing touch events directly to the virtual displayId with optional quick-input bar and
 * visual keep-alive tap-point picker.
 */
@SuppressLint("ClickableViewAccessibility")
class FloatingTaskWindowView(
    private val context: Context,
    private val windowManager: WindowManager,
    initialTask: VirtualTask,
    private val onSurfaceReady: (String, Surface) -> Unit,
    private val onSurfaceLost: (String, Surface) -> Unit,
    private val onMotion: (String, Int, Float, Float, Long, Long) -> Unit,
    private val onBackKey: (String) -> Unit,
    private val onRelaunch: (String) -> Unit,
    private val onSwitchMode: (String, TaskDisplayMode) -> Unit,
    private val onClose: (String) -> Unit,
    private val onSendText: (String, String, Boolean) -> Unit,
    private val onSendKey: (String, Int, Int) -> Unit,
    private val onClearInput: (String) -> Unit,
    private val onPickKeepAlivePoint: (String, Float, Float) -> Unit
) {
    private var task: VirtualTask = initialTask
    private var attached = false
    private var currentSurface: Surface? = null
    private var pickPointMode = false
    private var inputBarVisible = false

    private val dm = context.resources.displayMetrics
    private val density = dm.density
    private val screenW = dm.widthPixels
    private val screenH = dm.heightPixels

    private val titleView = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val modeToggleBtn = createBarButton("小窗") {
        val next = if (task.mode == TaskDisplayMode.EXPANDED) {
            TaskDisplayMode.MINI_FLOAT
        } else {
            TaskDisplayMode.EXPANDED
        }
        onSwitchMode(task.taskId, next)
    }

    private val pickPointBtn = createBarButton("选点") {
        pickPointMode = !pickPointMode
        updatePickPointStyle()
        if (pickPointMode) {
            Toast.makeText(context, "点击下方画面任意安全位置，设为防假死点击点", Toast.LENGTH_SHORT).show()
        }
    }

    private val quickInputEdit = EditText(context).apply {
        hint = "输入文字，按键盘回车发送+回车..."
        setHintTextColor(Color.argb(150, 200, 210, 230))
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        background = GradientDrawable().apply {
            setColor(Color.argb(220, 30, 41, 59))
            cornerRadius = 8f * density
        }
        setPadding((10 * density).toInt(), (7 * density).toInt(), (10 * density).toInt(), (7 * density).toInt())
        setOnEditorActionListener { _, actionId, event ->
            val isEnter = actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isEnter) {
                val txt = text?.toString().orEmpty()
                onSendText(task.taskId, txt, true)
                setText("")
                true
            } else {
                false
            }
        }
    }

    private val quickInputBar = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setBackgroundColor(Color.argb(245, 15, 23, 42))
        setPadding((8 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(quickInputEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(createKeyChip("发送", Color.rgb(14, 116, 144)) {
                val txt = quickInputEdit.text?.toString().orEmpty()
                if (txt.isNotEmpty()) {
                    onSendText(task.taskId, txt, false)
                    quickInputEdit.setText("")
                }
            })
            addView(createKeyChip("发+↵", Color.rgb(5, 150, 105)) {
                val txt = quickInputEdit.text?.toString().orEmpty()
                onSendText(task.taskId, txt, true)
                quickInputEdit.setText("")
            })
        }
        addView(inputRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val keyStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * density).toInt(), 0, 0)
            addView(createKeyChip("回车 ↵", Color.rgb(37, 99, 235)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_ENTER, 0)
            })
            addView(createKeyChip("退格 ⌫", Color.rgb(51, 65, 85)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_DEL, 0)
            })
            addView(createKeyChip("粘贴", Color.rgb(51, 65, 85)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_PASTE, 0)
            })
            addView(createKeyChip("清空", Color.rgb(51, 65, 85)) {
                onClearInput(task.taskId)
            })
            addView(createKeyChip("Tab", Color.rgb(51, 65, 85)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_TAB, 0)
            })
            addView(createKeyChip("Esc", Color.rgb(51, 65, 85)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_ESCAPE, 0)
            })
            addView(createKeyChip("↑", Color.rgb(51, 65, 85)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_DPAD_UP, 0)
            })
            addView(createKeyChip("↓", Color.rgb(51, 65, 85)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_DPAD_DOWN, 0)
            })
            addView(createKeyChip("Ctrl+C", Color.rgb(127, 29, 29)) {
                onSendKey(task.taskId, KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON)
            })
            addView(createKeyChip("收起", Color.rgb(30, 41, 59)) {
                toggleInputBar(false)
            })
        }
        val keyScroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(keyStrip)
        }
        addView(keyScroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private val textureView = TextureView(context).apply {
        isOpaque = false
        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                st.setDefaultBufferSize(task.width, task.height)
                val surf = Surface(st)
                currentSurface = surf
                onSurfaceReady(task.taskId, surf)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                st.setDefaultBufferSize(task.width, task.height)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                val surf = currentSurface
                currentSurface = null
                if (surf != null) {
                    onSurfaceLost(task.taskId, surf)
                    runCatching { surf.release() }
                }
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    private val resizeGrip = TextView(context).apply {
        text = "◢"
        setTextColor(Color.argb(190, 56, 189, 248))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
    }

    private val inputBtn = createBarButton("输入") { toggleInputBar(!inputBarVisible) }
    private val relaunchBtn = createBarButton("重载") { onRelaunch(task.taskId) }

    private val emptyRecoveryOverlay = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.argb(235, 15, 23, 42))
        visibility = View.GONE
        setPadding((20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt())

        addView(TextView(context).apply {
            text = "应用已返回到根页面并退出\n（虚拟屏里没有系统桌面，所以画面会变空）"
            setTextColor(Color.rgb(226, 232, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        })

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (16 * density).toInt(), 0, 0)
            addView(createPillButton("重新打开应用", Color.rgb(14, 116, 144)) {
                onRelaunch(task.taskId)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (10 * density).toInt() }
            })
            addView(createPillButton("关闭虚拟屏", Color.rgb(185, 28, 28)) {
                onClose(task.taskId)
            })
        }
        addView(actions)
    }

    private val headerBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.argb(235, 15, 23, 42))
        setPadding((10 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(createBarButton("返回") { onBackKey(task.taskId) })
        addView(relaunchBtn)
        addView(inputBtn)
        addView(pickPointBtn)
        addView(modeToggleBtn)
        addView(createBarButton("收起") { onSwitchMode(task.taskId, TaskDisplayMode.DRAWER_HIDDEN) })
        addView(createBarButton("✕") { onClose(task.taskId) })
    }

    private val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.argb(245, 10, 15, 28))
            cornerRadius = 14f * density
            setStroke((1.5f * density).toInt(), Color.argb(180, 56, 189, 248))
        }
        clipToOutline = true

        addView(
            headerBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (40 * density).toInt())
        )
        addView(
            quickInputBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val contentFrame = FrameLayout(context)
        contentFrame.addView(
            textureView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        contentFrame.addView(
            emptyRecoveryOverlay,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        val gripSize = (28 * density).toInt()
        contentFrame.addView(
            resizeGrip,
            FrameLayout.LayoutParams(gripSize, gripSize, Gravity.END or Gravity.BOTTOM)
        )
        addView(contentFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private val layoutParams = WindowManager.LayoutParams(
        computeWidth(task.mode),
        computeHeight(task.mode),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = (screenW - width) / 2
        y = if (task.mode == TaskDisplayMode.EXPANDED) (screenH * 0.10f).toInt() else (screenH * 0.14f).toInt()
    }

    init {
        bindHeaderDrag()
        bindResizeGrip()
        bindTextureTouch()
        updateTask(task)
    }

    private fun createBarButton(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.rgb(226, 232, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
            setOnClickListener { onClick() }
        }
    }

    private fun createKeyChip(label: String, bgColor: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 7f * density
            }
            setPadding((9 * density).toInt(), (5 * density).toInt(), (9 * density).toInt(), (5 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (5 * density).toInt() }
            setOnClickListener { onClick() }
        }
    }

    private fun createPillButton(label: String, bgColor: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 10f * density
            }
            setPadding((14 * density).toInt(), (9 * density).toInt(), (14 * density).toInt(), (9 * density).toInt())
            setOnClickListener { onClick() }
        }
    }

    private fun updatePickPointStyle() {
        pickPointBtn.setTextColor(
            if (pickPointMode) Color.rgb(52, 211, 153) else Color.rgb(226, 232, 240)
        )
    }

    private fun toggleInputBar(show: Boolean) {
        inputBarVisible = show
        quickInputBar.visibility = if (show) View.VISIBLE else View.GONE
        inputBtn.setTextColor(if (show) Color.rgb(56, 189, 248) else Color.rgb(226, 232, 240))
        layoutParams.flags = if (show) {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        layoutParams.softInputMode = if (show) {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }
        if (attached) {
            runCatching { windowManager.updateViewLayout(root, layoutParams) }
        }
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (show) {
            quickInputEdit.post {
                quickInputEdit.requestFocus()
                imm?.showSoftInput(quickInputEdit, InputMethodManager.SHOW_IMPLICIT)
            }
        } else {
            imm?.hideSoftInputFromWindow(quickInputEdit.windowToken, 0)
            quickInputEdit.clearFocus()
        }
    }

    private fun bindHeaderDrag() {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        headerBar.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = (startX + (ev.rawX - downX).toInt()).coerceIn(-layoutParams.width / 2, screenW - 80)
                    layoutParams.y = (startY + (ev.rawY - downY).toInt()).coerceIn(40, screenH - 120)
                    if (attached) {
                        runCatching { windowManager.updateViewLayout(root, layoutParams) }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun bindResizeGrip() {
        var downX = 0f
        var downY = 0f
        var startW = 0
        var startH = 0
        resizeGrip.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startW = layoutParams.width
                    startH = layoutParams.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val minW = (160 * density).toInt()
                    val minH = (240 * density).toInt()
                    layoutParams.width = (startW + (ev.rawX - downX).toInt()).coerceIn(minW, (screenW * 0.96f).toInt())
                    layoutParams.height = (startH + (ev.rawY - downY).toInt()).coerceIn(minH, (screenH * 0.88f).toInt())
                    if (attached) {
                        runCatching { windowManager.updateViewLayout(root, layoutParams) }
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun bindTextureTouch() {
        textureView.setOnTouchListener { v, ev ->
            if (pickPointMode) {
                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    val normX = (ev.x / v.width.coerceAtLeast(1)).coerceIn(0.02f, 0.98f)
                    val normY = (ev.y / v.height.coerceAtLeast(1)).coerceIn(0.02f, 0.98f)
                    pickPointMode = false
                    updatePickPointStyle()
                    onPickKeepAlivePoint(task.taskId, normX, normY)
                    Toast.makeText(
                        context,
                        "已保存防假死点位 (${(normX * 100).toInt()}%, ${(normY * 100).toInt()}%)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@setOnTouchListener true
            }

            val mapped = KeepAliveMath.mapViewToDisplay(
                viewX = ev.x,
                viewY = ev.y,
                viewWidth = v.width,
                viewHeight = v.height,
                displayWidth = task.width,
                displayHeight = task.height
            )
            onMotion(
                task.taskId,
                ev.actionMasked,
                mapped.x,
                mapped.y,
                ev.downTime,
                ev.eventTime
            )
            true
        }
    }

    private fun computeWidth(mode: TaskDisplayMode): Int {
        return when (mode) {
            TaskDisplayMode.EXPANDED -> (screenW * 0.90f).toInt()
            TaskDisplayMode.MINI_FLOAT -> (screenW * 0.48f).toInt()
            TaskDisplayMode.DRAWER_HIDDEN -> (screenW * 0.48f).toInt()
        }
    }

    private fun computeHeight(mode: TaskDisplayMode): Int {
        return when (mode) {
            TaskDisplayMode.EXPANDED -> (screenH * 0.74f).toInt()
            TaskDisplayMode.MINI_FLOAT -> (screenH * 0.36f).toInt()
            TaskDisplayMode.DRAWER_HIDDEN -> (screenH * 0.36f).toInt()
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
        if (inputBarVisible) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(quickInputEdit.windowToken, 0)
            inputBarVisible = false
        }
        val surf = currentSurface
        currentSurface = null
        if (surf != null) {
            onSurfaceLost(task.taskId, surf)
            runCatching { surf.release() }
        }
        runCatching { windowManager.removeViewImmediate(root) }
        attached = false
    }

    fun updateTask(newTask: VirtualTask) {
        val modeChanged = newTask.mode != task.mode
        task = newTask
        val kaBadge = if (task.keepAlive.enabled) " ●保活" else ""
        titleView.text = "${task.appLabel} (#${task.displayId})$kaBadge"
        modeToggleBtn.text = if (task.mode == TaskDisplayMode.EXPANDED) "小窗" else "展开"

        val expanded = task.mode == TaskDisplayMode.EXPANDED
        relaunchBtn.visibility = if (expanded || task.displayEmpty) View.VISIBLE else View.GONE
        inputBtn.visibility = if (expanded) View.VISIBLE else View.GONE
        pickPointBtn.visibility = if (expanded) View.VISIBLE else View.GONE
        emptyRecoveryOverlay.visibility = if (task.displayEmpty) View.VISIBLE else View.GONE

        if (modeChanged && attached) {
            layoutParams.width = computeWidth(task.mode)
            layoutParams.height = computeHeight(task.mode)
            if (task.mode == TaskDisplayMode.EXPANDED) {
                layoutParams.x = (screenW - layoutParams.width) / 2
                layoutParams.y = (screenH * 0.10f).toInt()
            } else {
                layoutParams.x = (screenW - layoutParams.width - (12 * density).toInt()).coerceAtLeast(0)
                layoutParams.y = (screenH * 0.14f).toInt()
            }
            runCatching { windowManager.updateViewLayout(root, layoutParams) }
        }
    }
}
