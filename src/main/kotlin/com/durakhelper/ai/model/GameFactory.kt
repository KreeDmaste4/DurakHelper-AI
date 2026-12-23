package com.durakhelper.ai.model

object GameFactory {
    /** Deals exactly handLimit cards to every player; the trump indicator card is dealt normally. */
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
        // Remember the indicator before dealing. Its suit stays visible even after this card leaves the deck.
        val trump = deck.last()
        val hands = MutableList(config.playerCount) { mutableListOf<Card>() }

        repeat(config.handLimit) {
            for (playerIndex in playerIds.indices) {
                hands[playerIndex].add(deck.removeAt(0))
            }
        }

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
