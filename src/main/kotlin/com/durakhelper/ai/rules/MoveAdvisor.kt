package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.Suit

data class AttackRecommendation(
    val card: Card,
    val chanceOpponentCanBeat: Double,
    val resourceCost: Int
)

/**
 * Probability-based attack advisor.
 * Unknown cards are treated as a uniformly shuffled pool; estimates are not certainty.
 */
object MoveAdvisor {
    /** Backwards-compatible one-opponent entry point. */
    fun recommendAttacks(
        hand: Collection<Card>,
        deckSize: DeckSize,
        knownCards: Set<Card>,
        knownOpponentCards: Collection<Card>,
        opponentHandCount: Int,
        trumpSuit: Suit
    ): List<AttackRecommendation> = recommendAttacksMultiplayer(
        hand = hand,
        deckSize = deckSize,
        knownCards = knownCards,
        knownOpponentCards = knownOpponentCards,
        opponentHandCounts = listOf(opponentHandCount),
        trumpSuit = trumpSuit
    )

    /**
     * Estimates the chance that at least one opponent can beat each attack.
     * opponentHandCounts contains the current hand size for every opponent.
     * Known opponent cards are removed from the unknown pool and counted as certain information.
     */
    fun recommendAttacksMultiplayer(
        hand: Collection<Card>,
        deckSize: DeckSize,
        knownCards: Set<Card>,
        knownOpponentCards: Collection<Card>,
        opponentHandCounts: List<Int>,
        trumpSuit: Suit
    ): List<AttackRecommendation> {
        require(opponentHandCounts.isNotEmpty()) { "At least one opponent is required" }
        require(opponentHandCounts.all { it >= 0 }) { "Opponent hand counts cannot be negative" }

        val deck = DeckFactory.create(deckSize, shuffle = false).toSet()
        require(hand.all { it in deck }) { "Hand contains a card outside the selected deck" }
        require(knownCards.containsAll(hand)) { "Own hand must be included in known cards" }
        require(knownCards.containsAll(knownOpponentCards)) {
            "Known opponent cards must be included in known cards"
        }
        require(knownOpponentCards.size <= opponentHandCounts.sum()) {
            "Known opponent cards cannot exceed total opponent hand count"
        }

        val unknown = deck.filterNot { it in knownCards }
        val unknownSlots = opponentHandCounts.sum() - knownOpponentCards.size
        require(unknownSlots <= unknown.size) {
            "Opponent hand counts exceed the number of cards not already known"
        }

        return hand.distinct().map { attack ->
            val knownBeater = knownOpponentCards.any { CardRules.canBeat(it, attack, trumpSuit) }
            val possibleBeaters = unknown.count { CardRules.canBeat(it, attack, trumpSuit) }
            val chance = when {
                knownBeater -> 1.0
                unknownSlots == 0 || possibleBeaters == 0 -> 0.0
                unknownSlots >= unknown.size -> 1.0
                else -> probabilityOfAtLeastOne(unknown.size, possibleBeaters, unknownSlots)
            }
            AttackRecommendation(
                card = attack,
                chanceOpponentCanBeat = chance,
                resourceCost = attack.rank.strength +
                    if (attack.suit == trumpSuit) 20 else 0
            )
        }.sortedWith(
            compareBy<AttackRecommendation> { it.chanceOpponentCanBeat }
                .thenBy { it.resourceCost }
                .thenBy { it.card.suit.ordinal }
        )
    }

    /** Legal single-card defenses, preferring low non-trumps and then low trumps. */
    fun recommendDefenses(hand: Collection<Card>, attack: Card, trumpSuit: Suit): List<Card> =
        hand.filter { CardRules.canBeat(it, attack, trumpSuit) }
            .sortedWith(
                compareBy<Card> { if (it.suit == trumpSuit) 1 else 0 }
                    .thenBy { it.rank.strength }
                    .thenBy { it.suit.ordinal }
            )

    private fun probabilityOfAtLeastOne(total: Int, winning: Int, handCount: Int): Double {
        if (handCount <= 0 || winning <= 0 || total <= 0) return 0.0
        if (handCount >= total) return 1.0
        val losing = total - winning
        if (handCount > losing) return 1.0
        var probabilityOfNone = 1.0
        repeat(handCount) { index ->
            probabilityOfNone *= (losing - index).toDouble() / (total - index).toDouble()
        }
        return (1.0 - probabilityOfNone).coerceIn(0.0, 1.0)
    }
}
