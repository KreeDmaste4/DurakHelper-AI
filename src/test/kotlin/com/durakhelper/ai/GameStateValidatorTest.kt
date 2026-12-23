package com.durakhelper.ai

import com.durakhelper.ai.model.*
import com.durakhelper.ai.rules.GameEngine
import com.durakhelper.ai.rules.GameStateValidator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameStateValidatorTest {
    private fun newGame() = GameFactory.create(
        GameConfig(playerCount = 2),
        listOf("player-0", "player-1"),
        Random(1234)
    )

    @Test
    fun freshGameContainsEveryCardExactlyOnce() {
        val state = newGame()

        assertTrue(GameStateValidator.validate(state).isEmpty())
        GameStateValidator.requireValid(state)
    }

    @Test
    fun validatorDetectsDuplicateCardAcrossPlayerHands() {
        val state = newGame()
        val duplicate = state.players[0].hand.first()
        val changedPlayers = state.players.mapIndexed { index, player ->
            if (index == 1) player.copy(hand = player.hand.drop(1) + duplicate) else player
        }

        val errors = GameStateValidator.validate(state.copy(players = changedPlayers))

        assertTrue(errors.any { it.contains("more than one zone") })
    }

    @Test
    fun validatorDetectsMissingCard() {
        val state = newGame()
        val changedPlayers = state.players.mapIndexed { index, player ->
            if (index == 0) player.copy(hand = player.hand.drop(1)) else player
        }

        val errors = GameStateValidator.validate(state.copy(players = changedPlayers))

        assertTrue(errors.any { it.contains("missing from all game zones") })
    }

    @Test
    fun takingCardsPreservesFullDeckConservation() {
        val state = newGame()
        val attackerCard = state.players[state.attackerIndex].hand.first()
        val opened = GameEngine.attack(state, attackerCard)
        val taken = GameEngine.take(opened)

        assertTrue(GameStateValidator.validate(taken).isEmpty())
        assertEquals(state.config.deckSize.cardCount,
            taken.players.sumOf { it.hand.size } + taken.drawPile.size +
                taken.discardPile.size + taken.table.sumOf {
                    1 + if (it.defenseCard == null) 0 else 1
                })
    }
}
