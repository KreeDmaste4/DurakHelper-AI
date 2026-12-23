package com.durakhelper.ai.model

/** Table configuration. The deck is selected automatically when omitted. */
data class GameConfig(
    val playerCount: Int = 2,
    val deckSize: DeckSize = DeckSize.forPlayers(playerCount),
    val mode: GameMode = GameMode.BOTH,
    val handLimit: Int = 6
) {
    init {
        require(playerCount in MIN_PLAYERS..MAX_PLAYERS) {
            "Durak supports from $MIN_PLAYERS to $MAX_PLAYERS players"
        }
        require(handLimit > 0) { "Hand limit must be positive" }
        require(deckSize.cardCount >= playerCount * handLimit + 1) {
            "A ${deckSize.cardCount}-card deck cannot deal $handLimit cards to $playerCount players and leave a trump card"
        }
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
