package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.GameState

/** Safe manual card-zone corrections that preserve physical card conservation. */
object GameHandEditor {
    fun moveToHand(state: GameState, playerIndex: Int, card: Card): GameState {
        require(playerIndex in state.players.indices) { "Invalid player index" }
        require(card !in state.players[playerIndex].hand) { "Card is already in this hand" }
        require(state.players.noneIndexedExcept(playerIndex) { card in it.hand }) {
            "Card is held by another player"
        }
        require(state.table.none { it.attackCard == card || it.defenseCard == card }) {
            "Card is currently on the table"
        }
        val fromDrawPile = card in state.drawPile
        val fromDiscardPile = card in state.discardPile
        require(fromDrawPile || fromDiscardPile) {
            "Card must be in the draw pile or discard pile"
        }
        require(!(fromDrawPile && fromDiscardPile)) { "Card appears in multiple zones" }

        val players = state.players.toMutableList()
        players[playerIndex] = players[playerIndex].copy(hand = players[playerIndex].hand + card)
        return state.copy(
            players = players,
            drawPile = if (fromDrawPile) state.drawPile - card else state.drawPile,
            discardPile = if (fromDiscardPile) state.discardPile - card else state.discardPile
        )
    }

    fun moveToDiscard(state: GameState, playerIndex: Int, card: Card): GameState {
        require(playerIndex in state.players.indices) { "Invalid player index" }
        require(card in state.players[playerIndex].hand) { "Card is not in this player's hand" }
        val players = state.players.toMutableList()
        players[playerIndex] = players[playerIndex].copy(hand = players[playerIndex].hand - card)
        return state.copy(players = players, discardPile = state.discardPile + card)
    }

    private inline fun <T> List<T>.noneIndexedExcept(
        excludedIndex: Int,
        predicate: (T) -> Boolean
    ): Boolean = indices.none { it != excludedIndex && predicate(this[it]) }
}
