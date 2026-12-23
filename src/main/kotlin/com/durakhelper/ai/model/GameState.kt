package com.durakhelper.ai.model

/** One attack on the table and the card used to defend against it, if any. */
data class AttackPair(
    val attackCard: Card,
    val defenseCard: Card? = null,
    val attackerIndex: Int
)

enum class RoundPhase {
    ATTACK,
    DEFENSE,
    THROW_IN,
    ROUND_FINISHED,
    GAME_FINISHED
}

data class GameState(
    val config: GameConfig,
    val players: List<PlayerState>,
    /** The physical trump card remains part of the normal deck and is dealt/drawn normally. */
    val drawPile: List<Card>,
    /** Identity of the trump indicator card; only its suit remains visible after it is dealt. */
    val trumpCard: Card?,
    val discardPile: List<Card> = emptyList(),
    val attackerIndex: Int,
    val defenderIndex: Int,
    val currentPlayerIndex: Int = attackerIndex,
    val table: List<AttackPair> = emptyList(),
    val phase: RoundPhase = RoundPhase.ATTACK,
    /** Cursor through the eligible throw-in players; stays on a player until they pass. */
    val throwInCursorIndex: Int = attackerIndex,
    /** Players who have passed cannot throw in again during this round. */
    val passedThrowInPlayers: Set<Int> = emptySet(),
    /** Maximum number of attack cards, fixed from the defender's hand at round start. */
    val roundAttackLimit: Int = players[defenderIndex].hand.size,
    /** True when the defender picked up the table instead of successfully covering it. */
    val roundWasTaken: Boolean = false,
    /** The final remaining player, if the game has reached its end. */
    val loserIndex: Int? = null
) {
    init {
        require(players.size == config.playerCount) {
            "Expected ${config.playerCount} players, got ${players.size}"
        }
        require(players.map { it.id }.toSet().size == players.size) { "Player ids must be unique" }
        require(players.isNotEmpty())
        require(attackerIndex in players.indices) { "Invalid attacker index" }
        require(defenderIndex in players.indices) { "Invalid defender index" }
        require(attackerIndex != defenderIndex) { "Attacker and defender must differ" }
        require(currentPlayerIndex in players.indices) { "Invalid current player index" }
        require(throwInCursorIndex in players.indices) { "Invalid throw-in cursor index" }
        require(passedThrowInPlayers.all { it in players.indices }) { "Invalid passed player index" }
        require(roundAttackLimit >= 0) { "Round attack limit cannot be negative" }
        require(loserIndex == null || loserIndex in players.indices) { "Invalid loser index" }
    }

    val playerCount: Int get() = players.size

    /** Suit shown in the trump indicator, even after the physical card has been dealt. */
    val trumpSuit: Suit? get() = trumpCard?.suit

    /** Index of the next seat, moving clockwise. */
    fun nextPlayer(index: Int): Int = (index + 1) % playerCount

    /** Finds the next player with cards, starting at the supplied seat and moving clockwise. */
    fun nextActivePlayer(startIndex: Int, currentPlayers: List<PlayerState> = players): Int? {
        require(startIndex in currentPlayers.indices) { "Invalid starting player index" }
        require(currentPlayers.size == playerCount) { "Player count cannot change during a game" }
        var index = startIndex
        repeat(playerCount) {
            if (currentPlayers[index].hand.isNotEmpty()) return index
            index = nextPlayer(index)
        }
        return null
    }

    /** Players allowed to add attack cards, starting with the current attacker and continuing clockwise. */
    fun throwInOrder(): List<Int> = buildList {
        var index = attackerIndex
        repeat(playerCount) {
            if (index != defenderIndex) add(index)
            index = nextPlayer(index)
        }
    }

    /** Refill order: attacker first, then clockwise seats, defender last. */
    fun refillOrder(): List<Int> = buildList {
        var index = attackerIndex
        repeat(playerCount) {
            if (index != defenderIndex) add(index)
            index = nextPlayer(index)
        }
        add(defenderIndex)
    }
}
