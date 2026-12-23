package com.durakhelper.ai

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.MoveAdvisor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MoveAdvisorTest {
    @Test fun attackAdvisorRanksCardsWithNoKnownBeaterFirst() {
        val lowRisk = Card(Rank.NINE, Suit.HEARTS)
        val highRisk = Card(Rank.ACE, Suit.CLUBS)
        val hand = listOf(highRisk, lowRisk)
        val recommendations = MoveAdvisor.recommendAttacks(
            hand = hand,
            deckSize = DeckSize.CARDS_24,
            knownCards = DeckFactory.create(DeckSize.CARDS_24, shuffle = false).toSet(),
            knownOpponentCards = emptyList(),
            opponentHandCount = 1,
            trumpSuit = Suit.SPADES
        )
        assertEquals(lowRisk, recommendations.first().card)
        assertEquals(0.0, recommendations.first().chanceOpponentCanBeat, 0.0)
    }

    @Test fun knownOpponentBeaterMakesEstimatedChanceOneHundredPercent() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val knownBeater = Card(Rank.TEN, Suit.HEARTS)
        val hand = setOf(attack)
        val opponent = listOf(knownBeater)
        val recommendations = MoveAdvisor.recommendAttacks(
            hand = hand,
            deckSize = DeckSize.CARDS_24,
            knownCards = hand + opponent,
            knownOpponentCards = opponent,
            opponentHandCount = 1,
            trumpSuit = Suit.SPADES
        )
        assertEquals(1.0, recommendations.single().chanceOpponentCanBeat, 0.0)
    }

    @Test fun defenseAdvisorPrefersLowestNonTrumpBeforeTrump() {
        val attack = Card(Rank.EIGHT, Suit.HEARTS)
        val lowTrump = Card(Rank.NINE, Suit.SPADES)
        val lowNonTrump = Card(Rank.NINE, Suit.HEARTS)
        val highNonTrump = Card(Rank.TEN, Suit.HEARTS)
        val defenses = MoveAdvisor.recommendDefenses(
            listOf(lowTrump, highNonTrump, lowNonTrump),
            attack,
            Suit.SPADES
        )
        assertEquals(listOf(lowNonTrump, highNonTrump, lowTrump), defenses)
    }

    @Test fun attackWithKnownBeaterIsRankedAfterSafeAttack() {
        val safe = Card(Rank.ACE, Suit.DIAMONDS)
        val risky = Card(Rank.NINE, Suit.HEARTS)
        val knownBeater = Card(Rank.TEN, Suit.HEARTS)
        val hand = listOf(safe, risky).toSet()
        val recommendations = MoveAdvisor.recommendAttacks(
            hand = hand,
            deckSize = DeckSize.CARDS_24,
            knownCards = hand + knownBeater,
            knownOpponentCards = listOf(knownBeater),
            opponentHandCount = 1,
            trumpSuit = Suit.SPADES
        )
        assertTrue(recommendations.first().chanceOpponentCanBeat <= recommendations.last().chanceOpponentCanBeat)
        assertEquals(risky, recommendations.last().card)
    }
}
