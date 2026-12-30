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
            "..###############...",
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
            "......#......#......",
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
            "........##...###....",
            "...###...#..#####...",
            "..#####..#.######...",
            "..###############...",
            "..######.#..#####...",
            "..#####..#...##.....",
            "....##...#..........",
            ".........##.........",
            ".........###........",
            "........####........",
            "........#...........",
            "....................",
            "...................."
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
