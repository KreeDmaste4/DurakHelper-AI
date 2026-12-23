package com.durakhelper.ai.model

enum class Suit(val symbol: String, val displayName: String) {
    SPADES("♠", "Пики"), CLUBS("♣", "Трефы"), DIAMONDS("♦", "Бубны"), HEARTS("♥", "Червы")
}

enum class Rank(val strength: Int, val label: String) {
    TWO(2, "2"), THREE(3, "3"), FOUR(4, "4"), FIVE(5, "5"), SIX(6, "6"),
    SEVEN(7, "7"), EIGHT(8, "8"), NINE(9, "9"), TEN(10, "10"),
    JACK(11, "J"), QUEEN(12, "Q"), KING(13, "K"), ACE(14, "A");

    companion object {
        fun forDeckSize(size: DeckSize): List<Rank> = when (size) {
            DeckSize.CARDS_24 -> entries.filter { it.strength >= NINE.strength }
            DeckSize.CARDS_36 -> entries.filter { it.strength >= SIX.strength }
            DeckSize.CARDS_52 -> entries
        }
    }
}

data class Card(val rank: Rank, val suit: Suit) {
    override fun toString(): String = "${rank.label}${suit.symbol}"
}

enum class DeckSize(val cardCount: Int) {
    CARDS_24(24), CARDS_36(36), CARDS_52(52);

    companion object {
        fun forPlayers(playerCount: Int, handLimit: Int = 6): DeckSize {
            require(playerCount in GameConfig.MIN_PLAYERS..GameConfig.MAX_PLAYERS)
            require(handLimit > 0)
            val requiredCards = playerCount * handLimit + 1
            return entries.firstOrNull { it.cardCount >= requiredCards }
                ?: throw IllegalArgumentException("No supported deck can deal $handLimit cards to $playerCount players")
        }
    }
}
