package com.durakhelper.ai

import com.durakhelper.ai.model.AttackPair
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.LegalMoveGenerator
import com.durakhelper.ai.rules.MoveType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LegalMoveGeneratorTest {
    @Test
    fun openingAttackCanUseAnyCardInHand() {
        val hand = listOf(
            Card(Rank.SIX, Suit.HEARTS),
            Card(Rank.ACE, Suit.CLUBS)
        )

        val moves = LegalMoveGenerator.attacks(hand, emptyList(), maxCardsOnTable = 6)

        assertEquals(2, moves.size)
        assertTrue(moves.all { it.type == MoveType.ATTACK })
    }

    @Test
    fun throwInMustMatchRankAlreadyOnTable() {
        val hand = listOf(
            Card(Rank.SIX, Suit.SPADES),
            Card(Rank.NINE, Suit.DIAMONDS),
            Card(Rank.ACE, Suit.HEARTS)
        )
        val table = listOf(
            AttackPair(Card(Rank.SIX, Suit.CLUBS), Card(Rank.SEVEN, Suit.CLUBS), 0)
        )

        val moves = LegalMoveGenerator.attacks(hand, table, maxCardsOnTable = 6)

        assertEquals(listOf(Card(Rank.SIX, Suit.SPADES)), moves.map { it.card })
        assertEquals(MoveType.THROW_IN, moves.single().type)
    }

    @Test
    fun cannotThrowInAfterDefenderHandLimitIsReached() {
        val hand = listOf(Card(Rank.SIX, Suit.SPADES))
        val table = listOf(
            AttackPair(Card(Rank.SIX, Suit.CLUBS), Card(Rank.SEVEN, Suit.CLUBS), 0),
            AttackPair(Card(Rank.NINE, Suit.CLUBS), Card(Rank.TEN, Suit.CLUBS), 0)
        )

        assertTrue(
            LegalMoveGenerator.attacks(hand, table, maxCardsOnTable = 2).isEmpty()
        )
    }

    @Test
    fun defenseMovesOnlyContainCardsThatBeatAttack() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val hand = listOf(
            Card(Rank.SIX, Suit.HEARTS),
            Card(Rank.TEN, Suit.HEARTS),
            Card(Rank.SIX, Suit.SPADES)
        )

        val moves = LegalMoveGenerator.defenses(hand, attack, Suit.SPADES)

        assertEquals(
            setOf(Card(Rank.TEN, Suit.HEARTS), Card(Rank.SIX, Suit.SPADES)),
            moves.map { it.card }.toSet()
        )
        assertTrue(moves.all { it.type == MoveType.DEFEND })
    }
}
