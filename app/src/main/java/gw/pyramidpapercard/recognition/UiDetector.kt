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

    /** 区域内亮度的中位数（用256桶直方图，快） */
    private fun medianBrightness(
        gray: FloatArray, w: Int, h: Int, sx: Float, sy: Float,
        x0: Float, x1: Float, y0: Float, y1: Float,
    ): Float {
        val ax0 = (x0 * sx).toInt(); val ax1 = (x1 * sx).toInt()
        val ay0 = (y0 * sy).toInt(); val ay1 = (y1 * sy).toInt()
        val hist = IntArray(256)
        var tot = 0
        for (yy in ay0 until ay1) {
            if (yy !in 0 until h) continue
            for (xx in ax0 until ax1) {
                if (xx !in 0 until w) continue
                val v = gray[yy * w + xx].toInt().coerceIn(0, 255)
                hist[v]++
                tot++
            }
        }
        if (tot == 0) return 0f
        val half = tot / 2
        var acc = 0
        for (i in 0 until 256) {
            acc += hist[i]
            if (acc >= half) return i.toFloat()
        }
        return 255f
    }

    /**
     * 界面识别。核心判据是「按钮行（y1830~1960）的亮度中位数」——主页/关卡页那里有
     * 大按钮(白底，中位 176~180)，牌局那里是牌库下方的暗背景(中位 123)，胜利页更暗(71)。
     *
     * 不能用「识别出的牌数」判：主页/关卡页中间那张牌堆装饰图案也会被认成 8~12 张假牌；
     * 也不能用「中心白占比」：牌局玩到后期剩下的牌集中在中间，会被误判成主页。
     */
    fun detect(
        gray: FloatArray, sat: FloatArray, hue: FloatArray, w: Int, h: Int,
        sx: Float, sy: Float, presentCount: Int,
    ): ScreenKind {
        // ① 弹窗优先级最高（覆盖在牌局上）：绿「是」+ 粉「否」同时高占比。
        //    实测弹窗 绿0.75/粉0.43，其它界面至少一个为 0。
        val green = ratio(gray, sat, hue, w, h, sx, sy, 380f, 495f, 1420f, 1535f, 25f, 55f, 15f, 150f)
        val pink = ratio(gray, sat, hue, w, h, sx, sy, 700f, 815f, 1440f, 1550f, 160f, 180f, 35f, 150f)
        if (green > 0.35f && pink > 0.3f) return ScreenKind.CONFIRM

        // ② 按钮行亮度中位数：主页/关卡页(176~180) 有大按钮，牌局(123)/胜利(71) 没有
        val btnMed = medianBrightness(gray, w, h, sx, sy, 300f, 950f, 1830f, 1960f)
        if (btnMed > 160f) {
            // 关卡页的「重新开始」是橙红按钮(0.83)，主页没有(0.00)
            val orange = ratio(gray, sat, hue, w, h, sx, sy, 340f, 470f, 1860f, 1950f, 5f, 22f, 60f, 120f)
            return if (orange > 0.3f) ScreenKind.LEVEL_SELECT else ScreenKind.HOME
        }
        // ③ 胜利页：「游戏胜利」深色底，按钮行最暗(71)
        if (btnMed < 85f) return ScreenKind.WIN

        // ④ 其余当牌局
        return ScreenKind.BOARD
    }

    fun exitTap(w: Int, h: Int) = EXIT_X / DESIGN_W * w to EXIT_Y / DESIGN_H * h
}
