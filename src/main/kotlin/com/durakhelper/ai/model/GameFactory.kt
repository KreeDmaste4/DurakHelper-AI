package com.durakhelper.ai.model

object GameFactory {
    /**
     * Deals up to the configured hand limit to each player.
     * One card is reserved at the bottom of the deck as the trump card.
     * With large tables and small decks, players may start with fewer than six.
     */
    fun create(
        config: GameConfig,
        playerIds: List<String>,
        random: kotlin.random.Random = kotlin.random.Random.Default,
        firstAttackerIndex: Int = 0,
        defenderIndex: Int = 1
    ): GameState {
        require(playerIds.size == config.playerCount) { "Player id count must match configured player count" }
        require(playerIds.toSet().size == playerIds.size) { "Player ids must be unique" }
        require(firstAttackerIndex in playerIds.indices)
        require(defenderIndex in playerIds.indices && defenderIndex != firstAttackerIndex)

        val deck = DeckFactory.create(config.deckSize, shuffle = true, random = random).toMutableList()
        val hands = MutableList(config.playerCount) { mutableListOf<Card>() }

        // Deal round-robin, never taking the final card reserved as the trump.
        var dealt = true
        while (dealt) {
            dealt = false
            for (playerIndex in playerIds.indices) {
                if (hands[playerIndex].size < config.handLimit && deck.size > 1) {
                    hands[playerIndex].add(deck.removeAt(0))
                    dealt = true
                }
            }
        }

        val trump = deck.lastOrNull()
        return GameState(
            config = config,
            players = playerIds.mapIndexed { index, id -> PlayerState(id, hands[index]) },
            drawPile = deck,
            trumpCard = trump,
            attackerIndex = firstAttackerIndex,
            defenderIndex = defenderIndex
        )
    }
}
