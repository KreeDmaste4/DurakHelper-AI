package com.durakhelper.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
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
    private lateinit var body: TextView
    private lateinit var params: WindowManager.LayoutParams
    private var attached = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            if (attached && panel.visibility == View.VISIBLE) refreshPanel()
            if (attached) mainHandler.postDelayed(this, 2000L)
        }
    }
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0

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
            val channel = NotificationChannel(
                channelId, "Плавающая панель Durak Helper", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("Durak Helper AI")
            .setContentText("Плавающая игровая панель активна")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun showOverlay() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        root = FrameLayout(this)
        bubble = TextView(this).apply {
            text = "D"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(103, 80, 164), 28)
            elevation = dp(8).toFloat()
            setOnClickListener { expand() }
            setOnTouchListener(dragListener())
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Color.rgb(22, 29, 40), 18)
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "DURAK HELPER"
            textSize = 14f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(40), 1f))
        header.addView(Button(this).apply {
            text = "—"
            contentDescription = "Свернуть панель"
            setOnClickListener { collapse() }
        }, LinearLayout.LayoutParams(dp(44), dp(40)))
        header.addView(Button(this).apply {
            text = "×"
            contentDescription = "Полностью закрыть панель"
            setOnClickListener {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ANALYSIS_ENABLED, false).apply()
                stopSelf()
            }
        }, LinearLayout.LayoutParams(dp(44), dp(40)))
        panel.addView(header)

        val analysisControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        analysisControls.addView(Button(this).apply {
            text = "СТАРТ"
            setOnClickListener { setAnalysisEnabled(true) }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        analysisControls.addView(Button(this).apply {
            text = "ПАУЗА"
            setOnClickListener { setAnalysisEnabled(false) }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
        panel.addView(analysisControls)

        body = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(224, 230, 239))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(3), dp(8), dp(3), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(body) }
        panel.addView(scroll, LinearLayout.LayoutParams(dp(280), dp(300)))
        panel.addView(Button(this).apply {
            text = "Обновить данные"
            setOnClickListener { refreshPanel() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)))

        root.addView(bubble, FrameLayout.LayoutParams(dp(54), dp(54)))
        root.addView(panel, FrameLayout.LayoutParams(dp(308), dp(390)))
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (metrics.widthPixels - dp(62)).coerceAtLeast(0)
            y = metrics.heightPixels / 3
        }
        windowManager.addView(root, params)
        attached = true
        mainHandler.postDelayed(refreshTask, 2000L)
    }

    private fun expand() {
        bubble.visibility = View.GONE
        panel.visibility = View.VISIBLE
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        params.x = (metrics.widthPixels - dp(320)).coerceAtLeast(0)
        windowManager.updateViewLayout(root, params)
        refreshPanel()
    }

    private fun collapse() {
        panel.visibility = View.GONE
        bubble.visibility = View.VISIBLE
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        params.x = (metrics.widthPixels - dp(62)).coerceAtLeast(0)
        windowManager.updateViewLayout(root, params)
    }

    private fun refreshPanel() {
        if (!::body.isInitialized) return
        val game = GameStateStorage.load(this)
        if (game == null) {
            body.text = "Игра ещё не создана. Открой Durak Helper и начни партию 1 на 1."
            return
        }
        if (game.playerCount != 2) {
            body.text = "Панель сейчас рассчитана на 1 на 1. Создай новую партию на двоих."
            return
        }

        val current = game.currentPlayerIndex
        val known = GameStateStorage.loadKnownOpponentHands(this)
            .filterKeys { it in game.players.indices && it != current }
            .mapValues { (index, cards) -> cards.filter { it in game.players[index].hand } }
            .filterValues { it.isNotEmpty() }
        val hand = game.players[current].hand
        val recommendations = runCatching {
            GameAdvisor.recommend(game, known)
        }.getOrDefault(emptyList())
        val opponent = game.players.indices.first { it != current }
        val knownOpponent = known[opponent].orEmpty()

        val text = StringBuilder()
        text.append("ХОД: ").append(game.players[current].id).append('\n')
        text.append("Фаза: ").append(phaseLabel(game.phase)).append('\n')
        text.append("Карты активного игрока: ")
            .append(hand.joinToString("  ").ifEmpty { "не заданы" }).append('\n')
        text.append("Козырь: ").append(game.trumpSuit?.symbol ?: "—")
            .append("   Колода: ").append(game.drawPile.size).append('\n')
        text.append("Стол: ").append(
            game.table.joinToString(" | ") { pair ->
                pair.attackCard.toString() + " → " + (pair.defenseCard?.toString() ?: "?")
            }.ifEmpty { "пусто" }
        ).append('\n')
        val opponentHandSize = game.players[opponent].hand.size
        val unknownOpponentCount = (opponentHandSize - knownOpponent.size).coerceAtLeast(0)
        text.append("ИЗВЕСТНЫЕ КАРТЫ СОПЕРНИКА: ")
            .append(knownOpponent.joinToString("  ").ifEmpty { "нет подтверждённых" })
            .append(" (").append(knownOpponent.size).append("/")
            .append(opponentHandSize).append(")\\n")
        text.append("Неизвестных карт у соперника: ").append(unknownOpponentCount).append('\\n')
        val visibleCards = buildSet {
            addAll(hand)
            addAll(game.discardPile)
            game.table.forEach { pair ->
                add(pair.attackCard)
                pair.defenseCard?.let(::add)
            }
            addAll(knownOpponent)
        }
        val candidateCards = Suit.entries.flatMap { suit ->
            Rank.forDeckSize(game.config.deckSize).map { rank -> Card(rank, suit) }
        }.filterNot { it in visibleCards }
        text.append("ВОЗМОЖНЫЕ НЕИЗВЕСТНЫЕ КАРТЫ\\n")
            .append(candidateCards.joinToString("  ").ifEmpty { "нет" })
            .append("\\nЭто общий пул неизвестных карт (включая колоду), не точная рука соперника.\\n\\n")

        if (game.phase == RoundPhase.GAME_FINISHED) {
            text.append("Игра завершена.")
        } else if (recommendations.isEmpty()) {
            text.append("Нет доступных ходов. Проверь состояние партии в приложении.")
        } else {
            val best = recommendations.first()
            text.append("РАСЧЁТ ЛУЧШЕГО ХОДА\\n")
                .append("По сохранённому состоянию приложения, не по распознаванию экрана.\\n")
                .append(moveLabel(best)).append('\\n')
                .append(best.explanation).append('\n').append(best.decisionNote).append('\n')
                .append("Риск ответа: ").append((best.estimatedRisk * 100).toInt())
                .append("% (").append(best.riskBand.label).append(")\n")
                .append("Цена хода: ").append(best.resourceCost)
                .append(" • потенциал следующей атаки: ")
                .append((best.followUpPotential * 100).toInt()).append("%\n\n")
                .append("ДРУГИЕ ВАРИАНТЫ\n")
            recommendations.drop(1).take(5).forEachIndexed { index, item ->
                text.append(index + 2).append(". ").append(moveLabel(item))
                    .append(" • риск ").append((item.estimatedRisk * 100).toInt()).append("%\n")
            }
        }
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val analysisEnabled = prefs.getBoolean(KEY_ANALYSIS_ENABLED, false)
        val analysisStatus = prefs.getString(KEY_ANALYSIS_STATUS, "Ожидает запуска") ?: "Ожидает запуска"
        text.insert(0, if (analysisEnabled) {
            "ЗАХВАТ/АНАЛИЗ: $analysisStatus\\nВНИМАНИЕ: карты со скриншота пока не передаются в игровой движок.\\n\\n"
        } else {
            "АНАЛИЗ НА ПАУЗЕ • захват может продолжаться\\n\\n"
        })
        body.text = text.toString()
    }

    private fun setAnalysisEnabled(enabled: Boolean) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val captureActive = prefs.getBoolean(ScreenCaptureService.PREF_CAPTURE_ACTIVE, false)
        if (enabled && !captureActive) {
            if (::body.isInitialized) body.text = "Сначала включи захват экрана в приложении. Затем нажми СТАРТ."
            return
        }
        prefs.edit()
            .putBoolean(KEY_ANALYSIS_ENABLED, enabled)
            .putInt(KEY_FRAMES_SCANNED, 0)
            .putString(KEY_ANALYSIS_STATUS, if (enabled) "Первичное сканирование…" else "Пауза")
            .apply()
        sendBroadcast(Intent(ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
        refreshPanel()
    }

    private fun moveLabel(item: MoveRecommendation): String = when (item.move.type) {
        MoveType.ATTACK -> "Атака: " + item.move.card
        MoveType.THROW_IN -> "Подкинуть: " + item.move.card
        MoveType.DEFEND -> "Отбить: " + item.move.card
        MoveType.TRANSFER -> "Перевести: " + item.move.card
        MoveType.TAKE -> "Взять карты со стола"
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
                downX = event.rawX
                downY = event.rawY
                startX = params.x
                startY = params.y
                true
            }
            MotionEvent.ACTION_MOVE -> {
                params.x = (startX + event.rawX - downX).toInt().coerceAtLeast(0)
                params.y = (startY + event.rawY - downY).toInt().coerceAtLeast(0)
                runCatching { windowManager.updateViewLayout(root, params) }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (kotlin.math.abs(event.rawX - downX) < dp(8) &&
                    kotlin.math.abs(event.rawY - downY) < dp(8)) view.performClick()
                true
            }
            else -> false
        }
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), Color.argb(70, 255, 255, 255))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        mainHandler.removeCallbacks(refreshTask)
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
        private const val NOTIFICATION_ID = 73
    }
}
