package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.GameState

/**
 * State-aware move ranking. Hidden opponent cards are never read from their hands:
 * callers may provide only cards that have actually been revealed or tracked.
 */
enum class RiskBand(val label: String) {
    LOW("низкий"),
    MEDIUM("средний"),
    HIGH("высокий")
}

data class MoveRecommendation(
    val move: LegalMove,
    /** Estimated chance that an opponent can beat an attack/throw-in card. */
    val estimatedRisk: Double,
    /** Heuristic cost of spending a card or taking the table. */
    val resourceCost: Int,
    val explanation: String,
    /** Expected cost of the defender's cheapest response, conditional on being able to defend. */
    val expectedResponseCost: Double = 0.0,
    /** Best estimated safety of a follow-up attack using the cards left in hand. */
    val followUpPotential: Double = 0.0
) {
    /** Human-readable band for the estimated response risk; thresholds are heuristic. */
    val riskBand: RiskBand
        get() = when {
            estimatedRisk < 0.25 -> RiskBand.LOW
            estimatedRisk < 0.50 -> RiskBand.MEDIUM
            else -> RiskBand.HIGH
        }

    /** A short explanation of the main strategic trade-off for this action. */
    val decisionNote: String
        get() = when (move.type) {
            MoveType.ATTACK, MoveType.THROW_IN, MoveType.TRANSFER -> when {
                estimatedRisk >= 0.65 ->
                    "Высокий риск ответа: ход стоит выбирать только при необходимости."
                estimatedRisk < 0.25 && followUpPotential >= 0.60 ->
                    "Хороший темп: низкий риск и сильный потенциал следующей атаки."
                estimatedRisk < 0.25 ->
                    "Низкий риск ответа: сопернику будет трудно побить эту карту."
                followUpPotential >= 0.65 ->
                    "После хода остаются хорошие возможности для следующей атаки."
                else ->
                    "Сравни риск ответа с ценностью карты, которую придётся потратить."
            }
            MoveType.DEFEND -> when {
                resourceCost >= 45 ->
                    "Дорогая защита: она заметно расходует полезные карты."
                followUpPotential >= 0.60 ->
                    "Защита сохраняет хороший потенциал для следующей атаки."
                else ->
                    "Оцени, выгоднее ли сохранить карту или забрать карты со стола."
            }
            MoveType.TAKE -> "Забираешь все карты со стола; сравни это с доступными вариантами защиты."
            MoveType.PASS -> "Пас сохраняет карты, но завершает твою возможность подкинуть сейчас."
        }
}

