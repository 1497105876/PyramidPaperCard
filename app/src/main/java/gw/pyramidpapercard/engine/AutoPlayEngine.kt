package gw.pyramidpapercard.engine

import android.graphics.Bitmap
import gw.pyramidpapercard.GameAccessibilityService
import gw.pyramidpapercard.ServiceHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 自动玩引擎。每步：截屏 -> 识别棋盘 -> 求解出一步 -> 发手势点击。
 *
 * 死局：连续翻牌 flipStuckLimit 次都没有任何消除（牌数没减少），
 * 判为死局，走重开流程（点右上角重开按钮）。
 * 通关：金字塔全消，自动重开下一局（除非关了自动重开）。
 */
class AutoPlayEngine(
    private val scope: CoroutineScope,
    private val recognizer: gw.pyramidpapercard.recognition.BoardRecognizer,
    private val solver: Solver = Solver(),
) {
    private var job: Job? = null

    @Volatile
    var running = false
        private set

    @Volatile
    var phase: Phase = Phase.IDLE
        private set

    enum class Phase { IDLE, PLAYING, RESTARTING, STOPPED }

    /** 每步间隔：截屏+点击一轮后的等待 */
    var stepDelayMs: Long
        get() = ServiceHolder.stepDelayMs.value
        set(v) { ServiceHolder.stepDelayMs.value = v }

    /** 连续翻牌这么多次没有消除 -> 死局重开 */
    var flipStuckLimit: Int
        get() = ServiceHolder.flipStuckLimit.value
        set(v) { ServiceHolder.flipStuckLimit.value = v }

    /** 配对时两次点击的间隔：要等游戏的选中动画走完，否则第二张被吞 */
    var pairTapGapMs: Long
        get() = ServiceHolder.pairTapGapMs.value
        set(v) { ServiceHolder.pairTapGapMs.value = v }

    var autoRestart: Boolean
        get() = ServiceHolder.autoRestart.value
        set(v) { ServiceHolder.autoRestart.value = v }

    /** 目标包名过滤：非空时只在这个包前台才动作 */
    var targetPackage = ""

    private var steps = 0
    private var clearedRounds = 0
    private var noProgressFlips = 0
    private var lastPresent = -1

    fun start() {
        if (running) return
        ServiceHolder.log("启动自动玩金字塔纸牌")
        running = true
        steps = 0
        clearedRounds = 0
        noProgressFlips = 0
        lastPresent = -1
        phase = Phase.PLAYING
        publishState()
        job = scope.launch(Dispatchers.Default) {
            while (isActive && running) {
                try {
                    runStep()
                } catch (e: Exception) {
                    ServiceHolder.log("出错：${e.message}")
                    stop()
                    break
                }
                delay(stepDelayMs)
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        phase = Phase.STOPPED
        publishState()
        job?.cancel()
        job = null
        ServiceHolder.log("已停止，共操作 $steps 步，通关 $clearedRounds 局")
    }

    private suspend fun runStep() {
        val service = ServiceHolder.service ?: run {
            ServiceHolder.log("无障碍服务没连上，停了")
            stop()
            return
        }
        if (targetPackage.isNotBlank() && !service.isTargetForeground(targetPackage)) {
            delay(200)
            return
        }

        val bmp = service.captureBitmap() ?: run {
            ServiceHolder.log("截屏失败，跳过这步")
            return
        }
        val w = bmp.width
        val h = bmp.height
        val state = try {
            recognizer.recognize(bmp)
        } finally {
            bmp.recycle()
        }

        ServiceHolder.lastScreenState.value = state.summary
        ServiceHolder.frameVersion.value++

        // 进展追踪：牌数比上帧少了 = 有消除，清零卡住计数
        val present = state.cards.count { it.present }
        if (lastPresent >= 0 && present < lastPresent) {
            noProgressFlips = 0
        }
        lastPresent = present

        // 通关检测
        if (present == 0) {
            clearedRounds++
            ServiceHolder.log("通关！第 $clearedRounds 局清空，自动开下一局")
            if (autoRestart) {
                restart(service, w, h)
            } else {
                stop()
            }
            return
        }

        // 死局检测：连续翻牌太久没进展
        if (noProgressFlips >= flipStuckLimit) {
            ServiceHolder.log("卡住（连续翻牌 $noProgressFlips 次无消除），重开")
            if (autoRestart) {
                noProgressFlips = 0
                restart(service, w, h)
            } else {
                stop()
            }
            return
        }

        val move = solver.decide(state)
        when (move.type) {
            Move.Type.PAIR -> {
                if (move.slots.size == 2) {
                    val a = move.slots[0]
                    val b = move.slots[1]
                    // 点第一张 -> 等游戏选中动画走完 -> 再点第二张。
                    // 间隔太短(之前90ms)第二下会被游戏的选中动画吞掉，表现为"只点一张"。
                    val ok1 = service.tapAsync(a.xRatio, a.yRatio, w, h)
                    delay(pairTapGapMs)
                    val ok2 = service.tapAsync(b.xRatio, b.yRatio, w, h)
                    if (ok1 && ok2) steps++
                    ServiceHolder.log("第 $steps 步：${move.note}（点 ${a.rank}@${a.row},${a.idx} + ${b.rank}@${b.row},${b.idx}；手势 ok=$ok1/$ok2）")
                }
            }
            Move.Type.SINGLE_K -> {
                val k = move.slots.firstOrNull()
                if (k != null) {
                    val ok = service.tapAsync(k.xRatio, k.yRatio, w, h)
                    if (ok) steps++
                    ServiceHolder.log("第 $steps 步：${move.note}")
                }
            }
            Move.Type.FLIP -> {
                val (fx, fy) = recognizer.flipTap()
                val ok = service.tapAsync(fx, fy, w, h)
                if (ok) {
                    steps++
                    noProgressFlips++
                }
                ServiceHolder.log("第 $steps 步：${move.note}（连续 $noProgressFlips）")
            }
            Move.Type.RESTART -> restart(service, w, h)
            Move.Type.NONE -> { /* 等等看 */ }
        }
    }

    /** 重开：点右上角重开按钮 */
    private suspend fun restart(service: GameAccessibilityService, w: Int, h: Int) {
        phase = Phase.RESTARTING
        publishState()
        val rx = ServiceHolder.restartBtnX.value
        val ry = ServiceHolder.restartBtnY.value
        service.tapAsync(rx, ry, w, h)
        delay(ServiceHolder.restartDelayMs.value)
        noProgressFlips = 0
        lastPresent = -1
        phase = Phase.PLAYING
        publishState()
        ServiceHolder.log("已重开")
    }

    private fun publishState() {
        val isRunning = running
        val phaseName = when (phase) {
            Phase.IDLE -> "待机"
            Phase.PLAYING -> "游戏中"
            Phase.RESTARTING -> "重开中…"
            Phase.STOPPED -> "已停止"
        }
        kotlinx.coroutines.MainScope().launch {
            ServiceHolder.engineRunning.value = isRunning
            ServiceHolder.enginePhase.value = phaseName
            ServiceHolder.floatingWindow?.refresh()
        }
    }
}
