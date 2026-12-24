package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit

/**
 * Describes only the supplied hand. It does not inspect hidden opponent cards
 * or attempt to predict the result of a round.
 */
data class HandAnalysisSummary(
    val cardCount: Int,
    val trumpCount: Int,
    val highCardCount: Int,
    val pairedRanks: List<Rank>,
    val suitCounts: Map<Suit, Int>
)

object HandAnalysis {
    fun analyze(hand: List<Card>, trumpSuit: Suit?): HandAnalysisSummary {
        require(hand.size == hand.toSet().size) { "A hand cannot contain duplicate cards" }

        val rankCounts = hand.groupingBy { it.rank }.eachCount()
        return HandAnalysisSummary(
            cardCount = hand.size,
            trumpCount = if (trumpSuit == null) 0 else hand.count { it.suit == trumpSuit },
            highCardCount = hand.count { it.rank.strength >= Rank.QUEEN.strength },
            pairedRanks = rankCounts
                .filterValues { it >= 2 }
                .keys
                .sortedBy { it.strength },
            suitCounts = Suit.entries.associateWith { suit ->
                hand.count { it.suit == suit }
            }
        )
    }
}
