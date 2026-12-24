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
            throwInCursorIndex = state.attackerIndex,
            passedThrowInPlayers = emptySet(),
            roundAttackLimit = state.players[state.defenderIndex].hand.size,
            roundWasTaken = false,
            phase = RoundPhase.DEFENSE
        )
    }

    fun defend(state: GameState, card: Card): GameState {
        require(state.phase == RoundPhase.DEFENSE) { "The game is not waiting for a defense" }
        require(state.currentPlayerIndex == state.defenderIndex) { "Only the defender can defend" }
        require(card in state.players[state.defenderIndex].hand) { "Defense card is not in the player's hand" }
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

        if (!allCovered) {
            return state.copy(
                players = players,
                table = updatedTable,
                currentPlayerIndex = defender,
                phase = RoundPhase.DEFENSE
            )
        }

        val nextThrowInPlayer = findNextThrowInPlayer(
            state = state.copy(players = players, table = updatedTable),
            startIndex = state.throwInCursorIndex,
            passedPlayers = state.passedThrowInPlayers
        )
        return state.copy(
            players = players,
            table = updatedTable,
            currentPlayerIndex = nextThrowInPlayer ?: defender,
            throwInCursorIndex = nextThrowInPlayer ?: state.throwInCursorIndex,
            phase = if (nextThrowInPlayer == null) RoundPhase.ROUND_FINISHED else RoundPhase.THROW_IN
        )
    }

    /** Adds an attack card from the player currently selected by the throw-in cursor. */
    fun throwIn(state: GameState, card: Card): GameState {
        require(state.phase == RoundPhase.THROW_IN) { "The game is not waiting for a throw-in" }
        val playerIndex = state.currentPlayerIndex
        require(playerIndex == state.throwInCursorIndex) { "It is not this player's throw-in turn" }
        require(playerIndex != state.defenderIndex) { "The defender cannot throw in" }
        require(playerIndex !in state.passedThrowInPlayers) { "This player has already passed" }
        require(state.table.size < state.roundAttackLimit) { "The defender's attack limit has been reached" }
        require(card in state.players[playerIndex].hand) { "Throw-in card is not in the player's hand" }
        require(state.table.any { pair ->
            pair.attackCard.rank == card.rank || pair.defenseCard?.rank == card.rank
        }) {
            "A throw-in card must match a rank already on the table"
        }

        val players = state.players.toMutableList()
        players[playerIndex] = players[playerIndex].copy(hand = players[playerIndex].hand - card)
        return state.copy(
            players = players,
            table = state.table + AttackPair(card, null, playerIndex),
            currentPlayerIndex = state.defenderIndex,
            phase = RoundPhase.DEFENSE
        )
    }

    /** Passes the current throw-in turn and advances clockwise to the next eligible player. */
    fun passThrowIn(state: GameState): GameState {
        require(state.phase == RoundPhase.THROW_IN) { "The game is not waiting for a throw-in" }
        val playerIndex = state.currentPlayerIndex
        require(playerIndex == state.throwInCursorIndex) { "It is not this player's throw-in turn" }
        require(playerIndex != state.defenderIndex) { "The defender cannot pass a throw-in turn" }
        require(playerIndex !in state.passedThrowInPlayers) { "This player has already passed" }

        val passed = state.passedThrowInPlayers + playerIndex
        val next = findNextThrowInPlayer(
            state = state,
            startIndex = state.nextPlayer(playerIndex),
            passedPlayers = passed
        )
        return if (next == null) {
            state.copy(
                passedThrowInPlayers = passed,
                currentPlayerIndex = state.defenderIndex,
                phase = RoundPhase.ROUND_FINISHED
            )
        } else {
            state.copy(
                passedThrowInPlayers = passed,
                throwInCursorIndex = next,
                currentPlayerIndex = next
            )
        }
    }

    /** The defender takes every attack and defense card currently on the table. */
    fun take(state: GameState): GameState {
        require(state.phase == RoundPhase.DEFENSE) { "The game is not waiting for the defender" }
        require(state.currentPlayerIndex == state.defenderIndex) { "Only the defender can take the cards" }
        require(state.table.isNotEmpty()) { "There are no cards to take" }

        val takenCards = state.table.flatMap { pair ->
            listOfNotNull(pair.attackCard, pair.defenseCard)
        }
        val players = state.players.toMutableList()
        val defender = state.defenderIndex
        players[defender] = players[defender].copy(hand = players[defender].hand + takenCards)
        return state.copy(
            players = players,
            table = emptyList(),
            currentPlayerIndex = defender,
            roundWasTaken = true,
            phase = RoundPhase.ROUND_FINISHED
        )
    }

    /**
     * Resolves a completed round and refills hands in the required order.
     * The physical trump card is not added separately: it is already in the draw pile or a hand.
     */
    fun finishRound(state: GameState): GameState {
        require(state.phase == RoundPhase.ROUND_FINISHED) { "The round is not finished" }

        val players = state.players.toMutableList()
        var remainingDrawPile = state.drawPile
        for (playerIndex in state.refillOrder()) {
            while (players[playerIndex].hand.size < state.config.handLimit && remainingDrawPile.isNotEmpty()) {
                players[playerIndex] = players[playerIndex].copy(
                    hand = players[playerIndex].hand + remainingDrawPile.first()
                )
                remainingDrawPile = remainingDrawPile.drop(1)
            }
        }

        val completedCards = if (state.roundWasTaken) emptyList() else state.table.flatMap { pair ->
            listOfNotNull(pair.attackCard, pair.defenseCard)
        }
        val remainingPlayers = players.indices.filter { players[it].hand.isNotEmpty() }
        val gameFinished = remainingDrawPile.isEmpty() && remainingPlayers.size <= 1

        if (gameFinished) {
            return state.copy(
                players = players,
                drawPile = remainingDrawPile,
                discardPile = state.discardPile + completedCards,
                table = emptyList(),
                roundWasTaken = false,
                phase = RoundPhase.GAME_FINISHED,
                loserIndex = remainingPlayers.singleOrNull()
            )
        }

        val nextAttackerStart = if (state.roundWasTaken) {
            state.nextPlayer(state.defenderIndex)
        } else {
            state.defenderIndex
        }
        // Once the draw pile is empty, players with no cards have left the game.
        // Do not assign them another attack or defense turn.
        val nextAttacker = if (remainingDrawPile.isEmpty()) {
            requireNotNull(state.nextActivePlayer(nextAttackerStart, players))
        } else {
            nextAttackerStart
        }
        val nextDefender = if (remainingDrawPile.isEmpty()) {
            requireNotNull(state.nextActivePlayer(state.nextPlayer(nextAttacker), players))
        } else {
            state.nextPlayer(nextAttacker)
        }
        return state.copy(
            players = players,
            drawPile = remainingDrawPile,
            discardPile = state.discardPile + completedCards,
            attackerIndex = nextAttacker,
            defenderIndex = nextDefender,
            currentPlayerIndex = nextAttacker,
            table = emptyList(),
            throwInCursorIndex = nextAttacker,
            passedThrowInPlayers = emptySet(),
            roundAttackLimit = players[nextDefender].hand.size,
            roundWasTaken = false,
            loserIndex = null,
            phase = RoundPhase.ATTACK
        )
    }

    /**
     * Finds the next throw-in player clockwise, skipping the defender, players who passed,
     * and players who have already emptied their hands.
     */
    private fun findNextThrowInPlayer(
        state: GameState,
        startIndex: Int,
        passedPlayers: Set<Int>
    ): Int? {
        var index = startIndex
        repeat(state.playerCount) {
            if (index != state.defenderIndex &&
                index !in passedPlayers &&
                state.players[index].hand.isNotEmpty()
            ) {
                return index
            }
            index = state.nextPlayer(index)
        }
        return null
    }

    /** Transfers the attack to the next clockwise player. */
    fun transfer(state: GameState, card: Card): GameState {
        require(state.config.mode != GameMode.PODKIDNOY) { "Transfers are disabled in podkidnoy mode" }
        require(state.phase == RoundPhase.DEFENSE) { "A transfer can only be made during the defense phase" }
        require(state.currentPlayerIndex == state.defenderIndex) { "Only the current defender can transfer the attack" }
        require(state.table.isNotEmpty()) { "There is no attack to transfer" }
        require(state.table.none { it.defenseCard != null }) { "A transfer is only allowed before any attack has been covered" }

        // A player who has emptied their hand after the draw pile runs out is out of the game.
        // Skip eliminated seats, and never transfer the attack back to the current defender.
        val nextDefender = state.nextActivePlayer(state.nextPlayer(state.defenderIndex))
            ?.takeIf { it != state.defenderIndex }
            ?: throw IllegalArgumentException("There is no other active player to receive the transfer")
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
            throwInCursorIndex = oldDefender,
            passedThrowInPlayers = emptySet(),
            roundAttackLimit = state.players[nextDefender].hand.size,
            table = state.table + AttackPair(card, null, oldDefender),
            phase = RoundPhase.DEFENSE
        )
    }
}
