package gw.pyramidpapercard

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 无障碍悬浮窗。
 *
 * 用 TYPE_ACCESSIBILITY_OVERLAY，从无障碍服务里 addView，
 * 不需要额外的「显示在其他应用上层」权限，也能接收点击。
 *
 * 流程：App 里点「开启悬浮窗」-> 用户切到游戏 -> 点悬浮窗的「开始」-> 自动玩。
 */
class FloatingWindow(private val service: Context) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var statusText: TextView? = null
    private var startBtn: Button? = null

    var shown = false
        private set

    /** 点开始/停止的回调，由引擎接管 */
    var onToggle: (() -> Unit)? = null

    fun show() {
        if (shown) return
        try {
            val root = buildView()
            rootView = root
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = 20
            lp.y = 120
            params = lp
            wm.addView(root, lp)
            shown = true
            ServiceHolder.log("悬浮窗已显示")
            refresh()
        } catch (e: Exception) {
            ServiceHolder.log("悬浮窗显示失败: ${e.message}")
        }
    }

    fun hide() {
        if (!shown) return
        rootView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        rootView = null
        shown = false
    }

    /** 引擎状态变化时刷新按钮和状态文字 */
    fun refresh() {
        handler.post {
            val running = ServiceHolder.engineRunning.value
            startBtn?.text = if (running) "停止" else "开始"
            startBtn?.setBackgroundColor(
                if (running) Color.rgb(198, 40, 40) else Color.rgb(46, 125, 50)
            )
            statusText?.text = buildString {
                append("[$BUILD_TAG] ${ServiceHolder.enginePhase.value}\n")
                append("识别：${ServiceHolder.lastScreenState.value}\n")
                append("截屏：${ServiceHolder.lastCaptureSize.value} 包名：${shortPkg(ServiceHolder.foregroundPackage.value)}")
            }
        }
    }

    private fun shortPkg(pkg: String): String {
        val clean = pkg.trim().trim('（', '）')
        return clean.substringAfterLast('.').take(18)
    }

    private fun buildView(): View {
        // 套一层带背景的容器
        val wrap = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(28, 28, 32))
            setPadding(2, 2, 2, 2)
            alpha = 0.92f
        }

        // 顶部状态条，兼作拖拽手柄
        val dragHandle = TextView(service).apply {
            text = "状态：待机"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(42, 42, 48))
            setPadding(18, 12, 18, 12)
        }
        dragHandle.setOnTouchListener(DragListener())
        wrap.addView(dragHandle)
        statusText = dragHandle

        val btn = Button(service).apply {
            text = "开始"
            textSize = 15f
            setBackgroundColor(Color.rgb(46, 125, 50))
            setTextColor(Color.WHITE)
            isAllCaps = false
            setPadding(24, 8, 24, 8)
            setOnClickListener { onToggle?.invoke() }
        }
        wrap.addView(btn)
        startBtn = btn

        return wrap
    }

    /** 拖状态条移动整个悬浮窗；按钮点击不受影响 */
    private inner class DragListener : View.OnTouchListener {
        private var offsetX = 0f
        private var offsetY = 0f

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val lp = params ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    offsetX = event.rawX - lp.x
                    offsetY = event.rawY - lp.y
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val nx = (event.rawX - offsetX).toInt()
                    val ny = (event.rawY - offsetY).toInt()
                    // 移动超过阈值才真更新，避免抖动
                    if (abs(nx - lp.x) + abs(ny - lp.y) > 2) {
                        lp.x = nx
                        lp.y = ny
                        rootView?.let {
                            try { wm.updateViewLayout(it, lp) } catch (_: Exception) {}
                        }
                        params = lp
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> return true
                else -> return false
            }
        }
    }
}
