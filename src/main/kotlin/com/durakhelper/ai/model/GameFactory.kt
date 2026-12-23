package com.durakhelper.ai.model

object GameFactory {
    /** Creates a shuffled deck and deals up to six cards to each seat in turn. */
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
        repeat(config.handLimit) {
            for (playerIndex in playerIds.indices) {
                if (deck.isNotEmpty()) hands[playerIndex].add(deck.removeAt(0))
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
