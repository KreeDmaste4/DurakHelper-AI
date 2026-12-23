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
import kotlin.test.assertFailsWith

class MoveAdvisorTest {
    @Test fun attackAdvisorRanksCardsWithNoKnownBeaterFirst() {
        val lowRisk = Card(Rank.NINE, Suit.HEARTS)
        val highRisk = Card(Rank.ACE, Suit.CLUBS)
        val hand = listOf(highRisk, lowRisk)
        val recommendations = MoveAdvisor.recommendAttacks(
            hand, DeckSize.CARDS_24, DeckFactory.create(DeckSize.CARDS_24, shuffle = false).toSet(),
            emptyList(), 0, Suit.SPADES
        )
        assertEquals(lowRisk, recommendations.first().card)
        assertEquals(0.0, recommendations.first().chanceOpponentCanBeat, 0.0)
    }

    @Test fun knownOpponentBeaterMakesEstimatedChanceOneHundredPercent() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val knownBeater = Card(Rank.TEN, Suit.HEARTS)
        val recommendations = MoveAdvisor.recommendAttacks(
            setOf(attack), DeckSize.CARDS_24, setOf(attack, knownBeater),
            listOf(knownBeater), 1, Suit.SPADES
        )
        assertEquals(1.0, recommendations.single().chanceOpponentCanBeat, 0.0)
    }

    @Test fun defenseAdvisorPrefersLowestNonTrumpBeforeTrump() {
        val attack = Card(Rank.EIGHT, Suit.HEARTS)
        val lowTrump = Card(Rank.NINE, Suit.SPADES)
        val lowNonTrump = Card(Rank.NINE, Suit.HEARTS)
        val highNonTrump = Card(Rank.TEN, Suit.HEARTS)
        val defenses = MoveAdvisor.recommendDefenses(
            listOf(lowTrump, highNonTrump, lowNonTrump), attack, Suit.SPADES
        )
        assertEquals(listOf(lowNonTrump, highNonTrump, lowTrump), defenses)
    }

    @Test fun attackWithKnownBeaterIsRankedAfterSafeAttack() {
        val safe = Card(Rank.ACE, Suit.DIAMONDS)
        val risky = Card(Rank.NINE, Suit.HEARTS)
        val knownBeater = Card(Rank.TEN, Suit.HEARTS)
        val hand = setOf(safe, risky)
        val recommendations = MoveAdvisor.recommendAttacks(
            hand, DeckSize.CARDS_24, hand + knownBeater, listOf(knownBeater), 1, Suit.SPADES
        )
        assertTrue(recommendations.first().chanceOpponentCanBeat <= recommendations.last().chanceOpponentCanBeat)
        assertEquals(risky, recommendations.last().card)
    }

    @Test fun multiplayerAdvisorAccountsForAllOpponentsTogether() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val known = setOf(attack)
        val oneOpponent = MoveAdvisor.recommendAttacksMultiplayer(
            listOf(attack), DeckSize.CARDS_24, known, emptyList(), listOf(1), Suit.SPADES
        ).single()
        val threeOpponents = MoveAdvisor.recommendAttacksMultiplayer(
            listOf(attack), DeckSize.CARDS_24, known, emptyList(), listOf(1, 1, 1), Suit.SPADES
        ).single()

        assertTrue(threeOpponents.chanceOpponentCanBeat > oneOpponent.chanceOpponentCanBeat)
        assertTrue(threeOpponents.chanceOpponentCanBeat in 0.0..1.0)
    }

    @Test fun knownBeaterInAnyOpponentHandMakesMultiplayerChanceCertain() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val knownBeater = Card(Rank.TEN, Suit.HEARTS)
        val recommendation = MoveAdvisor.recommendAttacksMultiplayer(
            listOf(attack), DeckSize.CARDS_24, setOf(attack, knownBeater),
            listOf(knownBeater), listOf(3, 4, 2), Suit.SPADES
        ).single()
        assertEquals(1.0, recommendation.chanceOpponentCanBeat, 0.0)
    }

    @Test fun multiplayerAdvisorRejectsImpossibleOpponentCardCounts() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        assertFailsWith<IllegalArgumentException> {
            MoveAdvisor.recommendAttacksMultiplayer(
                listOf(attack), DeckSize.CARDS_24, setOf(attack), emptyList(),
                listOf(24), Suit.SPADES
            )
        }
    }

    @Test
    fun multiplayerProbabilityUsesSamplingWithoutReplacement() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val unknownCards = setOf(
            Card(Rank.TEN, Suit.HEARTS),
            Card(Rank.NINE, Suit.SPADES),
            Card(Rank.NINE, Suit.CLUBS),
            Card(Rank.NINE, Suit.DIAMONDS)
        )
        val deck = DeckFactory.create(DeckSize.CARDS_24, shuffle = false).toSet()
        val knownCards = deck - unknownCards

        val recommendation = MoveAdvisor.recommendAttacksMultiplayer(
            hand = listOf(attack),
            deckSize = DeckSize.CARDS_24,
            knownCards = knownCards,
            knownOpponentCards = emptyList(),
            opponentHandCounts = listOf(2),
            trumpSuit = Suit.SPADES
        ).single()

        // Two of four unseen cards beat the attack. Drawing two without replacement
        // fails only when both non-beaters are selected: 1 - 1/6 = 5/6.
        assertEquals(5.0 / 6.0, recommendation.chanceOpponentCanBeat, 1e-12)
    }


    @Test
    fun multiplayerProbabilityPoolsUnknownCardsAcrossOpponents() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val unknownCards = setOf(
            Card(Rank.TEN, Suit.HEARTS),
            Card(Rank.NINE, Suit.SPADES),
            Card(Rank.NINE, Suit.CLUBS),
            Card(Rank.NINE, Suit.DIAMONDS),
            Card(Rank.EIGHT, Suit.CLUBS)
        )
        val deck = DeckFactory.create(DeckSize.CARDS_24, shuffle = false).toSet()
        val knownCards = deck - unknownCards

        val recommendation = MoveAdvisor.recommendAttacksMultiplayer(
            hand = listOf(attack),
            deckSize = DeckSize.CARDS_24,
            knownCards = knownCards,
            knownOpponentCards = emptyList(),
            opponentHandCounts = listOf(1, 2),
            trumpSuit = Suit.SPADES
        ).single()

        // Two of five unseen cards beat the attack. Three cards are dealt across
        // two opponents, so the chance of at least one beater is 1 - 1/10 = 0.9.
        assertEquals(0.9, recommendation.chanceOpponentCanBeat, 1e-12)
    }

    @Test
    fun multiplayerAdvisorRejectsOwnCardListedAsOpponentCard() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val ownCard = Card(Rank.TEN, Suit.HEARTS)
        val deck = DeckFactory.create(DeckSize.CARDS_24, shuffle = false).toSet()

        assertFailsWith<IllegalArgumentException> {
            MoveAdvisor.recommendAttacksMultiplayer(
                hand = listOf(attack, ownCard),
                deckSize = DeckSize.CARDS_24,
                knownCards = deck,
                knownOpponentCards = listOf(ownCard),
                opponentHandCounts = listOf(1),
                trumpSuit = Suit.SPADES
            )
        }
    }

}
