package gw.pyramidpapercard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 无障碍服务：负责两件事
 * 1. takeScreenshot 抓当前屏幕（API 30+，minSdk 36 没问题）
 * 2. dispatchGesture 往屏幕发点击（不用 root）
 *
 * 权限得用户去系统设置里手动开，App 里给跳转按钮。
 */
class GameAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        ServiceHolder.service = this
        ServiceHolder.connected.value = true
        // 模板预加载（若 App 还没打开过也能工作）
        try { EngineHolder.init(this) } catch (e: Exception) { Log.e(TAG, "模板加载失败", e) }
        Log.i(TAG, "无障碍服务已连接")

        // 服务一连上就创建并显示悬浮窗（TYPE_ACCESSIBILITY_OVERLAY 不需要额外权限）
        if (ServiceHolder.floatingWindow == null) {
            val fw = FloatingWindow(this)
            fw.onToggle = {
                val engine = EngineHolder.engine
                if (engine.running) engine.stop() else engine.start()
                fw.refresh()
            }
            ServiceHolder.floatingWindow = fw
        }
        ServiceHolder.floatingWindow?.show()
        ServiceHolder.floatingWindow?.refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 记录当前前台包名，界面上显示，方便确认切到的是不是目标游戏。
        // 跳过自己（悬浮窗会触发事件把包名覆盖成自己的，导致目标包名过滤把游戏挡掉）。
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (pkg != ServiceHolder.foregroundPackage.value) {
            ServiceHolder.foregroundPackage.value = pkg
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "无障碍服务被中断")
    }

    override fun onDestroy() {
        ServiceHolder.floatingWindow?.hide()
        ServiceHolder.floatingWindow = null
        ServiceHolder.service = null
        ServiceHolder.connected.value = false
        EngineHolder.engine.stop()
        super.onDestroy()
    }

    /** 当前前台是不是目标游戏（包名从界面填，空字符串表示不限制） */
    fun isTargetForeground(target: String): Boolean {
        if (target.isBlank()) return true
        return ServiceHolder.foregroundPackage.value == target
    }

    /**
     * 抓屏。takeScreenshot 有频率限制（太频繁会回 ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT），
     * 调用方用 stepDelayMs 自己节流。
     */
    fun captureScreen(onResult: (Bitmap?) -> Unit) {
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    try {
                        // wrapHardwareBuffer 拿到的是 GPU 位图，getPixel() 读不了，
                        // 得 copy 一份 CPU 能访问的 ARGB_8888
                        val hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        if (hardwareBitmap == null) {
                            ServiceHolder.log("抓屏失败：无法包装 HardwareBuffer")
                            onResult(null)
                            return
                        }
                        val bitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                        hardwareBitmap.recycle()
                        ServiceHolder.lastCaptureSize.value = "${bitmap.width}x${bitmap.height}"
                        onResult(bitmap)
                    } catch (e: Exception) {
                        Log.e(TAG, "抓屏转 Bitmap 失败", e)
                        ServiceHolder.log("抓屏失败: ${e.message}")
                        onResult(null)
                    } finally {
                        buffer.close()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    val msg = when (errorCode) {
                        ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "抓屏太快，稍后再试"
                        ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "没有抓屏权限"
                        ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "无效显示器"
                        ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "无效窗口"
                        else -> "抓屏失败 code=$errorCode"
                    }
                    Log.w(TAG, msg)
                    onResult(null)
                }
            },
        )
    }

    /**
     * 点击屏幕上某个比例坐标。用一个极短的 stroke：起点=终点就是点击。
     * 飞船会瞬移到点击的 x。
     */
    fun tap(xRatio: Float, yRatio: Float, screenW: Int, screenH: Int, onDone: (Boolean) -> Unit = {}) {
        try {
            val x = screenW * xRatio
            val y = screenH * yRatio
            val path = Path().apply {
                moveTo(x, y)
                lineTo(x, y)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, 40)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) = onDone(true)
                    override fun onCancelled(gestureDescription: GestureDescription?) = onDone(false)
                },
                null,
            )
            if (!ok) onDone(false)
        } catch (e: Exception) {
            ServiceHolder.log("点击失败: ${e.message}")
            onDone(false)
        }
    }

    /** 给协程用的截屏封装 */
    suspend fun captureBitmap(): Bitmap? = suspendCancellableCoroutine { cont ->
        captureScreen { bitmap ->
            if (cont.isActive) cont.resume(bitmap)
        }
    }

    /** 协程版点击 */
    suspend fun tapAsync(x: Float, y: Float, w: Int, h: Int): Boolean = suspendCancellableCoroutine { cont ->
        tap(x, y, w, h) { ok ->
            if (cont.isActive) cont.resume(ok)
        }
    }

    companion object {
        private const val TAG = "Pyramid-A11y"
    }
}
