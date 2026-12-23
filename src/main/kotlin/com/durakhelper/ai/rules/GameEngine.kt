package com.durakhelper.ai.rules

import com.durakhelper.ai.model.AttackPair
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase

/** Applies validated actions to immutable snapshots of the game state. */
object GameEngine {
    fun attack(state: GameState, card: Card): GameState {
        require(state.phase == RoundPhase.ATTACK) { "The game is not waiting for an opening attack" }
        require(state.currentPlayerIndex == state.attackerIndex) { "Only the attacker can open the round" }
        require(state.table.isEmpty()) { "The table is not empty" }
        require(card in state.players[state.attackerIndex].hand) { "Attacking card is not in the player's hand" }

        val players = state.players.toMutableList()
        val attacker = state.attackerIndex
        players[attacker] = players[attacker].copy(hand = players[attacker].hand - card)
        return state.copy(
            players = players,
            table = listOf(AttackPair(card, null, attacker)),
            currentPlayerIndex = state.defenderIndex,
            phase = RoundPhase.DEFENSE
        )
    }

    fun defend(state: GameState, card: Card): GameState {
        require(state.phase == RoundPhase.DEFENSE) { "The game is not waiting for a defense" }
        require(state.currentPlayerIndex == state.defenderIndex) { "Only the defender can defend" }
        require(card in state.players[state.defenderIndex].hand) { "Defense card is not in the defender's hand" }
        val trump = requireNotNull(state.trumpSuit) { "Trump suit is not set" }
        val targetIndex = state.table.indexOfFirst { it.defenseCard == null }
        require(targetIndex >= 0) { "There are no uncovered attacks" }
        val attackCard = state.table[targetIndex].attackCard
        require(CardRules.canBeat(card, attackCard, trump)) { "This card cannot beat the attack" }

        val players = state.players.toMutableList()
        val defender = state.defenderIndex
        players[defender] = players[defender].copy(hand = players[defender].hand - card)
        val updatedTable = state.table.toMutableList()
        updatedTable[targetIndex] = updatedTable[targetIndex].copy(defenseCard = card)
        val allCovered = updatedTable.all { it.defenseCard != null }

        return state.copy(
            players = players,
            table = updatedTable,
            currentPlayerIndex = if (allCovered) state.attackerIndex else defender,
            phase = if (allCovered) RoundPhase.THROW_IN else RoundPhase.DEFENSE
        )
    }

    /** Transfers the attack to the next clockwise player. */
    fun transfer(state: GameState, card: Card): GameState {
        require(state.config.mode != GameMode.PODKIDNOY) { "Transfers are disabled in podkidnoy mode" }
        require(state.phase == RoundPhase.DEFENSE) { "A transfer can only be made during the defense phase" }
        require(state.currentPlayerIndex == state.defenderIndex) { "Only the current defender can transfer the attack" }
        require(state.table.isNotEmpty()) { "There is no attack to transfer" }
        require(state.table.none { it.defenseCard != null }) { "A transfer is only allowed before any attack has been covered" }

        val nextDefender = state.nextPlayer(state.defenderIndex)
        val legal = LegalMoveGenerator.transfers(
            hand = state.players[state.defenderIndex].hand,
            table = state.table,
            mode = state.config.mode,
            nextDefenderIndex = nextDefender,
            nextDefenderHandSize = state.players[nextDefender].hand.size
        )
        require(legal.any { it.card == card }) { "This card cannot transfer the current attack" }

        val players = state.players.toMutableList()
        val oldDefender = state.defenderIndex
        players[oldDefender] = players[oldDefender].copy(hand = players[oldDefender].hand - card)
        return state.copy(
            players = players,
            attackerIndex = oldDefender,
            defenderIndex = nextDefender,
            currentPlayerIndex = nextDefender,
            table = state.table + AttackPair(card, null, oldDefender),
            phase = RoundPhase.DEFENSE
        )
    }
}
