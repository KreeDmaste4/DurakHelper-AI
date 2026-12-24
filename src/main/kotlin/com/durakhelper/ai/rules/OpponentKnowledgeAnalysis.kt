package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Suit

/** Describes how much of an opponent's hand has been explicitly observed. */
data class OpponentKnowledgeSummary(
    val handSize: Int,
    val knownCount: Int,
    val unknownCount: Int,
    val coveragePercent: Int,
    val knownTrumpCount: Int
)

object OpponentKnowledgeAnalysis {
    fun analyze(handSize: Int, knownCards: List<Card>, trumpSuit: Suit?): OpponentKnowledgeSummary {
        require(handSize >= 0) { "Hand size cannot be negative" }
        require(knownCards.size == knownCards.toSet().size) { "Known cards cannot contain duplicates" }
        require(knownCards.size <= handSize) { "Known cards cannot exceed the opponent hand size" }

        val knownCount = knownCards.size
        return OpponentKnowledgeSummary(
            handSize = handSize,
            knownCount = knownCount,
            unknownCount = handSize - knownCount,
            coveragePercent = if (handSize == 0) 100 else knownCount * 100 / handSize,
            knownTrumpCount = if (trumpSuit == null) 0 else knownCards.count { it.suit == trumpSuit }
        )
    }
}
