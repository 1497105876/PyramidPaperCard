package gw.pyramidpapercard.engine

import gw.pyramidpapercard.recognition.BoardRecognizer
import gw.pyramidpapercard.recognition.BoardState
import gw.pyramidpapercard.recognition.CardSlot

/** 一步操作 */
data class Move(
    val type: Type,
    val slots: List<CardSlot> = emptyList(),
    val note: String = "",
) {
    enum class Type { PAIR, SINGLE_K, FLIP, RESTART, NONE }
}

/**
 * 金字塔纸牌求解器。
 *
 * 规则：可点牌（底层亮牌 + 翻牌堆顶）里，两张点和=13 消除，K(13) 可单消。
 * 目标是消掉金字塔全部 28 张。
 *
 * 策略（启发式，不追求数学最优，但通关率够用）：
 * 1. 金字塔上的牌之间能配就配——不消耗翻牌堆，最优先。
 *    同分情况下优先消行号大的（越底层越可能压着上面的牌）。
 * 2. K 单消——K 只能配 A，而 A 还能配 Q，单消 K 一般不亏。
 * 3. 翻牌堆顶的牌跟金字塔可点牌配对。
 * 4. 都没有就翻牌（«）。
 *
 * 死局由引擎根据「连续翻牌多久没进展」判断，这里只出单步决策。
 */
class Solver {

    /** 可点且识别成功的金字塔牌 */
    private fun playable(state: BoardState): List<CardSlot> =
        state.cards.filter { it.present && it.clickable && it.rank in 1..13 }

    fun decide(state: BoardState): Move {
        val pool = playable(state)
        val stockRank = state.stock.leftRank.takeIf { it in 1..13 }

        // 1) 金字塔内部配对（排除含 K 的组合——K 单消更划算）
        val pair = findPair(pool.filter { it.rank != 13 })
        if (pair != null) {
            return Move(Move.Type.PAIR, pair, "消 ${pair[0].rank}+${pair[1].rank}=13")
        }

        // 2) K 单消（金字塔上的）
        val k = pool.firstOrNull { it.rank == 13 }
        if (k != null) {
            return Move(Move.Type.SINGLE_K, listOf(k), "单消 K")
        }

        // 3) 翻牌堆顶 + 金字塔牌配对
        if (stockRank != null) {
            val stockSlot = CardSlot(
                row = 0, idx = 0, rank = stockRank, clickable = true, present = true,
                xRatio = BoardRecognizer.LEFT_X / BoardRecognizer.DESIGN_W,
                yRatio = BoardRecognizer.STOCK_Y / BoardRecognizer.DESIGN_H,
            )
            // 翻牌堆的 K 单消：点左槽一次
            if (stockRank == 13) {
                return Move(Move.Type.SINGLE_K, listOf(stockSlot), "翻牌堆 K 单消")
            }
            val mate = pool.firstOrNull { it.rank + stockRank == 13 }
            if (mate != null) {
                return Move(Move.Type.PAIR, listOf(stockSlot, mate), "翻牌 $stockRank + 牌 ${mate.rank}")
            }
        }

        // 4) 翻牌
        return Move(Move.Type.FLIP, emptyList(), "翻一张")
    }

    /** 在池子里找两张和为13的，优先行号大的牌（底层优先，利于解锁） */
    private fun findPair(pool: List<CardSlot>): List<CardSlot>? {
        var best: List<CardSlot>? = null
        var bestScore = -1
        for (i in pool.indices) {
            for (j in i + 1 until pool.size) {
                val a = pool[i]
                val b = pool[j]
                if (a.rank + b.rank != 13) continue
                // 底层优先：行号之和越大越好
                val score = a.row + b.row
                if (score > bestScore) {
                    bestScore = score
                    best = listOf(a, b)
                }
            }
        }
        return best
    }

    /** 金字塔是否已清空 */
    fun isCleared(state: BoardState): Boolean =
        state.cards.none { it.present }
}
