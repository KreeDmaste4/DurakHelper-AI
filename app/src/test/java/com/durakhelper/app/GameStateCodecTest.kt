package com.durakhelper.app

import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.RoundPhase
import com.durakhelper.ai.rules.GameEngine
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GameStateCodecTest {
    @Test
    fun roundTripPreservesFreshGame() {
        val game = GameFactory.create(
            config = GameConfig(playerCount = 4, mode = GameMode.PEREVODNOY),
            playerIds = listOf("Игрок 1", "Игрок 2", "Игрок 3", "Игрок 4"),
            random = Random(42)
        )

        assertEquals(game, GameStateCodec.decode(GameStateCodec.encode(game)))
    }

    @Test
    fun roundTripPreservesActiveRoundAndTable() {
        val initial = GameFactory.create(
            config = GameConfig(playerCount = 2),
            playerIds = listOf("Игрок 1", "Игрок 2"),
            random = Random(7)
        )
        val attackingCard = initial.players[initial.attackerIndex].hand.first()
        val afterAttack = GameEngine.attack(initial, attackingCard)

        assertEquals(RoundPhase.DEFENSE, afterAttack.phase)
        val restored = GameStateCodec.decode(GameStateCodec.encode(afterAttack))
        assertNotNull(restored)
        assertEquals(afterAttack, restored)
    }

    @Test
    fun invalidSavedDataReturnsNull() {
        assertNull(GameStateCodec.decode("{not-valid-json"))
    }
}
