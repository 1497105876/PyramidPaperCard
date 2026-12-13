package gw.pyramidpapercard

import gw.pyramidpapercard.engine.Move
import gw.pyramidpapercard.engine.Solver
import gw.pyramidpapercard.recognition.BoardState
import gw.pyramidpapercard.recognition.CardSlot
import gw.pyramidpapercard.recognition.StockState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Solver 决策逻辑单测（纯 JVM，不依赖 Android） */
class SolverTest {

    private fun slot(rank: Int, row: Int, idx: Int = 0, clickable: Boolean = true): CardSlot =
        CardSlot(row, idx, rank, clickable, true, 0.5f, 0.5f)

    private fun board(cards: List<CardSlot>, stockRank: Int = -1): BoardState =
        BoardState(cards, StockState(stockRank, stockRank > 0, -1, false), "")

    private val solver = Solver()

    @Test
    fun `金字塔内两张和为13时消掉`() {
        val state = board(listOf(slot(5, 7, 0), slot(8, 7, 1)))
        val move = solver.decide(state)
        assertEquals(Move.Type.PAIR, move.type)
        assertEquals(13, move.slots.sumOf { it.rank })
    }

    @Test
    fun `没有配对但有K时单消K`() {
        val state = board(listOf(slot(13, 7), slot(4, 7)))
        val move = solver.decide(state)
        assertEquals(Move.Type.SINGLE_K, move.type)
        assertEquals(13, move.slots[0].rank)
    }

    @Test
    fun `被压住的牌不参与配对`() {
        // 5 在第1行(被压,不可点), 8 在第7行可点 -> 不能配, 应当翻牌
        val state = board(listOf(slot(5, 1, clickable = false), slot(8, 7)))
        val move = solver.decide(state)
        assertEquals(Move.Type.FLIP, move.type)
    }

    @Test
    fun `翻牌堆顶与金字塔牌配对`() {
        val state = board(listOf(slot(9, 7)), stockRank = 4)
        val move = solver.decide(state)
        assertEquals(Move.Type.PAIR, move.type)
        assertEquals(2, move.slots.size)
        assertEquals(13, move.slots.sumOf { it.rank })
    }

    @Test
    fun `无可消操作则翻牌`() {
        val state = board(listOf(slot(2, 7), slot(4, 7)))
        assertEquals(Move.Type.FLIP, solver.decide(state).type)
    }

    @Test
    fun `金字塔清空判定`() {
        val full = board(listOf(slot(5, 7)))
        val empty = board(emptyList())
        assertEquals(false, solver.isCleared(full))
        assertEquals(true, solver.isCleared(empty))
    }
}
