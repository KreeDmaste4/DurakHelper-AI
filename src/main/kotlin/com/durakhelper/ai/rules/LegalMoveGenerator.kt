package com.durakhelper.ai.rules

import com.durakhelper.ai.model.AttackPair
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Suit

enum class MoveType {
    ATTACK,
    THROW_IN,
    DEFEND
}

data class LegalMove(
    val type: MoveType,
    val card: Card
)

/**
 * Generates legal single-card actions for the current table.
 *
 * The caller supplies the defender's hand size at the beginning of the round
 * as maxCardsOnTable. This keeps the attack limit correct after the defender
 * has already spent cards while defending.
 */
object LegalMoveGenerator {

    fun attacks(
        hand: Collection<Card>,
        table: List<AttackPair>,
        maxCardsOnTable: Int
    ): List<LegalMove> {
        require(maxCardsOnTable >= 0) { "Maximum table size cannot be negative" }

        if (table.isEmpty()) {
            return hand.distinct().map { LegalMove(MoveType.ATTACK, it) }
        }

        if (table.size >= maxCardsOnTable) return emptyList()

        val ranksOnTable = table
            .flatMap { listOfNotNull(it.attackCard.rank, it.defenseCard?.rank) }
            .toSet()

        return hand.distinct()
            .filter { it.rank in ranksOnTable }
            .map { LegalMove(MoveType.THROW_IN, it) }
    }

    fun defenses(
        hand: Collection<Card>,
        attack: Card,
        trumpSuit: Suit
    ): List<LegalMove> =
        MoveAdvisor.recommendDefenses(hand, attack, trumpSuit)
            .map { LegalMove(MoveType.DEFEND, it) }
}
