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
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.splitdrawer.app.model.InstalledAppInfo
import com.splitdrawer.app.model.TaskDisplayMode
import com.splitdrawer.app.model.VirtualTask

/**
 * Unified slide-out Split Drawer panel showing live preview cards for all running VirtualTasks,
 * quick app launcher, Quiet Mode master toggle, and OLED Black Veil trigger.
 */
@SuppressLint("ClickableViewAccessibility")
class SideDrawerPanelView(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onDismiss: () -> Unit,
    private val onSelectMode: (String, TaskDisplayMode) -> Unit,
    private val onToggleKeepAlive: (String) -> Unit,
    private val onToggleLock: (String) -> Unit,
    private val onCloseTask: (String) -> Unit,
    private val onMinimizeAll: () -> Unit,
    private val onToggleQuietMode: () -> Unit,
    private val onToggleOledVeil: () -> Unit,
    private val onRequestAppList: () -> List<InstalledAppInfo>,
    private val onLaunchApp: (InstalledAppInfo, TaskDisplayMode) -> Unit,
    private val onPreviewSurfaceReady: (String, Surface) -> Unit,
    private val onPreviewSurfaceLost: (String, Surface) -> Unit
) {
    private var attached = false
    private var showingAppPicker = false
    private val previewSurfaces = mutableMapOf<String, Surface>()
    private val heartbeatLabels = mutableMapOf<String, TextView>()

    private val dm = context.resources.displayMetrics
    private val density = dm.density
    private val screenW = dm.widthPixels

    private val titleLabel = TextView(context).apply {
        text = "分屏抽屉"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
    }

    private val quietBtn = makeChip("清净模式: 关", Color.rgb(51, 65, 85)) { onToggleQuietMode() }
    private val oledBtn = makeChip("OLED黑屏挂机", Color.rgb(30, 41, 59)) { onToggleOledVeil() }
    private val addBtn = makeChip("+ 添加应用", Color.rgb(14, 116, 144)) {
        showingAppPicker = !showingAppPicker
        rebuildBody(lastTasks)
    }
    private val hideAllBtn = makeChip("全部收起挂机", Color.rgb(30, 58, 138)) { onMinimizeAll() }

    private val listContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, (8 * density).toInt(), 0, (24 * density).toInt())
    }

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.argb(242, 15, 23, 42))
            cornerRadius = 20f * density
            setStroke((1 * density).toInt(), Color.argb(120, 56, 189, 248))
        }
        setPadding((14 * density).toInt(), (18 * density).toInt(), (14 * density).toInt(), (14 * density).toInt())

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titleLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(makeChip("关闭", Color.rgb(51, 65, 85)) { onDismiss() })
        }
        addView(headerRow)

        val actionRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (10 * density).toInt(), 0, (6 * density).toInt())
            addView(addBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * density).toInt()
            })
            addView(hideAllBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(actionRow1)

        val actionRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * density).toInt())
            addView(quietBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * density).toInt()
            })
            addView(oledBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(actionRow2)

        val scrollView = ScrollView(context).apply {
            addView(listContainer)
        }
        addView(scrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private val root = FrameLayout(context).apply {
        setBackgroundColor(Color.argb(120, 0, 0, 0))
        setOnClickListener { onDismiss() }
        panel.setOnClickListener { /* consume click inside drawer */ }
        val panelLp = FrameLayout.LayoutParams(
            (screenW * 0.80f).toInt(),
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.END
        ).apply {
            topMargin = (36 * density).toInt()
            bottomMargin = (24 * density).toInt()
            marginEnd = (8 * density).toInt()
        }
        addView(panel, panelLp)
    }

    private val layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    )

    private var lastTasks: List<VirtualTask> = emptyList()

    private fun makeChip(label: String, bgColor: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 10f * density
            }
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            setOnClickListener { onClick() }
        }
    }

    fun show(tasks: List<VirtualTask>, quietModeActive: Boolean, rightSide: Boolean) {
        updateQuietMode(quietModeActive)
        val lp = panel.layoutParams as FrameLayout.LayoutParams
        lp.gravity = if (rightSide) Gravity.END else Gravity.START
        panel.layoutParams = lp

        lastTasks = tasks
        showingAppPicker = false
        rebuildBody(tasks)

        if (!attached) {
            runCatching {
                windowManager.addView(root, layoutParams)
                attached = true
            }
        }
    }

    fun hide() {
        if (!attached) return
        releaseAllPreviewSurfaces()
        runCatching { windowManager.removeViewImmediate(root) }
        attached = false
    }

    fun updateTasks(tasks: List<VirtualTask>) {
        val prevSignature = lastTasks.map { listOf(it.taskId, it.mode, it.keepAlive.enabled, it.locked) }
        val nextSignature = tasks.map { listOf(it.taskId, it.mode, it.keepAlive.enabled, it.locked) }
        lastTasks = tasks
        if (attached && !showingAppPicker) {
            if (prevSignature == nextSignature) {
                // Only dynamic counters (e.g. heartbeatCount) changed; update labels in place without flickering TextureViews
                tasks.forEach { t ->
                    heartbeatLabels[t.taskId]?.text =
                        if (t.keepAlive.enabled) "心跳 ${t.heartbeatCount}" else "虚拟屏 #${t.displayId}"
                }
            } else {
                rebuildBody(tasks)
            }
        }
    }

    fun updateQuietMode(active: Boolean) {
        quietBtn.text = if (active) "清净模式: 开" else "清净模式: 关"
        quietBtn.background = GradientDrawable().apply {
            setColor(if (active) Color.rgb(16, 185, 129) else Color.rgb(51, 65, 85))
            cornerRadius = 10f * density
        }
    }

    private fun releaseAllPreviewSurfaces() {
        val entries = previewSurfaces.entries.toList()
        previewSurfaces.clear()
        for ((taskId, surface) in entries) {
            onPreviewSurfaceLost(taskId, surface)
            runCatching { surface.release() }
        }
    }

    private fun rebuildBody(tasks: List<VirtualTask>) {
        releaseAllPreviewSurfaces()
        heartbeatLabels.clear()
        listContainer.removeAllViews()
        titleLabel.text = "分屏抽屉 (${tasks.size})"
        addBtn.text = if (showingAppPicker) "← 返回任务列表" else "+ 添加应用"

        if (showingAppPicker) {
            val apps = onRequestAppList()
            for (app in apps.take(80)) {
                listContainer.addView(buildAppPickerRow(app))
            }
            return
        }

        if (tasks.isEmpty()) {
            val empty = TextView(context).apply {
                text = "抽屉里还没有运行中的虚拟屏任务。\n点击上方「+ 添加应用」即可把任意 App 装进独立虚拟屏或后台挂机舱。"
                setTextColor(Color.rgb(148, 163, 184))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding((8 * density).toInt(), (24 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            }
            listContainer.addView(empty)
            return
        }

        for (task in tasks) {
            listContainer.addView(buildTaskCard(task))
        }
    }

    private fun buildAppPickerRow(app: InstalledAppInfo): View {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(200, 30, 41, 59))
                cornerRadius = 10f * density
            }
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * density).toInt() }

            val nameCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = app.label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(TextView(context).apply {
                    text = app.packageName
                    setTextColor(Color.rgb(148, 163, 184))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            addView(nameCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(makeChip("展开", Color.rgb(14, 116, 144)) {
                showingAppPicker = false
                onLaunchApp(app, TaskDisplayMode.EXPANDED)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (4 * density).toInt() }
            })
            addView(makeChip("后台挂", Color.rgb(79, 70, 229)) {
                showingAppPicker = false
                onLaunchApp(app, TaskDisplayMode.DRAWER_HIDDEN)
            })
        }
    }

    private fun buildTaskCard(task: VirtualTask): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(220, 30, 41, 59))
                cornerRadius = 14f * density
                setStroke(
                    (1 * density).toInt(),
                    if (task.keepAlive.enabled) Color.argb(180, 52, 211, 153) else Color.argb(90, 148, 163, 184)
                )
            }
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }

        val modeText = when {
            task.displayEmpty -> "已退出(点击重载)"
            task.mode == TaskDisplayMode.EXPANDED -> "展开态"
            task.mode == TaskDisplayMode.MINI_FLOAT -> "悬浮小窗"
            else -> "后台挂机中"
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "${task.appLabel}  ·  #$modeText"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val statusLabel = TextView(context).apply {
                text = if (task.keepAlive.enabled) "心跳 ${task.heartbeatCount}" else "虚拟屏 #${task.displayId}"
                setTextColor(if (task.keepAlive.enabled) Color.rgb(52, 211, 153) else Color.rgb(148, 163, 184))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            }
            heartbeatLabels[task.taskId] = statusLabel
            addView(statusLabel)
        }
        card.addView(topRow)

        // Live preview TextureView ONLY when task is currently hidden in the drawer (so we don't steal an active floating window's surface)
        if (task.mode == TaskDisplayMode.DRAWER_HIDDEN) {
            val preview = TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        st.setDefaultBufferSize(task.width, task.height)
                        val s = Surface(st)
                        previewSurfaces[task.taskId] = s
                        onPreviewSurfaceReady(task.taskId, s)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        val s = previewSurfaces.remove(task.taskId)
                        if (s != null) {
                            onPreviewSurfaceLost(task.taskId, s)
                            runCatching { s.release() }
                        }
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
                setOnClickListener { onSelectMode(task.taskId, TaskDisplayMode.EXPANDED) }
            }
            card.addView(
                preview,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (130 * density).toInt()
                ).apply { topMargin = (8 * density).toInt() }
            )
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * density).toInt(), 0, 0)
            addView(makeChip("展开", Color.rgb(14, 116, 144)) {
                onSelectMode(task.taskId, TaskDisplayMode.EXPANDED)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (4 * density).toInt()
                }
            })
            addView(makeChip("小窗", Color.rgb(59, 130, 246)) {
                onSelectMode(task.taskId, TaskDisplayMode.MINI_FLOAT)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (4 * density).toInt()
                }
            })
            addView(
                makeChip(
                    if (task.keepAlive.enabled) "保活✓" else "保活",
                    if (task.keepAlive.enabled) Color.rgb(16, 185, 129) else Color.rgb(71, 85, 105)
                ) { onToggleKeepAlive(task.taskId) }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (4 * density).toInt()
                    }
                }
            )
            addView(
                makeChip(
                    if (task.locked) "已锁" else "锁定",
                    if (task.locked) Color.rgb(217, 119, 6) else Color.rgb(71, 85, 105)
                ) { onToggleLock(task.taskId) }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (4 * density).toInt()
                    }
                }
            )
            addView(makeChip("关闭", Color.rgb(185, 28, 28)) {
                onCloseTask(task.taskId)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        card.addView(btnRow)
        return card
    }
}
