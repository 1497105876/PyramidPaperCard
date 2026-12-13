package gw.pyramidpapercard.recognition

import android.graphics.Bitmap

/** 一张牌的识别结果 */
data class CardSlot(
    val row: Int,          // 1~7，行号
    val idx: Int,          // 行内序号 0-based
    val rank: Int,         // 1~13，A=1 J=11 Q=12 K=13
    val clickable: Boolean,// 亮白底 = 可点（底层无遮挡）
    val present: Boolean,  // 这个牌位还有没有牌（消除后为空）
    val xRatio: Float,     // 点击 x（屏幕比例）
    val yRatio: Float,     // 点击 y（屏幕比例）
)

/** 底部牌堆状态 */
data class StockState(
    val leftRank: Int,       // 左槽翻出的牌，-1=空
    val leftPresent: Boolean,
    val rightRank: Int,      // 右牌堆顶牌，-1=空/无牌
    val rightPresent: Boolean,
)

/** 一帧完整识别结果 */
data class BoardState(
    val cards: List<CardSlot>,
    val stock: StockState,
    val summary: String,
)

/**
 * 棋盘识别。坐标全部按 1220x2712 真机截图标定，运行时按实际截图宽高缩放。
 *
 * 金字塔几何：行 r(1~7) 有 r 张，行内中心 x 间距 DX，行间 y 间距 DY。
 * 顶行中心 (CX0, Y0)。
 * 点数在牌左上角，相对牌中心偏移 (RX, RY)，取 RW x RH 小图。
 */
class BoardRecognizer(private val templates: RankTemplates) {

    companion object {
        const val DESIGN_W = 1220f
        const val DESIGN_H = 2712f

        const val CX0 = 614f      // 顶行(第1行)牌中心 x
        const val Y0 = 878f       // 第1行牌中心 y
        const val DX = 116f       // 同行相邻牌中心间距
        const val DY = 91.3f      // 行间距

        const val RX = -42        // 点数小图相对牌中心偏移
        const val RY = -40
        const val RW = 44
        const val RH = 46

        // 底部牌堆（设计坐标）
        const val LEFT_X = 420f
        const val STOCK_X = 802f
        const val STOCK_Y = 1816f
        const val FLIP_X = 610f   // « 翻牌按钮
        const val FLIP_Y = 1816f

        /** 判断卡片是否存在的饱和度阈值（HSV S，0~255） */
        const val CARD_SAT_MAX = 30
        /** 判断亮牌(可点)的底色灰度阈值 */
        const val LIGHT_BG_MIN = 200
    }

    /** 可点牌的点击坐标比例（外部用） */
    fun flipTap(): Pair<Float, Float> = FLIP_X / DESIGN_W to FLIP_Y / DESIGN_H

    /** 某张牌的点击比例 */
    fun cardTap(slot: CardSlot): Pair<Float, Float> = slot.xRatio to slot.yRatio

    fun recognize(bmp: Bitmap): BoardState {
        val w = bmp.width
        val h = bmp.height
        val sx = w / DESIGN_W
        val sy = h / DESIGN_H

        // 一次性把整张图转成灰度 + 饱和度数组，避免多次 getPixels
        val np = w * h
        val px = IntArray(np)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val gray = FloatArray(np)
        val sat = FloatArray(np)
        for (i in 0 until np) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = 0.299f * r + 0.587f * g + 0.114f * b
            val mx = maxOf(r, g, b)
            val mn = minOf(r, g, b)
            sat[i] = if (mx == 0) 0f else ((mx - mn) * 255f / mx)
        }

        val cards = ArrayList<CardSlot>(28)
        for (r in 1..7) {
            for (i in 0 until r) {
                val cx = CX0 + (i - (r - 1) / 2f) * DX
                val cy = Y0 + (r - 1) * DY
                val (rank, clickable, present) = recognizeAt(gray, sat, w, h, cx, cy, sx, sy)
                cards.add(
                    CardSlot(
                        row = r, idx = i, rank = rank, clickable = clickable, present = present,
                        xRatio = cx / DESIGN_W, yRatio = cy / DESIGN_H,
                    )
                )
            }
        }

        // 底部牌堆
        val (lr, lp, _) = recognizeAt(gray, sat, w, h, LEFT_X, STOCK_Y, sx, sy)
        val (rr, rp, _) = recognizeAt(gray, sat, w, h, STOCK_X, STOCK_Y, sx, sy)
        val stock = StockState(
            leftRank = if (lp) lr else -1,
            leftPresent = lp,
            rightRank = if (rp) rr else -1,
            rightPresent = rp,
        )

        val presentCount = cards.count { it.present }
        val clickableCards = cards.filter { it.present && it.clickable }
        val summary = buildString {
            append("牌 ${presentCount}/28  可点 ${clickableCards.size}  ")
            append("底[${clickableCards.filter { it.row == 7 }.joinToString { templates.symbol(it.rank) }}]  ")
            append("翻牌:${if (stock.leftPresent) templates.symbol(stock.leftRank) else "空"}/")
            append(if (stock.rightPresent) templates.symbol(stock.rightRank) else "空")
        }
        return BoardState(cards, stock, summary)
    }

    /**
     * 在某个牌位识别点数、可点性、是否存在。
     * 返回 Triple(rank, clickable, present)
     */
    private fun recognizeAt(
        gray: FloatArray, sat: FloatArray, w: Int, h: Int,
        designCx: Float, designCy: Float, sx: Float, sy: Float,
    ): Triple<Int, Boolean, Boolean> {
        val cx = designCx * sx
        val cy = designCy * sy

        // ① 先判断牌位有没有牌：取牌中心偏上一小块，看饱和度
        //    灰牌/白牌低饱和，空位是青色棋盘高饱和
        var satSum = 0f
        var satCnt = 0
        val testX0 = (cx - 25 * sx).toInt()
        val testY0 = (cy - 25 * sy).toInt()
        for (yy in testY0 until (testY0 + (50 * sy).toInt())) {
            if (yy !in 0 until h) continue
            for (xx in testX0 until (testX0 + (50 * sx).toInt())) {
                if (xx !in 0 until w) continue
                satSum += sat[yy * w + xx]
                satCnt++
            }
        }
        val avgSat = if (satCnt > 0) satSum / satCnt else 255f
        if (avgSat > CARD_SAT_MAX) {
            return Triple(-1, false, false) // 空位
        }

        // ② 切点数小图 -> 墨量 -> 识别
        val x0 = (cx + RX * sx).toInt()
        val y0 = (cy + RY * sy).toInt()
        val sampleW = (RW * sx).toInt()
        val sampleH = (RH * sy).toInt()
        val grayPatch = FloatArray(templates.tw * templates.th)
        var idx = 0
        var bgTop = 0f
        for (yy in 0 until templates.th) {
            val py = y0 + (yy * sampleH / templates.th)
            for (xx in 0 until templates.tw) {
                val px2 = x0 + (xx * sampleW / templates.tw)
                val g = if (py in 0 until h && px2 in 0 until w) gray[py * w + px2] else 255f
                grayPatch[idx++] = g
            }
        }
        // 底色分位（用于判断可点）
        val sorted = grayPatch.clone()
        java.util.Arrays.sort(sorted)
        bgTop = sorted[(sorted.size * 82) / 100]

        val ink = templates.toInk(grayPatch, templates.tw, templates.th, normalized = true)
        val rank = templates.recognize(ink)
        val clickable = bgTop >= LIGHT_BG_MIN
        return Triple(rank, clickable, true)
    }
}
