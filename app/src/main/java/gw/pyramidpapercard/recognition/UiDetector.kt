package gw.pyramidpapercard.recognition

/** 当前屏幕处于哪个界面 */
enum class ScreenKind {
    BOARD,        // 牌局（金字塔在）
    WIN,          // 「游戏胜利」结算页
    LEVEL_SELECT, // 关卡页：有「重新开始」「继续游戏」
    HOME,         // 主页：有「开始游戏」
    CONFIRM,      // 确认弹窗：是否重新开始？是/否
    UNKNOWN,
}

/**
 * 界面识别 + 各按钮坐标。
 *
 * 判据全部来自真机截图实测（1220x2712）：
 *  - 弹窗：「是」绿按钮 G≈0.75、「否」粉按钮 P≈0.55，其它界面都 ≤0.19
 *  - 关卡页：「重新开始」橙红按钮 R≈0.83，主页该处 R=0.00
 *  - 主页/关卡页：顶行牌堆图案亮 0.61 + 中心白 0.74
 *  - 胜利页：顶行亮 0.00 + 中心亮 0.18
 *  - 牌局：顶行亮 0.38 + 中心亮 0.17
 */
object UiDetector {
    const val DESIGN_W = 1220f
    const val DESIGN_H = 2712f

    // ===== 按钮中心（设计坐标） =====
    const val EXIT_X = 1089f;  const val EXIT_Y = 2590f   // 右下角橙色箭头（退出）
    const val YES_X = 436f;    const val YES_Y = 1477f    // 弹窗「是」
    const val RESTART_X = 400f; const val RESTART_Y = 1901f // 「重新开始」
    const val PLAY_X = 582f;   const val PLAY_Y = 1901f    // 「开始游戏」

    private fun inRange(v: Float, lo: Float, hi: Float) = v in lo..hi

    /** 区域内满足条件的像素占比。[x0,x1,y0,y1] 是设计坐标 */
    private fun ratio(
        gray: FloatArray, sat: FloatArray, hue: FloatArray, w: Int, h: Int,
        sx: Float, sy: Float,
        x0: Float, x1: Float, y0: Float, y1: Float,
        hueLo: Float, hueHi: Float, satMin: Float, grayMin: Float,
    ): Float {
        val ax0 = (x0 * sx).toInt(); val ax1 = (x1 * sx).toInt()
        val ay0 = (y0 * sy).toInt(); val ay1 = (y1 * sy).toInt()
        var cnt = 0; var tot = 0
        for (yy in ay0 until ay1) {
            if (yy !in 0 until h) continue
            for (xx in ax0 until ax1) {
                if (xx !in 0 until w) continue
                val i = yy * w + xx
                if (inRange(hue[i], hueLo, hueHi) && sat[i] > satMin && gray[i] > grayMin) cnt++
                tot++
            }
        }
        return if (tot > 0) cnt.toFloat() / tot else 0f
    }

    /** 区域内亮度>阈值的像素占比 */
    private fun brightRatio(
        gray: FloatArray, w: Int, h: Int, sx: Float, sy: Float,
        x0: Float, x1: Float, y0: Float, y1: Float, th: Float,
    ): Float {
        val ax0 = (x0 * sx).toInt(); val ax1 = (x1 * sx).toInt()
        val ay0 = (y0 * sy).toInt(); val ay1 = (y1 * sy).toInt()
        var cnt = 0; var tot = 0
        for (yy in ay0 until ay1) {
            if (yy !in 0 until h) continue
            for (xx in ax0 until ax1) {
                if (xx !in 0 until w) continue
                if (gray[yy * w + xx] > th) cnt++
                tot++
            }
        }
        return if (tot > 0) cnt.toFloat() / tot else 0f
    }

    fun detect(gray: FloatArray, sat: FloatArray, hue: FloatArray, w: Int, h: Int, sx: Float, sy: Float): ScreenKind {
        // ① 弹窗：绿「是」+ 粉「否」**同时**高占比才算（牌局底行的红桃牌也是粉色，
        //    单看粉色会误判；实测弹窗 绿0.75/粉0.43，其它界面至少一个为 0）
        val green = ratio(gray, sat, hue, w, h, sx, sy, 380f, 495f, 1420f, 1535f, 25f, 55f, 15f, 150f)
        val pink = ratio(gray, sat, hue, w, h, sx, sy, 700f, 815f, 1440f, 1550f, 160f, 180f, 35f, 150f)
        if (green > 0.35f && pink > 0.3f) return ScreenKind.CONFIRM

        // ② 主页/关卡页：顶行牌堆图案 + 中心白（灰度阈值 170 实测：主页 0.61/0.74、胜利 0.00/0.18、牌局 0.46/0.25）
        val topBright = brightRatio(gray, w, h, sx, sy, 520f, 710f, 830f, 940f, 170f)
        val centerBright = brightRatio(gray, w, h, sx, sy, 300f, 920f, 1150f, 1400f, 170f)
        if (topBright > 0.4f && centerBright > 0.5f) {
            val orange = ratio(gray, sat, hue, w, h, sx, sy, 340f, 470f, 1860f, 1950f, 5f, 20f, 50f, 120f)
            return if (orange > 0.3f) ScreenKind.LEVEL_SELECT else ScreenKind.HOME
        }

        // ③ 胜利页：顶行空 + 中心暗（被"游戏胜利"深色底覆盖）
        if (topBright < 0.1f && centerBright < 0.3f) return ScreenKind.WIN

        // ④ 其余当牌局
        return ScreenKind.BOARD
    }

    fun exitTap(w: Int, h: Int) = EXIT_X / DESIGN_W * w to EXIT_Y / DESIGN_H * h
}
