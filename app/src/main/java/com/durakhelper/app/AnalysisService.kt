package com.durakhelper.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Suit
import com.durakhelper.ai.vision.OcrCardParser
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** Analysis is deliberately independent of OverlayService. */
class AnalysisService : Service() {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var recognitionBusy = false
    private var lastFrameAt = 0L

    private val frameReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ScreenCaptureService.ACTION_FRAME -> {
                    val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
                    if (!prefs.getBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)) return
                    if (recognitionBusy || System.currentTimeMillis() - lastFrameAt < 900L) return
                    val path = intent.getStringExtra(ScreenCaptureService.EXTRA_FRAME_PATH) ?: return
                    val bitmap = BitmapFactory.decodeFile(path) ?: return
                    lastFrameAt = System.currentTimeMillis()
                    analyze(bitmap)
                }
                ScreenCaptureService.ACTION_STOPPED -> stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(ScreenCaptureService.ACTION_FRAME)
            addAction(ScreenCaptureService.ACTION_STOPPED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(frameReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(frameReceiver, filter)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        prefs.edit().putString(OverlayService.KEY_ANALYSIS_STATUS, "Анализ запущен • жду кадр").apply()
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val channelId = "durak_analysis_worker"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Анализ игры", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, channelId)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        val notification = builder
            .setContentTitle("Durak Helper AI")
            .setContentText("Анализ игрового экрана работает")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun analyze(bitmap: Bitmap) {
        recognitionBusy = true
        val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(OverlayService.KEY_ANALYSIS_STATUS, "Читаю игровое поле…").apply()
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                val handCards = linkedSetOf<Card>()
                val tableCards = linkedSetOf<Card>()
                val debug = mutableListOf<String>()
                val lines = result.textBlocks.flatMap { it.lines }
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
                    debug.add("${line.text.take(8)}@${bounds.centerX()},$centerY:${rank.label}/${suit?.symbol ?: "?"}")
                    if (suit != null) {
                        val card = Card(rank, suit)
                        if (zone == "hand") handCards.add(card) else tableCards.add(card)
                    }
                }
                val allCards = (handCards + tableCards).distinct()
                val scanned = prefs.getInt(OverlayService.KEY_FRAMES_SCANNED, 0) + 1
                val statusText = when {
                    allCards.isNotEmpty() -> "Рука: ${handCards.size} • стол: ${tableCards.size}"
                    debug.isNotEmpty() -> "Достоинства видны: ${debug.size}, масти не подтверждены"
                    lines.isNotEmpty() -> "Экран получен, но ранги карт не прочитаны"
                    else -> "Кадр получен, текстовых областей нет"
                }
                prefs.edit()
                    .putString(OverlayService.KEY_SCREEN_CARDS, allCards.joinToString(",") { it.toString() })
                    .putString(OverlayService.KEY_SCREEN_HAND, handCards.joinToString(",") { it.toString() })
                    .putString(OverlayService.KEY_SCREEN_TABLE, tableCards.joinToString(",") { it.toString() })
                    .putString(OverlayService.KEY_OCR_DEBUG, debug.take(12).joinToString(" | "))
                    .putInt(OverlayService.KEY_FRAMES_SCANNED, scanned)
                    .putString(OverlayService.KEY_ANALYSIS_STATUS, "Кадр $scanned • $statusText")
                    .apply()
                sendBroadcast(Intent(OverlayService.ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
            }
            .addOnFailureListener { error ->
                prefs.edit()
                    .putString(OverlayService.KEY_ANALYSIS_STATUS, "Ошибка OCR: ${error.localizedMessage ?: "unknown"}")
                    .apply()
                sendBroadcast(Intent(OverlayService.ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
            }
            .addOnCompleteListener {
                bitmap.recycle()
                recognitionBusy = false
            }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(frameReceiver) }
        runCatching { recognizer.close() }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 74
    }
}

$helper
