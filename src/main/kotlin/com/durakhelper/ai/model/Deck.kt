package com.durakhelper.ai.model

object DeckFactory {
    fun create(size: DeckSize, shuffle: Boolean = true, random: kotlin.random.Random = kotlin.random.Random.Default): List<Card> {
        val cards = Suit.entries.flatMap { suit -> Rank.forDeckSize(size).map { rank -> Card(rank, suit) } }
        return if (shuffle) cards.shuffled(random) else cards
    }
}
