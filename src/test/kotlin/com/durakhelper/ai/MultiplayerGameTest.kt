package com.durakhelper.ai

import com.durakhelper.ai.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MultiplayerGameTest {
    @Test fun acceptsTwoThroughSixPlayers() {
        for (count in 2..6) {
            val config = GameConfig(playerCount = count)
            val state = GameFactory.create(config, (1..count).map { "p$it" })
            assertEquals(count, state.players.size)
            assertTrue(state.players.all { it.hand.size == 6 })
        }
    }

    @Test fun rejectsMoreThanSixPlayers() {
        assertFailsWith<IllegalArgumentException> { GameConfig(playerCount = 7) }
    }

    @Test fun refillOrderStartsWithAttackerAndEndsWithDefender() {
        val state = GameFactory.create(
            GameConfig(playerCount = 6),
            (1..6).map { "p$it" },
            firstAttackerIndex = 2,
            defenderIndex = 4
        )
        val order = state.refillOrder()
        assertEquals(2, order.first())
        assertEquals(4, order.last())
        assertEquals(6, order.size)
    }

    @Test fun throwInOrderDoesNotIncludeAttackerOrDefender() {
        val state = GameFactory.create(
            GameConfig(playerCount = 6),
            (1..6).map { "p$it" },
            firstAttackerIndex = 0,
            defenderIndex = 2
        )
        val order = state.throwInOrder()
        assertTrue(order.none { it == 0 || it == 2 })
        assertEquals(4, order.size)
    }
}
