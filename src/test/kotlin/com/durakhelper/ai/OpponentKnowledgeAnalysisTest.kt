package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.OpponentKnowledgeAnalysis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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
}
