package com.durakhelper.ai

import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.RoundPhase
import com.durakhelper.ai.rules.GameEngine
import com.durakhelper.ai.rules.GameStateValidator
import com.durakhelper.ai.rules.LegalMoveGenerator
import com.durakhelper.ai.rules.MoveType
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameSimulationTest {
    @Test
    fun randomLegalGamesPreserveEveryCardAfterEachAction() {
        for (playerCount in GameConfig.MIN_PLAYERS..GameConfig.MAX_PLAYERS) {
            repeat(8) { gameSeed ->
                val random = Random(playerCount * 10_000 + gameSeed)
                val mode = when (gameSeed % 3) {
                    0 -> GameMode.PODKIDNOY
                    1 -> GameMode.PEREVODNOY
                    else -> GameMode.BOTH
                }
                val deckSize = if (gameSeed % 2 == 0) {
                    DeckSize.forPlayers(playerCount)
                } else {
                    DeckSize.CARDS_52
                }
                val config = GameConfig(playerCount = playerCount, deckSize = deckSize, mode = mode)
                var state = GameFactory.create(
                    config = config,
                    playerIds = (0 until playerCount).map { "player-$it" },
                    random = random
                )

                GameStateValidator.requireValid(state)
                var steps = 0
                while (state.phase != RoundPhase.GAME_FINISHED && steps < 3_000) {
                    state = when (state.phase) {
                        RoundPhase.ROUND_FINISHED -> GameEngine.finishRound(state)
                        RoundPhase.GAME_FINISHED -> state
                        else -> {
                            val legalMoves = LegalMoveGenerator.forCurrentPlayer(state)
                            assertTrue(
                                legalMoves.isNotEmpty(),
                                "No legal moves: players=$playerCount seed=$gameSeed phase=${state.phase}"
                            )
                            val move = legalMoves[random.nextInt(legalMoves.size)]
                            when (move.type) {
                                MoveType.ATTACK -> GameEngine.attack(state, requireNotNull(move.card))
                                MoveType.DEFEND -> GameEngine.defend(state, requireNotNull(move.card))
                                MoveType.TAKE -> GameEngine.take(state)
                                MoveType.TRANSFER -> GameEngine.transfer(state, requireNotNull(move.card))
                                MoveType.THROW_IN -> GameEngine.throwIn(state, requireNotNull(move.card))
                                MoveType.PASS -> GameEngine.passThrowIn(state)
                            }
                        }
                    }
                    steps++
                    val errors = GameStateValidator.validate(state)
                    assertTrue(
                        errors.isEmpty(),
                        "Invalid state after step $steps (players=$playerCount, seed=$gameSeed): ${errors.joinToString()}"
                    )
                }

                assertEquals(
                    RoundPhase.GAME_FINISHED,
                    state.phase,
                    "Game did not finish within the step limit (players=$playerCount, seed=$gameSeed)"
                )
                GameStateValidator.requireValid(state)
                assertEquals(
                    deckSize.cardCount,
                    state.players.sumOf { it.hand.size } + state.drawPile.size +
                        state.discardPile.size + state.table.sumOf {
                            1 + if (it.defenseCard == null) 0 else 1
                        }
                )
            }
        }
    }

    @Test
    fun advisorRecommendationsStayLegalThroughoutRandomGames() {
        for (playerCount in GameConfig.MIN_PLAYERS..GameConfig.MAX_PLAYERS) {
            val deckSizes = listOf(DeckSize.forPlayers(playerCount), DeckSize.CARDS_52).distinct()
            for (deckSize in deckSizes) {
                val random = Random(90_000 + playerCount * 100 + deckSize.cardCount)
                val config = GameConfig(
                    playerCount = playerCount,
                    deckSize = deckSize,
                    mode = GameMode.BOTH
                )
                var state = GameFactory.create(
                    config = config,
                    playerIds = (0 until playerCount).map { "advisor-$it" },
                    random = random
                )
                var steps = 0

                while (state.phase != RoundPhase.GAME_FINISHED && steps < 3_000) {
                    if (state.phase == RoundPhase.ROUND_FINISHED) {
                        state = GameEngine.finishRound(state)
                    } else {
                        val legalMoves = LegalMoveGenerator.forCurrentPlayer(state)
                        val recommendations = com.durakhelper.ai.rules.GameAdvisor.recommend(state)

                        assertEquals(
                            legalMoves.toSet(),
                            recommendations.map { it.move }.toSet(),
                            "Advisor returned illegal or missing moves (players=$playerCount, deck=$deckSize, phase=${state.phase})"
                        )
                        assertTrue(recommendations.all { it.estimatedRisk in 0.0..1.0 })
                        assertTrue(recommendations.all { it.followUpPotential in 0.0..1.0 })
                        assertTrue(recommendations.all { it.expectedResponseCost >= 0.0 })

                        val move = legalMoves[random.nextInt(legalMoves.size)]
                        state = when (move.type) {
                            MoveType.ATTACK -> GameEngine.attack(state, requireNotNull(move.card))
                            MoveType.DEFEND -> GameEngine.defend(state, requireNotNull(move.card))
                            MoveType.TAKE -> GameEngine.take(state)
                            MoveType.TRANSFER -> GameEngine.transfer(state, requireNotNull(move.card))
                            MoveType.THROW_IN -> GameEngine.throwIn(state, requireNotNull(move.card))
                            MoveType.PASS -> GameEngine.passThrowIn(state)
                        }
                    }
                    steps++
                }

                assertEquals(
                    RoundPhase.GAME_FINISHED,
                    state.phase,
                    "Advisor simulation did not finish (players=$playerCount, deck=$deckSize)"
                )
            }
        }
    }
}
