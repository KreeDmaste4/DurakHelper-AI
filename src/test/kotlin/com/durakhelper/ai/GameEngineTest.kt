package com.durakhelper.ai

import com.durakhelper.ai.model.*
import com.durakhelper.ai.rules.GameEngine
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameEngineTest {
    private fun state(mode: GameMode = GameMode.BOTH): GameState {
        val config = GameConfig(playerCount = 3, mode = mode)
        val initial = GameFactory.create(config, listOf("p0", "p1", "p2"), Random(7), 0, 1)
        val players = initial.players.mapIndexed { index, player ->
            when (index) {
                0 -> player.copy(hand = listOf(Card(Rank.NINE, Suit.HEARTS)))
                1 -> player.copy(hand = listOf(Card(Rank.SIX, Suit.SPADES), Card(Rank.ACE, Suit.HEARTS), Card(Rank.TEN, Suit.HEARTS)))
                2 -> player.copy(hand = List(6) { Card(Rank.NINE, Suit.CLUBS) })
                else -> player
            }
        }
        return initial.copy(players = players, trumpCard = Card(Rank.ACE, Suit.SPADES), currentPlayerIndex = 0, table = emptyList(), phase = RoundPhase.ATTACK)
    }

    @Test fun openingAttackMovesCardToTableAndPassesTurnToDefender() {
        val before = state()
        val card = before.players[0].hand.single()
        val after = GameEngine.attack(before, card)
        assertEquals(1, after.currentPlayerIndex)
        assertEquals(RoundPhase.DEFENSE, after.phase)
        assertEquals(card, after.table.single().attackCard)
        assertFalse(card in after.players[0].hand)
        assertTrue(card in before.players[0].hand)
    }

    @Test fun openingAttackRejectsCardNotInHand() {
        assertFailsWith<IllegalArgumentException> { GameEngine.attack(state(), Card(Rank.ACE, Suit.SPADES)) }
    }

    @Test fun defenseCoversAttackAndMovesToThrowInPhase() {
        val before = GameEngine.attack(state(), Card(Rank.NINE, Suit.HEARTS))
        val defense = Card(Rank.TEN, Suit.HEARTS)
        val defenderState = before.copy(players = before.players.mapIndexed { i, p ->
            if (i == 1) p.copy(hand = listOf(defense)) else p
        })
        val after = GameEngine.defend(defenderState, defense)
        assertEquals(defense, after.table.single().defenseCard)
        assertEquals(RoundPhase.THROW_IN, after.phase)
        assertEquals(2, after.currentPlayerIndex)
        assertFalse(defense in after.players[1].hand)
    }

    @Test fun defenseRejectsCardThatCannotBeatAttack() {
        val before = GameEngine.attack(state(), Card(Rank.NINE, Suit.HEARTS))
        val weak = Card(Rank.SIX, Suit.CLUBS)
        val defenderState = before.copy(players = before.players.mapIndexed { i, p ->
            if (i == 1) p.copy(hand = listOf(weak)) else p
        })
        assertFailsWith<IllegalArgumentException> { GameEngine.defend(defenderState, weak) }
    }

    @Test fun transferredAttackReturnsThrowInTurnToFormerDefender() {
        val before = state().copy(
            players = state().players.mapIndexed { index, player ->
                when (index) {
                    1 -> player.copy(hand = listOf(
                        Card(Rank.SIX, Suit.SPADES),
                        Card(Rank.SIX, Suit.DIAMONDS),
                        Card(Rank.ACE, Suit.HEARTS)
                    ))
                    2 -> player.copy(hand = listOf(
                        Card(Rank.SEVEN, Suit.CLUBS),
                        Card(Rank.SEVEN, Suit.SPADES),
                        Card(Rank.EIGHT, Suit.DIAMONDS)
                    ))
                    else -> player
                }
            },
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            currentPlayerIndex = 1,
            phase = RoundPhase.DEFENSE,
            throwInCursorIndex = 1
        )

        val transferred = GameEngine.transfer(before, Card(Rank.SIX, Suit.SPADES))
        assertEquals(2, transferred.defenderIndex)

        val firstDefense = GameEngine.defend(transferred, Card(Rank.SEVEN, Suit.CLUBS))
        val allCovered = GameEngine.defend(firstDefense, Card(Rank.SEVEN, Suit.SPADES))

        assertEquals(RoundPhase.THROW_IN, allCovered.phase)
        assertEquals(1, allCovered.currentPlayerIndex)

        val throwInCard = Card(Rank.SIX, Suit.DIAMONDS)
        val afterThrowIn = GameEngine.throwIn(allCovered, throwInCard)
        assertEquals(2, afterThrowIn.currentPlayerIndex)
        assertEquals(3, afterThrowIn.table.size)
        assertEquals(throwInCard, afterThrowIn.table.last().attackCard)
    }

    @Test fun transferChangesDefenderAndConsumesTransferCard() {
        val before = state().copy(
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            currentPlayerIndex = 1, phase = RoundPhase.DEFENSE
        )
        val card = Card(Rank.SIX, Suit.SPADES)
        val after = GameEngine.transfer(before, card)
        assertEquals(1, after.attackerIndex)
        assertEquals(2, after.defenderIndex)
        assertEquals(2, after.currentPlayerIndex)
        assertEquals(2, after.table.size)
        assertFalse(card in after.players[1].hand)
        assertEquals(1, after.table.last().attackerIndex)
        assertEquals(1, before.defenderIndex)
    }

    @Test fun transferSkipsPlayersWhoHaveAlreadyEmptiedTheirHands() {
        val before = state().copy(
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            currentPlayerIndex = 1,
            phase = RoundPhase.DEFENSE,
            drawPile = emptyList()
        )
        val players = before.players.toMutableList()
        players[0] = players[0].copy(hand = listOf(
            Card(Rank.NINE, Suit.HEARTS),
            Card(Rank.SEVEN, Suit.DIAMONDS)
        ))
        players[2] = players[2].copy(hand = emptyList())

        val after = GameEngine.transfer(
            before.copy(players = players),
            Card(Rank.SIX, Suit.SPADES)
        )

        assertEquals(0, after.defenderIndex)
        assertEquals(0, after.currentPlayerIndex)
        assertEquals(2, after.table.size)
    }

    @Test fun transferIsRejectedInPodkidnoyMode() {
        val before = state(GameMode.PODKIDNOY).copy(
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            currentPlayerIndex = 1, phase = RoundPhase.DEFENSE
        )
        assertFailsWith<IllegalArgumentException> { GameEngine.transfer(before, Card(Rank.SIX, Suit.SPADES)) }
    }

    @Test fun transferIsRejectedWhenNotMadeByCurrentDefender() {
        val before = state().copy(
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            currentPlayerIndex = 0, phase = RoundPhase.DEFENSE
        )
        assertFailsWith<IllegalArgumentException> { GameEngine.transfer(before, Card(Rank.SIX, Suit.SPADES)) }
    }

    @Test fun transferIsRejectedWhenNextDefenderHasTooFewCards() {
        val before = state().copy(
            table = listOf(AttackPair(Card(Rank.SIX, Suit.CLUBS), null, 0)),
            currentPlayerIndex = 1, phase = RoundPhase.DEFENSE
        )
        val players = before.players.toMutableList()
        players[2] = players[2].copy(hand = listOf(Card(Rank.ACE, Suit.CLUBS)))
        assertFailsWith<IllegalArgumentException> {
            GameEngine.transfer(before.copy(players = players), Card(Rank.SIX, Suit.SPADES))
        }
    }

    private fun readyForThrowIn(defenderHand: List<Card> = listOf(Card(Rank.TEN, Suit.HEARTS))): GameState {
        val opened = GameEngine.attack(state(), Card(Rank.NINE, Suit.HEARTS))
        val prepared = opened.copy(players = opened.players.mapIndexed { i, p ->
            when (i) {
                1 -> p.copy(hand = defenderHand)
                2 -> p.copy(hand = listOf(Card(Rank.NINE, Suit.CLUBS), Card(Rank.NINE, Suit.DIAMONDS), Card(Rank.NINE, Suit.SPADES)))
                else -> p
            }
        })
        return GameEngine.defend(prepared, defenderHand.first())
    }

    @Test fun throwInRequiresMatchingRankAndThenDefenderMustRespond() {
        val ready = readyForThrowIn()
        val throwCard = Card(Rank.NINE, Suit.CLUBS)
        val withThrow = GameEngine.throwIn(ready, throwCard)
        assertEquals(RoundPhase.DEFENSE, withThrow.phase)
        assertEquals(1, withThrow.currentPlayerIndex)
        assertEquals(2, withThrow.table.size)
        assertEquals(throwCard, withThrow.table.last().attackCard)
        assertFalse(throwCard in withThrow.players[2].hand)
    }

    @Test fun throwInCanMatchRankOfACardThatAlreadyDefended() {
        val ready = readyForThrowIn(listOf(
            Card(Rank.TEN, Suit.HEARTS),
            Card(Rank.JACK, Suit.HEARTS)
        )).let { current ->
            current.copy(players = current.players.mapIndexed { index, player ->
                if (index == 2) player.copy(hand = listOf(
                    Card(Rank.TEN, Suit.CLUBS),
                    Card(Rank.NINE, Suit.DIAMONDS)
                )) else player
            })
        }
        val throwCard = Card(Rank.TEN, Suit.CLUBS)

        val after = GameEngine.throwIn(ready, throwCard)

        assertEquals(2, after.table.size)
        assertEquals(throwCard, after.table.last().attackCard)
        assertFalse(throwCard in after.players[2].hand)
    }

    @Test fun throwInRejectsUnmatchedRank() {
        val ready = readyForThrowIn()
        assertFailsWith<IllegalArgumentException> {
            GameEngine.throwIn(ready, Card(Rank.SIX, Suit.CLUBS))
        }
    }

    @Test fun passingAdvancesClockwiseAndAllPassesFinishRound() {
        val opened = GameEngine.attack(state(), Card(Rank.NINE, Suit.HEARTS))
        val prepared = opened.copy(players = opened.players.mapIndexed { i, p ->
            when (i) {
                0 -> p.copy(hand = listOf(Card(Rank.JACK, Suit.CLUBS)))
                1 -> p.copy(hand = listOf(Card(Rank.TEN, Suit.HEARTS)))
                else -> p
            }
        })
        val covered = GameEngine.defend(prepared, Card(Rank.TEN, Suit.HEARTS))
        val afterFirstPass = GameEngine.passThrowIn(covered)
        assertEquals(2, afterFirstPass.currentPlayerIndex)
        val afterSecondPass = GameEngine.passThrowIn(afterFirstPass)
        assertEquals(RoundPhase.ROUND_FINISHED, afterSecondPass.phase)
        assertEquals(1, afterSecondPass.currentPlayerIndex)
        assertEquals(setOf(0, 2), afterSecondPass.passedThrowInPlayers)
    }

    @Test fun throwInLimitUsesDefendersStartingHandSize() {
        val ready = readyForThrowIn(listOf(
            Card(Rank.TEN, Suit.HEARTS),
            Card(Rank.JACK, Suit.CLUBS),
            Card(Rank.QUEEN, Suit.DIAMONDS)
        ))
        val firstThrow = GameEngine.throwIn(ready, Card(Rank.NINE, Suit.CLUBS))
        val afterFirstDefense = GameEngine.defend(firstThrow, Card(Rank.JACK, Suit.CLUBS))
        val secondThrow = GameEngine.throwIn(afterFirstDefense, Card(Rank.NINE, Suit.DIAMONDS))
        val afterSecondDefense = GameEngine.defend(secondThrow, Card(Rank.QUEEN, Suit.DIAMONDS))
        assertEquals(3, afterSecondDefense.table.size)
        assertFailsWith<IllegalArgumentException> {
            GameEngine.throwIn(afterSecondDefense, Card(Rank.NINE, Suit.SPADES))
        }
    }

    @Test fun defenderCanTakeAllCardsFromTheTable() {
        val opened = GameEngine.attack(state(), Card(Rank.NINE, Suit.HEARTS))
        val withDefense = opened.copy(table = listOf(
            AttackPair(Card(Rank.NINE, Suit.HEARTS), Card(Rank.TEN, Suit.HEARTS), 0)
        ), currentPlayerIndex = 1)
        val beforeHand = withDefense.players[1].hand
        val taken = GameEngine.take(withDefense)
        assertEquals(emptyList(), taken.table)
        assertEquals(beforeHand + listOf(Card(Rank.NINE, Suit.HEARTS), Card(Rank.TEN, Suit.HEARTS)), taken.players[1].hand)
        assertTrue(taken.roundWasTaken)
        assertEquals(RoundPhase.ROUND_FINISHED, taken.phase)
    }

    @Test fun successfulRoundDiscardsTableAndRefillsInAttackerClockwiseDefenderOrder() {
        val cards = listOf(Card(Rank.SIX, Suit.CLUBS), Card(Rank.SEVEN, Suit.CLUBS), Card(Rank.EIGHT, Suit.CLUBS))
        val before = state().let { initial ->
            initial.copy(
                players = initial.players.mapIndexed { index, player ->
                    player.copy(hand = listOf(
                        Card(Rank.SIX, Suit.values()[index]),
                        Card(Rank.SEVEN, Suit.values()[index]),
                        Card(Rank.EIGHT, Suit.values()[index]),
                        Card(Rank.NINE, Suit.values()[index]),
                        Card(Rank.TEN, Suit.values()[index])
                    ))
                },
                drawPile = cards,
                table = listOf(AttackPair(Card(Rank.NINE, Suit.HEARTS), Card(Rank.TEN, Suit.HEARTS), 0)),
                phase = RoundPhase.ROUND_FINISHED
            )
        }
        val after = GameEngine.finishRound(before)
        assertEquals(6, after.players[0].hand.size)
        assertEquals(cards[0], after.players[0].hand.last())
        assertEquals(6, after.players[2].hand.size)
        assertEquals(cards[1], after.players[2].hand.last())
        assertEquals(6, after.players[1].hand.size)
        assertEquals(cards[2], after.players[1].hand.last())
        assertEquals(listOf(Card(Rank.NINE, Suit.HEARTS), Card(Rank.TEN, Suit.HEARTS)), after.discardPile)
        assertEquals(RoundPhase.ATTACK, after.phase)
        assertEquals(1, after.attackerIndex)
        assertEquals(2, after.defenderIndex)
    }

    @Test fun takenRoundKeepsTableCardsInDefendersHandAndNextPlayerAttacks() {
        val before = state().copy(
            players = state().players.mapIndexed { i, p -> if (i == 1) p.copy(hand = emptyList()) else p },
            drawPile = emptyList(),
            table = listOf(AttackPair(Card(Rank.NINE, Suit.HEARTS), null, 0)),
            currentPlayerIndex = 1,
            phase = RoundPhase.DEFENSE
        )
        val taken = GameEngine.take(before)
        val after = GameEngine.finishRound(taken)
        assertTrue(Card(Rank.NINE, Suit.HEARTS) in after.players[1].hand)
        assertTrue(after.discardPile.isEmpty())
        assertEquals(2, after.attackerIndex)
        assertEquals(0, after.defenderIndex)
    }

    @Test fun successfulRoundSkipsPlayersWhoHaveNoCardsAfterDeckRunsOut() {
        val before = state().copy(
            players = state().players.mapIndexed { index, player ->
                when (index) {
                    0 -> player.copy(hand = listOf(Card(Rank.SIX, Suit.CLUBS)))
                    1 -> player.copy(hand = emptyList())
                    else -> player.copy(hand = listOf(Card(Rank.SEVEN, Suit.CLUBS)))
                }
            },
            drawPile = emptyList(),
            table = listOf(AttackPair(
                Card(Rank.NINE, Suit.HEARTS),
                Card(Rank.TEN, Suit.HEARTS),
                0
            )),
            phase = RoundPhase.ROUND_FINISHED,
            roundWasTaken = false
        )

        val after = GameEngine.finishRound(before)

        assertEquals(RoundPhase.ATTACK, after.phase)
        assertEquals(2, after.attackerIndex)
        assertEquals(0, after.defenderIndex)
        assertTrue(after.players[1].hand.isEmpty())
    }

    @Test fun takenRoundSkipsEmptyPlayersWhenSelectingNextAttacker() {
        val before = state().copy(
            players = state().players.mapIndexed { index, player ->
                when (index) {
                    0 -> player.copy(hand = listOf(Card(Rank.SIX, Suit.CLUBS)))
                    1 -> player.copy(hand = listOf(Card(Rank.SEVEN, Suit.CLUBS)))
                    else -> player.copy(hand = emptyList())
                }
            },
            drawPile = emptyList(),
            table = listOf(AttackPair(Card(Rank.NINE, Suit.HEARTS), null, 0)),
            currentPlayerIndex = 1,
            phase = RoundPhase.DEFENSE,
            roundWasTaken = true
        )

        val taken = GameEngine.take(before)
        val after = GameEngine.finishRound(taken)

        assertEquals(RoundPhase.ATTACK, after.phase)
        assertEquals(0, after.attackerIndex)
        assertEquals(1, after.defenderIndex)
        assertTrue(after.players[2].hand.isEmpty())
        assertTrue(Card(Rank.NINE, Suit.HEARTS) in after.players[1].hand)
    }

    @Test fun takenRoundCanResolveDirectlyIntoGameFinished() {
        val initial = GameFactory.create(
            GameConfig(playerCount = 2),
            listOf("p0", "p1"),
            Random(31),
            0,
            1
        )
        val fullDeck = initial.players.flatMap { it.hand } + initial.drawPile
        val before = initial.copy(
            players = initial.players.mapIndexed { index, player ->
                if (index == 0) player.copy(hand = emptyList())
                else player.copy(hand = listOf(fullDeck[1]))
            },
            drawPile = emptyList(),
            discardPile = fullDeck.drop(2),
            table = listOf(AttackPair(fullDeck[0], null, 0)),
            currentPlayerIndex = 1,
            phase = RoundPhase.DEFENSE
        )

        val taken = GameEngine.take(before)
        val finished = GameEngine.finishRound(taken)

        assertEquals(RoundPhase.GAME_FINISHED, finished.phase)
        assertFalse(finished.roundWasTaken)
        assertEquals(1, finished.loserIndex)
        assertEquals(emptyList(), finished.table)
        assertTrue(fullDeck[0] in finished.players[1].hand)
    }

    @Test fun gameDoesNotFinishWhileDrawPileCanStillRefillHands() {
        val before = state().copy(
            players = state().players.mapIndexed { i, p -> if (i == 0) p.copy(hand = emptyList()) else p },
            drawPile = listOf(Card(Rank.SIX, Suit.CLUBS)),
            table = emptyList(),
            phase = RoundPhase.ROUND_FINISHED
        )
        val after = GameEngine.finishRound(before)
        assertEquals(RoundPhase.ATTACK, after.phase)
        assertEquals(1, after.players[0].hand.size)
    }
}
