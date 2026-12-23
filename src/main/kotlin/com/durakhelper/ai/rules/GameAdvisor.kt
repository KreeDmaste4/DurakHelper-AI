package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.GameState

/**
 * State-aware move ranking. Hidden opponent cards are never read from their hands:
 * callers may provide only cards that have actually been revealed or tracked.
 */
data class MoveRecommendation(
    val move: LegalMove,
    /** Estimated chance that an opponent can beat an attack/throw-in card. */
    val estimatedRisk: Double,
    /** Heuristic cost of spending a card or taking the table. */
    val resourceCost: Int,
    val explanation: String
)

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
        }

        val knownOpponentCards = knownOpponentHands.values.flatten()
        val visibleTableCards = state.table.flatMap {
            listOfNotNull(it.attackCard, it.defenseCard)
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
        val defenderUnknownCount =
            state.players[state.defenderIndex].hand.size - defenderKnownCards.size
        val attackEstimates = if (attackMoves.isEmpty()) {
            emptyMap()
        } else {
            MoveAdvisor.recommendAttacksMultiplayer(
                hand = attackMoves.mapNotNull { it.card },
                deckSize = state.config.deckSize,
                knownCards = knownCards,
                knownOpponentCards = defenderKnownCards,
                opponentHandCounts = listOf(defenderUnknownCount),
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
                        resourceCost = estimate.resourceCost,
                        explanation = "Вероятность, что соперник сможет побить карту: " +
                            "${(estimate.chanceOpponentCanBeat * 100).toInt()}%"
                    )
                }

                MoveType.DEFEND -> {
                    val card = requireNotNull(move.card)
                    MoveRecommendation(
                        move = move,
                        estimatedRisk = 0.0,
                        resourceCost = cardCost(card, state.trumpSuit),
                        explanation = "Защита с расходом одной карты"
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
                    MoveRecommendation(
                        move = move,
                        estimatedRisk = 0.0,
                        resourceCost = cardCost(card, state.trumpSuit) + 5,
                        explanation = "Перевести атаку на игрока ${(move.targetPlayerIndex ?: -1) + 1}"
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
                .thenBy { it.estimatedRisk }
                .thenBy { it.resourceCost }
                .thenBy { it.move.card?.suit?.ordinal ?: -1 }
        )
    }

    private fun cardCost(card: Card, trumpSuit: com.durakhelper.ai.model.Suit?): Int =
        card.rank.strength + if (card.suit == trumpSuit) 20 else 0
}
