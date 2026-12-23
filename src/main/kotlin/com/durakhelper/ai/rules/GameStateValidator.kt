package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.GameState

/**
 * Checks that the physical deck is represented exactly once across all game zones.
 * The trump indicator is metadata pointing to a physical card, so it is not counted
 * as a separate zone.
 */
object GameStateValidator {
    fun validate(state: GameState): List<String> {
        val errors = mutableListOf<String>()
        val deck = DeckFactory.create(state.config.deckSize, shuffle = false).toSet()
        val zones = buildList<Pair<String, List<Card>>> {
            state.players.forEachIndexed { index, player ->
                add("player[$index].hand" to player.hand)
            }
            add("drawPile" to state.drawPile)
            add("discardPile" to state.discardPile)
            add(
                "table" to state.table.flatMap { pair ->
                    listOfNotNull(pair.attackCard, pair.defenseCard)
                }
            )
        }

        val allCards = zones.flatMap { it.second }
        val outsideDeck = allCards.filterNot { it in deck }.distinct()
        if (outsideDeck.isNotEmpty()) {
            errors += "Cards outside the configured deck: ${outsideDeck.joinToString()}"
        }

        val duplicates = allCards.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        if (duplicates.isNotEmpty()) {
            errors += "Cards appear in more than one zone: ${duplicates.joinToString()}"
        }

        val missing = deck - allCards.toSet()
        if (missing.isNotEmpty()) {
            errors += "Cards missing from all game zones: ${missing.joinToString()}"
        }

        val trump = state.trumpCard
        if (trump == null) {
            errors += "Trump indicator card is missing"
        } else if (trump !in deck) {
            errors += "Trump indicator card is outside the configured deck"
        }

        return errors
    }

    fun requireValid(state: GameState) {
        val errors = validate(state)
        require(errors.isEmpty()) {
            "Invalid game state: ${errors.joinToString("; ")}"
        }
    }
}
