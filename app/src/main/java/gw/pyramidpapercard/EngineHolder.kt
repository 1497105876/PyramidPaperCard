package gw.pyramidpapercard

import android.content.Context
import gw.pyramidpapercard.engine.AutoPlayEngine
import gw.pyramidpapercard.recognition.BoardRecognizer
import gw.pyramidpapercard.recognition.RankTemplates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 全局唯一的模板库、识别器、引擎。悬浮窗和设置页共用同一实例。
 *
 * 模板存在 assets 里，需要一个 Context 才能读。这里用 applicationContext
 * 在 App 启动时就初始化好，不依赖无障碍服务——否则 MainActivity 一访问
 * engine 就会因为服务没连上而崩。
 */
object EngineHolder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var recognizerInstance: BoardRecognizer? = null

    /** 在 MainActivity.onCreate 里调用，用 applicationContext 预加载模板 */
    fun init(context: Context) {
        if (recognizerInstance == null) {
            recognizerInstance = BoardRecognizer(RankTemplates(context.applicationContext))
        }
    }

    fun recognizer(): BoardRecognizer {
        // 兜底：万一是从无障碍服务那条路径先进来的，用服务自己的 Context 初始化
        if (recognizerInstance == null) {
            ServiceHolder.service?.let { init(it) }
        }
        return recognizerInstance
            ?: throw IllegalStateException("引擎未初始化，请先调用 EngineHolder.init")
    }

    val engine: AutoPlayEngine by lazy {
        AutoPlayEngine(scope, recognizer())
    }
}
