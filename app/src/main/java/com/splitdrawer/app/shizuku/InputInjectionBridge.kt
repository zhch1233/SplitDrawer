package com.splitdrawer.app.shizuku

import android.annotation.SuppressLint
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method

/**
 * Targeted displayId input injector using InputManagerGlobal (Android 14+) / InputManager (Android 12-13).
 * Injects touch & key events directly into a VirtualDisplay without stealing primary display focus.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class InputInjectionBridge {

    private val inputManagerInstance: Any?
    private val injectMethod: Method?
    private val setMotionDisplayIdMethod: Method?
    private val setKeyDisplayIdMethod: Method?

    @Volatile
    var lastError: String = ""
        private set

    init {
        val pair = resolveInputManager()
        inputManagerInstance = pair.first
        injectMethod = pair.second

        setMotionDisplayIdMethod = runCatching {
            MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()

        setKeyDisplayIdMethod = runCatching {
            KeyEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    private fun resolveInputManager(): Pair<Any?, Method?> {
        val classNames = listOf(
            "android.hardware.input.InputManagerGlobal",
            "android.hardware.input.InputManager"
        )
        for (name in classNames) {
            try {
                val cls = Class.forName(name)
                val instance = cls.getDeclaredMethod("getInstance").invoke(null)
                val inject = cls.getMethod(
                    "injectInputEvent",
                    InputEvent::class.java,
                    Int::class.javaPrimitiveType
                )
                if (instance != null) {
                    return instance to inject
                }
            } catch (t: Throwable) {
                lastError = "${t.javaClass.simpleName}: ${t.message}"
            }
        }
        return null to null
    }

    fun isReady(): Boolean = inputManagerInstance != null && injectMethod != null

    fun injectMotionEvent(
        displayId: Int,
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long
    ): Boolean {
        val im = inputManagerInstance ?: return false
        val method = injectMethod ?: return false
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        return try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            setMotionDisplayIdMethod?.invoke(event, displayId)
            (method.invoke(im, event, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean) ?: false
        } catch (t: Throwable) {
            lastError = "injectMotionEvent: ${(t.cause ?: t).message}"
            false
        } finally {
            event.recycle()
        }
    }

    fun injectTap(displayId: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val downOk = injectMotionEvent(displayId, MotionEvent.ACTION_DOWN, x, y, now, now)
        if (!downOk) return false
        return injectMotionEvent(displayId, MotionEvent.ACTION_UP, x, y, now, now + 35L)
    }

    fun injectSwipe(
        displayId: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Int
    ): Boolean {
        val safeDuration = durationMs.coerceIn(40, 1500)
        val steps = (safeDuration / 16).coerceIn(3, 30)
        val downTime = SystemClock.uptimeMillis()
        if (!injectMotionEvent(displayId, MotionEvent.ACTION_DOWN, x1, y1, downTime, downTime)) {
            return false
        }
        val stepDelay = (safeDuration / steps).toLong().coerceAtLeast(8L)
        for (i in 1..steps) {
            SystemClock.sleep(stepDelay)
            val fraction = i.toFloat() / steps.toFloat()
            val cx = x1 + (x2 - x1) * fraction
            val cy = y1 + (y2 - y1) * fraction
            val now = SystemClock.uptimeMillis()
            injectMotionEvent(displayId, MotionEvent.ACTION_MOVE, cx, cy, downTime, now)
        }
        val endTime = SystemClock.uptimeMillis()
        return injectMotionEvent(displayId, MotionEvent.ACTION_UP, x2, y2, downTime, endTime)
    }

    fun injectKeyEvent(displayId: Int, keyCode: Int, metaState: Int = 0): Boolean {
        val im = inputManagerInstance ?: return false
        val method = injectMethod ?: return false
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState)
        val up = KeyEvent(now, now + 25L, KeyEvent.ACTION_UP, keyCode, 0, metaState)
        return try {
            down.source = InputDevice.SOURCE_KEYBOARD
            up.source = InputDevice.SOURCE_KEYBOARD
            setKeyDisplayIdMethod?.invoke(down, displayId)
            setKeyDisplayIdMethod?.invoke(up, displayId)
            val ok1 = (method.invoke(im, down, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean) ?: false
            val ok2 = (method.invoke(im, up, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean) ?: false
            ok1 && ok2
        } catch (t: Throwable) {
            lastError = "injectKeyEvent: ${(t.cause ?: t).message}"
            false
        }
    }

    companion object {
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
    }
}
