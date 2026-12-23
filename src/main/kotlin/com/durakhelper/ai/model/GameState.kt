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
    val phase: RoundPhase = RoundPhase.ATTACK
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
    }

    val playerCount: Int get() = players.size

    /** Suit shown in the trump indicator, even after the physical card has been dealt. */
    val trumpSuit: Suit? get() = trumpCard?.suit

    /** Index of the next seat, moving clockwise. */
    fun nextPlayer(index: Int): Int = (index + 1) % playerCount

    /**
     * Players allowed to add attack cards, starting with the original attacker
     * and continuing clockwise. The defender is never included.
     */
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
