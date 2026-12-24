package com.durakhelper.ai

import com.durakhelper.ai.model.*
import com.durakhelper.ai.rules.GameHandEditor
import com.durakhelper.ai.rules.GameStateValidator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GameHandEditorTest {
    private fun game() = GameFactory.create(
        GameConfig(playerCount = 2),
        listOf("p0", "p1"),
        Random(83)
    )

    @Test fun movingCardFromDrawPileToHandPreservesAllCards() {
        val before = game()
        val card = before.drawPile.first()
        val after = GameHandEditor.moveToHand(before, 0, card)
        assertTrue(card in after.players[0].hand)
        assertTrue(card !in after.drawPile)
        assertTrue(GameStateValidator.validate(after).isEmpty())
    }

    @Test fun movingCardFromDiscardToHandPreservesAllCards() {
        val initial = game()
        val card = initial.players[0].hand.first()
        val before = initial.copy(
            players = initial.players.mapIndexed { index, player ->
                if (index == 0) player.copy(hand = player.hand - card) else player
            },
            discardPile = initial.discardPile + card
        )
        val after = GameHandEditor.moveToHand(before, 0, card)
        assertTrue(card in after.players[0].hand)
        assertTrue(card !in after.discardPile)
        assertTrue(GameStateValidator.validate(after).isEmpty())
    }

    @Test fun movingCardOutOfHandPlacesItInDiscard() {
        val before = game()
        val card = before.players[0].hand.first()
        val after = GameHandEditor.moveToDiscard(before, 0, card)
        assertTrue(card !in after.players[0].hand)
        assertTrue(card in after.discardPile)
        assertTrue(GameStateValidator.validate(after).isEmpty())
    }

    @Test fun cannotMoveCardFromAnotherPlayersHand() {
        val before = game()
        val card = before.players[1].hand.first()
        assertFailsWith<IllegalArgumentException> {
            GameHandEditor.moveToHand(before, 0, card)
        }
    }
}
