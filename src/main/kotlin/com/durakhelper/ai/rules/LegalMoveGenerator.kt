package com.durakhelper.ai.rules

import com.durakhelper.ai.model.AttackPair
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase
import com.durakhelper.ai.model.Suit

enum class MoveType { ATTACK, THROW_IN, DEFEND, TAKE, TRANSFER, PASS }

data class LegalMove(
    val type: MoveType,
    val card: Card?,
    /** Set for a transfer: the player who becomes the new defender. */
    val targetPlayerIndex: Int? = null
)

/**
 * Generates legal single-card actions for the current table.
 * maxCardsOnTable is the defender's hand size at the beginning of the round.
 */
object LegalMoveGenerator {
    /**
     * Returns every legal action available to the player whose turn it is.
     * The result is empty when the state is not awaiting a player action.
     */
    fun forCurrentPlayer(state: GameState): List<LegalMove> {
        val playerIndex = state.currentPlayerIndex
        val hand = state.players[playerIndex].hand
        return when (state.phase) {
            RoundPhase.ATTACK -> {
                if (playerIndex != state.attackerIndex) emptyList()
                else attacks(hand, state.table, state.roundAttackLimit)
            }

            RoundPhase.DEFENSE -> {
                if (playerIndex != state.defenderIndex) return emptyList()
                val uncovered = state.table.firstOrNull { it.defenseCard == null }
                    ?: return emptyList()
                val trump = state.trumpSuit ?: return emptyList()
                defenses(hand, uncovered.attackCard, trump, canTake = true) +
                    transfers(
                        hand = hand,
                        table = state.table,
                        mode = state.config.mode,
                        nextDefenderIndex = state.nextActivePlayer(state.nextPlayer(state.defenderIndex))
                            ?.takeIf { it != state.defenderIndex } ?: return emptyList(),
                        nextDefenderHandSize = state.players[
                            state.nextActivePlayer(state.nextPlayer(state.defenderIndex))
                                ?.takeIf { it != state.defenderIndex } ?: return emptyList()
                        ].hand.size
                    )
            }

            RoundPhase.THROW_IN -> {
                if (playerIndex != state.throwInCursorIndex ||
                    playerIndex == state.defenderIndex ||
                    playerIndex in state.passedThrowInPlayers
                ) return emptyList()
                attacks(hand, state.table, state.roundAttackLimit) +
                    LegalMove(MoveType.PASS, card = null)
            }

            RoundPhase.ROUND_FINISHED, RoundPhase.GAME_FINISHED -> emptyList()
        }
    }

    fun attacks(
        hand: Collection<Card>,
        table: List<AttackPair>,
        maxCardsOnTable: Int
    ): List<LegalMove> {
        require(maxCardsOnTable >= 0) { "Maximum table size cannot be negative" }
        if (table.isEmpty()) return hand.distinct().map { LegalMove(MoveType.ATTACK, it) }
        if (table.size >= maxCardsOnTable) return emptyList()

        val ranksOnTable = table.flatMap {
            listOfNotNull(it.attackCard.rank, it.defenseCard?.rank)
        }.toSet()

        return hand.distinct().filter { it.rank in ranksOnTable }
            .map { LegalMove(MoveType.THROW_IN, it) }
    }

    fun defenses(
        hand: Collection<Card>,
        attack: Card,
        trumpSuit: Suit,
        canTake: Boolean = false
    ): List<LegalMove> = buildList {
        addAll(
            MoveAdvisor.recommendDefenses(hand, attack, trumpSuit)
                .map { LegalMove(MoveType.DEFEND, it) }
        )
        if (canTake) add(LegalMove(MoveType.TAKE, card = null))
    }

    /**
     * Transfer is only offered before any attack has been covered.
     * A transfer card must match an attacking card's rank (not a defense card).
     * The next defender must hold enough cards to cover the enlarged attack.
     */
    fun transfers(
        hand: Collection<Card>,
        table: List<AttackPair>,
        mode: GameMode,
        nextDefenderIndex: Int,
        nextDefenderHandSize: Int
    ): List<LegalMove> {
        require(nextDefenderIndex >= 0) { "Next defender index cannot be negative" }
        require(nextDefenderHandSize >= 0) { "Next defender hand size cannot be negative" }
        if (mode == GameMode.PODKIDNOY || table.isEmpty()) return emptyList()
        if (table.any { it.defenseCard != null }) return emptyList()
        if (table.size + 1 > nextDefenderHandSize) return emptyList()

        val attackRanks = table.map { it.attackCard.rank }.toSet()
        return hand.distinct().filter { it.rank in attackRanks }
            .map { LegalMove(MoveType.TRANSFER, it, nextDefenderIndex) }
    }
}