object GameAdvisor {
    fun recommend(
        state: GameState,
        knownOpponentHands: Map<Int, List<Card>> = emptyMap()
    ): List<MoveRecommendation> {
        val currentIndex = state.currentPlayerIndex
        val ownHand = state.players[currentIndex].hand
        require(knownOpponentHands.keys.all { it in state.players.indices && it != currentIndex }) {
            "Known opponent hands must belong to other players"
        }
        require(knownOpponentHands.values.flatten().size ==
            knownOpponentHands.values.flatten().toSet().size) {
            "A known opponent card cannot be listed more than once"
        }
        knownOpponentHands.forEach { (index, cards) ->
            require(cards.size <= state.players[index].hand.size) {
                "Known opponent cards exceed that player's hand size"
            }
            require(state.players[index].hand.containsAll(cards)) {
                "Known opponent cards must actually belong to that player's hand"
            }
        }

        val knownOpponentCards = knownOpponentHands.values.flatten()
        val visibleTableCards = state.table.flatMap {
            listOfNotNull(it.attackCard, it.defenseCard)
        }
        val deckCards = DeckFactory.create(state.config.deckSize, shuffle = false).toSet()
        require(knownOpponentCards.all { it in deckCards }) {
            "Known opponent cards must belong to the selected deck"
        }
        require(knownOpponentCards.none {
            it in ownHand || it in state.discardPile || it in visibleTableCards
        }) {
            "A known opponent card cannot also be in our hand, discard pile, or on the table"
        }
        // The face-down draw pile is unknown information, so it must remain in the probability pool.
        val knownCards = buildSet {
            addAll(ownHand)
            addAll(state.discardPile)
            addAll(visibleTableCards)
            addAll(knownOpponentCards)
        }
        val opponentHandCounts = state.players.indices
            .filter { it != currentIndex }
            .map { index ->
                state.players[index].hand.size - knownOpponentHands[index].orEmpty().size
            }

        val legalMoves = LegalMoveGenerator.forCurrentPlayer(state)
        if (legalMoves.isEmpty()) return emptyList()

        val attackMoves = legalMoves.filter {
            it.type == MoveType.ATTACK || it.type == MoveType.THROW_IN
        }
        // Only the defender can answer an attack card. Other players may add cards later,
        // but their hands do not make this particular attack easier to beat.
        val defenderKnownCards = knownOpponentHands[state.defenderIndex].orEmpty()
        val defenderHandSize = state.players[state.defenderIndex].hand.size
        val defenderUnknownCount = defenderHandSize - defenderKnownCards.size
        val unknownCards = DeckFactory.create(state.config.deckSize, shuffle = false)
            .filterNot { it in knownCards }
        val attackEstimates = if (attackMoves.isEmpty()) {
            emptyMap()
        } else {
            MoveAdvisor.recommendAttacksMultiplayer(
                hand = attackMoves.mapNotNull { it.card },
                deckSize = state.config.deckSize,
                knownCards = knownCards,
                knownOpponentCards = defenderKnownCards,
                opponentHandCounts = listOf(defenderHandSize),
                trumpSuit = requireNotNull(state.trumpSuit) { "Trump suit is not set" }
            ).associateBy { it.card }
        }

        val tableCards = visibleTableCards
        return legalMoves.map { move ->
            when (move.type) {
                MoveType.ATTACK, MoveType.THROW_IN -> {
                    val estimate = requireNotNull(attackEstimates[move.card])
                    MoveRecommendation(
                        move = move,
                        estimatedRisk = estimate.chanceOpponentCanBeat,
                        resourceCost = strategicCardCost(
                            requireNotNull(move.card), ownHand, state.trumpSuit, state.drawPile.size
                        ),
                        explanation = "Вероятность, что соперник сможет побить карту: " +
                            "${(estimate.chanceOpponentCanBeat * 100).toInt()}%",
                        expectedResponseCost = expectedCheapestResponseCost(
                            attack = requireNotNull(move.card),
                            knownDefenderCards = defenderKnownCards,
                            unknownCards = unknownCards,
                            unknownSlots = defenderUnknownCount,
                            trumpSuit = requireNotNull(state.trumpSuit),
                            drawPileSize = state.drawPile.size
                        ),
                        followUpPotential = estimateFollowUpPotential(
                            remainingHand = ownHand - requireNotNull(move.card),
                            deckSize = state.config.deckSize,
                            knownCards = knownCards,
                            knownOpponentCards = defenderKnownCards,
                            opponentHandCount = defenderHandSize,
                            trumpSuit = requireNotNull(state.trumpSuit)
                        )
                    )
                }

                MoveType.DEFEND -> {
                    val card = requireNotNull(move.card)
                    MoveRecommendation(
                        move = move,
                        estimatedRisk = 0.0,
                        resourceCost = strategicCardCost(
                            card, ownHand, state.trumpSuit, state.drawPile.size
                        ) + uncoveredDefensePenalty(state, card),
                        explanation = "Защита с учётом сохранения карт для остальных атак на столе",
                        followUpPotential = run {
                            // After a successful defense, the defender attacks next.
                            // Skip players who have already emptied their hands.
                            val nextDefender = state.nextActivePlayer(
                                state.nextPlayer(state.defenderIndex)
                            ) ?: return@run 0.0
                            // If only the current defender still has cards, there is no
                            // opponent for the hypothetical next attack.
                            if (nextDefender == currentIndex) return@run 0.0
                            val knownNextDefenderCards = knownOpponentHands[nextDefender].orEmpty()
                            val nextDefenderHandSize = state.players[nextDefender].hand.size
                            estimateFollowUpPotential(
                                remainingHand = ownHand - card,
                                deckSize = state.config.deckSize,
                                knownCards = knownCards,
                                knownOpponentCards = knownNextDefenderCards,
                                opponentHandCount = nextDefenderHandSize,
                                trumpSuit = requireNotNull(state.trumpSuit)
                            )
                        }
                    )
                }

                MoveType.TAKE -> MoveRecommendation(
                    move = move,
                    estimatedRisk = 0.0,
                    resourceCost = tableCards.size * 15,
                    explanation = "Взять все карты со стола"
                )

                MoveType.TRANSFER -> {
                    val card = requireNotNull(move.card)
                    val targetDefender = requireNotNull(move.targetPlayerIndex)
                    val targetKnownCards = knownOpponentHands[targetDefender].orEmpty()
                    val targetHandSize = state.players[targetDefender].hand.size
                    val targetUnknownCount = targetHandSize - targetKnownCards.size
                    val targetEstimate = MoveAdvisor.recommendAttacksMultiplayer(
                        hand = listOf(card),
                        deckSize = state.config.deckSize,
                        knownCards = knownCards,
                        knownOpponentCards = targetKnownCards,
                        opponentHandCounts = listOf(targetHandSize),
                        trumpSuit = requireNotNull(state.trumpSuit)
                    ).single()
                    MoveRecommendation(
                        move = move,
                        estimatedRisk = targetEstimate.chanceOpponentCanBeat,
                        resourceCost = strategicCardCost(card, ownHand, state.trumpSuit, state.drawPile.size) + 5,
                        explanation = "После перевода вероятность отбить карту: " +
                            "${(targetEstimate.chanceOpponentCanBeat * 100).toInt()}%",
                        expectedResponseCost = expectedCheapestResponseCost(
                            attack = card,
                            knownDefenderCards = targetKnownCards,
                            unknownCards = unknownCards,
                            unknownSlots = targetUnknownCount,
                            trumpSuit = requireNotNull(state.trumpSuit),
                            drawPileSize = state.drawPile.size
                        )
                    )
                }

                MoveType.PASS -> MoveRecommendation(
                    move = move,
                    estimatedRisk = 0.0,
                    resourceCost = 0,
                    explanation = "Пас: сохранить карты в руке"
                )
            }
        }.sortedWith(
            compareBy<MoveRecommendation> { if (it.move.type == MoveType.PASS) 1 else 0 }
                // Preserve valuable cards first; risk and follow-up value break close-cost ties.
                .thenBy { it.resourceCost }
                .thenBy { it.estimatedRisk }
                .thenByDescending { it.expectedResponseCost }
                .thenByDescending { it.followUpPotential }
                .thenBy { it.move.card?.suit?.ordinal ?: -1 }
        )
    }


