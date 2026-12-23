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
            val expectedHandSize = minOf(config.handLimit, (config.deckSize.cardCount - 1) / count)
            assertEquals(count, state.players.size)
            assertTrue(state.players.all { it.hand.size == expectedHandSize })
            assertEquals(state.trumpCard, state.drawPile.lastOrNull())
        }
    }

    @Test fun rejectsMoreThanSixPlayers() {
        assertFailsWith<IllegalArgumentException> { GameConfig(playerCount = 7) }
    }

    @Test fun sixPlayersWithTwentyFourCardDeckStartWithThreeCardsEach() {
        val state = GameFactory.create(
            GameConfig(deckSize = DeckSize.CARDS_24, playerCount = 6),
            (1..6).map { "p$it" }
        )
        assertTrue(state.players.all { it.hand.size == 3 })
        assertEquals(1, state.drawPile.size)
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
        assertEquals(6, order.toSet().size)
        assertEquals(listOf(2, 3, 5, 0, 1, 4), order)
    }

    @Test fun everyPlayerExceptDefenderCanThrowIn() {
        val state = GameFactory.create(
            GameConfig(playerCount = 6),
            (1..6).map { "p$it" },
            firstAttackerIndex = 0,
            defenderIndex = 2
        )
        val order = state.throwInOrder()
        assertEquals(5, order.size)
        assertTrue(0 in order)
        assertTrue(2 !in order)
    }
}
