package com.durakhelper.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.BitmapFactory
import android.content.BroadcastReceiver
import android.content.IntentFilter
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.durakhelper.ai.vision.OcrCardParser
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.model.RoundPhase
import com.durakhelper.ai.rules.GameAdvisor
import com.durakhelper.ai.rules.MoveRecommendation
import com.durakhelper.ai.rules.MoveType

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var root: FrameLayout
    private lateinit var bubble: TextView
    private lateinit var panel: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var params: WindowManager.LayoutParams
    private var attached = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            if (attached && panel.visibility == View.VISIBLE) refreshPanel()
            if (attached) mainHandler.postDelayed(this, 1800L)
        }
    }
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var recognitionBusy = false
    private var lastOcrAt = 0L
    private val frameReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ScreenCaptureService.ACTION_FRAME) return
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_ANALYSIS_ENABLED, false) || recognitionBusy) return
            val now = System.currentTimeMillis()
            if (now - lastOcrAt < 1200L) return
            val path = intent.getStringExtra(ScreenCaptureService.EXTRA_FRAME_PATH) ?: return
            val bitmap = BitmapFactory.decodeFile(path) ?: return
            lastOcrAt = now
            recognitionBusy = true
            prefs.edit().putString(KEY_ANALYSIS_STATUS, "Сканирую область карт…").apply()

            // Read the full portrait frame, but accept rank OCR only from the
            // two card zones: middle table and lower player's hand.
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val handCards = linkedSetOf<Card>()
                    val tableCards = linkedSetOf<Card>()
                    val debug = mutableListOf<String>()
                    val lines = result.textBlocks.flatMap { it.lines }
                    // OCR sometimes returns a full rank+suit token; preserve it as a fallback.
                    val directCards = OcrCardParser.parseLines(lines.map { it.text })
                    lines.forEach lineLoop@ { line ->
                        val bounds = line.boundingBox ?: return@lineLoop
                        val centerY = bounds.centerY()
                        val zone = when {
                            centerY >= bitmap.height * 0.58f && centerY <= bitmap.height * 0.94f -> "hand"
                            centerY >= bitmap.height * 0.18f && centerY < bitmap.height * 0.58f -> "table"
                            else -> null
                        } ?: return@lineLoop
                        val rank = OcrCardParser.parseRank(line.text) ?: return@lineLoop
                        val suit = SuitGlyphRecognizer.classify(bitmap, bounds)
                        debug.add("${line.text.take(8)}@${bounds.centerX()},${centerY}:${rank.label}/${suit?.symbol ?: "?"}")
                        if (suit != null) {
                            val card = Card(rank, suit)
                            if (zone == "hand") handCards.add(card) else tableCards.add(card)
                        }
                    }
                    directCards.forEach { card ->
                        // Direct symbol OCR is only used when its text box is located in a card zone.
                        val matchingLine = lines.firstOrNull { line ->
                            OcrCardParser.parse(line.text).contains(card) && line.boundingBox?.centerY()?.let { y ->
                                y >= bitmap.height * 0.18f && y <= bitmap.height * 0.94f
                            } == true
                        }
                        val y = matchingLine?.boundingBox?.centerY() ?: return@forEach
                        if (y >= bitmap.height * 0.58f) handCards.add(card) else tableCards.add(card)
                    }
                    val allCards = (handCards + tableCards).distinct()
                    val scanned = prefs.getInt(KEY_FRAMES_SCANNED, 0) + 1
                    val handRankCount = debug.count { it.substringAfterLast(":").contains("/") }
                    val statusText = when {
                        allCards.isNotEmpty() -> "Рука: ${handCards.size} • стол: ${tableCards.size}"
                        debug.isNotEmpty() -> "Углы найдены: ${debug.size} • масть не распознана"
                        else -> "OCR не нашёл достоинства в игровых зонах"
                    }
                    prefs.edit()
                        .putString(KEY_SCREEN_CARDS, allCards.joinToString(",") { it.toString() })
                        .putString(KEY_SCREEN_HAND, handCards.joinToString(",") { it.toString() })
                        .putString(KEY_SCREEN_TABLE, tableCards.joinToString(",") { it.toString() })
                        .putString(KEY_OCR_DEBUG, debug.take(10).joinToString(" | "))
                        .putInt(KEY_FRAMES_SCANNED, scanned)
                        .putString(KEY_ANALYSIS_STATUS, "Кадр $scanned • $statusText")
                        .apply()
                    mainHandler.post { refreshPanel() }
                }
                .addOnFailureListener {
                    prefs.edit().putString(KEY_ANALYSIS_STATUS, "Ошибка распознавания").apply()
                    mainHandler.post { refreshPanel() }
                }
                .addOnCompleteListener {
                    bitmap.recycle()
                    recognitionBusy = false
                }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(ScreenCaptureService.ACTION_FRAME)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(frameReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(frameReceiver, filter)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        if (!attached) showOverlay()
        refreshPanel()
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val channelId = "durak_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Durak Helper", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, channelId)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        val notification = builder.setContentTitle("Durak Helper")
            .setContentText("Игровая панель активна")
            .setSmallIcon(android.R.drawable.ic_menu_info_details).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, notification)
    }

    private fun showOverlay() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        root = FrameLayout(this)
        bubble = TextView(this).apply {
            text = "D"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(91, 75, 190), 22)
            elevation = dp(8).toFloat()
            setOnClickListener { expand() }
            setOnTouchListener(dragListener())
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = rounded(Color.rgb(15, 20, 31), 20)
            elevation = dp(14).toFloat()
            visibility = View.GONE
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(this).apply {
            text = "DURAK  /  AI"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        header.addView(brand, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(actionText("–", "Свернуть", Color.rgb(43, 52, 70)) { collapse() },
            LinearLayout.LayoutParams(dp(38), dp(34)).apply { marginEnd = dp(6) })
        header.addView(actionText("×", "Свернуть панель, не останавливая анализ", Color.rgb(110, 42, 54)) {
            collapse()
        }, LinearLayout.LayoutParams(dp(38), dp(34)))
        panel.addView(header)

        status = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(178, 190, 210))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = rounded(Color.rgb(28, 37, 54), 10)
        }
        val statusParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7); bottomMargin = dp(8) }
        panel.addView(status, statusParams)

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(actionText("▶  СТАРТ", "Запустить анализ", Color.rgb(39, 130, 91)) {
            setAnalysisEnabled(true)
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(5) })
        controls.addView(actionText("Ⅱ  ПАУЗА", "Поставить анализ на паузу", Color.rgb(62, 72, 91)) {
            setAnalysisEnabled(false)
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(5) })
        panel.addView(controls)

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            setPadding(0, dp(8), 0, 0)
        }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        panel.addView(scroll, LinearLayout.LayoutParams(dp(292), dp(360)))

        root.addView(bubble, FrameLayout.LayoutParams(dp(48), dp(48)))
        root.addView(panel, FrameLayout.LayoutParams(dp(316), dp(432)))
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (metrics.widthPixels - dp(56)).coerceAtLeast(0)
            y = metrics.heightPixels / 3
        }
        windowManager.addView(root, params)
        attached = true
        mainHandler.postDelayed(refreshTask, 1800L)
    }

    private fun expand() {
        bubble.visibility = View.GONE
        panel.visibility = View.VISIBLE
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        params.x = (metrics.widthPixels - dp(324)).coerceAtLeast(0)
        windowManager.updateViewLayout(root, params)
        refreshPanel()
    }

    private fun collapse() {
        panel.visibility = View.GONE
        bubble.visibility = View.VISIBLE
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        params.x = (metrics.widthPixels - dp(56)).coerceAtLeast(0)
        windowManager.updateViewLayout(root, params)
    }

    private fun refreshPanel() {
        if (!::content.isInitialized || !::status.isInitialized) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ANALYSIS_ENABLED, false)
        val captureActive = prefs.getBoolean(ScreenCaptureService.PREF_CAPTURE_ACTIVE, false)
        val scanStatus = prefs.getString(KEY_ANALYSIS_STATUS, null)
        status.text = when {
            !captureActive -> "●  ЗАХВАТ ВЫКЛЮЧЕН"
            enabled -> "●  АНАЛИЗ ВКЛЮЧЁН" + (scanStatus?.let { "  ·  $it" } ?: "")
            else -> "Ⅱ  ПАУЗА  ·  захват экрана работает"
        }
        status.setTextColor(if (enabled) Color.rgb(113, 224, 165) else Color.rgb(190, 199, 215))

        content.removeAllViews()
        val game = GameStateStorage.load(this)
        if (game == null || game.playerCount != 2) {
            addSection("РАСПОЗНАВАНИЕ", "Кадры проверяются прямо в фоне. Карты показываются только если распознаны уверенно.")
            val screenHand = prefs.getString(KEY_SCREEN_HAND, "").orEmpty()
            val screenTable = prefs.getString(KEY_SCREEN_TABLE, "").orEmpty()
            addSection("ТВОЯ РУКА", if (screenHand.isBlank()) "Карты не подтверждены" else screenHand)
            addSection("НА СТОЛЕ", if (screenTable.isBlank()) "Пока пусто или карты не распознаны" else screenTable)
            val diagnostics = prefs.getString(KEY_OCR_DEBUG, "").orEmpty()
            addMuted(if (diagnostics.isBlank()) "Диагностика: OCR пока не нашёл достоинства на экране." else "Кандидаты: $diagnostics")
            return
        }

        val current = game.currentPlayerIndex
        val opponent = game.players.indices.first { it != current }
        val hand = game.players[current].hand
        val known = GameStateStorage.loadKnownOpponentHands(this)
            .filterKeys { it in game.players.indices && it != current }
            .mapValues { (index, cards) -> cards.filter { it in game.players[index].hand } }
        val knownOpponent = known[opponent].orEmpty()
        val recommendations = runCatching { GameAdvisor.recommend(game, known) }.getOrDefault(emptyList())
        val opponentCount = game.players[opponent].hand.size

        val best = recommendations.firstOrNull()
        addSection("ЛУЧШИЙ ХОД", when {
            !enabled -> "Нажми СТАРТ, чтобы начать анализ."
            best == null -> "Нет доступного хода. Проверь состояние партии."
            else -> moveLabel(best)
        }, best != null && enabled)
        if (best != null && enabled) {
            addMuted(if (game.phase == RoundPhase.GAME_FINISHED) "Партия завершена" else "Совет рассчитан по данным партии в приложении")
        }

        addSection("ТВОИ КАРТЫ  ·  ${hand.size}")
        addCardChips(hand)

        val tableCards = game.table.flatMap { pair -> listOfNotNull(pair.attackCard, pair.defenseCard) }
        addSection("НА СТОЛЕ  ·  ${tableCards.size}")
        addMuted(if (game.table.isEmpty()) "Пусто" else game.table.joinToString("     ") {
            "${it.attackCard}  →  ${it.defenseCard ?: "?"}"
        })

        addSection("СОПЕРНИК  ·  ${opponentCount} карт")
        addMuted(if (knownOpponent.isEmpty()) "Известные карты: пока нет" else "Известны: ${knownOpponent.joinToString("   ")}")
        addMuted("Неизвестно: ${(opponentCount - knownOpponent.size).coerceAtLeast(0)} карт")
        addMuted("Точный состав неизвестной руки не определяется.")

        addSection("ИГРА")
        addMuted("${phaseLabel(game.phase)}   ·   Козырь ${game.trumpSuit?.symbol ?: "—"}   ·   Колода ${game.drawPile.size}")
        val screenHand = prefs.getString(KEY_SCREEN_HAND, "").orEmpty()
        val screenTable = prefs.getString(KEY_SCREEN_TABLE, "").orEmpty()
        addMuted("С экрана — рука: ${screenHand.ifBlank { "не распознана" }}")
        addMuted("С экрана — стол: ${screenTable.ifBlank { "не распознан" }}")
        addMuted("Совет рассчитан по партии, сохранённой в приложении.")
    }

    private fun addSection(title: String, value: String? = null, highlight: Boolean = false) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = rounded(if (highlight) Color.rgb(27, 69, 58) else Color.rgb(27, 35, 51), 12)
        }
        val label = TextView(this).apply {
            text = title
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(145, 160, 183))
        }
        card.addView(label)
        if (value != null) {
            val valueView = TextView(this).apply {
                text = value
                textSize = if (highlight) 19f else 14f
                typeface = if (highlight) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (highlight) Color.rgb(143, 245, 190) else Color.WHITE)
                setPadding(0, dp(4), 0, 0)
            }
            card.addView(valueView)
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
    }

    private fun addMuted(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 11f
            setTextColor(Color.rgb(170, 182, 201))
            setPadding(dp(3), dp(1), dp(3), dp(6))
        })
    }

    private fun addCardChips(cards: List<Card>) {
        if (cards.isEmpty()) {
            addMuted("Карты не указаны")
            return
        }
        val rows = cards.chunked(6)
        rows.forEach { row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { card ->
                val red = card.suit == Suit.HEARTS || card.suit == Suit.DIAMONDS
                val chip = TextView(this).apply {
                    text = card.toString()
                    gravity = Gravity.CENTER
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (red) Color.rgb(239, 105, 115) else Color.rgb(28, 35, 49))
                    background = rounded(Color.rgb(236, 240, 246), 7)
                    setPadding(dp(7), dp(6), dp(7), dp(6))
                }
                line.addView(chip, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    marginEnd = dp(4)
                })
            }
            content.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
    }

    private fun actionText(label: String, description: String, color: Int, click: () -> Unit) =
        TextView(this).apply {
            text = label
            contentDescription = description
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(color, 10)
            setOnClickListener { click() }
        }

    private fun setAnalysisEnabled(enabled: Boolean) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val captureActive = prefs.getBoolean(ScreenCaptureService.PREF_CAPTURE_ACTIVE, false)
        if (enabled && !captureActive) {
            status.text = "Сначала включи захват экрана в приложении"
            return
        }
        prefs.edit().putBoolean(KEY_ANALYSIS_ENABLED, enabled)
            .putInt(KEY_FRAMES_SCANNED, 0)
            .putString(KEY_ANALYSIS_STATUS, if (enabled) "Старт" else "Пауза").apply()
        sendBroadcast(Intent(ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
        refreshPanel()
    }

    private fun moveLabel(item: MoveRecommendation): String = when (item.move.type) {
        MoveType.ATTACK -> "Атаковать  ·  ${item.move.card}"
        MoveType.THROW_IN -> "Подкинуть  ·  ${item.move.card}"
        MoveType.DEFEND -> "Отбить  ·  ${item.move.card}"
        MoveType.TRANSFER -> "Перевести  ·  ${item.move.card}"
        MoveType.TAKE -> "Взять карты"
        MoveType.PASS -> "Пас"
    }

    private fun phaseLabel(phase: RoundPhase): String = when (phase) {
        RoundPhase.ATTACK -> "Атака"
        RoundPhase.DEFENSE -> "Защита"
        RoundPhase.THROW_IN -> "Подкидывание"
        RoundPhase.ROUND_FINISHED -> "Раунд завершён"
        RoundPhase.GAME_FINISHED -> "Игра завершена"
    }

    private fun dragListener() = View.OnTouchListener { view, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX; downY = event.rawY
                startX = params.x; startY = params.y
                true
            }
            MotionEvent.ACTION_MOVE -> {
                params.x = (startX + event.rawX - downX).toInt().coerceAtLeast(0)
                params.y = (startY + event.rawY - downY).toInt().coerceAtLeast(0)
                runCatching { windowManager.updateViewLayout(root, params) }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (kotlin.math.abs(event.rawX - downX) < dp(8) && kotlin.math.abs(event.rawY - downY) < dp(8)) view.performClick()
                true
            }
            else -> false
        }
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), Color.argb(45, 255, 255, 255))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        mainHandler.removeCallbacks(refreshTask)
        runCatching { unregisterReceiver(frameReceiver) }
        runCatching { recognizer.close() }
        if (attached) {
            runCatching { windowManager.removeView(root) }
            attached = false
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_ANALYSIS_STATE_CHANGED = "com.durakhelper.app.ANALYSIS_STATE_CHANGED"
        const val PREFS_NAME = "durak_analysis"
        const val KEY_ANALYSIS_ENABLED = "analysis_enabled"
        const val KEY_FRAMES_SCANNED = "frames_scanned"
        const val KEY_ANALYSIS_STATUS = "analysis_status"
        const val KEY_SCREEN_CARDS = "screen_cards"
        const val KEY_SCREEN_HAND = "screen_hand"
        const val KEY_SCREEN_TABLE = "screen_table"
        const val KEY_OCR_DEBUG = "ocr_debug"
        private const val NOTIFICATION_ID = 73
    }
}


