package com.durakhelper.ai.rules

import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Suit

object CardRules {
    fun canBeat(defense: Card, attack: Card, trumpSuit: Suit): Boolean {
        if (defense.suit == attack.suit) return defense.rank.strength > attack.rank.strength
        return defense.suit == trumpSuit && attack.suit != trumpSuit
    }
}
