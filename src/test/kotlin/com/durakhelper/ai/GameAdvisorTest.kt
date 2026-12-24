package com.durakhelper.ai

import com.durakhelper.ai.model.*
import com.durakhelper.ai.rules.CardRules
import com.durakhelper.ai.rules.GameAdvisor
import com.durakhelper.ai.rules.GameStateValidator
import com.durakhelper.ai.rules.GameEngine
import com.durakhelper.ai.rules.MoveType
import com.durakhelper.ai.rules.MoveAdvisor
import com.durakhelper.ai.rules.OpponentKnowledgeAnalysis
import com.durakhelper.ai.rules.LegalMove
import com.durakhelper.ai.rules.LegalMoveGenerator
import com.durakhelper.ai.rules.MoveRecommendation
import com.durakhelper.ai.rules.RiskBand
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GameAdvisorTest {
    private fun newGame(seed: Int = 44, players: Int = 2) = GameFactory.create(
        GameConfig(playerCount = players),
        (0 until players).map { "p$it" },
        Random(seed)
    )

    @Test
    fun advisorAcceptsFilteredKnowledgeContainingCurrentPlayersRecordedCards() {
        val state = newGame(seed = 918, players = 3)
        val currentPlayer = state.currentPlayerIndex
        val otherPlayer = state.players.indices.first { it != currentPlayer }
        val recordedKnowledge = mapOf(
            currentPlayer to state.players[currentPlayer].hand.take(2),
            otherPlayer to state.players[otherPlayer].hand.take(2)
        )

        val safeKnowledge = OpponentKnowledgeAnalysis.forAdvisor(
            currentPlayer,
            recordedKnowledge
        )
        val recommendations = GameAdvisor.recommend(state, safeKnowledge)

        assertTrue(recommendations.isNotEmpty())
        assertEquals(
            recordedKnowledge.getValue(otherPlayer),
            safeKnowledge.getValue(otherPlayer)
        )
        assertTrue(currentPlayer !in safeKnowledge)
    }

    @Test
    fun recommendationsWorkForEverySupportedPlayerCount() {
        for (playerCount in GameConfig.MIN_PLAYERS..GameConfig.MAX_PLAYERS) {
            val state = newGame(seed = 700 + playerCount, players = playerCount)
            val recommendations = GameAdvisor.recommend(state)
            val legalMoves = com.durakhelper.ai.rules.LegalMoveGenerator
                .forCurrentPlayer(state)

            assertTrue(recommendations.isNotEmpty(), "No recommendations for $playerCount players")
            assertEquals(legalMoves.toSet(), recommendations.map { it.move }.toSet())
            assertTrue(recommendations.all { it.estimatedRisk in 0.0..1.0 })
            assertTrue(recommendations.all { it.followUpPotential in 0.0..1.0 })
        }
    }

    @Test
    fun recommendationsWorkWithOptional52CardDeck() {
        val config = GameConfig(playerCount = 2, deckSize = DeckSize.CARDS_52)
        val state = GameFactory.create(
            config = config,
            playerIds = listOf("p0", "p1"),
            random = Random(752)
        )

        val recommendations = GameAdvisor.recommend(state)
        val legalMoves = com.durakhelper.ai.rules.LegalMoveGenerator
            .forCurrentPlayer(state)

        assertTrue(recommendations.isNotEmpty())
        assertEquals(DeckSize.CARDS_52, state.config.deckSize)
        assertEquals(legalMoves.toSet(), recommendations.map { it.move }.toSet())
        assertTrue(recommendations.all { it.estimatedRisk in 0.0..1.0 })
    }

    @Test
    fun attackRecommendationsContainOnlyLegalMoves() {
        val state = newGame()
        val recommendations = GameAdvisor.recommend(state)
        val legal = state.players[state.attackerIndex].hand.toSet()

        assertTrue(recommendations.isNotEmpty())
        assertTrue(recommendations.all { it.move.type == MoveType.ATTACK })
        assertTrue(recommendations.all { it.move.card in legal })
        assertTrue(recommendations.all { it.estimatedRisk in 0.0..1.0 })
    }

    @Test
    fun knownOpponentBeaterMakesAttackRiskCertain() {
        val scenario = (0..500).firstNotNullOfOrNull { seed ->
            val state = newGame(seed)
            val attack = state.players[state.attackerIndex].hand.firstNotNullOfOrNull { card ->
                state.players[state.defenderIndex].hand.firstOrNull {
                    com.durakhelper.ai.rules.CardRules.canBeat(it, card, requireNotNull(state.trumpSuit))
                }?.let { card to it }
            } ?: return@firstNotNullOfOrNull null
            Triple(state, attack.first, attack.second)
        } ?: error("Could not find a card pair for the test")

        val (state, attack, knownBeater) = scenario
        val recommendations = GameAdvisor.recommend(
            state,
            knownOpponentHands = mapOf(state.defenderIndex to listOf(knownBeater))
        )
        val matching = recommendations.first { it.move.card == attack }
        assertEquals(1.0, matching.estimatedRisk)
    }

    @Test
    fun defensePreservesCardsNeededForOtherUncoveredAttacks() {
        val scenario = (0..10000).firstNotNullOfOrNull { seed ->
            val initial = newGame(seed)
            val attack = initial.players[initial.attackerIndex].hand.first()
            val opened = GameEngine.attack(initial, attack)
            val legalDefenses = opened.players[opened.defenderIndex].hand.filter {
                CardRules.canBeat(it, attack, requireNotNull(opened.trumpSuit))
            }
            legalDefenses.firstNotNullOfOrNull { neededCard ->
                legalDefenses.firstNotNullOfOrNull { alternative ->
                    if (alternative == neededCard) return@firstNotNullOfOrNull null
                    val secondAttack = opened.drawPile.firstOrNull {
                        CardRules.canBeat(neededCard, it, requireNotNull(opened.trumpSuit)) &&
                            !CardRules.canBeat(alternative, it, requireNotNull(opened.trumpSuit))
                    }
                    secondAttack?.let {
                        Triple(opened, neededCard, alternative) to it
                    }
                }
            }
        } ?: error("Could not find a hand with distinct coverage for two attacks")

        val (defenseScenario, secondAttack) = scenario
        val (opened, neededCard, alternative) = defenseScenario
        val state = opened.copy(
            table = opened.table + AttackPair(
                attackCard = secondAttack,
                attackerIndex = opened.attackerIndex
            ),
            drawPile = opened.drawPile - secondAttack
        )

        val recommendations = GameAdvisor.recommend(state)
        val neededCardCost = recommendations.first {
            it.move.type == MoveType.DEFEND && it.move.card == neededCard
        }.resourceCost
        val alternativeCost = recommendations.first {
            it.move.type == MoveType.DEFEND && it.move.card == alternative
        }.resourceCost

        assertTrue(
            neededCardCost > alternativeCost,
            "The advisor should preserve the only card that can cover the second attack"
        )
        val alternativePosition = recommendations.indexOfFirst {
            it.move.type == MoveType.DEFEND && it.move.card == alternative
        }
        val neededCardPosition = recommendations.indexOfFirst {
            it.move.type == MoveType.DEFEND && it.move.card == neededCard
        }
        assertTrue(
            alternativePosition < neededCardPosition,
            "The advisor should rank the defense that preserves coverage ahead of the costly defense"
        )
    }

    @Test
    fun defenseRecommendationsPreferLowCostLegalCardsAndIncludeTake() {
        val initial = newGame()
        val attack = initial.players[initial.attackerIndex].hand.first()
        val opened = GameEngine.attack(initial, attack)
        val recommendations = GameAdvisor.recommend(opened)

        assertTrue(recommendations.isNotEmpty())
        assertTrue(recommendations.any { it.move.type == MoveType.TAKE })
        assertTrue(recommendations.filter { it.move.type == MoveType.DEFEND }
            .all { it.move.card in opened.players[opened.defenderIndex].hand })
        assertTrue(recommendations.zipWithNext().all { (a, b) ->
            a.resourceCost <= b.resourceCost ||
                a.move.type == MoveType.TAKE ||
                b.move.type == MoveType.TAKE
        })
    }

    @Test
    fun defenseRecommendationEvaluatesRemainingHandForNextAttack() {
        val initial = newGame(seed = 117, players = 3)
        val attack = initial.players[initial.attackerIndex].hand.first()
        val opened = GameEngine.attack(initial, attack)
        val defenseCard = opened.players[opened.defenderIndex].hand.firstOrNull {
            com.durakhelper.ai.rules.CardRules.canBeat(it, attack, requireNotNull(opened.trumpSuit))
        } ?: return
        val recommendations = GameAdvisor.recommend(opened)
        val recommendation = recommendations.first {
            it.move.type == MoveType.DEFEND && it.move.card == defenseCard
        }
        val remaining = opened.players[opened.defenderIndex].hand - defenseCard
        assertTrue(recommendation.followUpPotential in 0.0..1.0)
        if (remaining.isEmpty()) {
            assertEquals(0.0, recommendation.followUpPotential)
        } else {
            assertTrue(recommendation.followUpPotential >= 0.0)
        }
    }

    @Test
    fun throwInRecommendationsPlacePassAfterCardOptions() {
        val initial = newGame(players = 3)
        val attack = initial.players[initial.attackerIndex].hand.first()
        val opened = GameEngine.attack(initial, attack)
        val defender = opened.defenderIndex
        val defense = opened.players[defender].hand.firstOrNull {
            com.durakhelper.ai.rules.CardRules.canBeat(it, attack, requireNotNull(opened.trumpSuit))
        } ?: return
        val defended = GameEngine.defend(opened, defense)
        val recommendations = GameAdvisor.recommend(defended)

        assertTrue(recommendations.isNotEmpty())
        assertEquals(MoveType.PASS, recommendations.last().move.type)
        assertTrue(recommendations.dropLast(1).all {
            it.move.type == MoveType.THROW_IN
        })
    }

    @Test
    fun decisionNotesExplainRiskAndResourceTradeoffs() {
        fun recommendation(
            type: MoveType,
            risk: Double = 0.0,
            cost: Int = 0,
            followUp: Double = 0.0
        ) = MoveRecommendation(
            move = LegalMove(type, card = null),
            estimatedRisk = risk,
            resourceCost = cost,
            explanation = "test",
            followUpPotential = followUp
        )

        assertTrue(recommendation(MoveType.ATTACK, risk = 0.8).decisionNote.contains("Высокий риск"))
        assertTrue(
            recommendation(MoveType.ATTACK, risk = 0.1, followUp = 0.8)
                .decisionNote.contains("Хороший темп")
        )
        assertTrue(recommendation(MoveType.DEFEND, cost = 50).decisionNote.contains("Дорогая защита"))
        assertTrue(recommendation(MoveType.TAKE).decisionNote.contains("Забираешь все карты"))
        assertTrue(recommendation(MoveType.PASS).decisionNote.contains("Пас сохраняет карты"))
    }

    @Test
    fun riskBandUsesClearBoundariesForEstimatedResponseRisk() {
        fun recommendation(risk: Double) = MoveRecommendation(
            move = LegalMove(MoveType.ATTACK, card = null),
            estimatedRisk = risk,
            resourceCost = 0,
            explanation = "test"
        )

        assertEquals(RiskBand.LOW, recommendation(0.0).riskBand)
        assertEquals(RiskBand.LOW, recommendation(0.249).riskBand)
        assertEquals(RiskBand.MEDIUM, recommendation(0.25).riskBand)
        assertEquals(RiskBand.MEDIUM, recommendation(0.499).riskBand)
        assertEquals(RiskBand.HIGH, recommendation(0.5).riskBand)
        assertEquals(RiskBand.HIGH, recommendation(1.0).riskBand)
    }

    @Test
    fun attackRiskUsesDefenderHandRatherThanEveryOpponentsHand() {
        val state = newGame(players = 3)
        val attack = state.players[state.attackerIndex].hand.first()
        val knownThirdPlayerCards = state.players.indices
            .filter { it != state.attackerIndex && it != state.defenderIndex }
            .flatMap { state.players[it].hand }
        val recommendations = GameAdvisor.recommend(
            state,
            knownOpponentHands = mapOf(
                state.players.indices.first { it != state.attackerIndex && it != state.defenderIndex } to
                    knownThirdPlayerCards
            )
        )

        val knownCards = buildSet {
            addAll(state.players[state.attackerIndex].hand)
            addAll(state.discardPile)
            addAll(knownThirdPlayerCards)
        }
        val expected = MoveAdvisor.recommendAttacksMultiplayer(
            hand = listOf(attack),
            deckSize = state.config.deckSize,
            knownCards = knownCards,
            knownOpponentCards = emptyList(),
            opponentHandCounts = listOf(state.players[state.defenderIndex].hand.size),
            trumpSuit = requireNotNull(state.trumpSuit)
        ).single().chanceOpponentCanBeat

        assertEquals(expected, recommendations.first { it.move.card == attack }.estimatedRisk)
    }

    @Test
    fun trumpIsMoreExpensiveToSpendWhileDrawPileIsActive() {
        val scenario = (0..500).firstNotNullOfOrNull { seed ->
            val initial = newGame(seed)
            val attack = initial.players[initial.attackerIndex].hand.first()
            val opened = GameEngine.attack(initial, attack)
            val trumpDefense = opened.players[opened.defenderIndex].hand.firstOrNull {
                it.suit == opened.trumpSuit &&
                    com.durakhelper.ai.rules.CardRules.canBeat(it, attack, requireNotNull(opened.trumpSuit))
            }
            trumpDefense?.let { Triple(opened, attack, it) }
        } ?: error("Could not find a trump defense scenario")

        val (opened, _, trumpCard) = scenario
        val activePileCost = GameAdvisor.recommend(opened)
            .first { it.move.type == MoveType.DEFEND && it.move.card == trumpCard }
            .resourceCost

        val emptyPileState = opened.copy(
            drawPile = emptyList(),
            discardPile = opened.discardPile + opened.drawPile
        )
        val emptyPileCost = GameAdvisor.recommend(emptyPileState)
            .first { it.move.type == MoveType.DEFEND && it.move.card == trumpCard }
            .resourceCost

        assertEquals(8, activePileCost - emptyPileCost)
    }

    @Test
    fun spendingOneCardFromRankPairCostsMoreBecauseItRemovesFutureThrowInOption() {
        val scenario = (0..500).firstNotNullOfOrNull { seed ->
            val state = newGame(seed)
            val hand = state.players[state.attackerIndex].hand
            hand.firstNotNullOfOrNull { card ->
                hand.firstOrNull { it.rank == card.rank && it != card }
                    ?.let { card to it }
            }?.let { Triple(state, it.first, it.second) }
        } ?: error("Could not find a rank pair in generated hand")

        val (state, card, companion) = scenario
        val pairedCost = GameAdvisor.recommend(state)
            .first { it.move.card == card }
            .resourceCost

        val attacker = state.attackerIndex
        val players = state.players.toMutableList()
        players[attacker] = players[attacker].copy(hand = players[attacker].hand - companion)
        val withoutPairState = state.copy(players = players)
        val singleCost = GameAdvisor.recommend(withoutPairState)
            .first { it.move.card == card }
            .resourceCost

        assertEquals(4, pairedCost - singleCost)
    }


    @Test
    fun attackLookaheadUsesCheapestKnownDefenderResponse() {
        val scenario = (0..500).firstNotNullOfOrNull { seed ->
            val state = newGame(seed)
            val defenderHand = state.players[state.defenderIndex].hand
            state.players[state.attackerIndex].hand.firstNotNullOfOrNull { attack ->
                val beaters = defenderHand.filter {
                    com.durakhelper.ai.rules.CardRules.canBeat(
                        it, attack, requireNotNull(state.trumpSuit)
                    )
                }
                if (beaters.isEmpty()) null else Triple(state, attack, beaters)
            }
        } ?: error("Could not find an attack with a known defense")

        val (state, attack, knownDefendersHand) = scenario
        val expectedCheapestCost = knownDefendersHand
            .filter {
                com.durakhelper.ai.rules.CardRules.canBeat(
                    it, attack, requireNotNull(state.trumpSuit)
                )
            }
            .minOf { card ->
                card.rank.strength + if (card.suit == state.trumpSuit) 20 else 0
            }.toDouble()

        val recommendations = GameAdvisor.recommend(
            state,
            knownOpponentHands = mapOf(state.defenderIndex to knownDefendersHand)
        )
        val recommendation = recommendations.first { it.move.card == attack }

        assertEquals(expectedCheapestCost, recommendation.expectedResponseCost)
    }

    @Test
    fun attackLookaheadUsesCheapestKnownResponseWhenDefenderHandIsFullyKnown() {
        val scenario = (0..1000).firstNotNullOfOrNull { seed ->
            val state = newGame(seed)
            val defenderHand = state.players[state.defenderIndex].hand
            state.players[state.attackerIndex].hand.firstNotNullOfOrNull { attack ->
                val responses = defenderHand.filter {
                    CardRules.canBeat(it, attack, requireNotNull(state.trumpSuit))
                }
                if (responses.isEmpty()) null else Triple(state, attack, responses)
            }
        } ?: error("Could not find an attack with a legal known defense")

        val (state, attack, responses) = scenario
        val recommendations = GameAdvisor.recommend(
            state,
            knownOpponentHands = mapOf(state.defenderIndex to state.players[state.defenderIndex].hand)
        )
        val expectedMinimum = responses.minOf { card ->
            card.rank.strength + if (card.suit == state.trumpSuit) {
                if (state.drawPile.isNotEmpty()) 20 else 12
            } else {
                0
            }
        }.toDouble()
        val actual = recommendations.first { it.move.card == attack }.expectedResponseCost

        assertEquals(expectedMinimum, actual, 0.0)
    }

    @Test
    fun attackRecommendationMeasuresBestSafeFollowUpFromRemainingHand() {
        val state = newGame(seed = 91)
        val attack = state.players[state.attackerIndex].hand.first()
        val remaining = state.players[state.attackerIndex].hand - attack
        val knownCards = buildSet {
            addAll(state.players[state.attackerIndex].hand)
            addAll(state.discardPile)
            addAll(state.table.flatMap { listOfNotNull(it.attackCard, it.defenseCard) })
        }
        val expected = if (remaining.isEmpty()) {
            0.0
        } else {
            MoveAdvisor.recommendAttacksMultiplayer(
                hand = remaining,
                deckSize = state.config.deckSize,
                knownCards = knownCards,
                knownOpponentCards = emptyList(),
                opponentHandCounts = listOf(state.players[state.defenderIndex].hand.size),
                trumpSuit = requireNotNull(state.trumpSuit)
            ).maxOf { 1.0 - it.chanceOpponentCanBeat }
        }

        val recommendation = GameAdvisor.recommend(state).first { it.move.card == attack }
        assertEquals(expected, recommendation.followUpPotential)
        assertTrue(recommendation.followUpPotential in 0.0..1.0)
    }

    @Test
    fun recommendationsDoNotDependOnWhichCardsAreHiddenInOpponentHand() {
        val state = newGame()
        val defender = state.defenderIndex
        val hiddenCard = state.players[defender].hand.first()
        val replacement = state.drawPile.first()

        val players = state.players.toMutableList()
        players[defender] = players[defender].copy(
            hand = players[defender].hand - hiddenCard + replacement
        )
        val swappedState = state.copy(
            players = players,
            drawPile = listOf(hiddenCard) + state.drawPile.drop(1)
        )

        assertEquals(
            GameAdvisor.recommend(state),
            GameAdvisor.recommend(swappedState)
        )
    }

    @Test
    fun rejectsOurOwnCardListedAsKnownOpponentCard() {
        val state = newGame()
        val ownCard = state.players[state.currentPlayerIndex].hand.first()

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(state.defenderIndex to listOf(ownCard))
            )
        }
    }

    @Test
    fun rejectsKnownOpponentCardThatIsNotInThatPlayersHand() {
        val state = newGame(seed = 408)
        val defender = state.defenderIndex
        val foreignCard = state.players[state.attackerIndex].hand.first()

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(defender to listOf(foreignCard))
            )
        }
    }

    @Test
    fun rejectsVisibleTableCardListedAsKnownOpponentCard() {
        val initial = newGame()
        val attack = initial.players[initial.attackerIndex].hand.first()
        val state = GameEngine.attack(initial, attack)

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(state.attackerIndex to listOf(attack))
            )
        }
    }

    @Test
    fun rejectsKnownCardsAssignedToCurrentPlayer() {
        val state = newGame()
        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(state.currentPlayerIndex to emptyList())
            )
        }
    }

    @Test
    fun rejectsSameKnownCardAssignedToTwoDifferentOpponents() {
        val state = newGame(players = 3)
        val opponentIndices = state.players.indices
            .filter { it != state.currentPlayerIndex }
        val card = state.players[opponentIndices.first()].hand.first()

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(
                    opponentIndices[0] to listOf(card),
                    opponentIndices[1] to listOf(card)
                )
            )
        }
    }

    @Test
    fun rejectsMoreKnownCardsThanOpponentHandCanContain() {
        val state = newGame()
        val tooManyCards = DeckFactory.create(state.config.deckSize, shuffle = false)
            .filterNot { it in state.players[state.currentPlayerIndex].hand }
            .take(state.players[state.defenderIndex].hand.size + 1)

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(state.defenderIndex to tooManyCards)
            )
        }
    }

    @Test
    fun transferRecommendationEvaluatesTheNewDefendersHand() {
        val scenario = (0..1000).firstNotNullOfOrNull { seed ->
            val initial = newGame(seed, players = 3)
            val attack = initial.players[initial.attackerIndex].hand.first()
            val opened = GameEngine.attack(initial, attack)
            val transferCard = opened.players[opened.defenderIndex].hand.firstOrNull {
                it.rank == attack.rank
            }
            transferCard?.let { Triple(opened, attack, it) }
        } ?: error("Could not find a legal transfer scenario")

        val (opened, _, transferCard) = scenario
        val target = opened.nextPlayer(opened.defenderIndex)
        val knownTargetHand = opened.players[target].hand
        val recommendations = GameAdvisor.recommend(
            opened,
            knownOpponentHands = mapOf(target to knownTargetHand)
        )
        val transfer = recommendations.first {
            it.move.type == MoveType.TRANSFER && it.move.card == transferCard
        }
        val knownCards = buildSet {
            addAll(opened.players[opened.currentPlayerIndex].hand)
            addAll(opened.discardPile)
            addAll(opened.table.flatMap { listOfNotNull(it.attackCard, it.defenseCard) })
            addAll(knownTargetHand)
        }
        val expectedRisk = MoveAdvisor.recommendAttacksMultiplayer(
            hand = listOf(transferCard),
            deckSize = opened.config.deckSize,
            knownCards = knownCards,
            knownOpponentCards = knownTargetHand,
            opponentHandCounts = listOf(knownTargetHand.size),
            trumpSuit = requireNotNull(opened.trumpSuit)
        ).single().chanceOpponentCanBeat

        assertEquals(expectedRisk, transfer.estimatedRisk)
        assertEquals(
            expectedRisk,
            if (knownTargetHand.any {
                CardRules.canBeat(it, transferCard, requireNotNull(opened.trumpSuit))
            }) 1.0 else 0.0
        )

        // With the new defender's full hand known, use their cheapest legal answer.
        val expectedResponseCost = knownTargetHand
            .filter { CardRules.canBeat(it, transferCard, requireNotNull(opened.trumpSuit)) }
            .minOfOrNull { card ->
                card.rank.strength + if (card.suit == opened.trumpSuit) {
                    if (opened.drawPile.isNotEmpty()) 20 else 12
                } else {
                    0
                }
            }?.toDouble() ?: 0.0
        assertEquals(expectedResponseCost, transfer.expectedResponseCost)
    }


    @Test
    fun rejectsKnownOpponentCardOutsideSelectedDeck() {
        val state = newGame()
        val cardOutside24CardDeck = Card(Rank.TWO, Suit.SPADES)

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                state,
                knownOpponentHands = mapOf(state.defenderIndex to listOf(cardOutside24CardDeck))
            )
        }
    }

    @Test
    fun rejectsDiscardPileCardListedAsKnownOpponentCard() {
        val initial = newGame()
        val attack = initial.players[initial.attackerIndex].hand.first()
        val opened = GameEngine.attack(initial, attack)
        val defended = opened.players[opened.defenderIndex].hand.firstOrNull {
            com.durakhelper.ai.rules.CardRules.canBeat(it, attack, requireNotNull(opened.trumpSuit))
        } ?: error("Could not find a legal defense")
        val defendedState = GameEngine.defend(opened, defended)
        val finished = GameEngine.finishRound(GameEngine.passThrowIn(defendedState))
        val discardedCard = finished.discardPile.first()

        assertFailsWith<IllegalArgumentException> {
            GameAdvisor.recommend(
                finished,
                knownOpponentHands = mapOf(finished.defenderIndex to listOf(discardedCard))
            )
        }
    }

    @Test
    fun defenseLookaheadSkipsPlayersWhoHaveEmptiedTheirHands() {
        val initial = newGame(seed = 913, players = 3)
        val attack = initial.players[initial.attackerIndex].hand.first()
        val opened = GameEngine.attack(initial, attack)
        val skippedIndex = opened.nextPlayer(opened.defenderIndex)
        val skippedCards = opened.players[skippedIndex].hand
        val players = opened.players.toMutableList()
        players[skippedIndex] = players[skippedIndex].copy(hand = emptyList())
        val state = opened.copy(
            players = players,
            drawPile = opened.drawPile + skippedCards
        )
        val defender = state.defenderIndex
        val defenseCard = state.players[defender].hand.firstOrNull {
            com.durakhelper.ai.rules.CardRules.canBeat(
                it, attack, requireNotNull(state.trumpSuit)
            )
        } ?: return
        val nextActive = state.nextActivePlayer(state.nextPlayer(defender))
            ?: error("Expected another active player")
        assertEquals(state.attackerIndex, nextActive)

        val ownHand = state.players[defender].hand
        val knownCards = buildSet {
            addAll(ownHand)
            addAll(state.discardPile)
            addAll(state.table.flatMap { listOfNotNull(it.attackCard, it.defenseCard) })
        }
        val expected = MoveAdvisor.recommendAttacksMultiplayer(
            hand = ownHand - defenseCard,
            deckSize = state.config.deckSize,
            knownCards = knownCards,
            knownOpponentCards = emptyList(),
            opponentHandCounts = listOf(state.players[nextActive].hand.size),
            trumpSuit = requireNotNull(state.trumpSuit)
        ).maxOf { 1.0 - it.chanceOpponentCanBeat }

        val actual = GameAdvisor.recommend(state).first {
            it.move.type == MoveType.DEFEND && it.move.card == defenseCard
        }.followUpPotential
        assertEquals(expected, actual)
    }

    @Test
    fun defenseLookaheadReturnsZeroWhenNoOtherPlayerHasCards() {
        val initial = newGame(seed = 991, players = 3)
        val attack = initial.players[initial.attackerIndex].hand.first()
        val opened = GameEngine.attack(initial, attack)
        val defender = opened.defenderIndex
        val defenseCard = opened.players[defender].hand.firstOrNull {
            com.durakhelper.ai.rules.CardRules.canBeat(
                it, attack, requireNotNull(opened.trumpSuit)
            )
        } ?: return

        val remainingCards = opened.players.flatMap { it.hand } +
            opened.drawPile + opened.table.flatMap {
                listOfNotNull(it.attackCard, it.defenseCard)
            } + opened.discardPile
        val players = opened.players.mapIndexed { index, player ->
            if (index == defender) player
            else player.copy(hand = emptyList())
        }
        val state = opened.copy(
            players = players,
            drawPile = emptyList(),
            discardPile = opened.discardPile + remainingCards.filterNot {
                it in players[defender].hand || it in opened.table.flatMap {
                    listOfNotNull(it.attackCard, it.defenseCard)
                } || it in opened.discardPile
            }.filter { it != defenseCard }
        )
        val recommendation = GameAdvisor.recommend(state).first {
            it.move.type == MoveType.DEFEND && it.move.card == defenseCard
        }
        assertEquals(0.0, recommendation.followUpPotential)
    }

    @Test
    fun freshGameHasEveryDeckCardTrackedExactlyOnce() {
        val state = newGame(seed = 184)
        val report = GameStateValidator.cardTrackingReport(state)

        assertTrue(report.isValid)
        assertEquals(state.config.deckSize.cardCount, report.trackedCount)
        assertTrue(report.duplicateCards.isEmpty())
        assertTrue(report.missingCards.isEmpty())
    }

    @Test
    fun duplicateCardIsReportedAcrossTrackedZones() {
        val state = newGame(seed = 185)
        val duplicate = state.drawPile.first()
        val players = state.players.toMutableList()
        players[0] = players[0].copy(hand = players[0].hand + duplicate)
        val report = GameStateValidator.cardTrackingReport(state.copy(players = players))

        assertTrue(!report.isValid)
        assertTrue(duplicate in report.duplicateCards)
    }

    @Test
    fun missingCardIsReportedWhenRemovedFromAllZones() {
        val state = newGame(seed = 186)
        val missing = state.drawPile.first()
        val report = GameStateValidator.cardTrackingReport(
            state.copy(drawPile = state.drawPile - missing)
        )

        assertTrue(!report.isValid)
        assertTrue(missing in report.missingCards)
    }

    @Test
    fun trumpIndicatorIsNotCountedAsAnExtraCard() {
        val state = newGame(seed = 187)
        val report = GameStateValidator.cardTrackingReport(state)

        assertEquals(state.config.deckSize.cardCount, report.trackedCount)
        assertTrue(state.trumpCard != null)
        assertTrue(report.isValid)
    }

    @Test
    fun advisorKnowledgeExcludesCurrentPlayersHandAndPreservesOtherPlayers() {
        val state = newGame(players = 3)
        val currentPlayer = state.currentPlayerIndex
        val opponentIndices = state.players.indices.filter { it != currentPlayer }
        val knownHands = mapOf(
            currentPlayer to state.players[currentPlayer].hand.take(2),
            opponentIndices[0] to state.players[opponentIndices[0]].hand.take(1),
            opponentIndices[1] to state.players[opponentIndices[1]].hand.take(2)
        )

        val filtered = OpponentKnowledgeAnalysis.forAdvisor(currentPlayer, knownHands)

        assertTrue(currentPlayer !in filtered)
        assertEquals(knownHands.filterKeys { it != currentPlayer }, filtered)
    }

    @Test
    fun advisorKnowledgeIsUnchangedWhenCurrentPlayerHasNoRecordedCards() {
        val state = newGame(players = 4)
        val currentPlayer = state.currentPlayerIndex
        val opponentHands = state.players.indices
            .filter { it != currentPlayer }
            .associateWith { index -> state.players[index].hand.take(1) }

        assertEquals(
            opponentHands,
            OpponentKnowledgeAnalysis.forAdvisor(currentPlayer, opponentHands)
        )
    }

    @Test
    fun advisorKnowledgeFilteringWorksForEverySeatInTwoToSixPlayerGames() {
        for (playerCount in 2..6) {
            val state = newGame(seed = 1200 + playerCount, players = playerCount)
            for (currentPlayer in state.players.indices) {
                val recordedHands = state.players.indices.associateWith { index ->
                    state.players[index].hand.take(1)
                }
                val filtered = OpponentKnowledgeAnalysis.forAdvisor(
                    currentPlayer,
                    recordedHands
                )

                assertTrue(currentPlayer !in filtered)
                assertEquals(
                    recordedHands.filterKeys { it != currentPlayer },
                    filtered
                )
            }
        }
    }

    @Test
    fun advisorReturnsLegalRecommendationsWhenEverySeatTakesAnAttackTurn() {
        val initial = newGame(seed = 1306, players = 6)
        for (attacker in initial.players.indices) {
            val defender = initial.nextPlayer(attacker)
            val turnState = initial.copy(
                attackerIndex = attacker,
                defenderIndex = defender,
                currentPlayerIndex = attacker,
                throwInCursorIndex = attacker,
                roundAttackLimit = initial.players[defender].hand.size
            )
            val knownHands = initial.players.indices
                .filter { it != attacker }
                .associateWith { index -> initial.players[index].hand.take(1) }

            val recommendations = GameAdvisor.recommend(turnState, knownHands)
            val legalMoves = LegalMoveGenerator.forCurrentPlayer(turnState)

            assertTrue(recommendations.isNotEmpty(), "No recommendations for attacker $attacker")
            assertTrue(
                legalMoves.toSet() == recommendations.map { it.move }.toSet(),
                "Advisor returned an incomplete or illegal move set for attacker $attacker"
            )
        }
    }


    @Test
    fun advisorReturnsLegalDefenseRecommendationsWhenEverySeatDefends() {
        val initial = newGame(seed = 1406, players = 6)
        for (attacker in initial.players.indices) {
            val defender = initial.nextPlayer(attacker)
            val attackState = initial.copy(
                attackerIndex = attacker,
                defenderIndex = defender,
                currentPlayerIndex = attacker
            )
            val attackCard = attackState.players[attacker].hand.first()
            val defenseState = GameEngine.attack(attackState, attackCard)
            val knownHands = defenseState.players.indices
                .filter { it != defender }
                .associateWith { index -> defenseState.players[index].hand.take(1) }

            val recommendations = GameAdvisor.recommend(defenseState, knownHands)
            val legalMoves = LegalMoveGenerator.forCurrentPlayer(defenseState)

            assertTrue(recommendations.isNotEmpty(), "No defense recommendations for defender $defender")
            assertTrue(
                legalMoves.toSet() == recommendations.map { it.move }.toSet(),
                "Advisor returned an incomplete or illegal defense move set for defender $defender"
            )
        }
    }


    @Test
    fun advisorReturnsLegalThrowInRecommendationsFromEveryEligibleSeat() {
        val scenario = (0..1000).firstNotNullOfOrNull { seed ->
            val initial = newGame(seed, players = 6)
            val attack = initial.players[initial.attackerIndex].hand.first()
            val opened = GameEngine.attack(initial, attack)
            val defenseCard = opened.players[opened.defenderIndex].hand.firstOrNull {
                CardRules.canBeat(it, attack, requireNotNull(opened.trumpSuit))
            } ?: return@firstNotNullOfOrNull null
            GameEngine.defend(opened, defenseCard)
        } ?: error("Could not find a six-player defense scenario")

        val defendedState = scenario
        val defender = defendedState.defenderIndex
        for (thrower in defendedState.players.indices.filter { it != defender }) {
            val turnState = defendedState.copy(
                currentPlayerIndex = thrower,
                throwInCursorIndex = thrower,
                passedThrowInPlayers = emptySet(),
                phase = RoundPhase.THROW_IN
            )
            val knownHands = turnState.players.indices
                .filter { it != thrower }
                .associateWith { index -> turnState.players[index].hand.take(1) }

            val recommendations = GameAdvisor.recommend(turnState, knownHands)
            val legalMoves = LegalMoveGenerator.forCurrentPlayer(turnState)

            assertTrue(recommendations.isNotEmpty(), "No throw-in recommendations for player $thrower")
            assertTrue(
                legalMoves.toSet() == recommendations.map { it.move }.toSet(),
                "Advisor returned an incomplete or illegal throw-in move set for player $thrower"
            )
            assertEquals(MoveType.PASS, recommendations.last().move.type)
        }
    }


    @Test
    fun advisorReturnsLegalTransferRecommendationsFromEveryDefenderSeat() {
        val config = GameConfig(playerCount = 6, mode = GameMode.PEREVODNOY)
        for (defender in 0 until config.playerCount) {
            val attacker = (defender + config.playerCount - 1) % config.playerCount
            val scenario = (0..1000).firstNotNullOfOrNull { seed ->
                val initial = GameFactory.create(
                    config,
                    (0 until config.playerCount).map { "p$it" },
                    Random(seed)
                )
                val attackCard = initial.players[attacker].hand.firstOrNull { card ->
                    initial.players[defender].hand.any { it.rank == card.rank }
                } ?: return@firstNotNullOfOrNull null
                val attackState = initial.copy(
                    attackerIndex = attacker,
                    defenderIndex = defender,
                    currentPlayerIndex = attacker
                )
                GameEngine.attack(attackState, attackCard)
            } ?: error("Could not find a transfer scenario for defender $defender")

            val state = scenario
            val knownHands = state.players.indices
                .filter { it != defender }
                .associateWith { index -> state.players[index].hand.take(1) }
            val recommendations = GameAdvisor.recommend(state, knownHands)
            val legalMoves = LegalMoveGenerator.forCurrentPlayer(state)

            assertTrue(recommendations.isNotEmpty(), "No transfer recommendations for defender $defender")
            assertTrue(
                legalMoves.toSet() == recommendations.map { it.move }.toSet(),
                "Advisor returned an incomplete or illegal transfer move set for defender $defender"
            )
            assertTrue(
                recommendations.any { it.move.type == MoveType.TRANSFER },
                "No transfer option was recommended for defender $defender"
            )
        }
    }

    @Test
    fun transferRecommendationsSkipEliminatedPlayersWhenSelectingNextDefender() {
        val scenario = (0..2000).firstNotNullOfOrNull { seed ->
            val initial = newGame(seed, players = 4)
            val attacker = initial.attackerIndex
            val defender = initial.nextPlayer(attacker)
            val attack = initial.players[attacker].hand.first()
            val opened = GameEngine.attack(initial, attack)
            val transferCard = opened.players[defender].hand.firstOrNull {
                it.rank == attack.rank
            } ?: return@firstNotNullOfOrNull null
            Triple(opened, defender, transferCard)
        } ?: error("Could not find a transfer scenario")

        val (opened, defender, transferCard) = scenario
        val eliminatedSeat = opened.nextPlayer(defender)
        val nextActiveSeat = opened.nextActivePlayer(opened.nextPlayer(eliminatedSeat))
            ?: error("Expected another active player")

        val players = opened.players.toMutableList()
        players[eliminatedSeat] = players[eliminatedSeat].copy(hand = emptyList())
        val state = opened.copy(players = players, currentPlayerIndex = defender)

        val legalMoves = LegalMoveGenerator.forCurrentPlayer(state)
        val recommendations = GameAdvisor.recommend(state)

        assertTrue(
            legalMoves.any {
                it.type == MoveType.TRANSFER &&
                    it.card == transferCard &&
                    it.targetPlayerIndex == nextActiveSeat
            },
            "Transfer should target the next player who still has cards"
        )
        assertTrue(
            legalMoves.filter { it.type == MoveType.TRANSFER }
                .all { it.targetPlayerIndex == nextActiveSeat },
            "An eliminated player must never become the transfer target"
        )
        assertEquals(legalMoves.toSet(), recommendations.map { it.move }.toSet())
    }
}