    /**
     * Penalizes a defense that spends a card needed to cover another attack already
     * on the table. A maximum matching avoids counting one remaining card as a
     * solution for multiple attacks.
     */
    private fun uncoveredDefensePenalty(state: GameState, usedCard: Card): Int {
        val remainingAttacks = state.table
            .filter { it.defenseCard == null }
            .drop(1)
            .map { it.attackCard }
        if (remainingAttacks.isEmpty()) return 0

        val remainingHand = state.players[state.currentPlayerIndex].hand - usedCard
        val assignedAttackByCard = mutableMapOf<Int, Int>()

        fun assign(attackIndex: Int, visitedCards: MutableSet<Int>): Boolean {
            for (cardIndex in remainingHand.indices) {
                if (!CardRules.canBeat(
                        remainingHand[cardIndex],
                        remainingAttacks[attackIndex],
                        requireNotNull(state.trumpSuit)
                    )
                ) continue
                if (!visitedCards.add(cardIndex)) continue

                val previousAttack = assignedAttackByCard[cardIndex]
                if (previousAttack == null || assign(previousAttack, visitedCards)) {
                    assignedAttackByCard[cardIndex] = attackIndex
                    return true
                }
            }
            return false
        }

        val coveredCount = remainingAttacks.indices.count {
            assign(it, mutableSetOf())
        }
        return (remainingAttacks.size - coveredCount) * 40
    }

    /**
     * Estimates the strongest safe follow-up attack left in our hand.
     * This is a two-step heuristic: it evaluates the next attack opportunity,
     * while keeping all unseen cards probabilistic and never reading hidden hands.
     *
     * The estimate reuses the current defender's known/unknown card counts as a
     * baseline; it is not a full simulation of the next round or refill.
     */
    private fun estimateFollowUpPotential(
        remainingHand: List<Card>,
        deckSize: com.durakhelper.ai.model.DeckSize,
        knownCards: Set<Card>,
        knownOpponentCards: List<Card>,
        opponentHandCount: Int,
        trumpSuit: com.durakhelper.ai.model.Suit
    ): Double {
        if (remainingHand.isEmpty()) return 0.0
        val estimates = MoveAdvisor.recommendAttacksMultiplayer(
            hand = remainingHand,
            deckSize = deckSize,
            knownCards = knownCards,
            knownOpponentCards = knownOpponentCards,
            opponentHandCounts = listOf(opponentHandCount),
            trumpSuit = trumpSuit
        )
        return estimates.maxOfOrNull { 1.0 - it.chanceOpponentCanBeat } ?: 0.0
    }

