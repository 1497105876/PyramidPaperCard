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
 * 规则：两张点数之和 = 13 即可消（A=1 J=11 Q=12 K=13），K 可单消。
 * 只有「下面没牌压着」的牌可点（拓扑规则，识别层已算好 clickable）。
 *
 * 不是无脑找第一对——按策略给每个候选打分，选最有利的一步：
 *
 *  ① 优先消金字塔上的牌，把翻牌堆的牌留作后用（翻牌堆是稀缺资源）。
 *  ② 同是金字塔牌，优先消「行号大 / 能解锁更多上层牌」的——消下层牌才让上层牌露出来。
 *  ③ 消完一对后做一步前瞻：数一下消掉后还剩几个可点配对，剩得多说明这步好，
 *     剩得少（甚至 0）说明可能走死，降低优先级。
 *  ④ K 单消：K 只能配 A，A 很金贵（A 还能配 Q）。所以除非没有别的可消，
 *     或者单消 K 能立刻解锁上层关键牌，否则把 K 留到最后。
 *  ⑤ 实在没有可消的才翻牌。
 */
class Solver {

    /** 可点且识别成功、并非空位的金字塔牌 */
    private fun playable(state: BoardState): List<CardSlot> =
        state.cards.filter { it.present && it.clickable && it.rank in 1..13 }

    fun decide(state: BoardState): Move {
        val pool = playable(state)
        val stockRank = state.stock.leftRank.takeIf { it in 1..13 }

        // ---------- 候选：金字塔内部的配对 ----------
        val pairCandidates = buildList {
            for (i in pool.indices) {
                for (j in i + 1 until pool.size) {
                    val a = pool[i]; val b = pool[j]
                    if (a.rank + b.rank != 13) continue
                    add(PairCandidate(a, b, fromStock = false))
                }
            }
        }

        // ---------- 候选：翻牌堆顶 + 金字塔牌 ----------
        val stockCandidates = buildList {
            if (stockRank != null && stockRank != 13) {
                val ss = stockSlot(stockRank)
                for (p in pool) {
                    if (p.rank + stockRank == 13) add(PairCandidate(ss, p, fromStock = true))
                }
            }
        }

        val allPairs = pairCandidates + stockCandidates
        if (allPairs.isNotEmpty()) {
            val best = allPairs.maxByOrNull { scorePair(it, state) }!!
            val note = if (best.fromStock)
                "翻牌堆 ${best.a.rank} + 牌 ${best.b.rank}(${best.b.row}.${best.b.idx})"
            else
                "消 ${best.a.rank}(${best.a.row}.${best.a.idx}) + ${best.b.rank}(${best.b.row}.${best.b.idx})"
            return Move(Move.Type.PAIR, listOf(best.a, best.b), note)
        }

        // ---------- 无配对：考虑 K 单消 ----------
        val pyramidK = pool.filter { it.rank == 13 }
        if (pyramidK.isNotEmpty()) {
            val bestK = pyramidK.maxByOrNull { unlockValue(it, state) }!!
            return Move(Move.Type.SINGLE_K, listOf(bestK), "单消 K(${bestK.row}.${bestK.idx})")
        }
        if (stockRank == 13) {
            return Move(Move.Type.SINGLE_K, listOf(stockSlot(13)), "翻牌堆 K 单消")
        }

        // ---------- 都没有才翻牌 ----------
        return Move(Move.Type.FLIP, emptyList(), "翻一张")
    }

    private data class PairCandidate(
        val a: CardSlot, val b: CardSlot, val fromStock: Boolean,
    )

    /**
     * 给一个配对打分，分越高越优先。
     */
    private fun scorePair(c: PairCandidate, state: BoardState): Float {
        var s = 0f

        // ① 别轻易用翻牌堆（稀缺资源）
        if (c.fromStock) s -= 30f

        // 消掉这两张后，模拟剩余在场的牌
        val removed = setOf(c.a.row to c.a.idx, c.b.row to c.b.idx)
        val afterPresent = state.cards.filter {
            it.present && (it.row to it.idx) !in removed
        }

        // ② 行号深度：越底层越优先（解锁潜力）
        s += c.a.row * 2f + c.b.row * 2f

        // ③ 解锁：消掉这两张能露出多少上层牌
        s += (unlockValue(c.a, state) + unlockValue(c.b, state)) * 3f

        // ④ 一步前瞻：消完后可点集合里还剩多少配对
        val newPlayable = afterPresent.filter { it.clickable && it.rank in 1..13 }
        val remaining = countPairs(newPlayable)
        when {
            remaining >= 3 -> s += 25f
            remaining == 2 -> s += 18f
            remaining == 1 -> s += 8f
            else -> if (state.stock.rightPresent) s -= 5f else s -= 20f
        }

        // ⑤ 尽量别用 K 去配 A（A 珍贵，A 还能配 Q），K 留给单消更划算
        if (c.a.rank == 13 || c.b.rank == 13) s -= 10f

        return s
    }

    /**
     * 一张牌被消掉，能解锁多少张上层牌。
     * 牌 (row, idx) 支撑着上面两张：(row-1, idx-1) 和 (row-1, idx)。
     * 对每张上方牌，如果它的另一个支撑已经不在了，消掉本牌就能让它露出来。
     */
    private fun unlockValue(slot: CardSlot, state: BoardState): Int {
        if (slot.row <= 1) return 0
        var unlock = 0
        for (ui in listOf(slot.idx - 1, slot.idx)) {
            val ur = slot.row - 1
            if (ui < 0 || ui >= ur) continue
            val above = state.cards.firstOrNull { it.row == ur && it.idx == ui } ?: continue
            if (!above.present) continue
            // 上方牌的左右支撑：(row, ui) 和 (row, ui+1)
            val supportL = state.cards.firstOrNull { it.row == slot.row && it.idx == ui }
            val supportR = state.cards.firstOrNull { it.row == slot.row && it.idx == ui + 1 }
            // 本牌是其中一个支撑，另一个是否已经不在
            val isLeft = (ui == slot.idx)
            val other = if (isLeft) supportR else supportL
            val otherGone = other == null || !other.present
            if (otherGone) unlock++
        }
        return unlock
    }

    private fun countPairs(list: List<CardSlot>): Int {
        var cnt = 0
        for (i in list.indices) for (j in i + 1 until list.size)
            if (list[i].rank + list[j].rank == 13) cnt++
        return cnt
    }

    private fun stockSlot(rank: Int) = CardSlot(
        row = 0, idx = 0, rank = rank, clickable = true, present = true,
        xRatio = BoardRecognizer.LEFT_X / BoardRecognizer.DESIGN_W,
        yRatio = BoardRecognizer.STOCK_Y / BoardRecognizer.DESIGN_H,
    )

    /** 金字塔是否已清空 */
    fun isCleared(state: BoardState): Boolean =
        state.cards.none { it.present }
}
