package com.durakhelper.ai.model

data class PlayerState(
    val id: String,
    val hand: List<Card>,
    val isUser: Boolean = false
) {
    init {
        require(id.isNotBlank()) { "Player id cannot be blank" }
    }
}