/**
 * Recognizes the printed suit pip next to a rank. The screen is portrait and
 * cards are always upright, so only the two predictable corner locations are
 * examined. Suit color narrows the class to red or black before shape matching.
 */
private object SuitGlyphRecognizer {
    private const val GRID = 20

    fun classify(bitmap: Bitmap, rankBox: Rect): Suit? {
        if (rankBox.width() <= 0 || rankBox.height() <= 0) return null
        val h = rankBox.height().coerceIn(18, 180)
        val isRed = rankIsRed(bitmap, rankBox)
        val candidateRects = listOf(
            Rect(
                rankBox.left - h / 5,
                rankBox.bottom - h / 12,
                rankBox.right + h / 2,
                rankBox.bottom + h
            ),
            Rect(
                rankBox.right - h / 12,
                rankBox.top + h / 5,
                rankBox.right + h,
                rankBox.bottom + h / 2
            )
        )
        val allowed = if (isRed) listOf(Suit.HEARTS, Suit.DIAMONDS)
        else listOf(Suit.SPADES, Suit.CLUBS)

        return candidateRects.mapNotNull { rect ->
            val component = largestInkComponent(bitmap, rect, isRed) ?: return@mapNotNull null
            val normalized = normalize(component)
            allowed.map { suit -> suit to similarity(normalized, template(suit)) }
        }.flatten()
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, scores) -> scores.maxOrNull() ?: 0f }
            .entries
            .sortedByDescending { it.value }
            .let { ranked ->
                val best = ranked.firstOrNull() ?: return null
                val second = ranked.getOrNull(1)?.value ?: 0f
                if (best.value < 0.34f || best.value - second < 0.055f) null else best.key
            }
    }

    private fun rankIsRed(bitmap: Bitmap, box: Rect): Boolean {
        val safe = clipped(box, bitmap) ?: return false
        val pixels = IntArray(safe.width() * safe.height())
        bitmap.getPixels(pixels, 0, safe.width(), safe.left, safe.top, safe.width(), safe.height())
        var red = 0
        var dark = 0
        pixels.forEach { color ->
            val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
            if (r > 115 && r > g * 1.22 && r > b * 1.18) red++
            if (r < 105 && g < 105 && b < 105) dark++
        }
        return red > dark
    }

    private data class Component(val width: Int, val height: Int, val mask: BooleanArray)

    private fun largestInkComponent(bitmap: Bitmap, requested: Rect, red: Boolean): Component? {
        val rect = clipped(requested, bitmap) ?: return null
        if (rect.width() < 8 || rect.height() < 8) return null
        val width = rect.width()
        val height = rect.height()
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, rect.left, rect.top, width, height)
        val ink = BooleanArray(pixels.size) { index ->
            val color = pixels[index]
            val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
            if (red) r > 120 && r > g * 1.22 && r > b * 1.18
            else r < 105 && g < 105 && b < 105
        }
        val visited = BooleanArray(ink.size)
        var bestIndices = IntArray(0)
        var bestLeft = 0; var bestTop = 0; var bestRight = 0; var bestBottom = 0
        val queue = IntArray(ink.size)
        for (start in ink.indices) {
            if (!ink[start] || visited[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start
            visited[start] = true
            var left = width; var top = height; var right = 0; var bottom = 0
            while (head < tail) {
                val idx = queue[head++]
                val x = idx % width; val y = idx / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                val neighbors = intArrayOf(
                    if (x > 0) idx - 1 else -1,
                    if (x + 1 < width) idx + 1 else -1,
                    if (y > 0) idx - width else -1,
                    if (y + 1 < height) idx + width else -1
                )
                neighbors.forEach { next ->
                    if (next >= 0 && ink[next] && !visited[next]) {
                        visited[next] = true
                        queue[tail++] = next
                    }
                }
            }
            val boxW = right - left + 1
            val boxH = bottom - top + 1
            if (tail in 18..(width * height / 3) && boxW >= 5 && boxH >= 5 && tail > bestIndices.size) {
                bestIndices = queue.copyOfRange(0, tail)
                bestLeft = left; bestTop = top; bestRight = right; bestBottom = bottom
            }
        }
        if (bestIndices.isEmpty()) return null
        val outW = bestRight - bestLeft + 1
        val outH = bestBottom - bestTop + 1
        val out = BooleanArray(outW * outH)
        bestIndices.forEach { idx ->
            val x = idx % width - bestLeft
            val y = idx / width - bestTop
            out[y * outW + x] = true
        }
        return Component(outW, outH, out)
    }

    private fun clipped(rect: Rect, bitmap: Bitmap): Rect? {
        val safe = Rect(rect)
        if (!safe.intersect(0, 0, bitmap.width, bitmap.height)) return null
        return safe
    }

    private fun normalize(component: Component): BooleanArray {
        val result = BooleanArray(GRID * GRID)
        val scale = minOf((GRID - 4f) / component.width, (GRID - 4f) / component.height)
        val drawW = (component.width * scale).toInt().coerceAtLeast(1)
        val drawH = (component.height * scale).toInt().coerceAtLeast(1)
        val offsetX = (GRID - drawW) / 2
        val offsetY = (GRID - drawH) / 2
        for (y in 0 until drawH) for (x in 0 until drawW) {
            val sx = ((x + 0.5f) / drawW * component.width).toInt().coerceIn(0, component.width - 1)
            val sy = ((y + 0.5f) / drawH * component.height).toInt().coerceIn(0, component.height - 1)
            if (component.mask[sy * component.width + sx]) result[(offsetY + y) * GRID + offsetX + x] = true
        }
        return result
    }

    // Actual silhouettes sampled from the player's supplied game screenshots.
    // They match this game's printed pips far better than generic vector suit icons.
    private val sampledTemplates = mapOf(
        Suit.HEARTS to listOf(
            "....................",
            "....................",
            "....................",
            ".....##.....####....",
            "...######..######...",
            "..################..",
            "..################..",
            "..################..",
            "...###############...",
            "...##############...",
            "....############....",
            "......########......",
            ".......######.......",
            "........#####.......",
            ".........###........",
            "..........#.........",
            "....................",
            "....................",
            "....................",
            "...................."
        ),
        Suit.DIAMONDS to listOf(
            "....................",
            "....................",
            ".........##.........",
            "........###.........",
            "........####........",
            ".......######.......",
            "......########......",
            ".....##########.....",
            "...##############...",
            "..################..",
            "...##############...",
            "....###########.....",
            "......########......",
            ".......######.......",
            "........####........",
            ".........###........",
            ".........##.........",
            "....................",
            "....................",
            "...................."
        ),
        Suit.SPADES to listOf(
            "....................",
            "....................",
            "....................",
            ".........##.........",
            "........####........",
            ".......######.......",
            "......########......",
            ".....##########.....",
            "....############....",
            "...##############...",
            "...##############...",
            "...##############...",
            "...######..######...",
            "....####.#..####....",
            ".........##.........",
            "........####........",
            ".......######.......",
            "....................",
            "....................",
            "...................."
        ),
        Suit.CLUBS to listOf(
            "....................",
            "....................",
            ".......###..........",
            "......#####.........",
            "......######........",
            "......######........",
            ".......####.........",
            "........##...###.....",
            "...###...#..#####....",
            "..#####..#.######....",
            "..###############....",
            "...######.#..#####...",
            "...#####..#...##......",
            "....##...#............",
            ".........##...........",
            ".........###..........",
            "........####..........",
            "........#.............",
            "......................",
            "......................"
        )
    )

    private fun template(suit: Suit): BooleanArray {
        val rows = sampledTemplates.getValue(suit)
        return BooleanArray(GRID * GRID) { index ->
            val y = index / GRID
            val x = index % GRID
            rows[y].getOrElse(x) { '.' } == '#'
        }
    }

    private fun similarity(a: BooleanArray, b: BooleanArray): Float {
        var intersection = 0
        var union = 0
        for (i in a.indices) {
            if (a[i] || b[i]) union++
            if (a[i] && b[i]) intersection++
        }
        return if (union == 0) 0f else intersection.toFloat() / union
    }
}
