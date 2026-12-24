package com.durakhelper.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.DeckSize
import com.durakhelper.ai.model.GameConfig
import com.durakhelper.ai.model.GameFactory
import com.durakhelper.ai.model.GameMode
import com.durakhelper.ai.model.PlayerNameRules
import com.durakhelper.ai.model.GameState
import com.durakhelper.ai.model.RoundPhase
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.vision.OcrCardParser
import com.durakhelper.ai.rules.GameEngine
import com.durakhelper.ai.rules.GameHandEditor
import com.durakhelper.ai.rules.HandAnalysis
import com.durakhelper.ai.rules.OpponentKnowledgeAnalysis
import com.durakhelper.ai.rules.GameAdvisor
import com.durakhelper.ai.rules.GameStateValidator
import com.durakhelper.ai.rules.GameStateHistory
import com.durakhelper.ai.rules.MoveRecommendation
import com.durakhelper.ai.rules.LegalMoveGenerator
import com.durakhelper.ai.rules.MoveType
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    private var latestFrame by mutableStateOf<Bitmap?>(null)
    private var captureActive by mutableStateOf(false)
    private var recognizedText by mutableStateOf<List<String>>(emptyList())
    private var recognizedCards by mutableStateOf<List<Card>>(emptyList())
    private var ocrStatus by mutableStateOf("Ожидание кадра")
    private var receiverRegistered = false
    private val recognitionInProgress = AtomicBoolean(false)
    private var lastRecognitionAt = 0L
    private var analysisFramesSeen = 0
    private var analysisRunning = false
    private val analysisPrefs by lazy { getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE) }
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
            else startService(serviceIntent)
            captureActive = true
            ocrStatus = "Захват запущен, ожидаю изображение"
        }
    }

    private val frameReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ScreenCaptureService.ACTION_FRAME -> {
                    val path = intent.getStringExtra(ScreenCaptureService.EXTRA_FRAME_PATH)
                    if (path != null) {
                        BitmapFactory.decodeFile(path)?.let { bitmap ->
                            latestFrame = bitmap
                            if (analysisRunning && analysisPrefs.getBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)) recognizeFrame(bitmap)
                        }
                    }
                }
                ScreenCaptureService.ACTION_STOPPED -> {
                    captureActive = false
                    analysisRunning = false
                    analysisFramesSeen = 0
                    ocrStatus = "Захват остановлен"
                }
                OverlayService.ACTION_ANALYSIS_STATE_CHANGED -> {
                    analysisRunning = analysisPrefs.getBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)
                    analysisFramesSeen = 0
                    recognizedCards = emptyList()
                    recognizedText = emptyList()
                    ocrStatus = if (analysisRunning) "Подготовка анализа: ожидаю игровые кадры…" else "Анализ на паузе. Захват экрана продолжает работать."
                }
            }
        }
    }

    private fun recognizeFrame(bitmap: Bitmap) {
        val now = System.currentTimeMillis()
        if (now - lastRecognitionAt < 1500L || !recognitionInProgress.compareAndSet(false, true)) return
        lastRecognitionAt = now
        ocrStatus = if (analysisFramesSeen < 3) "Первичное сканирование игрового стола…" else "Обновляю состояние игры…"
        val input = InputImage.fromBitmap(bitmap, 0)
        textRecognizer.process(input)
            .addOnSuccessListener { result ->
                recognizedCards = OcrCardParser.parse(result.text)
                recognizedText = result.textBlocks.flatMap { block ->
                    block.lines.map { line ->
                        val bounds = line.boundingBox
                        if (bounds == null) line.text
                        else "${line.text}  [x:${bounds.left}, y:${bounds.top}]"
                    }
                }.take(30)
                analysisFramesSeen += 1
                analysisPrefs.edit()
                    .putInt(OverlayService.KEY_FRAMES_SCANNED, analysisFramesSeen)
                    .putString(OverlayService.KEY_ANALYSIS_STATUS, if (analysisFramesSeen < 3) "Первичное сканирование: ${analysisFramesSeen}/3" else "Анализ активен • кадров проверено: ${analysisFramesSeen}")
                    .apply()
                ocrStatus = when {
                    analysisFramesSeen < 3 -> "Первичное сканирование: кадр ${analysisFramesSeen}/3"
                    recognizedText.isEmpty() -> "Анализ активен. Текст на текущем кадре не найден."
                    else -> "Анализ активен. Найдено текстовых фрагментов: ${recognizedText.size}"
                }
            }
            .addOnFailureListener { error ->
                ocrStatus = "Ошибка распознавания: ${error.localizedMessage ?: "неизвестно"}"
            }
            .addOnCompleteListener {
                recognitionInProgress.set(false)
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val filter = IntentFilter().apply {
            addAction(ScreenCaptureService.ACTION_FRAME)
            addAction(ScreenCaptureService.ACTION_STOPPED)
            addAction(OverlayService.ACTION_ANALYSIS_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(frameReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(frameReceiver, filter)
        }
        receiverRegistered = true
        analysisRunning = analysisPrefs.getBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)
        setContent {
            MaterialTheme {
                DurakHelperApp(
                    latestFrame = latestFrame,
                    captureActive = captureActive,
                    recognizedText = recognizedText,
                    recognizedCards = recognizedCards,
                    ocrStatus = ocrStatus,
                    onEnableOverlay = {
                        if (Settings.canDrawOverlays(this)) startService(Intent(this, OverlayService::class.java))
                        else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    },
                    onStartCapture = {
                        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        captureLauncher.launch(manager.createScreenCaptureIntent())
                    },
                    onStopCapture = {
                        analysisPrefs.edit().putBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false).apply()
                        analysisRunning = false
                        stopService(Intent(this, ScreenCaptureService::class.java))
                        captureActive = false
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(frameReceiver)
            receiverRegistered = false
        }
        textRecognizer.close()
        super.onDestroy()
    }
}

@Composable
private fun DurakHelperApp(
    latestFrame: Bitmap?,
    captureActive: Boolean,
    recognizedText: List<String>,
    recognizedCards: List<Card>,
    ocrStatus: String,
    onEnableOverlay: () -> Unit,
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit
) {
    val context = LocalContext.current
    var playerCount by remember { mutableIntStateOf(2) }
    var mode by remember { mutableStateOf(GameMode.BOTH) }
    var use52Cards by remember { mutableStateOf(false) }
    var game by remember { mutableStateOf(GameStateStorage.load(context)) }
    val manuallySelectedCards = remember { mutableStateListOf<Card>() }
    var selectedRank by remember { mutableStateOf(Rank.ACE) }
    var selectedSuit by remember { mutableStateOf(Suit.SPADES) }

    Surface(Modifier.fillMaxSize(), color = Color(0xFF10151D)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text("DURAK HELPER AI", color = Color(0xFFF5F7FA), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Text("Помощник для анализа игры в дурака • режим 1 на 1", color = Color(0xFF9AA7B7), fontSize = 14.sp)
            OverlayControlSection(onEnableOverlay)
            ScreenCaptureSection(
                latestFrame, captureActive, recognizedText, recognizedCards, ocrStatus,
                onStartCapture, onStopCapture,
                selectedCards = manuallySelectedCards,
                availableRanks = Rank.forDeckSize(if (use52Cards) DeckSize.CARDS_52 else DeckSize.forPlayers(playerCount)),
                onAddRecognizedCard = { card ->
                    if (card !in manuallySelectedCards && manuallySelectedCards.size < 6 &&
                        card.rank in Rank.forDeckSize(if (use52Cards) DeckSize.CARDS_52 else DeckSize.forPlayers(playerCount))) {
                        manuallySelectedCards.add(card)
                    }
                }
            )
            ManualCardSection(
                cards = manuallySelectedCards,
                availableRanks = Rank.forDeckSize(if (use52Cards) DeckSize.CARDS_52 else DeckSize.forPlayers(playerCount)),
                selectedRank = selectedRank,
                selectedSuit = selectedSuit,
                onRankChange = { selectedRank = it },
                onSuitChange = { selectedSuit = it },
                onAdd = { val card = Card(selectedRank, selectedSuit); if (card !in manuallySelectedCards) manuallySelectedCards.add(card) },
                onRemove = { manuallySelectedCards.remove(it) },
                onClear = { manuallySelectedCards.clear() }
            )

            if (game == null) {
                SetupSection(
                    playerCount, mode, { mode = it },
                    use52Cards, { use52Cards = it }
                ) {
                    val deckSize = if (use52Cards) DeckSize.CARDS_52 else DeckSize.forPlayers(playerCount)
                    val newGame = GameFactory.create(
                        config = GameConfig(playerCount = playerCount, deckSize = deckSize, mode = mode),
                        playerIds = (0 until playerCount).map { "Игрок ${it + 1}" },
                        random = Random.Default,
                        knownHands = if (manuallySelectedCards.isEmpty()) emptyMap()
                        else mapOf(0 to manuallySelectedCards.toList())
                    )
                    game = newGame
                    GameStateStorage.save(context, newGame)
                }
            } else GameOverview(
                requireNotNull(game),
                onGameChange = {
                    game = it
                    GameStateStorage.save(context, it)
                },
                onNewGame = {
                    game = null
                    GameStateStorage.clear(context)
                    GameStateStorage.clearKnownOpponentHands(context)
                }
            )
        }
    }
}

@Composable
private fun OverlayControlSection(onEnableOverlay: () -> Unit) {
    SectionCard("Плавающая панель поверх игры") {
        Text("Разреши показ поверх других окон, затем вернись сюда и нажми кнопку. Плашку D можно перетаскивать.", color = Color(0xFFB9C5D3), fontSize = 12.sp)
        Button(onClick = onEnableOverlay, modifier = Modifier.fillMaxWidth()) { Text("Включить игровую плашку") }
    }
}

@Composable
private fun ScreenCaptureSection(
    latestFrame: Bitmap?,
    captureActive: Boolean,
    recognizedText: List<String>,
    recognizedCards: List<Card>,
    ocrStatus: String,
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    selectedCards: List<Card>,
    availableRanks: List<Rank>,
    onAddRecognizedCard: (Card) -> Unit
) {
    SectionCard("Захват и анализ экрана") {
        Text(
            if (captureActive) "Захват включён. Анализ пока не запускается сам — нажми СТАРТ в плавающей панели."
            else "Сначала разреши Android захватить игровой экран. Анализ запускается отдельно из боковой панели.",
            color = Color(0xFFB9C5D3), fontSize = 13.sp
        )
        if (captureActive) {
            OutlinedButton(onClick = onStopCapture, modifier = Modifier.fillMaxWidth()) { Text("Остановить захват") }
        } else {
            Button(onClick = onStartCapture, modifier = Modifier.fillMaxWidth()) { Text("Разрешить захват экрана") }
        }
        Text(ocrStatus, color = Color(0xFF71D6A0), fontWeight = FontWeight.SemiBold)
        if (latestFrame != null) {
            Text("Последний кадр", color = Color.White, fontWeight = FontWeight.SemiBold)
            Image(latestFrame.asImageBitmap(), "Последний кадр захваченного экрана", Modifier.fillMaxWidth())
        } else {
            Text("Здесь появится изображение игрового экрана.", color = Color(0xFF7F8B99), fontSize = 12.sp)
        }
        Text("Кандидаты распознанных карт", color = Color.White, fontWeight = FontWeight.SemiBold)
        if (recognizedCards.isEmpty()) {
            Text("Пока нет уверенно распознанных карт. Нужны одновременно значение и символ масти.", color = Color(0xFF7F8B99), fontSize = 12.sp)
        } else {
            recognizedCards.forEach { card ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(card.toString(), color = Color(0xFFFFD166), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    val alreadySelected = card in selectedCards
                    OutlinedButton(
                        onClick = { onAddRecognizedCard(card) },
                        enabled = !alreadySelected && selectedCards.size < 6 && card.rank in availableRanks
                    ) { Text(if (alreadySelected) "Добавлена" else "В руку") }
                }
            }
        }
        Text("Распознанный текст", color = Color.White, fontWeight = FontWeight.SemiBold)
        if (recognizedText.isEmpty()) {
            Text("Пока ничего не найдено.", color = Color(0xFF7F8B99), fontSize = 12.sp)
        } else {
            recognizedText.forEach { line ->
                Text("• $line", color = Color(0xFFDCE3EC), fontSize = 13.sp)
            }
        }
        Text(
            "Распознавание карт пока экспериментальное: карта показывается только если OCR одновременно прочитал её значение и символ масти.",
            color = Color(0xFF9AA7B7), fontSize = 12.sp
        )
    }
}

@Composable
private fun ManualCardSection(
    cards: List<Card>, availableRanks: List<Rank>, selectedRank: Rank, selectedSuit: Suit,
    onRankChange: (Rank) -> Unit, onSuitChange: (Suit) -> Unit,
    onAdd: () -> Unit, onRemove: (Card) -> Unit, onClear: () -> Unit
) {
    SectionCard("Ручной выбор карт") {
        Text("Если распознавание ошиблось или карта не попала в OCR, добавь её вручную. Повторно добавить одну и ту же карту нельзя.", color = Color(0xFF9AA7B7), fontSize = 12.sp)
        Text("Достоинство", color = Color.White, fontWeight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            availableRanks.chunked(7).forEach { rowRanks ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    rowRanks.forEach { rank ->
                        if (rank == selectedRank) Button(onClick = { onRankChange(rank) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { Text(rank.label) }
                        else OutlinedButton(onClick = { onRankChange(rank) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { Text(rank.label) }
                    }
                }
            }
        }
        Text("Масть", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Suit.entries.forEach { suit ->
                val label = "${suit.symbol} ${suit.displayName}"
                if (suit == selectedSuit) Button(onClick = { onSuitChange(suit) }) { Text(label) }
                else OutlinedButton(onClick = { onSuitChange(suit) }) { Text(label) }
            }
        }
        Button(
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
            enabled = Card(selectedRank, selectedSuit) !in cards && cards.size < 6
        ) { Text("Добавить ${selectedRank.label}${selectedSuit.symbol}") }
        Text("Эти карты попадут в руку Игрока 1. Если выбрано меньше шести, остальные карты будут розданы автоматически.", color = Color(0xFF9AA7B7), fontSize = 12.sp)
        Text("Выбранные карты: ${cards.size}", color = Color.White, fontWeight = FontWeight.SemiBold)
        if (cards.isEmpty()) Text("Пока карты не выбраны.", color = Color(0xFF7F8B99), fontSize = 12.sp)
        else {
            cards.forEach { card ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(card.toString(), color = Color(0xFFFFD166), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { onRemove(card) }) { Text("Убрать") }
                }
            }
            OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Очистить список") }
        }
    }
}

@Composable
private fun SetupSection(
    playerCount: Int,
    mode: GameMode,
    onModeChange: (GameMode) -> Unit,
    use52Cards: Boolean,
    onDeckChange: (Boolean) -> Unit,
    onStart: () -> Unit
) {
    SectionCard("Новая игра") {
        Text("Режим игры: 1 на 1", color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("Режим игры", color = Color.White, fontWeight = FontWeight.SemiBold)
        listOf(GameMode.BOTH to "Оба режима", GameMode.PODKIDNOY to "Подкидной", GameMode.PEREVODNOY to "Переводной")
            .forEach { (value, label) ->
                if (mode == value) Button(onClick = { onModeChange(value) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                else OutlinedButton(onClick = { onModeChange(value) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            }
        Spacer(Modifier.height(4.dp))
        Text("Колода", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!use52Cards) Button(onClick = { onDeckChange(false) }) { Text("Авто: ${DeckSize.forPlayers(playerCount).cardCount}") }
            else OutlinedButton(onClick = { onDeckChange(false) }) { Text("Авто: ${DeckSize.forPlayers(playerCount).cardCount}") }
            Spacer(Modifier.width(8.dp))
            if (use52Cards) Button(onClick = { onDeckChange(true) }) { Text("52 карты") }
            else OutlinedButton(onClick = { onDeckChange(true) }) { Text("52 карты") }
        }
        Text("Каждому игроку раздаётся по 6 карт. Козырная карта входит в колоду.", color = Color(0xFF9AA7B7), fontSize = 12.sp)
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Начать игру") }
    }
}

@Composable
private fun GameOverview(
    game: GameState,
    onGameChange: (GameState) -> Unit,
    onNewGame: () -> Unit
) {
    val context = LocalContext.current
    var knownOpponentHands by remember(game.config.playerCount) {
        mutableStateOf(GameStateStorage.loadKnownOpponentHands(context))
    }
    var history by remember(game.config.playerCount, game.config.deckSize, game.config.mode) {
        mutableStateOf(
            GameStateHistory.restore(
                snapshots = GameStateStorage.loadHistory(context),
                redoSnapshots = GameStateStorage.loadRedoHistory(context),
                limit = 30
            )
        )
    }
    val updateGame: (GameState) -> Unit = { next ->
        if (next != game) {
            history = history.record(game)
            GameStateStorage.saveHistory(context, history.allSnapshots(), history.allRedoSnapshots())
            val reconciledKnowledge = OpponentKnowledgeAnalysis.reconcile(next, knownOpponentHands)
            if (reconciledKnowledge != knownOpponentHands) {
                knownOpponentHands = reconciledKnowledge
                GameStateStorage.saveKnownOpponentHands(context, reconciledKnowledge)
            }
            onGameChange(next)
        }
    }
    val undoLastAction: () -> Unit = {
        val (updatedHistory, previousState) = history.undo(game)
        history = updatedHistory
        GameStateStorage.saveHistory(context, history.allSnapshots(), history.allRedoSnapshots())
        previousState?.let { restored ->
            val reconciledKnowledge = OpponentKnowledgeAnalysis.reconcile(restored, knownOpponentHands)
            knownOpponentHands = reconciledKnowledge
            GameStateStorage.saveKnownOpponentHands(context, reconciledKnowledge)
            onGameChange(restored)
        }
    }
    val redoLastAction: () -> Unit = {
        val (updatedHistory, nextState) = history.redo(game)
        history = updatedHistory
        GameStateStorage.saveHistory(context, history.allSnapshots(), history.allRedoSnapshots())
        nextState?.let { restored ->
            val reconciledKnowledge = OpponentKnowledgeAnalysis.reconcile(restored, knownOpponentHands)
            knownOpponentHands = reconciledKnowledge
            GameStateStorage.saveKnownOpponentHands(context, reconciledKnowledge)
            onGameChange(restored)
        }
    }
    val activeKnownOpponentHands = knownOpponentHands
        .filterKeys { it in game.players.indices && it != 0 }
        .mapValues { (index, cards) -> cards.filter { it in game.players[index].hand } }
        .filterValues { it.isNotEmpty() }

    GameStateDiagnosticsSection(game)
    CardTrackingSection(game)
    SectionCard("Стол") {
        Text("Игра сохраняется автоматически и восстановится после повторного открытия приложения.", color = Color(0xFF9AA7B7), fontSize = 12.sp)
        if (history.canUndo) {
            OutlinedButton(onClick = undoLastAction, modifier = Modifier.fillMaxWidth()) {
                Text("Отменить последнее действие")
            }
            Text("В истории: ${history.size} действий", color = Color(0xFF9AA7B7), fontSize = 11.sp)
        }
        if (history.canRedo) {
            OutlinedButton(onClick = redoLastAction, modifier = Modifier.fillMaxWidth()) {
                Text("Повторить отменённое действие")
            }
        }
        Text("Козырь: ${game.trumpSuit?.symbol ?: "—"}", color = Color(0xFFFFD166), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Карт в колоде: ${game.drawPile.size}", color = Color.White)
        Text("Атакующий: ${game.players[game.attackerIndex].id}", color = Color(0xFFFF7777))
        Text("Защищающийся: ${game.players[game.defenderIndex].id}", color = Color(0xFF71D6A0))
        Text("Фаза: ${phaseLabel(game.phase)}", color = Color.White)
        KnownOpponentCardsSection(
            game = game,
            knownOpponentHands = activeKnownOpponentHands,
            onKnownHandsChange = {
                knownOpponentHands = it
                GameStateStorage.saveKnownOpponentHands(context, it)
            },
            onGameChange = updateGame
        )
        TurnControls(
            game = game,
            knownOpponentHands = activeKnownOpponentHands,
            onGameChange = updateGame
        )
        Spacer(Modifier.height(6.dp))
        Text("Игроки", color = Color.White, fontWeight = FontWeight.SemiBold)
        game.players.forEachIndexed { index, player ->
            Text(
                "${player.id}: ${player.hand.size} карт" +
                    if (index == game.attackerIndex) " • атака" else if (index == game.defenderIndex) " • защита" else "",
                color = Color(0xFFDCE3EC)
            )
        }
        PlayerNamesSection(game = game, onGameChange = updateGame)
        Spacer(Modifier.height(6.dp))
        Text("Ваша рука — ${game.players[0].id}", color = Color.White, fontWeight = FontWeight.SemiBold)
        val userHand = game.players[0].hand
        if (userHand.isEmpty()) {
            Text("Карты пока не добавлены.", color = Color(0xFF7F8B99), fontSize = 12.sp)
        } else {
            Text(userHand.joinToString("   "), color = Color(0xFFFFD166), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            userHand.forEach { card ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(card.toString(), color = Color(0xFFDCE3EC), fontSize = 16.sp)
                    OutlinedButton(onClick = {
                        val players = game.players.toMutableList()
                        players[0] = players[0].copy(hand = players[0].hand - card)
                        updateGame(game.copy(players = players))
                    }) { Text("Убрать") }
                }
            }
        }
        HandEditorSection(game = game, onGameChange = updateGame)
        OutlinedButton(
            onClick = {
                history = GameStateHistory.create()
                knownOpponentHands = emptyMap()
                GameStateStorage.clearHistory(context)
                GameStateStorage.clearKnownOpponentHands(context)
                onNewGame()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Новая игра") }
    }
}


@Composable
private fun PlayerNamesSection(game: GameState, onGameChange: (GameState) -> Unit) {
    var names by remember(game.players) {
        mutableStateOf(game.players.map { it.id })
    }
    val validationError = PlayerNameRules.validate(names, game.playerCount)
    val changed = names != game.players.map { it.id }

    SectionCard("Имена игроков") {
        Text(
            "Задай понятные имена, чтобы не путать участников за столом. Имена сохраняются вместе с игрой.",
            color = Color(0xFF9AA7B7), fontSize = 12.sp
        )
        names.forEachIndexed { index, name ->
            OutlinedTextField(
                value = name,
                onValueChange = { updatedName ->
                    names = names.toMutableList().also { it[index] = updatedName.take(40) }
                },
                label = { Text("Игрок ${index + 1}") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (validationError != null) {
            Text(validationError, color = Color(0xFFFFB86B), fontSize = 12.sp)
        }
        Button(
            onClick = {
                val updatedPlayers = game.players.mapIndexed { index, player ->
                    player.copy(id = names[index].trim())
                }
                onGameChange(game.copy(players = updatedPlayers))
            },
            enabled = changed && validationError == null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Сохранить имена") }
    }
}

@Composable
private fun GameStateDiagnosticsSection(game: GameState) {
    val errors = remember(game) { GameStateValidator.validate(game) }

    SectionCard("Проверка состояния игры") {
        Text(
            if (errors.isEmpty()) "Состояние игры корректно."
            else "Найдено проблем: ${errors.size}",
            color = if (errors.isEmpty()) Color(0xFF71D6A0) else Color(0xFFFF7777),
            fontWeight = FontWeight.SemiBold
        )
        if (errors.isNotEmpty()) {
            errors.forEachIndexed { index, error ->
                Text(
                    "${index + 1}. $error",
                    color = Color(0xFFFFB86B),
                    fontSize = 12.sp
                )
            }
            Text(
                "Проверь ручной ввод карт и последнее действие: ошибки могут означать, что карта потерялась, продублировалась или ход нарушает правила.",
                color = Color(0xFF9AA7B7),
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun CardTrackingSection(game: GameState) {
    val report = remember(game) { GameStateValidator.cardTrackingReport(game) }
    val zones = remember(game) { GameStateValidator.cardZoneSummary(game) }
    val trumpLocation = when {
        zones.trumpZone.startsWith("player:") ->
            "рука ${game.players[zones.trumpZone.substringAfter(":").toInt()].id}"
        zones.trumpZone == "draw" -> "колода"
        zones.trumpZone == "discard" -> "отбой"
        zones.trumpZone == "table" -> "стол"
        else -> "не найдена"
    }

    SectionCard("Проверка целостности колоды") {
        Text("Карты по зонам", color = Color.White, fontWeight = FontWeight.SemiBold)
        zones.playerHandCounts.forEachIndexed { index, count ->
            Text("${game.players[index].id}: $count", color = Color(0xFFDCE3EC), fontSize = 12.sp)
        }
        Text("Колода: ${zones.drawPileCount} • Отбой: ${zones.discardPileCount} • На столе: ${zones.tableCardCount}",
            color = Color(0xFFDCE3EC), fontSize = 12.sp)
        Text("Физическая козырная карта: $trumpLocation",
            color = Color(0xFFFFD166), fontSize = 12.sp)
        Text(
            "Учтено карт: ${report.trackedCount} из ${report.expectedCount}",
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            if (report.isValid) "Все карты учтены ровно по одному разу."
            else "Обнаружены расхождения в учёте карт.",
            color = if (report.isValid) Color(0xFF71D6A0) else Color(0xFFFFB86B),
            fontWeight = FontWeight.SemiBold
        )
        if (report.duplicateCards.isNotEmpty()) {
            Text(
                "Дубликаты: ${report.duplicateCards.joinToString("  ")}",
                color = Color(0xFFFF7777),
                fontSize = 12.sp
            )
        }
        if (report.missingCards.isNotEmpty()) {
            Text(
                "Не найдены в руке, колоде, на столе или в отбое: ${report.missingCards.joinToString("  ")}",
                color = Color(0xFFFFB86B),
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun KnownOpponentCardsSection(
    game: GameState,
    knownOpponentHands: Map<Int, List<Card>>,
    onKnownHandsChange: (Map<Int, List<Card>>) -> Unit,
    onGameChange: (GameState) -> Unit
) {
    var targetIndex by remember(game.config.playerCount) {
        mutableIntStateOf((1 until game.playerCount).first())
    }
    var rank by remember(game.config.deckSize) {
        mutableStateOf(Rank.forDeckSize(game.config.deckSize).first())
    }
    var suit by remember { mutableStateOf(Suit.SPADES) }
    val candidate = Card(rank, suit)
    val targetHand = game.players[targetIndex].hand
    val knownCards = knownOpponentHands.values.flatten()
    val candidateIsKnown = candidate in knownCards
    val candidateIsInOwnHand = candidate in game.players[0].hand
    val candidateIsVisible = candidate in game.discardPile ||
        game.table.any { it.attackCard == candidate || it.defenseCard == candidate }
    val sourcePlayer = game.players.indices.firstOrNull { candidate in game.players[it].hand }
    val candidateInDrawPile = candidate in game.drawPile
    val unknownTargetCard = targetHand.firstOrNull { it !in knownOpponentHands[targetIndex].orEmpty() }
    val canTrack = !candidateIsKnown && !candidateIsInOwnHand && !candidateIsVisible &&
        unknownTargetCard != null && (sourcePlayer != null || candidateInDrawPile)

    SectionCard("Известные карты соперников") {
        Text(
            "Отмечай только карты, которые действительно видел у соперника. Если карта числится в неизвестной зоне, помощник перенесёт её в руку выбранного игрока, сохранив количество карт.",
            color = Color(0xFF9AA7B7), fontSize = 12.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1 until game.playerCount).forEach { index ->
                if (targetIndex == index) Button(onClick = { targetIndex = index }) {
                    Text("Игрок ${index + 1}")
                } else OutlinedButton(onClick = { targetIndex = index }) {
                    Text("Игрок ${index + 1}")
                }
            }
        }
        val trackedOpponentCards = knownOpponentHands[targetIndex].orEmpty()
        val trackedAnalysis = HandAnalysis.analyze(trackedOpponentCards, game.trumpSuit)
        val allOpponentKnowledge = OpponentKnowledgeAnalysis.analyzeAll(
            opponentHandSizes = game.players.drop(1).map { it.hand.size },
            knownHands = knownOpponentHands.mapKeys { it.key - 1 },
            trumpSuit = game.trumpSuit
        )
        val knowledge = OpponentKnowledgeAnalysis.analyze(
            handSize = targetHand.size,
            knownCards = trackedOpponentCards,
            trumpSuit = game.trumpSuit
        )
        Text(
            "Известно у Игрока ${targetIndex + 1}: ${trackedOpponentCards.joinToString("  ").ifEmpty { "пока нет" }}",
            color = Color(0xFFFFD166), fontWeight = FontWeight.SemiBold
        )
        Text(
            "Известно: ${knowledge.knownCount} из ${knowledge.handSize} • неизвестно: ${knowledge.unknownCount} • покрытие: ${knowledge.coveragePercent}%",
            color = Color(0xFF9AA7B7), fontSize = 11.sp
        )
        Text(
            "Все соперники: известно ${allOpponentKnowledge.knownCount} из ${allOpponentKnowledge.handSize} • покрытие: ${allOpponentKnowledge.coveragePercent}%",
            color = Color(0xFF71D6A0), fontSize = 11.sp
        )
        Text(
            "Среди отмеченных: козыри: ${trackedAnalysis.trumpCount} • старшие: ${trackedAnalysis.highCardCount} • пары: ${trackedAnalysis.pairedRanks.joinToString { it.label }.ifEmpty { "нет" }}",
            color = Color(0xFF9AA7B7), fontSize = 11.sp
        )
        Text(
            Suit.entries.joinToString(" • ") { suit -> "${suit.symbol}: ${trackedAnalysis.suitCounts[suit] ?: 0}" },
            color = Color(0xFF7F8B99), fontSize = 10.sp
        )
        Text("Достоинство", color = Color.White, fontWeight = FontWeight.SemiBold)
        Rank.forDeckSize(game.config.deckSize).chunked(7).forEach { rankRow ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                rankRow.forEach { value ->
                    if (rank == value) Button(onClick = { rank = value }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { Text(value.label) }
                    else OutlinedButton(onClick = { rank = value }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { Text(value.label) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Suit.entries.forEach { value ->
                if (suit == value) Button(onClick = { suit = value }) { Text(value.symbol) }
                else OutlinedButton(onClick = { suit = value }) { Text(value.symbol) }
            }
        }
        Button(
            onClick = {
                val players = game.players.toMutableList()
                if (sourcePlayer == targetIndex) {
                    onKnownHandsChange(
                        knownOpponentHands + (targetIndex to (knownOpponentHands[targetIndex].orEmpty() + candidate))
                    )
                } else {
                    val replaced = requireNotNull(unknownTargetCard)
                    if (sourcePlayer != null) {
                        players[sourcePlayer] = players[sourcePlayer].copy(
                            hand = players[sourcePlayer].hand - candidate + replaced
                        )
                    }
                    players[targetIndex] = players[targetIndex].copy(
                        hand = players[targetIndex].hand - replaced + candidate
                    )
                    val updatedDrawPile = if (candidateInDrawPile) {
                        (game.drawPile - candidate) + replaced
                    } else game.drawPile
                    onGameChange(game.copy(players = players, drawPile = updatedDrawPile))
                    onKnownHandsChange(
                        knownOpponentHands + (targetIndex to (knownOpponentHands[targetIndex].orEmpty() + candidate))
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = canTrack
        ) { Text("Отметить ${candidate} у Игрока ${targetIndex + 1}") }
        if (!canTrack) {
            Text(
                when {
                    candidateIsKnown -> "Эта карта уже отмечена как известная."
                    candidateIsInOwnHand -> "Эта карта находится в вашей руке."
                    candidateIsVisible -> "Эта карта уже лежит на столе или в отбое."
                    unknownTargetCard == null -> "У выбранного игрока нет неизвестных карт для замены."
                    else -> "Карта не найдена в неизвестных зонах. Проверь выбранную карту."
                },
                color = Color(0xFFFFB86B), fontSize = 12.sp
            )
        }
        knownOpponentHands[targetIndex].orEmpty().forEach { knownCard ->
            OutlinedButton(
                onClick = {
                    onKnownHandsChange(
                        knownOpponentHands + (targetIndex to knownOpponentHands[targetIndex].orEmpty().filterNot { it == knownCard })
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Убрать отметку: $knownCard") }
        }
    }
}

@Composable
private fun TurnControls(
    game: GameState,
    knownOpponentHands: Map<Int, List<Card>>,
    onGameChange: (GameState) -> Unit
) {
    // The current player's cards are already fully known as their own hand,
    // so only pass observations about the other players to the advisor.
    val advisorKnownOpponentHands = OpponentKnowledgeAnalysis.forAdvisor(
        game.currentPlayerIndex,
        knownOpponentHands
    )
    SectionCard("Управление ходом") {
        Text("Сейчас ходит: ${game.players[game.currentPlayerIndex].id}", color = Color(0xFFFFD166), fontWeight = FontWeight.SemiBold)
        if (game.table.isEmpty()) {
            Text("На столе пока нет карт.", color = Color(0xFF9AA7B7), fontSize = 12.sp)
        } else {
            Text("Карты на столе", color = Color.White, fontWeight = FontWeight.SemiBold)
            game.table.forEach { pair ->
                Text(
                    "${pair.attackCard}  →  ${pair.defenseCard ?: "не отбита"}",
                    color = Color(0xFFDCE3EC), fontSize = 16.sp
                )
            }
        }

        when (game.phase) {
            RoundPhase.ROUND_FINISHED -> {
                Button(
                    onClick = { onGameChange(GameEngine.finishRound(game)) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Завершить раунд и раздать карты") }
            }
            RoundPhase.GAME_FINISHED -> {
                Text(
                    game.loserIndex?.let { "Игра завершена. Дурак: ${game.players[it].id}" }
                        ?: "Игра завершена.",
                    color = Color(0xFFFFD166), fontWeight = FontWeight.Bold
                )
            }
            else -> {
                val recommendationState = produceState<List<MoveRecommendation>?>(
                    initialValue = null,
                    game,
                    advisorKnownOpponentHands
                ) {
                    value = withContext(Dispatchers.Default) {
                        GameAdvisor.recommend(
                            game,
                            knownOpponentHands = advisorKnownOpponentHands
                        )
                    }
                }
                val recommendations = recommendationState.value
                val currentHand = game.players[game.currentPlayerIndex].hand
                Text("Карты текущего игрока", color = Color.White, fontWeight = FontWeight.SemiBold)
                val handAnalysis = HandAnalysis.analyze(currentHand, game.trumpSuit)
                Text(
                    "Козыри: ${handAnalysis.trumpCount} • Старшие карты (Q–A): ${handAnalysis.highCardCount} • Пар по достоинству: ${handAnalysis.pairedRanks.joinToString { it.label }.ifEmpty { "нет" }}",
                    color = Color(0xFFFFD166), fontSize = 12.sp
                )
                Text(
                    Suit.entries.joinToString(" • ") { suit ->
                        "${suit.symbol}: ${handAnalysis.suitCounts[suit] ?: 0}"
                    },
                    color = Color(0xFF9AA7B7), fontSize = 11.sp
                )
                if (currentHand.isEmpty()) {
                    Text("У текущего игрока нет карт.", color = Color(0xFF9AA7B7), fontSize = 12.sp)
                } else {
                    currentHand.forEach { card ->
                        Text(card.toString(), color = Color(0xFFFFD166), fontSize = 15.sp)
                    }
                }
                if (recommendations == null) {
                    Text(
                        "Рассчитываю стратегию…",
                        color = Color(0xFF9AA7B7), fontSize = 12.sp
                    )
                } else if (recommendations.isEmpty()) {
                    Text(
                        "Для текущей фазы нет доступных действий. Проверь состояние игры или выбери карты вручную.",
                        color = Color(0xFFFFB86B), fontSize = 12.sp
                    )
                } else {
                    val best = recommendations.first()
                    Text("Совет помощника", color = Color(0xFF71D6A0), fontWeight = FontWeight.Bold)
                    Text(
                        when (best.move.type) {
                            MoveType.ATTACK -> "Лучше атаковать картой ${best.move.card}"
                            MoveType.THROW_IN -> "Лучше подкинуть ${best.move.card}"
                            MoveType.DEFEND -> "Рекомендуемая защита: ${best.move.card}"
                            MoveType.TRANSFER -> "Рекомендуемый перевод: ${best.move.card}"
                            MoveType.TAKE -> "Рекомендуем взять карты со стола"
                            MoveType.PASS -> "Рекомендуем пас"
                        },
                        color = Color(0xFFFFD166), fontSize = 16.sp, fontWeight = FontWeight.Bold
                    )
                    Text(best.explanation + " " + best.decisionNote, color = Color(0xFFB9C5D3), fontSize = 12.sp)
                    Text(
                        "Цена хода: ${best.resourceCost} • цена возможного ответа: ${best.expectedResponseCost.toInt()} • потенциал следующей атаки: ${(best.followUpPotential * 100).toInt()}%",
                        color = Color(0xFF9AA7B7), fontSize = 11.sp
                    )
                    recommendations.forEach { recommendation ->
                        val move = recommendation.move
                        val label = when (move.type) {
                            MoveType.ATTACK -> "Атаковать: ${move.card}"
                            MoveType.THROW_IN -> "Подкинуть: ${move.card}"
                            MoveType.DEFEND -> "Отбить: ${move.card}"
                            MoveType.TRANSFER -> "Перевести: ${move.card}"
                            MoveType.TAKE -> "Взять карты со стола"
                            MoveType.PASS -> "Пас"
                        }
                        Text(
                            recommendation.explanation + " " + recommendation.decisionNote +
                                if (move.type == MoveType.ATTACK || move.type == MoveType.THROW_IN || move.type == MoveType.TRANSFER)
                                    " • риск ответа: ${(recommendation.estimatedRisk * 100).toInt()}% (${recommendation.riskBand.label})"
                                else "",
                            color = Color(0xFF9AA7B7), fontSize = 11.sp
                        )
                        Text(
                            "Цена хода: ${recommendation.resourceCost} • цена возможного ответа: ${recommendation.expectedResponseCost.toInt()} • потенциал следующей атаки: ${(recommendation.followUpPotential * 100).toInt()}%",
                            color = Color(0xFF7F8B99), fontSize = 10.sp
                        )
                        Button(
                            onClick = {
                                val updated = when (move.type) {
                                    MoveType.ATTACK -> GameEngine.attack(game, requireNotNull(move.card))
                                    MoveType.THROW_IN -> GameEngine.throwIn(game, requireNotNull(move.card))
                                    MoveType.DEFEND -> GameEngine.defend(game, requireNotNull(move.card))
                                    MoveType.TRANSFER -> GameEngine.transfer(game, requireNotNull(move.card))
                                    MoveType.TAKE -> GameEngine.take(game)
                                    MoveType.PASS -> GameEngine.passThrowIn(game)
                                }
                                onGameChange(updated)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(label) }
                    }
                }            }
        }
    }
}

@Composable
private fun HandEditorSection(game: GameState, onGameChange: (GameState) -> Unit) {
    var rank by remember(game.config.deckSize) {
        mutableStateOf(Rank.forDeckSize(game.config.deckSize).last())
    }
    var suit by remember { mutableStateOf(Suit.SPADES) }
    val candidate = Card(rank, suit)
    val inDrawPile = candidate in game.drawPile
    val inDiscardPile = candidate in game.discardPile
    val inOwnHand = candidate in game.players[0].hand
    val inAnotherHand = game.players.drop(1).any { candidate in it.hand }
    val onTable = game.table.any { it.attackCard == candidate || it.defenseCard == candidate }
    val canMoveToHand = !inOwnHand && !inAnotherHand && !onTable && (inDrawPile || inDiscardPile)

    SectionCard("Изменить свою руку") {
        Text(
            "Перемещай карты из колоды или отбоя в свою руку. При удалении из руки карта отправляется в отбой, поэтому не теряется из учёта.",
            color = Color(0xFF9AA7B7), fontSize = 12.sp
        )
        Text("Достоинство", color = Color.White, fontWeight = FontWeight.SemiBold)
        Rank.forDeckSize(game.config.deckSize).chunked(7).forEach { rankRow ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                rankRow.forEach { value ->
                    if (rank == value) Button(onClick = { rank = value }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { Text(value.label) }
                    else OutlinedButton(onClick = { rank = value }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { Text(value.label) }
                }
            }
        }
        Text("Масть", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Suit.entries.forEach { value ->
                if (suit == value) Button(onClick = { suit = value }) { Text(value.symbol) }
                else OutlinedButton(onClick = { suit = value }) { Text(value.symbol) }
            }
        }
        Button(
            onClick = { onGameChange(GameHandEditor.moveToHand(game, 0, candidate)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = canMoveToHand
        ) { Text("Взять $candidate в руку") }
        if (!canMoveToHand) {
            Text(
                when {
                    inOwnHand -> "Эта карта уже в вашей руке."
                    inAnotherHand -> "Эта карта находится у другого игрока."
                    onTable -> "Карта находится на столе. Сначала завершите текущий ход."
                    else -> "Карта не найдена в колоде или отбойной стопке."
                },
                color = Color(0xFFFFB86B), fontSize = 12.sp
            )
        }
        Text("Ваша рука", color = Color.White, fontWeight = FontWeight.SemiBold)
        game.players[0].hand.forEach { card ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(card.toString(), color = Color(0xFFFFD166), fontSize = 16.sp)
                OutlinedButton(
                    onClick = { onGameChange(GameHandEditor.moveToDiscard(game, 0, card)) }
                ) { Text("В отбой") }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B2430))
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