    /**
     * Estimates the defender's cheapest possible answer without peeking at hidden hands.
     * Unknown cards are sampled without replacement from the unseen-card pool.
     */
    private fun expectedCheapestResponseCost(
        attack: Card,
        knownDefenderCards: List<Card>,
        unknownCards: List<Card>,
        unknownSlots: Int,
        trumpSuit: com.durakhelper.ai.model.Suit,
        drawPileSize: Int
    ): Double {
        val knownMinimum = knownDefenderCards
            .filter { CardRules.canBeat(it, attack, trumpSuit) }
            .minOfOrNull { responseCardCost(it, trumpSuit, drawPileSize) }
        val unknownBeaters = unknownCards
            .filter { CardRules.canBeat(it, attack, trumpSuit) }
        val responseCosts = (unknownBeaters.map {
            responseCardCost(it, trumpSuit, drawPileSize)
        } + listOfNotNull(knownMinimum)).distinct().sorted()
        if (responseCosts.isEmpty() || unknownSlots == 0) {
            return knownMinimum?.toDouble() ?: 0.0
        }

        val totalUnknown = unknownCards.size
        if (totalUnknown == 0) return knownMinimum?.toDouble() ?: 0.0

        fun probabilityOfNoCardWithCostAtMost(limit: Int): Double {
            val favorable = unknownCards.count {
                CardRules.canBeat(it, attack, trumpSuit) &&
                    responseCardCost(it, trumpSuit, drawPileSize) <= limit
            }
            val nonFavorable = totalUnknown - favorable
            if (unknownSlots > nonFavorable) return 0.0
            var probability = 1.0
            repeat(unknownSlots) { index ->
                probability *= (nonFavorable - index).toDouble() /
                    (totalUnknown - index).toDouble()
            }
            return probability
        }

        val outcomes = mutableMapOf<Int, Double>()
        val relevantCosts = responseCosts.filter { knownMinimum == null || it < knownMinimum }
        for (cost in relevantCosts) {
            if (knownMinimum != null && cost > knownMinimum) continue
            val lowerProbability = if (cost == Int.MIN_VALUE) 1.0
                else probabilityOfNoCardWithCostAtMost(cost - 1)
            val throughProbability = probabilityOfNoCardWithCostAtMost(cost)
            val exactProbability = (lowerProbability - throughProbability).coerceAtLeast(0.0)
            if (exactProbability > 0.0) outcomes[cost] = exactProbability
        }

        if (knownMinimum != null) {
            val probabilityNoCheaperUnknown =
                probabilityOfNoCardWithCostAtMost(knownMinimum - 1)
            outcomes[knownMinimum] = probabilityNoCheaperUnknown
        }

        val responseProbability = outcomes.values.sum()
        if (responseProbability <= 0.0) return 0.0
        return outcomes.entries.sumOf { (cost, probability) ->
            cost.toDouble() * probability
        } / responseProbability
    }

    private fun responseCardCost(
        card: Card,
        trumpSuit: com.durakhelper.ai.model.Suit,
        drawPileSize: Int
    ): Int = card.rank.strength + if (card.suit == trumpSuit) {
        if (drawPileSize > 0) 20 else 12
    } else {
        0
    }

    /**
     * Estimates the future value lost by spending a card.
     * Trumps are more expensive while the draw pile is active. The one-step lookahead
     * also penalizes losing a rank pair or the last card of a non-trump suit.
     */
    private fun strategicCardCost(
        card: Card,
        hand: List<Card>,
        trumpSuit: com.durakhelper.ai.model.Suit?,
        drawPileSize: Int
    ): Int {
        val trumpPremium = if (card.suit == trumpSuit) {
            if (drawPileSize > 0) 20 else 12
        } else {
            0
        }
        val optionsBefore = futureOptionValue(hand, trumpSuit)
        val optionsAfter = futureOptionValue(hand - card, trumpSuit)
        val lostFutureOptions = (optionsBefore - optionsAfter).coerceAtLeast(0)
        return (card.rank.strength + trumpPremium + lostFutureOptions).coerceAtLeast(1)
    }

    /**
     * Lightweight one-step hand evaluation: keep rank pairs for future throw-ins
     * and preserve coverage of non-trump suits where possible.
     */
    private fun futureOptionValue(
        hand: List<Card>,
        trumpSuit: com.durakhelper.ai.model.Suit?
    ): Int {
        val rankPairOptions = hand.groupingBy { it.rank }.eachCount()
            .values.sumOf { (it - 1).coerceAtLeast(0) } * 4
        val nonTrumpSuitCoverage = hand.asSequence()
            .map { it.suit }
            .filter { it != trumpSuit }
            .distinct()
            .count() * 3
        return rankPairOptions + nonTrumpSuitCoverage
    }
}
