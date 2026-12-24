package com.durakhelper.ai.model

/** Validation shared by the Android player-name editor and its unit tests. */
object PlayerNameRules {
    const val MAX_LENGTH = 24

    /**
     * Returns a user-facing error, or null when all names are valid.
     * Names are compared case-insensitively after trimming whitespace.
     */
    fun validate(names: List<String>, expectedCount: Int): String? {
        if (names.size != expectedCount) return "Количество имён не совпадает с количеством игроков."
        if (names.any { it.trim().isEmpty() }) return "Имя игрока не может быть пустым."
        if (names.any { it.trim().length > MAX_LENGTH }) return "Имя не должно быть длиннее $MAX_LENGTH символов."
        if (names.map { it.trim().lowercase() }.toSet().size != names.size) {
            return "Имена игроков должны отличаться друг от друга."
        }
        return null
    }
}
