package gw.pyramidpapercard

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

/** 服务、引擎、界面共享的状态和配置。坐标都是屏幕比例(0~1)，默认按 1220x2712 实机量取。 */
object ServiceHolder {
    var service: GameAccessibilityService? = null
    var floatingWindow: FloatingWindow? = null

    val connected = mutableStateOf(false)
    val foregroundPackage = mutableStateOf("（未检测到）")
    val lastCaptureSize = mutableStateOf("—")
    val engineRunning = mutableStateOf(false)
    val enginePhase = mutableStateOf("待机")

    val lastScreenState = mutableStateOf("—")
    val frameVersion = mutableStateOf(0)

    val logs = mutableStateListOf<String>()

    // ===== 引擎参数 =====
    /** 每步间隔：点击后等多久截下一帧。takeScreenshot 有系统限频，别调太小 */
    val stepDelayMs = mutableStateOf(150L)
    /** 连续翻牌这么多次没有消除 -> 判死局（牌堆一轮24张、可循环3次，留足余量） */
    val flipStuckLimit = mutableStateOf(45)
    /** 配对两次点击间隔（等选中动画） */
    val pairTapGapMs = mutableStateOf(450L)
    /** 通关/死局后自动重开 */
    val autoRestart = mutableStateOf(true)
    /** 重开点击后的等待（动画时间） */
    val restartDelayMs = mutableStateOf(900L)

    // ===== 重开按钮坐标（右上角回旋箭头）=====
    val restartBtnX = mutableStateOf(0.663f)
    val restartBtnY = mutableStateOf(0.250f)

    fun log(msg: String) {
        logs.add(0, msg)
        if (logs.size > 120) logs.removeAt(logs.size - 1)
    }
}
