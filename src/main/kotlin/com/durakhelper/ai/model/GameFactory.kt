package com.durakhelper.ai.model

object GameFactory {
    /**
     * Deals exactly handLimit cards to every player. Known cards are guaranteed to be
     * included in the selected players' hands; all remaining cards are dealt normally.
     * The trump indicator card is part of the same deck and is never added separately.
     */
    fun create(
        config: GameConfig,
        playerIds: List<String>,
        random: kotlin.random.Random = kotlin.random.Random.Default,
        firstAttackerIndex: Int = 0,
        defenderIndex: Int = 1,
        knownHands: Map<Int, List<Card>> = emptyMap()
    ): GameState {
        require(playerIds.size == config.playerCount) { "Player id count must match configured player count" }
        require(playerIds.toSet().size == playerIds.size) { "Player ids must be unique" }
        require(firstAttackerIndex in playerIds.indices)
        require(defenderIndex in playerIds.indices && defenderIndex != firstAttackerIndex)
        require(knownHands.keys.all { it in playerIds.indices }) { "Known hand contains an invalid player index" }
        require(knownHands.values.all { it.size <= config.handLimit }) {
            "A known hand cannot contain more than ${config.handLimit} cards"
        }

        val deck = DeckFactory.create(config.deckSize, shuffle = true, random = random).toMutableList()
        val allKnownCards = knownHands.values.flatten()
        require(allKnownCards.size == allKnownCards.toSet().size) { "A card cannot appear in more than one known hand slot" }
        require(allKnownCards.all { it in deck }) {
            "A known card is not part of the selected deck"
        }

        // Store the trump indicator before dealing. Its suit remains visible even if dealt.
        val trump = deck.last()
        deck.removeAll(allKnownCards.toSet())

        val hands = MutableList(config.playerCount) { mutableListOf<Card>() }
        knownHands.forEach { (playerIndex, cards) -> hands[playerIndex].addAll(cards) }

        // Fill the remaining slots clockwise without ever duplicating a known card.
        while (hands.any { it.size < config.handLimit }) {
            for (playerIndex in playerIds.indices) {
                if (hands[playerIndex].size < config.handLimit) {
                    check(deck.isNotEmpty()) { "Not enough cards remain to complete the deal" }
                    hands[playerIndex].add(deck.removeAt(0))
                }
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
