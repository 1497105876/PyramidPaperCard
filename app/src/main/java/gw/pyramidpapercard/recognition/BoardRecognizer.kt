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

/** 单个牌位的识别结果（cyan 仅用于界面诊断） */
data class Recognized(
    val rank: Int,
    val clickable: Boolean,
    val present: Boolean,
    val cyan: Float,
)

/** 一帧完整识别结果 */
data class BoardState(
    val cards: List<CardSlot>,
    val stock: StockState,
    val summary: String,
    val screen: ScreenKind = ScreenKind.BOARD,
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
        const val DX = 116f       // 同行相邻牌中心间距

        // 用「牌顶 y」定位（比牌中心稳：不同行露出高度不同，中心会漂）
        // 实测：所有图底行牌 top=1390，行距 92 -> TOP0 = 1390 - 6*92 = 838
        const val TOP0 = 838f     // 第1行牌顶 y
        const val DY = 92f        // 行间距（牌顶到牌顶）

        // 点数采样框：相对牌顶左上角 (6,3) 处，40x44 原分辨率（不缩放，保细节）
        const val RX = -39        // 相对牌中心 x 的偏移 = -45+6
        const val RY_TOP = 3      // 相对牌顶 y 的偏移
        const val RW = 40
        const val RH = 44

        // 底部牌堆（设计坐标，牌顶 y=1755）
        const val LEFT_X = 420f
        const val STOCK_X = 802f
        const val STOCK_Y = 1816f   // 底部牌中心 y（判空框用）
        const val STOCK_TOP = 1755f // 底部牌顶 y（点数采样用）
        const val FLIP_X = 610f   // « 翻牌按钮
        const val FLIP_Y = 1816f

        /** 青色棋盘像素占比超过这个值 -> 判为空位（有牌 ≤0.09，空位 ≥0.49） */
        const val CYAN_EMPTY_RATIO = 0.25f
        // 底部牌堆判空阈值放得更宽：空槽虚线框实测 cyan≈1.0，有牌 ≤0.02。
        // 宁可把空槽当有牌（识别失败会跳过），也别把有牌判空（会漏点关键配牌）。
        const val STOCK_EMPTY_CYAN = 0.8f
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

        // 一次性把整张图转成灰度 + 饱和度 + 色相数组，避免多次 getPixels
        val np = w * h
        val px = IntArray(np)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val gray = FloatArray(np)
        val sat = FloatArray(np)
        val hue = FloatArray(np)
        for (i in 0 until np) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = 0.299f * r + 0.587f * g + 0.114f * b
            val mx = maxOf(r, g, b)
            val mn = minOf(r, g, b)
            val delta = mx - mn
            sat[i] = if (mx == 0) 0f else (delta * 255f / mx)
            // 色相: OpenCV 同口径, 范围 0..180
            hue[i] = when {
                delta == 0 -> 0f
                mx == r -> (60f * ((g - b).toFloat() / delta) + 360f) % 360f / 2f
                mx == g -> (60f * ((b - r).toFloat() / delta) + 120f) / 2f
                else -> (60f * ((r - g).toFloat() / delta) + 240f) / 2f
            }
        }

        val cards = ArrayList<CardSlot>(28)
        for (r in 1..7) {
            for (i in 0 until r) {
                val cx = CX0 + (i - (r - 1) / 2f) * DX
                val top = TOP0 + (r - 1) * DY
                val rr2 = recognizeAt(gray, sat, hue, w, h, cx, top, sx, sy)
                val rank = rr2.rank; val clickable = rr2.clickable; val present = rr2.present
                // 点击点用牌上半中心（牌顶 + 露出高度的一半，取 +45 落在牌面内）
                val tapY = top + 45f
                cards.add(
                    CardSlot(
                        row = r, idx = i, rank = rank, clickable = clickable, present = present,
                        xRatio = cx / DESIGN_W, yRatio = tapY / DESIGN_H,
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
        // 底部牌堆：判空框用中心 y(STOCK_Y)，点数采样用牌顶(STOCK_TOP)
        val rl = recognizeAt(gray, sat, hue, w, h, LEFT_X, STOCK_TOP, sx, sy, bottomMode = true)
        val rrStock = recognizeAt(gray, sat, hue, w, h, STOCK_X, STOCK_TOP, sx, sy, bottomMode = true)
        val stock = StockState(
            leftRank = if (rl.present) rl.rank else -1,
            leftPresent = rl.present,
            rightRank = if (rrStock.present) rrStock.rank else -1,
            rightPresent = rrStock.present,
        )

        val presentCount = cards.count { it.present }
        val screen = UiDetector.detect(gray, sat, hue, w, h, sx, sy, presentCount)
        val clickableCards = cards.filter { it.present && it.clickable }
        val summary = buildString {
            append("[${screen.name}] ")
            append("牌 ${presentCount}/28  可点 ${clickableCards.size}\n")
            append("可点: ")
            append(clickableCards.joinToString(" ") { "${templates.symbol(it.rank)}@${it.row}.${it.idx}" })
            append("\n翻牌: ")
            append(if (stock.leftPresent) templates.symbol(stock.leftRank) else "空")
            append(" / 牌堆顶 ")
            append(if (stock.rightPresent) templates.symbol(stock.rightRank) else "空")
            // 诊断：底部两格的青色占比（>0.25 判空）
            append("\n底cy: ")
            append("%.2f".format(rl.cyan)).append("/").append("%.2f".format(rrStock.cyan))
        }
        return BoardState(cards, stock, summary, screen)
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
        gray: FloatArray, sat: FloatArray, hue: FloatArray, w: Int, h: Int,
        designCx: Float, designTop: Float, sx: Float, sy: Float,
        bottomMode: Boolean = false,
    ): Recognized {
        val cx = designCx * sx
        val top = designTop * sy

        // ① 判有没有牌：看「青色棋盘像素占比」。色相/饱和度是相对量，不受位图整体亮度影响，
        //    比「亮白灰度>200」这种绝对阈值可靠得多（后者会因截屏位图偏暗而全部误判为空）。
        val boxX0 = (cx - 45 * sx).toInt()
        val boxY0 = top.toInt()
        val boxW = maxOf(1, (90 * sx).toInt())
        val boxH = maxOf(1, (120 * sy).toInt())
        var cyanCnt = 0
        var boxCnt = 0
        for (yy in boxY0 until boxY0 + boxH) {
            if (yy !in 0 until h) continue
            for (xx in boxX0 until boxX0 + boxW) {
                if (xx !in 0 until w) continue
                val idx2 = yy * w + xx
                // 青色: H≈80~105(OpenCV口径), S>40
                if (hue[idx2] in 80f..105f && sat[idx2] > 40f) cyanCnt++
                boxCnt++
            }
        }
        val cyanRatio = if (boxCnt > 0) cyanCnt.toFloat() / boxCnt else 1f
        val emptyThreshold = if (bottomMode) STOCK_EMPTY_CYAN else CYAN_EMPTY_RATIO
        if (cyanRatio > emptyThreshold) {
            return Recognized(-1, false, false, cyanRatio)
        }

        // ② 切点数小图(拍顶左上角) -> 墨量 -> 识别。可点性后面用拓扑重算，这里先占位。
        //    采样框 40x44 原分辨率(sx=1时逐像素,不缩放)，保住字形细节，A/4 不再混。
        val x0 = (cx + RX * sx).toInt()
        val y0 = (top + RY_TOP * sy).toInt()
        val sampleW = (RW * sx).toInt()
        val sampleH = (RH * sy).toInt()
        val grayPatch = FloatArray(templates.tw * templates.th)
        var idx = 0
        for (yy in 0 until templates.th) {
            val py = y0 + (yy * sampleH / templates.th)
            for (xx in 0 until templates.tw) {
                val px2 = x0 + (xx * sampleW / templates.tw)
                grayPatch[idx++] = if (py in 0 until h && px2 in 0 until w) gray[py * w + px2] else 255f
            }
        }
        val ink = templates.toInk(grayPatch)
        val rank = templates.recognize(ink)
        return Recognized(rank, false, true, cyanRatio)
    }
}
