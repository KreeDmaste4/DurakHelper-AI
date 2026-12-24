package com.durakhelper.app

import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.model.RoundPhase
import com.durakhelper.ai.rules.GameEngine
import com.durakhelper.ai.rules.GameStateHistory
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
    fun knownOpponentHandsRoundTripPreservesPlayerIndexesAndCards() {
        val knownHands = mapOf(
            1 to listOf(Card(Rank.ACE, Suit.SPADES), Card(Rank.KING, Suit.HEARTS)),
            3 to listOf(Card(Rank.SEVEN, Suit.CLUBS))
        )

        assertEquals(
            knownHands,
            GameStateCodec.decodeKnownOpponentHands(GameStateCodec.encodeKnownOpponentHands(knownHands))
        )
    }

    @Test
    fun historyRoundTripPreservesSnapshotsInOrder() {
        val first = GameFactory.create(
            config = GameConfig(playerCount = 2),
            playerIds = listOf("Игрок 1", "Игрок 2"),
            random = Random(101)
        )
        val second = GameEngine.attack(first, first.players[first.attackerIndex].hand.first())
        val snapshots = listOf(first, second)

        assertEquals(snapshots, GameStateCodec.decodeHistory(GameStateCodec.encodeHistory(snapshots)))
    }

    @Test
    fun undoAndRedoRestoreStatesInOrder() {
        val first = GameFactory.create(
            config = GameConfig(playerCount = 2),
            playerIds = listOf("Игрок 1", "Игрок 2"),
            random = Random(202)
        )
        val second = GameEngine.attack(first, first.players[first.attackerIndex].hand.first())
        val history = GameStateHistory.create().record(first)

        val (afterUndo, undoneState) = history.undo(second)
        assertEquals(first, undoneState)
        assertEquals(false, afterUndo.canUndo)
        assertEquals(true, afterUndo.canRedo)

        val (afterRedo, redoneState) = afterUndo.redo(first)
        assertEquals(second, redoneState)
        assertEquals(true, afterRedo.canUndo)
        assertEquals(false, afterRedo.canRedo)
    }

    @Test
    fun recordingNewActionClearsRedoHistory() {
        val first = GameFactory.create(
            config = GameConfig(playerCount = 2),
            playerIds = listOf("Игрок 1", "Игрок 2"),
            random = Random(303)
        )
        val second = GameEngine.attack(first, first.players[first.attackerIndex].hand.first())
        val historyWithRedo = GameStateHistory.create().record(first).undo(second).first

        assertEquals(true, historyWithRedo.canRedo)
        assertEquals(false, historyWithRedo.record(first).canRedo)
    }

    @Test
    fun invalidHistoryDataReturnsNull() {
        assertNull(GameStateCodec.decodeHistory("{not-valid-json"))
    }

    @Test
    fun invalidKnownOpponentHandsDataReturnsNull() {
        assertNull(GameStateCodec.decodeKnownOpponentHands("{not-valid-json"))
    }

    @Test
    fun invalidSavedDataReturnsNull() {
        assertNull(GameStateCodec.decode("{not-valid-json"))
    }
}
