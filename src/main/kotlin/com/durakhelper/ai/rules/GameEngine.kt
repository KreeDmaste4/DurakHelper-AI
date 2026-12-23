package com.durakhelper.ai.rules

import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase

/**
 * Applies validated game actions to immutable GameState snapshots.
 * Each successful action returns a new state; the input state is unchanged.
 */
object GameEngine {
    /**
     * Transfers the attack from the current defender to the next seat clockwise.
     * The player who transfers becomes the new attacker.
     */
    fun transfer(state: GameState, card: com.durakhelper.ai.model.Card): GameState {
        require(state.config.mode != com.durakhelper.ai.model.GameMode.PODKIDNOY) {
            "Transfers are disabled in podkidnoy mode"
        }
        require(state.phase == RoundPhase.DEFENSE) {
            "A transfer can only be made during the defense phase"
        }
        require(state.currentPlayerIndex == state.defenderIndex) {
            "Only the current defender can transfer the attack"
        }
        require(state.table.isNotEmpty()) { "There is no attack to transfer" }
        require(state.table.none { it.defenseCard != null }) {
            "A transfer is only allowed before any attack has been covered"
        }

        val nextDefender = state.nextPlayer(state.defenderIndex)
        val nextHandSize = state.players[nextDefender].hand.size
        val legal = LegalMoveGenerator.transfers(
            hand = state.players[state.defenderIndex].hand,
            table = state.table,
            mode = state.config.mode,
            nextDefenderIndex = nextDefender,
            nextDefenderHandSize = nextHandSize
        )
        require(legal.any { it.card == card }) { "This card cannot transfer the current attack" }

        val players = state.players.toMutableList()
        val oldDefender = state.defenderIndex
        players[oldDefender] = players[oldDefender].copy(
            hand = players[oldDefender].hand.filterNot { it == card }
        )

        return state.copy(
            players = players,
            attackerIndex = oldDefender,
            defenderIndex = nextDefender,
            currentPlayerIndex = nextDefender,
            table = state.table + com.durakhelper.ai.model.AttackPair(
                attackCard = card,
                defenseCard = null,
                attackerIndex = oldDefender
            ),
            phase = RoundPhase.DEFENSE
        )
    }
}
