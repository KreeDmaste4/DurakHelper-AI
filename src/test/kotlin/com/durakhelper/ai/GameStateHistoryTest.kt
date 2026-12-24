package com.durakhelper.ai

import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.rules.GameStateHistory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameStateHistoryTest {
    private fun game(seed: Int = 1) = GameFactory.create(
        config = GameConfig(playerCount = 2),
        playerIds = listOf("p0", "p1"),
        random = Random(seed)
    )

    @Test
    fun recordingSnapshotEnablesUndo() {
        val history = GameStateHistory.create().record(game())

        assertTrue(history.canUndo)
        assertEquals(1, history.size)
    }

    @Test
    fun undoReturnsMostRecentSnapshotAndRemovesIt() {
        val first = game(2)
        val second = game(3)
        val history = GameStateHistory.create()
            .record(first)
            .record(second)

        val (updated, restored) = history.undo(game(7))

        assertEquals(second, restored)
        assertEquals(1, updated.size)
        assertTrue(updated.canUndo)
    }

    @Test
    fun emptyHistoryCannotUndo() {
        val history = GameStateHistory.create()

        val (updated, restored) = history.undo(game())

        assertFalse(updated.canUndo)
        assertNull(restored)
    }

    @Test
    fun historyKeepsOnlyTheConfiguredNumberOfSnapshots() {
        val first = game(4)
        val second = game(5)
        val third = game(6)
        val history = GameStateHistory.create(limit = 2)
            .record(first)
            .record(second)
            .record(third)

        val (afterFirstUndo, restoredThird) = history.undo(game(7))
        val (_, restoredSecond) = afterFirstUndo.undo(game(8))

        assertEquals(2, history.size)
        assertEquals(third, restoredThird)
        assertEquals(second, restoredSecond)
    }

    @Test
    fun nonPositiveHistoryLimitIsRejected() {
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            GameStateHistory.create(limit = 0)
        }
    }
}
