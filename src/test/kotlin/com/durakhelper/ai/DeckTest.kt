package com.durakhelper.ai

import com.durakhelper.ai.model.DeckFactory
import com.durakhelper.ai.model.DeckSize
import kotlin.test.Test
import kotlin.test.assertEquals

class DeckTest {
    @Test fun deckSizesAreCorrectAndCardsUnique() {
        for (size in DeckSize.entries) {
            val deck = DeckFactory.create(size, shuffle = false)
            assertEquals(size.cardCount, deck.size)
            assertEquals(deck.size, deck.toSet().size)
        }
    }
}
