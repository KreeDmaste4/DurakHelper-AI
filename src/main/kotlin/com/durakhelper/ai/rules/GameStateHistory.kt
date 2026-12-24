package com.durakhelper.ai.rules

import com.durakhelper.ai.model.GameState

/**
 * Immutable, bounded undo/redo history.
 * Undo snapshots and redo snapshots are stored oldest-to-newest.
 */
class GameStateHistory private constructor(
    private val snapshots: List<GameState>,
    private val redoSnapshots: List<GameState>,
    private val limit: Int
) {
    val canUndo: Boolean
        get() = snapshots.isNotEmpty()

    val canRedo: Boolean
        get() = redoSnapshots.isNotEmpty()

    val size: Int
        get() = snapshots.size

    fun allSnapshots(): List<GameState> = snapshots.toList()

    fun allRedoSnapshots(): List<GameState> = redoSnapshots.toList()

    fun record(state: GameState): GameStateHistory =
        GameStateHistory((snapshots + state).takeLast(limit), emptyList(), limit)

    /** Moves the current state to the redo stack and returns the previous snapshot. */
    fun undo(currentState: GameState): Pair<GameStateHistory, GameState?> {
        if (snapshots.isEmpty()) return this to null
        return GameStateHistory(
            snapshots.dropLast(1),
            (redoSnapshots + currentState).takeLast(limit),
            limit
        ) to snapshots.last()
    }

    /** Moves the current state to the undo stack and returns the next snapshot. */
    fun redo(currentState: GameState): Pair<GameStateHistory, GameState?> {
        if (redoSnapshots.isEmpty()) return this to null
        return GameStateHistory(
            (snapshots + currentState).takeLast(limit),
            redoSnapshots.dropLast(1),
            limit
        ) to redoSnapshots.last()
    }

    companion object {
        fun create(limit: Int = 30): GameStateHistory {
            require(limit > 0) { "History limit must be positive" }
            return GameStateHistory(emptyList(), emptyList(), limit)
        }

        fun restore(
            snapshots: List<GameState>,
            redoSnapshots: List<GameState> = emptyList(),
            limit: Int = 30
        ): GameStateHistory {
            require(limit > 0) { "History limit must be positive" }
            return GameStateHistory(
                snapshots.takeLast(limit),
                redoSnapshots.takeLast(limit),
                limit
            )
        }
    }
}
