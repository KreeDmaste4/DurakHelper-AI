package com.durakhelper.ai

import com.durakhelper.ai.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MultiplayerGameTest {
    @Test fun automaticallySelectsEnoughCardsForTwoThroughSixPlayers() {
        val expectedDecks = mapOf(
            2 to DeckSize.CARDS_24,
            3 to DeckSize.CARDS_24,
            4 to DeckSize.CARDS_36,
            5 to DeckSize.CARDS_36,
            6 to DeckSize.CARDS_52
        )
        for (count in 2..6) {
            val config = GameConfig(playerCount = count)
            assertEquals(expectedDecks[count], config.deckSize)
            val state = GameFactory.create(config, (1..count).map { "p$it" })
            assertEquals(count, state.players.size)
            assertTrue(state.players.all { it.hand.size == 6 })
            assertEquals(state.trumpCard, state.drawPile.lastOrNull())
        }
    }

    @Test fun rejectsTwentyFourCardDeckForSixPlayers() {
        assertFailsWith<IllegalArgumentException> {
            GameConfig(playerCount = 6, deckSize = DeckSize.CARDS_24)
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
        assertEquals(listOf(2, 3, 5, 0, 1, 4), order)
        assertEquals(6, order.toSet().size)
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
        assertEquals(setOf(0, 1, 3, 4, 5), order.toSet())
    }
}
