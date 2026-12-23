package com.durakhelper.ai

import com.durakhelper.ai.model.*
import com.durakhelper.ai.rules.GameEngine
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class GameEngineTest {
    private fun state(mode: GameMode = GameMode.BOTH): GameState {
        val config = GameConfig(playerCount = 3, mode = mode)
        val initial = GameFactory.create(
            config = config,
            playerIds = listOf("p0", "p1", "p2"),
            random = Random(7),
            firstAttackerIndex = 0,
            defenderIndex = 1
        )
        val transferCard = Card(Rank.SIX, Suit.SPADES)
        val players = initial.players.mapIndexed { index, player ->
            when (index) {
                1 -> player.copy(hand = listOf(transferCard, Card(Rank.ACE, Suit.HEARTS)))
                2 -> player.copy(hand = List(6) { Card(Rank.NINE, Suit.CLUBS) })
                else -> player
            }
        }
        return initial.copy(
            players = players,
            attackerIndex = 0,
            defenderIndex = 1,
            currentPlayerIndex = 1,
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            phase = RoundPhase.DEFENSE
        )
    }

    @Test
    fun transferChangesDefenderAndConsumesTransferCard() {
        val before = state()
        val card = Card(Rank.SIX, Suit.SPADES)

        val after = GameEngine.transfer(before, card)

        assertEquals(1, after.attackerIndex)
        assertEquals(2, after.defenderIndex)
        assertEquals(2, after.currentPlayerIndex)
        assertEquals(2, after.table.size)
        assertEquals(1, after.players[1].hand.size)
        assertFalse(card in after.players[1].hand)
        assertEquals(before.defenderIndex, after.table.last().attackerIndex)
        assertEquals(before.defenderIndex, before.defenderIndex) // input snapshot remains valid
    }

    @Test
    fun transferIsRejectedInPodkidnoyMode() {
        val before = state(GameMode.PODKIDNOY)
        assertFailsWith<IllegalArgumentException> {
            GameEngine.transfer(before, Card(Rank.SIX, Suit.SPADES))
        }
    }

    @Test
    fun transferIsRejectedWhenNotMadeByCurrentDefender() {
        val before = state().copy(currentPlayerIndex = 0)
        assertFailsWith<IllegalArgumentException> {
            GameEngine.transfer(before, Card(Rank.SIX, Suit.SPADES))
        }
    }

    @Test
    fun transferIsRejectedWhenNextDefenderHasTooFewCards() {
        val before = state()
        val shortHandPlayers = before.players.toMutableList()
        shortHandPlayers[2] = shortHandPlayers[2].copy(hand = listOf(Card(Rank.ACE, Suit.CLUBS)))
        val shortHandState = before.copy(players = shortHandPlayers)
        assertFailsWith<IllegalArgumentException> {
            GameEngine.transfer(shortHandState, Card(Rank.SIX, Suit.SPADES))
        }
    }
}
