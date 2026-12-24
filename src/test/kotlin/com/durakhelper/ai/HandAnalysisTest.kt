package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.HandAnalysis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HandAnalysisTest {
    @Test
    fun summarizesTrumpHighCardsPairsAndSuits() {
        val hand = listOf(
            Card(Rank.NINE, Suit.HEARTS),
            Card(Rank.NINE, Suit.SPADES),
            Card(Rank.QUEEN, Suit.HEARTS),
            Card(Rank.ACE, Suit.CLUBS),
            Card(Rank.SIX, Suit.DIAMONDS)
        )

        val result = HandAnalysis.analyze(hand, Suit.HEARTS)

        assertEquals(5, result.cardCount)
        assertEquals(2, result.trumpCount)
        assertEquals(2, result.highCardCount)
        assertEquals(listOf(Rank.NINE), result.pairedRanks)
        assertEquals(2, result.suitCounts[Suit.HEARTS])
        assertEquals(1, result.suitCounts[Suit.SPADES])
        assertEquals(1, result.suitCounts[Suit.CLUBS])
        assertEquals(1, result.suitCounts[Suit.DIAMONDS])
    }

    @Test
    fun emptyHandHasZeroCounts() {
        val result = HandAnalysis.analyze(emptyList(), Suit.SPADES)

        assertEquals(0, result.cardCount)
        assertEquals(0, result.trumpCount)
        assertEquals(0, result.highCardCount)
        assertEquals(emptyList(), result.pairedRanks)
        assertEquals(0, result.suitCounts.values.sum())
    }

    @Test
    fun rejectsDuplicateCards() {
        val card = Card(Rank.ACE, Suit.SPADES)
        assertFailsWith<IllegalArgumentException> {
            HandAnalysis.analyze(listOf(card, card), Suit.SPADES)
        }
    }
}
