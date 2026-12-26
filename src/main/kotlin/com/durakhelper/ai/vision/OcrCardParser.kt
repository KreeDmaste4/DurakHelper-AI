package com.durakhelper.ai.vision

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit

/**
 * Conservative parser for one OCR text region at a time.
 * The game uses a 24-card deck: 9, 10, Jack, Queen, King and Ace.
 * Cyrillic-looking face-card glyphs are accepted because the game artwork
 * prints В / Д / К / Т on the card corners.
 */
object OcrCardParser {
    private val rankAliases = mapOf(
        "9" to Rank.NINE,
        "10" to Rank.TEN,
        "T" to Rank.TEN,
        "J" to Rank.JACK, "B" to Rank.JACK, "В" to Rank.JACK,
        "Q" to Rank.QUEEN, "D" to Rank.QUEEN, "Д" to Rank.QUEEN,
        "K" to Rank.KING, "К" to Rank.KING,
        "A" to Rank.ACE, "Т" to Rank.ACE
    )

    private val rankPattern = Regex("10|[2-9]|[TJBВQDДKКAА]", RegexOption.IGNORE_CASE)

    /** Parses a single card crop / OCR line, never a whole busy screen. */
    fun parse(text: String): List<Card> {
        val normalized = text.uppercase()
        val tokens = rankPattern.findAll(normalized).map { it.value }.toList()
        val suits = buildList {
            if ('♠' in text || '♤' in text) add(Suit.SPADES)
            if ('♣' in text || '♧' in text) add(Suit.CLUBS)
            if ('♦' in text || '♢' in text) add(Suit.DIAMONDS)
            if ('♥' in text || '♡' in text) add(Suit.HEARTS)
        }
        if (tokens.size != 1 || suits.size != 1) return emptyList()
        val rank = rankAliases[tokens.single()] ?: return emptyList()
        if (rank !in listOf(Rank.NINE, Rank.TEN, Rank.JACK, Rank.QUEEN, Rank.KING, Rank.ACE)) {
            return emptyList()
        }
        return listOf(Card(rank, suits.single()))
    }


    /** Reads only the rank glyph printed in a single card corner. */
    fun parseRank(text: String): Rank? {
        val token = text.uppercase()
            .replace("Ё", "Е")
            .filter { it.isLetterOrDigit() }
        val rank = when (token) {
            "9" -> Rank.NINE
            "10" -> Rank.TEN
            "B", "В", "J" -> Rank.JACK
            "D", "Д", "Q" -> Rank.QUEEN
            "K", "К" -> Rank.KING
            "T", "Т", "A" -> Rank.ACE
            else -> null
        }
        return rank?.takeIf {
            it in listOf(Rank.NINE, Rank.TEN, Rank.JACK, Rank.QUEEN, Rank.KING, Rank.ACE)
        }
    }

    /** Parses separate OCR lines independently, avoiding rank collisions across cards. */
    fun parseLines(lines: List<String>): List<Card> =
        lines.flatMap(::parse).distinct()
}
