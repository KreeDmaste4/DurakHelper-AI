package com.durakhelper.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                DurakHelperApp()
            }
        }
    }
}

@Composable
private fun DurakHelperApp() {
    var playerCount by remember { mutableIntStateOf(2) }
    var mode by remember { mutableStateOf(GameMode.BOTH) }
    var use52Cards by remember { mutableStateOf(false) }
    var game by remember { mutableStateOf<GameState?>(null) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF10151D)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "DURAK HELPER AI",
                color = Color(0xFFF5F7FA),
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Помощник для анализа игры в дурака",
                color = Color(0xFF9AA7B7),
                fontSize = 14.sp
            )

            if (game == null) {
                SetupSection(
                    playerCount = playerCount,
                    onPlayerCountChange = { playerCount = it },
                    mode = mode,
                    onModeChange = { mode = it },
                    use52Cards = use52Cards,
                    onDeckChange = { use52Cards = it },
                    onStart = {
                        val deckSize = if (use52Cards) DeckSize.CARDS_52
                            else DeckSize.forPlayers(playerCount)
                        game = GameFactory.create(
                            config = GameConfig(
                                playerCount = playerCount,
                                deckSize = deckSize,
                                mode = mode
                            ),
                            playerIds = (0 until playerCount).map { "Игрок ${it + 1}" },
                            random = Random.Default
                        )
                    }
                )
            } else {
                GameOverview(
                    game = requireNotNull(game),
                    onNewGame = { game = null }
                )
            }
        }
    }
}

@Composable
private fun SetupSection(
    playerCount: Int,
    onPlayerCountChange: (Int) -> Unit,
    mode: GameMode,
    onModeChange: (GameMode) -> Unit,
    use52Cards: Boolean,
    onDeckChange: (Boolean) -> Unit,
    onStart: () -> Unit
) {
    SectionCard(title = "Новая игра") {
        Text("Количество игроков", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (2..6).forEach { count ->
                if (playerCount == count) {
                    Button(onClick = { onPlayerCountChange(count) }) { Text("$count") }
                } else {
                    OutlinedButton(onClick = { onPlayerCountChange(count) }) { Text("$count") }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text("Режим игры", color = Color.White, fontWeight = FontWeight.SemiBold)
        listOf(
            GameMode.BOTH to "Оба режима",
            GameMode.PODKIDNOY to "Подкидной",
            GameMode.PEREVODNOY to "Переводной"
        ).forEach { (value, label) ->
            if (mode == value) {
                Button(onClick = { onModeChange(value) }, modifier = Modifier.fillMaxWidth()) {
                    Text(label)
                }
            } else {
                OutlinedButton(onClick = { onModeChange(value) }, modifier = Modifier.fillMaxWidth()) {
                    Text(label)
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text("Колода", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!use52Cards) {
                Button(onClick = { onDeckChange(false) }) { Text("Авто: ${DeckSize.forPlayers(playerCount).cardCount}") }
            } else {
                OutlinedButton(onClick = { onDeckChange(false) }) { Text("Авто: ${DeckSize.forPlayers(playerCount).cardCount}") }
            }
            Spacer(Modifier.width(8.dp))
            if (use52Cards) {
                Button(onClick = { onDeckChange(true) }) { Text("52 карты") }
            } else {
                OutlinedButton(onClick = { onDeckChange(true) }) { Text("52 карты") }
            }
        }
        Text(
            "Каждому игроку раздаётся по 6 карт. Козырная карта входит в колоду.",
            color = Color(0xFF9AA7B7),
            fontSize = 12.sp
        )

        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
            Text("Начать игру")
        }
    }
}

@Composable
private fun GameOverview(game: GameState, onNewGame: () -> Unit) {
    SectionCard(title = "Стол") {
        Text(
            "Козырь: ${game.trumpSuit?.symbol ?: "—"}",
            color = Color(0xFFFFD166),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text("Карт в колоде: ${game.drawPile.size}", color = Color.White)
        Text("Атакующий: ${game.players[game.attackerIndex].id}", color = Color(0xFFFF7777))
        Text("Защищающийся: ${game.players[game.defenderIndex].id}", color = Color(0xFF71D6A0))
        Text("Фаза: ${phaseLabel(game.phase)}", color = Color.White)

        Spacer(Modifier.height(6.dp))
        Text("Игроки", color = Color.White, fontWeight = FontWeight.SemiBold)
        game.players.forEachIndexed { index, player ->
            Text(
                "${player.id}: ${player.hand.size} карт" +
                    if (index == game.attackerIndex) " • атака" else
                        if (index == game.defenderIndex) " • защита" else "",
                color = Color(0xFFDCE3EC)
            )
        }

        Spacer(Modifier.height(6.dp))
        Text("Ваши карты", color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(
            game.players[game.currentPlayerIndex].hand.joinToString("   "),
            color = Color(0xFFFFD166),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Пока это первый экран: следующим этапом подключим распознавание стола и ручной выбор действий.",
            color = Color(0xFF9AA7B7),
            fontSize = 12.sp
        )
        OutlinedButton(onClick = onNewGame, modifier = Modifier.fillMaxWidth()) {
            Text("Новая игра")
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2430))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

private fun phaseLabel(phase: RoundPhase): String = when (phase) {
    RoundPhase.ATTACK -> "Атака"
    RoundPhase.DEFENSE -> "Защита"
    RoundPhase.THROW_IN -> "Подкидывание"
    RoundPhase.ROUND_FINISHED -> "Раунд завершён"
    RoundPhase.GAME_FINISHED -> "Игра завершена"
}
