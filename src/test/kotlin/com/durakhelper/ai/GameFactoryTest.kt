package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GameFactoryTest {
    @Test
    fun manuallyKnownCardsArePlacedInPlayerHandAndRemainingCardsAreDealt() {
        val known = listOf(Card(Rank.ACE, Suit.SPADES), Card(Rank.KING, Suit.HEARTS))
        val state = GameFactory.create(
            config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24, mode = GameMode.BOTH),
            playerIds = listOf("Player 1", "Player 2"),
            random = Random(7),
            knownHands = mapOf(0 to known)
        )

        assertTrue(state.players[0].hand.containsAll(known))
        assertEquals(6, state.players[0].hand.size)
        assertEquals(6, state.players[1].hand.size)

        val allCards = state.players.flatMap { it.hand } + state.drawPile
        assertEquals(DeckSize.CARDS_24.cardCount, allCards.size)
        assertEquals(allCards.size, allCards.toSet().size)
    }

    @Test
    fun knownCardsCanBeSuppliedForMoreThanOnePlayer() {
        val playerOneCard = Card(Rank.ACE, Suit.SPADES)
        val playerTwoCard = Card(Rank.KING, Suit.HEARTS)
        val state = GameFactory.create(
            config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24),
            playerIds = listOf("Player 1", "Player 2"),
            random = Random(9),
            knownHands = mapOf(0 to listOf(playerOneCard), 1 to listOf(playerTwoCard))
        )

        assertTrue(playerOneCard in state.players[0].hand)
        assertTrue(playerTwoCard in state.players[1].hand)
    }

    @Test
    fun duplicateKnownCardsAreRejected() {
        val duplicate = Card(Rank.ACE, Suit.SPADES)
        assertFailsWith<IllegalArgumentException> {
            GameFactory.create(
                config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24),
                playerIds = listOf("Player 1", "Player 2"),
                knownHands = mapOf(0 to listOf(duplicate), 1 to listOf(duplicate))
            )
        }
    }

    @Test
    fun cardOutsideSelectedDeckIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            GameFactory.create(
                config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24),
                playerIds = listOf("Player 1", "Player 2"),
                knownHands = mapOf(0 to listOf(Card(Rank.TWO, Suit.SPADES)))
            )
        }
    }

    @Test
    fun knownHandCannotExceedHandLimit() {
        val sixCards = listOf(
            Card(Rank.ACE, Suit.SPADES), Card(Rank.ACE, Suit.CLUBS),
            Card(Rank.ACE, Suit.DIAMONDS), Card(Rank.ACE, Suit.HEARTS),
            Card(Rank.KING, Suit.SPADES), Card(Rank.KING, Suit.CLUBS),
            Card(Rank.KING, Suit.DIAMONDS)
        )
        assertFailsWith<IllegalArgumentException> {
            GameFactory.create(
                config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24),
                playerIds = listOf("Player 1", "Player 2"),
                knownHands = mapOf(0 to sixCards)
            )
        }
    }
}
