package com.durakhelper.ai.rules

import com.durakhelper.ai.model.GameState

/**
 * Immutable, bounded history of game snapshots used to undo accidental actions.
 * Each snapshot is the state immediately before an action was applied.
 */
class GameStateHistory private constructor(
    private val snapshots: List<GameState>,
    private val limit: Int
) {
    val canUndo: Boolean
        get() = snapshots.isNotEmpty()

    val size: Int
        get() = snapshots.size

    /** Returns immutable snapshots in oldest-to-newest order for local persistence. */
    fun allSnapshots(): List<GameState> = snapshots.toList()

    fun record(state: GameState): GameStateHistory =
        GameStateHistory((snapshots + state).takeLast(limit), limit)

    /** Returns the updated history and the previous state, or null when empty. */
    fun undo(): Pair<GameStateHistory, GameState?> {
        if (snapshots.isEmpty()) return this to null
        return GameStateHistory(snapshots.dropLast(1), limit) to snapshots.last()
    }

    companion object {
        fun create(limit: Int = 30): GameStateHistory {
            require(limit > 0) { "History limit must be positive" }
            return GameStateHistory(emptyList(), limit)
        }
    }
}
