package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase

data class GameCardZoneSummary(
    val playerHandCounts: List<Int>,
    val drawPileCount: Int,
    val discardPileCount: Int,
    val tableCardCount: Int,
    /** Stable zone key: player:<index>, draw, discard, table, or missing. */
    val trumpZone: String
)

data class CardTrackingReport(
    val expectedCount: Int,
    val trackedCount: Int,
    val duplicateCards: List<Card>,
    val missingCards: List<Card>
) {
    val isValid: Boolean
        get() = trackedCount == expectedCount && duplicateCards.isEmpty() && missingCards.isEmpty()
}

/**
 * Checks physical card conservation and the structural invariants of a game snapshot.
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
        } else if (trump !in allCards) {
            errors += "Trump indicator card is not present in any game zone"
        }

        if (state.table.size > state.roundAttackLimit) {
            errors += "Table has more attacks than the round attack limit"
        }

        val eligibleThrowInPlayers = state.throwInOrder().toSet()
        if (!eligibleThrowInPlayers.containsAll(state.passedThrowInPlayers)) {
            errors += "Only non-defending players can pass a throw-in turn"
        }
        if (state.roundWasTaken && state.phase != RoundPhase.ROUND_FINISHED) {
            errors += "A taken round must remain in the round-finished phase until resolved"
        }
        if (state.roundWasTaken && state.table.isNotEmpty()) {
            errors += "A taken round cannot keep cards on the table"
        }

        state.table.forEachIndexed { index, pair ->
            if (pair.attackerIndex !in state.players.indices) {
                errors += "Table attack[$index] has an invalid attacker index"
            }
            pair.defenseCard?.let { defenseCard ->
                val trumpSuit = state.trumpSuit
                if (trumpSuit == null || !CardRules.canBeat(defenseCard, pair.attackCard, trumpSuit)) {
                    errors += "Table defense[$index] does not legally beat its attack"
                }
            }
        }

        when (state.phase) {
            RoundPhase.ATTACK -> {
                if (state.currentPlayerIndex != state.attackerIndex) {
                    errors += "Opening attack phase must belong to the attacker"
                }
                if (state.table.isNotEmpty()) {
                    errors += "Opening attack phase must have an empty table"
                }
            }

            RoundPhase.DEFENSE -> {
                if (state.currentPlayerIndex != state.defenderIndex) {
                    errors += "Defense phase must belong to the defender"
                }
                if (state.table.isEmpty()) {
                    errors += "Defense phase must have at least one attack on the table"
                } else if (state.table.none { it.defenseCard == null }) {
                    errors += "Defense phase must contain an uncovered attack"
                }
            }

            RoundPhase.THROW_IN -> {
                if (state.table.isEmpty() || state.table.any { it.defenseCard == null }) {
                    errors += "Throw-in phase requires every table attack to be covered"
                }
                if (state.currentPlayerIndex != state.throwInCursorIndex) {
                    errors += "Throw-in phase current player must match the throw-in cursor"
                }
                if (state.currentPlayerIndex == state.defenderIndex) {
                    errors += "The defender cannot take a throw-in turn"
                }
                if (state.currentPlayerIndex in state.passedThrowInPlayers) {
                    errors += "A player who passed cannot take another throw-in turn"
                }
                if (state.throwInCursorIndex !in eligibleThrowInPlayers) {
                    errors += "Throw-in cursor must point to a non-defending player"
                }
                if (state.throwInCursorIndex in state.passedThrowInPlayers) {
                    errors += "Throw-in cursor cannot point to a player who already passed"
                }
            }

            RoundPhase.ROUND_FINISHED -> {
                if (state.currentPlayerIndex != state.defenderIndex) {
                    errors += "Finished round must leave the turn on the defender"
                }
                if (state.table.any { it.defenseCard == null }) {
                    errors += "A round cannot finish with uncovered attacks"
                }
                if (!state.roundWasTaken && state.table.isEmpty()) {
                    errors += "A successfully defended round must retain its covered cards until resolved"
                }
            }

            RoundPhase.GAME_FINISHED -> {
                if (state.table.isNotEmpty()) {
                    errors += "Finished game cannot have cards remaining on the table"
                }
                if (state.drawPile.isNotEmpty()) {
                    errors += "Finished game cannot have cards remaining in the draw pile"
                }
                val playersWithCards = state.players.indices.filter { state.players[it].hand.isNotEmpty() }
                if (playersWithCards.size > 1) {
                    errors += "Finished game cannot have more than one player with cards"
                }
                if (state.loserIndex != playersWithCards.singleOrNull()) {
                    errors += "Finished game loser must match the only player with cards"
                }
            }
        }

        if (state.phase != RoundPhase.GAME_FINISHED && state.loserIndex != null) {
            errors += "A loser can only be assigned after the game has finished"
        }

        return errors
    }

    fun cardTrackingReport(state: GameState): CardTrackingReport {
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
        return CardTrackingReport(deck.size, trackedCards.size, duplicates, missing)
    }

    fun cardZoneSummary(state: GameState): GameCardZoneSummary {
        val trump = state.trumpCard
        val trumpZone = when {
            trump == null -> "missing"
            state.players.indexOfFirst { trump in it.hand } >= 0 ->
                "player:${state.players.indexOfFirst { trump in it.hand }}"
            trump in state.drawPile -> "draw"
            trump in state.discardPile -> "discard"
            state.table.any { it.attackCard == trump || it.defenseCard == trump } -> "table"
            else -> "missing"
        }
        return GameCardZoneSummary(
            playerHandCounts = state.players.map { it.hand.size },
            drawPileCount = state.drawPile.size,
            discardPileCount = state.discardPile.size,
            tableCardCount = state.table.sumOf { 1 + if (it.defenseCard == null) 0 else 1 },
            trumpZone = trumpZone
        )
    }

    fun requireValid(state: GameState) {
        val errors = validate(state)
        require(errors.isEmpty()) {
            "Invalid game state: ${errors.joinToString("; ")}"
        }
    }
}
