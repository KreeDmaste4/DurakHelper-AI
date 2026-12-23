package com.durakhelper.ai.model

/** Supported table sizes: a duel or a room with up to six players. */
data class GameConfig(
    val deckSize: DeckSize = DeckSize.CARDS_36,
    val playerCount: Int = 2,
    val mode: GameMode = GameMode.BOTH,
    val handLimit: Int = 6
) {
    init {
        require(playerCount in MIN_PLAYERS..MAX_PLAYERS) {
            "Durak supports from $MIN_PLAYERS to $MAX_PLAYERS players"
        }
        require(handLimit > 0) { "Hand limit must be positive" }
    }

    companion object {
        const val MIN_PLAYERS = 2
        const val MAX_PLAYERS = 6
    }
}

enum class GameMode {
    PODKIDNOY,
    PEREVODNOY,
    BOTH
}
