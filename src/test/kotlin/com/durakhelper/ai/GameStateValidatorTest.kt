package com.durakhelper.ai

import com.durakhelper.ai.model.*
import com.durakhelper.ai.rules.CardRules
import com.durakhelper.ai.rules.GameEngine
import com.durakhelper.ai.rules.GameStateValidator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GameStateValidatorTest {
    private fun newGame(playerCount: Int = 2, seed: Int = 1234) = GameFactory.create(
        GameConfig(playerCount = playerCount),
        (0 until playerCount).map { "player-$it" },
        Random(seed)
    )

    @Test
    fun freshGameContainsEveryCardExactlyOnce() {
        val state = newGame()
        assertTrue(GameStateValidator.validate(state).isEmpty())
        GameStateValidator.requireValid(state)
    }

    @Test
    fun validatorDetectsTrumpIndicatorMissingFromAllPhysicalZones() {
        val state = newGame()
        val trump = requireNotNull(state.trumpCard)
        val invalid = state.copy(
            players = state.players.map { player ->
                player.copy(hand = player.hand.filterNot { it == trump })
            },
            drawPile = state.drawPile.filterNot { it == trump }
        )

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("Trump indicator card is not present in any game zone") })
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
    fun cardZoneSummaryTracksEveryZoneAndTrumpLocation() {
        val state = newGame()
        val summary = GameStateValidator.cardZoneSummary(state)

        assertEquals(state.players.map { it.hand.size }, summary.playerHandCounts)
        assertEquals(state.drawPile.size, summary.drawPileCount)
        assertEquals(state.discardPile.size, summary.discardPileCount)
        assertEquals(0, summary.tableCardCount)
        val trump = requireNotNull(state.trumpCard)
        val expectedZone = when {
            state.players.any { trump in it.hand } ->
                "player:${state.players.indexOfFirst { trump in it.hand }}"
            trump in state.drawPile -> "draw"
            trump in state.discardPile -> "discard"
            else -> "table"
        }
        assertEquals(expectedZone, summary.trumpZone)
    }

    @Test
    fun cardZoneSummaryCountsCoveredAndUncoveredTableCards() {
        val state = newGame()
        val attack = state.players[state.attackerIndex].hand.first()
        val opened = GameEngine.attack(state, attack)
        val summary = GameStateValidator.cardZoneSummary(opened)

        assertEquals(1, summary.tableCardCount)
        assertEquals(opened.players.map { it.hand.size }, summary.playerHandCounts)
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

    @Test
    fun successfulDefenseAndRoundRefillPreserveEveryCard() {
        val scenario = (0..500).firstNotNullOfOrNull { seed ->
            val state = newGame(seed = seed)
            val attackerCard = state.players[state.attackerIndex].hand.firstOrNull { attack ->
                state.players[state.defenderIndex].hand.any { defense ->
                    CardRules.canBeat(defense, attack, requireNotNull(state.trumpSuit))
                }
            } ?: return@firstNotNullOfOrNull null
            val defenseCard = state.players[state.defenderIndex].hand.first {
                CardRules.canBeat(it, attackerCard, requireNotNull(state.trumpSuit))
            }
            Triple(state, attackerCard, defenseCard)
        }
        assertNotNull(scenario, "Could not find a deterministic opening with a legal defense")

        val (initial, attackCard, defenseCard) = scenario
        val opened = GameEngine.attack(initial, attackCard)
        assertTrue(GameStateValidator.validate(opened).isEmpty())

        val defended = GameEngine.defend(opened, defenseCard)
        assertTrue(GameStateValidator.validate(defended).isEmpty())

        val passed = GameEngine.passThrowIn(defended)
        assertTrue(GameStateValidator.validate(passed).isEmpty())

        val finished = GameEngine.finishRound(passed)
        assertTrue(GameStateValidator.validate(finished).isEmpty())
        assertEquals(initial.config.deckSize.cardCount,
            finished.players.sumOf { it.hand.size } + finished.drawPile.size +
                finished.discardPile.size + finished.table.sumOf {
                    1 + if (it.defenseCard == null) 0 else 1
                })
    }

    @Test
    fun transferPreservesEveryCardAcrossAllZones() {
        val initial = newGame(playerCount = 3, seed = 71)
        val attackCard = initial.players[initial.attackerIndex].hand.firstOrNull { attack ->
            initial.players[initial.defenderIndex].hand.any { it.rank == attack.rank }
        } ?: error("Seed should provide a transfer card")
        val transferCard = initial.players[initial.defenderIndex].hand.first { it.rank == attackCard.rank }

        val opened = GameEngine.attack(initial, attackCard)
        val transferred = GameEngine.transfer(opened, transferCard)

        assertTrue(GameStateValidator.validate(opened).isEmpty())
        assertTrue(GameStateValidator.validate(transferred).isEmpty())
        assertEquals(2, transferred.defenderIndex)
    }

    @Test
    fun throwInPreservesEveryCardAfterAttackerPasses() {
        val scenario = (0..1000).firstNotNullOfOrNull { seed ->
            val initial = newGame(playerCount = 3, seed = seed)
            val trump = requireNotNull(initial.trumpSuit)
            val candidate = initial.players[initial.attackerIndex].hand.firstNotNullOfOrNull { attack ->
                val firstDefense = initial.players[initial.defenderIndex].hand.firstOrNull {
                    CardRules.canBeat(it, attack, trump)
                } ?: return@firstNotNullOfOrNull null
                val throwCard = initial.players[2].hand.firstOrNull { it.rank == attack.rank }
                    ?: return@firstNotNullOfOrNull null
                val secondDefense = initial.players[initial.defenderIndex].hand.firstOrNull {
                    it != firstDefense && CardRules.canBeat(it, throwCard, trump)
                } ?: return@firstNotNullOfOrNull null
                Triple(attack, firstDefense, Pair(throwCard, secondDefense))
            } ?: return@firstNotNullOfOrNull null
            initial to candidate
        }
        assertNotNull(scenario, "Could not find a deterministic legal throw-in scenario")

        val (initial, cards) = scenario
        val (attackCard, firstDefense, throwAndDefense) = cards
        val opened = GameEngine.attack(initial, attackCard)
        val defended = GameEngine.defend(opened, firstDefense)
        val attackerPassed = GameEngine.passThrowIn(defended)
        val thrownIn = GameEngine.throwIn(attackerPassed, throwAndDefense.first)

        assertTrue(GameStateValidator.validate(opened).isEmpty())
        assertTrue(GameStateValidator.validate(defended).isEmpty())
        assertTrue(GameStateValidator.validate(attackerPassed).isEmpty())
        assertTrue(GameStateValidator.validate(thrownIn).isEmpty())
    }

    @Test
    fun validatorDetectsDefenseCardThatCannotBeatItsAttack() {
        val state = newGame()
        val attack = state.players[state.attackerIndex].hand.first()
        val invalid = state.copy(
            table = listOf(AttackPair(attack, attack, state.attackerIndex)),
            phase = RoundPhase.THROW_IN,
            currentPlayerIndex = state.attackerIndex,
            throwInCursorIndex = state.attackerIndex
        )
        val errors = GameStateValidator.validate(invalid)

        assertTrue(errors.any { it.contains("does not legally beat its attack") })
    }

    @Test
    fun validatorDetectsFinishedGameWithCardsStillInDrawPile() {
        val state = newGame()
        val invalid = state.copy(
            phase = RoundPhase.GAME_FINISHED,
            table = emptyList(),
            loserIndex = state.players.indices.first()
        )

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("Finished game cannot have cards remaining in the draw pile") })
    }

    @Test
    fun validatorRequiresFinishedGameLoserToMatchRemainingPlayer() {
        val state = newGame()
        val winnerIndex = state.players.indices.first()
        val winnerCard = state.players[winnerIndex].hand.first()
        val allOtherCards = state.players.flatMapIndexed { index, player ->
            if (index == winnerIndex) player.hand.drop(1) else player.hand
        } + state.drawPile + state.discardPile

        val finished = state.copy(
            players = state.players.mapIndexed { index, player ->
                player.copy(hand = if (index == winnerIndex) listOf(winnerCard) else emptyList())
            },
            drawPile = emptyList(),
            discardPile = allOtherCards,
            table = emptyList(),
            phase = RoundPhase.GAME_FINISHED,
            loserIndex = winnerIndex
        )
        assertTrue(GameStateValidator.validate(finished).isEmpty())

        val invalid = finished.copy(loserIndex = state.nextPlayer(winnerIndex))
        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("Finished game loser must match the only player with cards") })
    }

    @Test
    fun validatorRejectsLoserBeforeGameFinished() {
        val state = newGame()
        val invalid = state.copy(loserIndex = state.attackerIndex)

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("A loser can only be assigned after the game has finished") })
    }

    @Test
    fun validatorDetectsWrongCurrentPlayerDuringOpeningAttack() {
        val state = newGame()
        val invalid = state.copy(currentPlayerIndex = state.defenderIndex)
        val errors = GameStateValidator.validate(invalid)

        assertTrue(errors.any { it.contains("Opening attack phase must belong to the attacker") })
    }

    @Test
    fun validatorDetectsDefensePhaseWithoutUncoveredAttack() {
        val initial = newGame()
        val attack = initial.players[initial.attackerIndex].hand.firstOrNull { candidate ->
            initial.players[initial.defenderIndex].hand.any {
                CardRules.canBeat(it, candidate, requireNotNull(initial.trumpSuit))
            }
        } ?: error("Seed should provide a legal defense")
        val defense = initial.players[initial.defenderIndex].hand.first {
            CardRules.canBeat(it, attack, requireNotNull(initial.trumpSuit))
        }
        val covered = GameEngine.defend(GameEngine.attack(initial, attack), defense)
        val invalid = covered.copy(phase = RoundPhase.DEFENSE, currentPlayerIndex = covered.defenderIndex)
        val errors = GameStateValidator.validate(invalid)

        assertTrue(errors.any { it.contains("Defense phase must contain an uncovered attack") })
    }

    @Test
    fun validatorDetectsThrowInCursorMismatch() {
        val initial = newGame()
        val attack = initial.players[initial.attackerIndex].hand.firstOrNull { candidate ->
            initial.players[initial.defenderIndex].hand.any {
                CardRules.canBeat(it, candidate, requireNotNull(initial.trumpSuit))
            }
        } ?: error("Seed should provide a legal defense")
        val defense = initial.players[initial.defenderIndex].hand.first {
            CardRules.canBeat(it, attack, requireNotNull(initial.trumpSuit))
        }
        val throwIn = GameEngine.defend(GameEngine.attack(initial, attack), defense)
        val invalid = throwIn.copy(currentPlayerIndex = throwIn.defenderIndex)
        val errors = GameStateValidator.validate(invalid)

        assertTrue(errors.any { it.contains("Throw-in phase current player must match the throw-in cursor") })
    }

    @Test
    fun validatorRejectsDefenderAmongPlayersWhoPassedThrowIn() {
        val state = newGame()
        val invalid = state.copy(passedThrowInPlayers = setOf(state.defenderIndex))

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("Only non-defending players can pass a throw-in turn") })
    }

    @Test
    fun validatorRejectsThrowInCursorPointingToPlayerWhoAlreadyPassed() {
        val initial = newGame()
        val attack = initial.players[initial.attackerIndex].hand.firstOrNull { candidate ->
            initial.players[initial.defenderIndex].hand.any {
                CardRules.canBeat(it, candidate, requireNotNull(initial.trumpSuit))
            }
        } ?: error("Seed should provide a legal defense")
        val defense = initial.players[initial.defenderIndex].hand.first {
            CardRules.canBeat(it, attack, requireNotNull(initial.trumpSuit))
        }
        val throwIn = GameEngine.defend(GameEngine.attack(initial, attack), defense)
        val invalid = throwIn.copy(passedThrowInPlayers = setOf(throwIn.attackerIndex))

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("Throw-in cursor cannot point to a player who already passed") })
    }

    @Test
    fun validatorRequiresTakenRoundToHaveNoCardsOnTable() {
        val state = newGame()
        val card = state.players[state.attackerIndex].hand.first()
        val players = state.players.mapIndexed { index, player ->
            if (index == state.attackerIndex) player.copy(hand = player.hand - card) else player
        }
        val invalid = state.copy(
            players = players,
            table = listOf(AttackPair(card, null, state.attackerIndex)),
            currentPlayerIndex = state.defenderIndex,
            phase = RoundPhase.ROUND_FINISHED,
            roundWasTaken = true
        )

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("A taken round cannot keep cards on the table") })
    }

    @Test
    fun validatorRejectsTakenFlagOutsideRoundFinishedPhase() {
        val state = newGame()
        val invalid = state.copy(roundWasTaken = true)

        val errors = GameStateValidator.validate(invalid)
        assertTrue(errors.any { it.contains("A taken round must remain in the round-finished phase until resolved") })
    }
}
