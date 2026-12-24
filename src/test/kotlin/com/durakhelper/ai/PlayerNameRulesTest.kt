package com.durakhelper.ai

import com.durakhelper.ai.model.PlayerNameRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerNameRulesTest {
    @Test
    fun acceptsUniqueTrimmedNames() {
        assertNull(PlayerNameRules.validate(listOf("  Я  ", "Соперник"), 2))
    }

    @Test
    fun rejectsDuplicateNamesIgnoringCase() {
        assertEquals(
            "Имена игроков должны отличаться друг от друга.",
            PlayerNameRules.validate(listOf("Alex", " alex "), 2)
        )
    }

    @Test
    fun rejectsBlankAndOverlongNames() {
        assertEquals(
            "Имя игрока не может быть пустым.",
            PlayerNameRules.validate(listOf(" ", "Игрок 2"), 2)
        )
        assertEquals(
            "Имя не должно быть длиннее 24 символов.",
            PlayerNameRules.validate(listOf("x".repeat(25), "Игрок 2"), 2)
        )
    }

    @Test
    fun rejectsWrongNumberOfNames() {
        assertEquals(
            "Количество имён не совпадает с количеством игроков.",
            PlayerNameRules.validate(listOf("Один"), 2)
        )
    }
}
