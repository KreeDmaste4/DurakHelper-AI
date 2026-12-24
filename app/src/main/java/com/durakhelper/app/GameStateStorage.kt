package com.durakhelper.app

import android.content.Context
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.Card
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type
import com.google.gson.Gson

/**
 * Persists the complete current game state locally on the device.
 * No game information is sent to a server.
 */
internal object GameStateStorage {
    private const val PREFERENCES_NAME = "durak_helper_game"
    private const val GAME_KEY = "saved_game"
    private const val KNOWN_HANDS_KEY = "known_opponent_hands"

    private val gson = Gson()

    fun load(context: Context): GameState? {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val savedJson = preferences.getString(GAME_KEY, null) ?: return null
        return runCatching {
            gson.fromJson(savedJson, GameState::class.java)
        }.getOrNull() ?: run {
            clear(context)
            null
        }
    }

    fun save(context: Context, game: GameState) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(GAME_KEY, gson.toJson(game))
            .apply()
    }

    fun loadKnownOpponentHands(context: Context): Map<Int, List<Card>> {
        val json = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(KNOWN_HANDS_KEY, null) ?: return emptyMap()
        return GameStateCodec.decodeKnownOpponentHands(json) ?: emptyMap()
    }

    fun saveKnownOpponentHands(context: Context, hands: Map<Int, List<Card>>) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KNOWN_HANDS_KEY, GameStateCodec.encodeKnownOpponentHands(hands))
            .apply()
    }

    fun clearKnownOpponentHands(context: Context) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KNOWN_HANDS_KEY)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(GAME_KEY)
            .apply()
    }
}

/** Small codec kept separate so the persistence format can be tested without Android storage. */
internal object GameStateCodec {
    private val gson = Gson()

    fun encode(game: GameState): String = gson.toJson(game)

    fun decode(json: String): GameState? = runCatching {
        gson.fromJson(json, GameState::class.java)
    }.getOrNull()

    fun encodeKnownOpponentHands(hands: Map<Int, List<Card>>): String = gson.toJson(hands)

    fun decodeKnownOpponentHands(json: String): Map<Int, List<Card>>? = runCatching {
        val type: Type = object : TypeToken<Map<Int, List<Card>>>() {}.type
        gson.fromJson<Map<Int, List<Card>>>(json, type)
    }.getOrNull()
}
