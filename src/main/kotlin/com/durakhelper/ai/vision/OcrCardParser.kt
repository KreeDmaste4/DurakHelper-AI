package com.durakhelper.ai.vision

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit

/**
 * Conservative parser for rank/suit symbols already extracted by OCR.
 * It only emits a card when both a rank and a suit symbol are present.
 */
object OcrCardParser {
    private val rankAliases = mapOf(
        "2" to Rank.TWO, "3" to Rank.THREE, "4" to Rank.FOUR,
        "5" to Rank.FIVE, "6" to Rank.SIX, "7" to Rank.SEVEN,
        "8" to Rank.EIGHT, "9" to Rank.NINE, "10" to Rank.TEN,
        "T" to Rank.TEN, "J" to Rank.JACK, "Q" to Rank.QUEEN,
        "K" to Rank.KING, "A" to Rank.ACE
    )

    fun parse(text: String): List<Card> {
        val result = linkedSetOf<Card>()
        val tokens = Regex("10|[2-9]|[TJQKA]", RegexOption.IGNORE_CASE)
            .findAll(text.uppercase())
            .map { it.value }
            .toList()
        val suits = buildList {
            if ('♠' in text) add(Suit.SPADES)
            if ('♣' in text) add(Suit.CLUBS)
            if ('♦' in text) add(Suit.DIAMONDS)
            if ('♥' in text) add(Suit.HEARTS)
        }
        if (tokens.size == 1 && suits.size == 1) {
            val rank = rankAliases[tokens.single()]
            if (rank != null) result.add(Card(rank, suits.single()))
        }
        return result.toList()
    }
}
