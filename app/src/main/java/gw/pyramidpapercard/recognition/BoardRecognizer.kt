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

        // 可点性用金字塔拓扑规则重算：一张牌可点 ⟺ 压在它下面的两张牌都没了。
        // 不依赖底色亮度（消牌后露出来的牌颜色会变，亮度判据会失效）。
        val resolved = applyTopologyClickable(cards)
        cards.clear()
        cards.addAll(resolved)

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
     * 用金字塔拓扑规则重算可点性。
     * 第 row 行第 idx 张牌，压在它下面的是第 (row+1) 行的第 idx 和 (idx+1) 张。
     * 只有这两张都不在场（已消除），它才露出来可点；最底行 row=7 恒可点。
     * 这样不依赖底色——消牌后露出的牌颜色会变，亮度判据不可靠。
     */
    private fun applyTopologyClickable(cards: MutableList<CardSlot>): List<CardSlot> {
        val byPos = HashMap<Pair<Int, Int>, CardSlot>()
        for (c in cards) byPos[c.row to c.idx] = c
        return cards.map { c ->
            val clickable = if (c.row == 7 || !c.present) {
                c.present // 底行可点；不在场的牌无所谓
            } else {
                val belowL = byPos[(c.row + 1) to c.idx]
                val belowR = byPos[(c.row + 1) to (c.idx + 1)]
                val lGone = belowL == null || !belowL.present
                val rGone = belowR == null || !belowR.present
                lGone && rGone
            }
            c.copy(clickable = clickable)
        }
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

        // ① 切点数小图。点数区在牌左上角，是纯底色，不含有底行那种彩色漩涡。
        //    用它的「饱和度中位数」判有没有牌：牌=低饱和(青灰/米白)，空位=青色棋盘高饱和。
        val x0 = (cx + RX * sx).toInt()
        val y0 = (cy + RY * sy).toInt()
        val sampleW = (RW * sx).toInt()
        val sampleH = (RH * sy).toInt()
        val grayPatch = FloatArray(templates.tw * templates.th)
        val satPatch = FloatArray(templates.tw * templates.th)
        var idx = 0
        for (yy in 0 until templates.th) {
            val py = y0 + (yy * sampleH / templates.th)
            for (xx in 0 until templates.tw) {
                val px2 = x0 + (xx * sampleW / templates.tw)
                val inBounds = py in 0 until h && px2 in 0 until w
                grayPatch[idx] = if (inBounds) gray[py * w + px2] else 255f
                satPatch[idx] = if (inBounds) sat[py * w + px2] else 255f
                idx++
            }
        }
        val satSorted = satPatch.clone()
        java.util.Arrays.sort(satSorted)
        val medianSat = satSorted[satSorted.size / 2]
        if (medianSat > CARD_SAT_MAX) {
            return Triple(-1, false, false) // 空位
        }

        // ② 点数小图 -> 墨量 -> 识别。可点性后面用拓扑规则重算，这里先给个占位。
        val ink = templates.toInk(grayPatch, templates.tw, templates.th, normalized = true)
        val rank = templates.recognize(ink)
        return Triple(rank, false, true)
    }
}
