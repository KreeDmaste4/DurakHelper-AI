package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.CardRules
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardRulesTest {
    @Test fun higherCardOfSameSuitBeatsLowerCard() {
        assertTrue(CardRules.canBeat(Card(Rank.KING, Suit.HEARTS), Card(Rank.NINE, Suit.HEARTS), Suit.SPADES))
    }
    @Test fun lowerCardOfSameSuitDoesNotBeatHigherCard() {
        assertFalse(CardRules.canBeat(Card(Rank.NINE, Suit.HEARTS), Card(Rank.KING, Suit.HEARTS), Suit.SPADES))
    }
    @Test fun trumpBeatsNonTrump() {
        assertTrue(CardRules.canBeat(Card(Rank.SIX, Suit.SPADES), Card(Rank.ACE, Suit.HEARTS), Suit.SPADES))
    }
    @Test fun nonTrumpDoesNotBeatTrump() {
        assertFalse(CardRules.canBeat(Card(Rank.ACE, Suit.HEARTS), Card(Rank.SIX, Suit.SPADES), Suit.SPADES))
    }
}
