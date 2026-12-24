package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.vision.OcrCardParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OcrCardParserTest {
    @Test fun parsesNumericCardAndSuit() {
        assertEquals(listOf(Card(Rank.SEVEN, Suit.HEARTS)), OcrCardParser.parse("7♥"))
    }

    @Test fun parsesFaceCardAndSuit() {
        assertEquals(listOf(Card(Rank.ACE, Suit.SPADES)), OcrCardParser.parse("A♠"))
    }

    @Test fun parsesTenWithoutConfusingItWithOne() {
        assertEquals(listOf(Card(Rank.TEN, Suit.DIAMONDS)), OcrCardParser.parse("10♦"))
    }

    @Test fun refusesRankWithoutSuit() {
        assertTrue(OcrCardParser.parse("K").isEmpty())
    }

    @Test fun refusesAmbiguousMultipleRanks() {
        assertTrue(OcrCardParser.parse("6 9♣").isEmpty())
    }

    @Test fun refusesAmbiguousMultipleSuits() {
        assertTrue(OcrCardParser.parse("Q♣♥").isEmpty())
    }
}
