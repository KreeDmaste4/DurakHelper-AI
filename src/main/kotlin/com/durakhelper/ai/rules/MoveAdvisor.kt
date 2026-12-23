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
 * Estimates attack risk from the cards visible to the player.
 * Unknown cards are treated as a uniformly shuffled pool, not as known facts.
 */
object MoveAdvisor {
    /** Backward-compatible helper for a two-player game. */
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
     * Opponents' unknown hand slots are pooled because this recommendation answers
     * whether any opponent can respond, regardless of which opponent holds the card.
     */
    fun recommendAttacksMultiplayer(
        hand: Collection<Card>,
        deckSize: DeckSize,
        knownCards: Set<Card>,
        knownOpponentCards: Collection<Card>,
        opponentHandCounts: List<Int>,
        trumpSuit: Suit
    ): List<AttackRecommendation> {
        require(opponentHandCounts.all { it >= 0 }) {
            "Opponent hand counts cannot be negative"
        }

        val deck = DeckFactory.create(deckSize, shuffle = false).toSet()
        require(hand.all { it in deck }) { "Hand contains a card outside the selected deck" }
        require(knownCards.all { it in deck }) { "Known cards contain a card outside the selected deck" }
        require(knownCards.containsAll(hand)) { "Own hand must be included in known cards" }
        require(knownCards.containsAll(knownOpponentCards)) {
            "Known opponent cards must be included in known cards"
        }
        require(knownOpponentCards.none { it in hand }) {
            "A known opponent card cannot also be in our hand"
        }
        require(knownOpponentCards.size == knownOpponentCards.toSet().size) {
            "Known opponent cards must not contain duplicates"
        }

        val totalOpponentCards = opponentHandCounts.sum()
        require(knownOpponentCards.size <= totalOpponentCards) {
            "Known opponent cards cannot exceed total opponent hand count"
        }

        val unknown = deck.filterNot { it in knownCards }
        val unknownSlots = totalOpponentCards - knownOpponentCards.size
        require(unknownSlots <= unknown.size) {
            "Opponent hand counts exceed the number of unknown cards"
        }

        return hand.map { attack ->
            val knownBeater = knownOpponentCards.any {
                CardRules.canBeat(it, attack, trumpSuit)
            }
            val possibleBeaters = unknown.count {
                CardRules.canBeat(it, attack, trumpSuit)
            }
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
