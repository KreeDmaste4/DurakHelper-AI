package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.PlayerState
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.OpponentKnowledgeAnalysis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OpponentKnowledgeAnalysisTest {
    @Test
    fun reportsKnownUnknownAndCoverage() {
        val result = OpponentKnowledgeAnalysis.analyze(
            handSize = 6,
            knownCards = listOf(Card(Rank.ACE, Suit.HEARTS), Card(Rank.SEVEN, Suit.CLUBS)),
            trumpSuit = Suit.HEARTS
        )

        assertEquals(6, result.handSize)
        assertEquals(2, result.knownCount)
        assertEquals(4, result.unknownCount)
        assertEquals(33, result.coveragePercent)
        assertEquals(1, result.knownTrumpCount)
    }

    @Test
    fun emptyHandHasCompleteCoverage() {
        val result = OpponentKnowledgeAnalysis.analyze(0, emptyList(), Suit.SPADES)
        assertEquals(100, result.coveragePercent)
        assertEquals(0, result.unknownCount)
    }

    @Test
    fun rejectsDuplicateKnownCards() {
        val card = Card(Rank.ACE, Suit.SPADES)
        assertFailsWith<IllegalArgumentException> {
            OpponentKnowledgeAnalysis.analyze(2, listOf(card, card), Suit.SPADES)
        }
    }

    @Test
    fun rejectsMoreKnownCardsThanHandSize() {
        assertFailsWith<IllegalArgumentException> {
            OpponentKnowledgeAnalysis.analyze(
                1,
                listOf(Card(Rank.ACE, Suit.SPADES), Card(Rank.KING, Suit.SPADES)),
                Suit.SPADES
            )
        }
    }    
    @Test
    fun reconcileRemovesCardsThatAreNoLongerInTheirOwnersHands() {
        val knownCard = Card(Rank.ACE, Suit.HEARTS)
        val playedCard = Card(Rank.KING, Suit.CLUBS)
        val state = GameState(
            config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24, mode = GameMode.PODKIDNOY),
            players = listOf(
                PlayerState("Player 1", listOf(Card(Rank.NINE, Suit.SPADES))),
                PlayerState("Player 2", listOf(knownCard))
            ),
            drawPile = emptyList(),
            trumpCard = Card(Rank.TEN, Suit.DIAMONDS),
            discardPile = listOf(playedCard),
            attackerIndex = 0,
            defenderIndex = 1
        )

        val result = OpponentKnowledgeAnalysis.reconcile(
            state,
            mapOf(1 to listOf(knownCard, playedCard), 3 to listOf(playedCard))
        )

        assertEquals(mapOf(1 to listOf(knownCard)), result)
    }

    @Test
    fun reconcileRemovesPlayersWithNoRemainingKnownCards() {
        val state = GameState(
            config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_24, mode = GameMode.PODKIDNOY),
            players = listOf(
                PlayerState("Player 1", emptyList()),
                PlayerState("Player 2", listOf(Card(Rank.NINE, Suit.SPADES)))
            ),
            drawPile = emptyList(),
            trumpCard = Card(Rank.TEN, Suit.DIAMONDS),
            attackerIndex = 0,
            defenderIndex = 1
        )

        val result = OpponentKnowledgeAnalysis.reconcile(
            state,
            mapOf(1 to listOf(Card(Rank.ACE, Suit.HEARTS)))
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun summarizesKnowledgeAcrossAllOpponents() {
        val first = Card(Rank.ACE, Suit.HEARTS)
        val second = Card(Rank.SEVEN, Suit.CLUBS)
        val result = OpponentKnowledgeAnalysis.analyzeAll(
            opponentHandSizes = listOf(6, 4),
            knownHands = mapOf(0 to listOf(first), 1 to listOf(second)),
            trumpSuit = Suit.HEARTS
        )

        assertEquals(10, result.handSize)
        assertEquals(2, result.knownCount)
        assertEquals(8, result.unknownCount)
        assertEquals(20, result.coveragePercent)
        assertEquals(1, result.knownTrumpCount)
    }

    @Test
    fun rejectsDuplicateCardsAcrossDifferentOpponents() {
        val card = Card(Rank.ACE, Suit.SPADES)
        assertFailsWith<IllegalArgumentException> {
            OpponentKnowledgeAnalysis.analyzeAll(
                opponentHandSizes = listOf(2, 2),
                knownHands = mapOf(0 to listOf(card), 1 to listOf(card)),
                trumpSuit = Suit.SPADES
            )
        }
    }


    @Test
    fun rejectsKnownCardsBeyondAnIndividualOpponentsHandSize() {
        assertFailsWith<IllegalArgumentException> {
            OpponentKnowledgeAnalysis.analyzeAll(
                opponentHandSizes = listOf(1, 5),
                knownHands = mapOf(
                    0 to listOf(
                        Card(Rank.ACE, Suit.SPADES),
                        Card(Rank.KING, Suit.SPADES)
                    )
                ),
                trumpSuit = Suit.SPADES
            )
        }
    }

    @Test
    fun rejectsUnknownOpponentPositions() {
        assertFailsWith<IllegalArgumentException> {
            OpponentKnowledgeAnalysis.analyzeAll(
                opponentHandSizes = listOf(3),
                knownHands = mapOf(1 to listOf(Card(Rank.ACE, Suit.SPADES))),
                trumpSuit = Suit.SPADES
            )
        }
    }

    @Test
    fun rejectsNegativeOpponentHandSizes() {
        assertFailsWith<IllegalArgumentException> {
            OpponentKnowledgeAnalysis.analyzeAll(
                opponentHandSizes = listOf(3, -1),
                knownHands = emptyMap(),
                trumpSuit = Suit.SPADES
            )
        }
    }

}
