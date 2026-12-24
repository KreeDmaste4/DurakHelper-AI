package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.GameState

/**
 * Checks that every physical card is represented in exactly one game zone.
 * The trump indicator is metadata for a card already in a zone, not an extra card.
 */
data class CardTrackingReport(
    val expectedCount: Int,
    val trackedCount: Int,
    val duplicateCards: List<Card>,
    val missingCards: List<Card>
) {
    val isValid: Boolean
        get() = trackedCount == expectedCount &&
            duplicateCards.isEmpty() &&
            missingCards.isEmpty()
}

object GameStateValidator {
    fun validate(state: GameState): CardTrackingReport {
        val trackedCards = buildList {
            state.players.forEach { addAll(it.hand) }
            addAll(state.drawPile)
            addAll(state.discardPile)
            state.table.forEach { pair ->
                add(pair.attackCard)
                pair.defenseCard?.let(::add)
            }
        }
        val counts = trackedCards.groupingBy { it }.eachCount()
        val deck = DeckFactory.create(state.config.deckSize, shuffle = false)
        val duplicates = counts.filterValues { it > 1 }.keys
            .sortedWith(compareBy<Card> { it.suit.ordinal }.thenBy { it.rank.strength })
        val missing = deck.filterNot { counts.containsKey(it) }

        return CardTrackingReport(
            expectedCount = deck.size,
            trackedCount = trackedCards.size,
            duplicateCards = duplicates,
            missingCards = missing
        )
    }
}
