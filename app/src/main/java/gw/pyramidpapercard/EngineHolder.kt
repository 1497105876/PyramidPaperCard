package gw.pyramidpapercard

import gw.pyramidpapercard.engine.AutoPlayEngine
import gw.pyramidpapercard.engine.Solver
import gw.pyramidpapercard.recognition.BoardRecognizer
import gw.pyramidpapercard.recognition.RankTemplates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 全局唯一的模板库、识别器、引擎。悬浮窗和设置页共用同一实例。 */
object EngineHolder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var recognizerInstance: BoardRecognizer? = null

    /** 识别器需要 Context 加载 assets，第一次访问时从无障碍服务拿 */
    fun recognizer(): BoardRecognizer {
        val ctx = ServiceHolder.service
            ?: throw IllegalStateException("无障碍服务未连接，无法加载模板")
        if (recognizerInstance == null) {
            recognizerInstance = BoardRecognizer(RankTemplates(ctx))
        }
        return recognizerInstance!!
    }

    val engine: AutoPlayEngine by lazy {
        AutoPlayEngine(scope, recognizer())
    }
}
