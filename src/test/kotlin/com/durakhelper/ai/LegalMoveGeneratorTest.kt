package com.durakhelper.ai

import com.durakhelper.ai.model.AttackPair
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase
import kotlin.random.Random
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.rules.LegalMoveGenerator
import com.durakhelper.ai.rules.MoveType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LegalMoveGeneratorTest {
    private fun gameState(
        phase: RoundPhase,
        current: Int,
        table: List<AttackPair> = emptyList(),
        hands: List<List<Card>>
    ): GameState {
        val config = GameConfig(playerCount = 3)
        val initial = GameFactory.create(config, listOf("p0", "p1", "p2"), Random(17), 0, 1)
        return initial.copy(
            players = initial.players.mapIndexed { index, player -> player.copy(hand = hands[index]) },
            trumpCard = Card(Rank.ACE, Suit.SPADES),
            attackerIndex = 0,
            defenderIndex = 1,
            currentPlayerIndex = current,
            table = table,
            phase = phase,
            throwInCursorIndex = current,
            roundAttackLimit = 6
        )
    }

    @Test
    fun stateAwareGeneratorReturnsOpeningAttacksForAttacker() {
        val hand = listOf(Card(Rank.SIX, Suit.CLUBS), Card(Rank.ACE, Suit.HEARTS))
        val state = gameState(RoundPhase.ATTACK, 0, hands = listOf(hand, emptyList(), emptyList()))

        val moves = LegalMoveGenerator.forCurrentPlayer(state)

        assertEquals(hand.toSet(), moves.mapNotNull { it.card }.toSet())
        assertTrue(moves.all { it.type == MoveType.ATTACK })
    }

    @Test
    fun stateAwareGeneratorIncludesDefenseTakeAndTransferChoices() {
        val transfer = Card(Rank.SIX, Suit.SPADES)
        val table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0))
        val state = gameState(
            RoundPhase.DEFENSE,
            1,
            table,
            listOf(emptyList(), listOf(transfer), List(6) { Card(Rank.NINE, Suit.HEARTS) })
        )

        val moves = LegalMoveGenerator.forCurrentPlayer(state)

        assertTrue(moves.any { it.type == MoveType.DEFEND && it.card == transfer })
        assertTrue(moves.any { it.type == MoveType.TAKE })
        assertTrue(moves.any { it.type == MoveType.TRANSFER && it.card == transfer && it.targetPlayerIndex == 2 })
    }

    @Test
    fun stateAwareGeneratorOffersMatchingThrowInsAndPass() {
        val throwCard = Card(Rank.TEN, Suit.CLUBS)
        val table = listOf(AttackPair(
            Card(Rank.NINE, Suit.HEARTS),
            Card(Rank.TEN, Suit.HEARTS),
            0
        ))
        val state = gameState(
            RoundPhase.THROW_IN,
            2,
            table,
            listOf(emptyList(), emptyList(), listOf(throwCard, Card(Rank.ACE, Suit.DIAMONDS)))
        )

        val moves = LegalMoveGenerator.forCurrentPlayer(state)

        assertTrue(moves.any { it.type == MoveType.THROW_IN && it.card == throwCard })
        assertEquals(1, moves.count { it.type == MoveType.PASS })
    }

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
    fun stateAwareTransferSkipsPlayersWhoHaveNoCards() {
        val transfer = Card(Rank.SIX, Suit.SPADES)
        val nextActiveCard = Card(Rank.QUEEN, Suit.HEARTS)
        val table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0))
        val state = gameState(
            RoundPhase.DEFENSE,
            1,
            table,
            listOf(
                listOf(nextActiveCard, Card(Rank.KING, Suit.DIAMONDS)),
                listOf(transfer),
                emptyList()
            )
        ).copy(drawPile = emptyList())

        val moves = LegalMoveGenerator.forCurrentPlayer(state)

        assertEquals(0, moves.single { it.type == MoveType.TRANSFER }.targetPlayerIndex)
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
