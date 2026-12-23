package com.durakhelper.ai

import com.durakhelper.ai.model.AttackPair
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.GameMode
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
        val hand = listOf(Card(Rank.SIX, Suit.HEARTS), Card(Rank.ACE, Suit.CLUBS))
        val moves = LegalMoveGenerator.attacks(hand, emptyList(), maxCardsOnTable = 6)
        assertEquals(2, moves.size)
        assertTrue(moves.all { it.type == MoveType.ATTACK })
    }

    @Test
    fun throwInMustMatchRankAlreadyOnTable() {
        val hand = listOf(Card(Rank.SIX, Suit.SPADES), Card(Rank.NINE, Suit.DIAMONDS), Card(Rank.ACE, Suit.HEARTS))
        val table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), Card(Rank.SEVEN, Suit.CLUBS), 0))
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
        assertTrue(LegalMoveGenerator.attacks(hand, table, maxCardsOnTable = 2).isEmpty())
    }

    @Test
    fun defenseMovesOnlyContainCardsThatBeatAttack() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val hand = listOf(Card(Rank.SIX, Suit.HEARTS), Card(Rank.TEN, Suit.HEARTS), Card(Rank.SIX, Suit.SPADES))
        val moves = LegalMoveGenerator.defenses(hand, attack, Suit.SPADES)
        assertEquals(setOf(Card(Rank.TEN, Suit.HEARTS), Card(Rank.SIX, Suit.SPADES)), moves.map { it.card }.toSet())
        assertTrue(moves.all { it.type == MoveType.DEFEND })
    }


    @Test
    fun defenderCanChooseToTakeInsteadOfDefending() {
        val attack = Card(Rank.NINE, Suit.HEARTS)
        val hand = listOf(Card(Rank.TEN, Suit.HEARTS), Card(Rank.SIX, Suit.CLUBS))
        val moves = LegalMoveGenerator.defenses(
            hand = hand,
            attack = attack,
            trumpSuit = Suit.SPADES,
            canTake = true
        )
        assertTrue(moves.any { it.type == MoveType.DEFEND && it.card == Card(Rank.TEN, Suit.HEARTS) })
        assertEquals(1, moves.count { it.type == MoveType.TAKE })
        assertEquals(null, moves.single { it.type == MoveType.TAKE }.card)
    }

    @Test
    fun takingIsNotOfferedWhenDisabled() {
        val moves = LegalMoveGenerator.defenses(
            hand = listOf(Card(Rank.TEN, Suit.HEARTS)),
            attack = Card(Rank.NINE, Suit.HEARTS),
            trumpSuit = Suit.SPADES
        )
        assertTrue(moves.none { it.type == MoveType.TAKE })
    }

    @Test
    fun transferRequiresMatchingRankAndTargetsNextDefender() {
        val transferCard = Card(Rank.SIX, Suit.SPADES)
        val table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0))
        val moves = LegalMoveGenerator.transfers(
            hand = listOf(transferCard, Card(Rank.ACE, Suit.HEARTS)),
            table = table,
            mode = GameMode.BOTH,
            nextDefenderIndex = 2,
            nextDefenderHandSize = 6
        )
        assertEquals(1, moves.size)
        assertEquals(transferCard, moves.single().card)
        assertEquals(MoveType.TRANSFER, moves.single().type)
        assertEquals(2, moves.single().targetPlayerIndex)
    }

    @Test
    fun podkidnoyModeDoesNotAllowTransfer() {
        val table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0))
        assertTrue(LegalMoveGenerator.transfers(
            hand = listOf(Card(Rank.SIX, Suit.SPADES)),
            table = table,
            mode = GameMode.PODKIDNOY,
            nextDefenderIndex = 1,
            nextDefenderHandSize = 6
        ).isEmpty())
    }

    @Test
    fun transferIsBlockedWhenNextDefenderCannotCoverAllAttacks() {
        val table = listOf(
            AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0),
            AttackPair(Card(Rank.NINE, Suit.HEARTS), null, 0)
        )
        assertTrue(LegalMoveGenerator.transfers(
            hand = listOf(Card(Rank.SIX, Suit.SPADES)),
            table = table,
            mode = GameMode.PEREVODNOY,
            nextDefenderIndex = 1,
            nextDefenderHandSize = 2
        ).isEmpty())
    }
}
