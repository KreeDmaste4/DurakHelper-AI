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
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import com.durakhelper.ai.model.Card
import com.durakhelper.ai.model.Rank
import com.durakhelper.ai.model.Suit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Independent worker: closing the floating UI does not stop recognition. */
class AnalysisService : Service() {
    private val busy = AtomicBoolean(false)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private var lastFrameAt = 0L

    private val frameReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ScreenCaptureService.ACTION_FRAME -> {
                    val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
                    if (!prefs.getBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)) return
                    if (System.currentTimeMillis() - lastFrameAt < 1100L) return
                    if (!busy.compareAndSet(false, true)) return
                    val path = intent.getStringExtra(ScreenCaptureService.EXTRA_FRAME_PATH)
                    if (path == null) {
                        busy.set(false)
                        return
                    }
                    val bitmap = android.graphics.BitmapFactory.decodeFile(path)
                    if (bitmap == null) {
                        busy.set(false)
                        return
                    }
                    lastFrameAt = System.currentTimeMillis()
                    analysisExecutor.execute { analyze(bitmap) }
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
        val notification = builder.setContentTitle("Durak Helper AI")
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
        val prefs = getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        try {
            prefs.edit().putString(OverlayService.KEY_ANALYSIS_STATUS, "Ищу изображения карт…").apply()
            val result = runCatching { CardPixelRecognizer.detect(bitmap) }
            result.onSuccess { detections ->
            val hand = detections.filter { it.zone == "hand" }.map { it.card }.distinct()
            val table = detections.filter { it.zone == "table" }.map { it.card }.distinct()
            val detectionDetails = detections.take(12).joinToString(" | ") {
                "${it.card}@${it.x},${it.y} (${(it.confidence * 100).toInt()}%)"
            }
            val debug = listOf(CardPixelRecognizer.lastDiagnosticSummary, detectionDetails)
                .filter { it.isNotBlank() }.joinToString(" • ")
            val scanned = prefs.getInt(OverlayService.KEY_FRAMES_SCANNED, 0) + 1
            val statusText = when {
                hand.isNotEmpty() || table.isNotEmpty() -> "Рука: ${hand.size} • стол: ${table.size}"
                else -> "Кадр получен, карты не подтверждены"
            }
            prefs.edit()
                .putString(OverlayService.KEY_SCREEN_CARDS, (hand + table).distinct().joinToString(",") { it.toString() })
                .putString(OverlayService.KEY_SCREEN_HAND, hand.joinToString(",") { it.toString() })
                .putString(OverlayService.KEY_SCREEN_TABLE, table.joinToString(",") { it.toString() })
                .putString(OverlayService.KEY_OCR_DEBUG, debug)
                .putInt(OverlayService.KEY_FRAMES_SCANNED, scanned)
                .putString(OverlayService.KEY_ANALYSIS_STATUS, "Кадр $scanned • $statusText")
                .apply()
            sendBroadcast(Intent(OverlayService.ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
            }.onFailure { error ->
                prefs.edit().putString(
                    OverlayService.KEY_ANALYSIS_STATUS,
                    "Ошибка анализа: ${error.localizedMessage ?: "unknown"}"
                ).apply()
                sendBroadcast(Intent(OverlayService.ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
            }
        } finally {
            bitmap.recycle()
            busy.set(false)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(frameReceiver) }
        analysisExecutor.shutdownNow()
        runCatching { busy.set(false) }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 74
    }
}

private object CardPixelRecognizer {
    private const val GRID = 24
    private enum class Ink { RED, BLACK }
    private data class Blob(
        val left: Int, val top: Int, val width: Int, val height: Int,
        val mask: BooleanArray, val ink: Ink, val area: Int
    )
    data class Detection(val card: Card, val zone: String, val x: Int, val y: Int, val confidence: Double)
    private data class RankMatch(val rank: Rank, val score: Double)
    private data class SuitMatch(val suit: Suit, val score: Double)

    // Masks sampled from the user's actual game screenshot, normalized to 24x24.
    // The printed face-card labels are Cyrillic-style glyphs: В, Д, К, Т.
    private val rankTemplates: List<Pair<Rank, List<String>>> = listOf(
        Rank.ACE to listOf(
            "........................","........................",".........#####..........",
            ".........###............","...........#............","...........#............",
            "...........##...........","...........##...........","...........##...........",
            "...........##...........","...........##...........","............#...........",
            "............#...........","............#...........","............#...........",
            "............#...........","............#...........","............##..........",
            "............##..........","............##..........","............##..........",
            ".............#..........","........................","........................"
        ),
        Rank.JACK to listOf(
            "........................","........................","........#####...........",
            "........######..........","........##..##..........","........##..##..........",
            "........##..##..........","........##..##..........","........##..##..........",
            "........##..##..........",".........#..##..........",".........#####..........",
            ".........#####..........",".........##..##.........",".........##..##.........",
            ".........##..##.........",".........##..##.........",".........##..##.........",
            ".........##..##.........",".........##..##.........",".........######.........",
            ".........#####..........","........................","........................"
        ),
        Rank.QUEEN to listOf(
            "........................","........................","........####............",
            "........#####...........","........#..##...........","........##.##...........",
            "........##.##...........","........##..#...........",".........#..#...........",
            ".........#..#...........",".........#..#...........",".........#..#...........",
            ".........#..#...........",".........#..##..........",".........#..##..........",
            ".........##.##..........",".........##.##..........",".........##..#..........",
            ".........##..#..........",".........#...##.........","........#######.........",
            "........##..............","........................","........................"
        ),
        Rank.NINE to listOf(
            "........................","........................","..........###...........",
            ".........####...........",".........##.##..........",".........##.##..........",
            ".........##.##..........",".........##.##..........",".........##.##..........",
            ".........##.##..........",".........##.##..........",".........##.##..........",
            ".........#####..........","..........####..........","............##..........",
            "............##..........","............##..........",".........##.##..........",
            ".........##.##..........",".........##.##..........",".........#####..........",
            "..........###...........","........................","........................"
        ),
        Rank.NINE to listOf(
            "........................","........................","..........###...........",
            "..........#.##..........",".........##..#..........",".........##..#..........",
            ".........##..#..........",".........##..#..........",".........##..#..........",
            ".........##..#..........",".........##..#..........",".........#...#..........",
            ".........##.##..........","..........####..........","............##..........",
            "............##..........","............##..........",".........#..##..........",
            ".........#..##..........",".........#..##..........",".........##.#...........",
            "..........###...........","........................","........................"
        ),
        Rank.TEN to listOf(
            "........................","........................",".........#...##.........",
            ".......###..#.##........","........##..#..#........",".........#.##..#........",
            ".........#.##..#........",".........#.##..#........",".........#.##..#........",
            "........##.##..#........","........##.##..#........","........##.#..##........",
            "........##.#..##........","........##.#..##........","........##.#..##........",
            "........##.#..#.........","........##.#..#.........","........#..#..#.........",
            "........#..#..#.........","........#..#..#.........","........#..#..#.........",
            "........#..###..........","........................","........................"
        ),
        Rank.KING to listOf(
            "........................","........................","..........#.............",
            "..........#..##.........","..........#..#..........","..........#..#..........",
            ".........##.#...........",".........##.#...........",".........####...........",
            ".........#.#............",".........###............",".........###............",
            ".........###............",".........#.#............",".........#.#............",
            ".........#.#............",".........#.##...........","........##.##...........",
            "........##.##...........","........##..#...........","........#...#...........",
            "............#...........","........................","........................"
        )
    )

    private val suitTemplates: List<Pair<Suit, List<String>>> = listOf(
        Suit.HEARTS to listOf(
            "........................","........................","........................",
            "........................","......##.......####.....","...########..########...",
            "..####################..","..####################..","..####################..",
            "..####################..","..###################...","...##################...",
            "....################....",".....##############.....",".......##########.......",
            "........########........",".........#######........","..........#####.........",
            "...........###..........","............#...........","........................",
            "........................","........................","........................"
        ),
        Suit.DIAMONDS to listOf(
            "........................","........................","........................",
            "...........##...........","..........###...........","..........####..........",
            ".........######.........","........########........",".......##########.......",
            "......############......","...##################...","..####################..",
            "..####################..","...##################...",".....#############......",
            ".......##########.......","........########........",".........######.........",
            "..........####..........","...........###..........","...........##...........",
            "........................","........................","........................"
        ),
        Suit.SPADES to listOf(
            "........................","........................","........................",
            "........................","...........##...........","..........####..........",
            ".........######.........","........########........","......############......",
            "......############......",".....##############.....","....################....",
            "..####################..","..####################..","..####################..",
            "..####################..","..#########..#########..","..########....########..",
            "....#####......#####....","........................","........................",
            "........................","........................","........................"
        ),
        Suit.CLUBS to listOf(
            "........................","........................",".........###............",
            "........######..........","........######..........","........#######.........",
            "........#######.........",".........#####..........","..........###...####....",
            "...........#....####....","....####....#..######...","...######..##.#######...",
            "...##################...","...#######.##..######...","...######...#...###.....",
            "...######..##...##......","......##...##...........","............##..........",
            "............###.........","...........####.........","..........#####.........",
            "..........#.............","........................","........................"
        )
    )

    private fun template(rows: List<String>): BooleanArray =
        BooleanArray(GRID * GRID) { i -> rows[i / GRID].getOrElse(i % GRID) { '.' } == '#' }

    private val rankMasks = rankTemplates.map { it.first to template(it.second) }
    private val suitMasks = suitTemplates.map { it.first to template(it.second) }

    @Volatile
    var lastDiagnosticSummary: String = "Ожидание первого кадра"
        private set

    fun detect(bitmap: Bitmap): List<Detection> {
        val found = mutableListOf<Detection>()
        val report = mutableListOf<String>()
        val zones = listOf(
            // Table cards are face-up in the upper-middle band; stop before their inverted lower index.
            Triple("стол", (bitmap.height * 0.18f).toInt(), (bitmap.height * 0.40f).toInt()),
            Triple("рука", (bitmap.height * 0.62f).toInt(), (bitmap.height * 0.92f).toInt())
        )
        zones.forEach { (zone, top, bottom) ->
            val blobs = Ink.values().flatMap { ink -> extract(bitmap, ink, top, bottom) }
            val ranks = mergeTenDigits(blobs.filter { isRankSize(it, zone, bitmap) })
            val suits = blobs.filter { isSuitSize(it, zone, bitmap) }
            var rankMatches = 0
            var suitMatches = 0
            ranks.forEach rankLoop@ { rankBlob ->
                val rankMatch = classifyRank(rankBlob) ?: return@rankLoop
                rankMatches++
                val suitMatch = findSuit(rankBlob, suits, zone) ?: return@rankLoop
                suitMatches++
                val confidence = (rankMatch.score * 0.55 + suitMatch.score * 0.45).coerceIn(0.0, 1.0)
                found.add(Detection(Card(rankMatch.rank, suitMatch.suit), zone, rankBlob.left, rankBlob.top, confidence))
            }
            report.add("$zone: компонентов ${blobs.size}, кандидатов ранга ${ranks.size}, рангов ${rankMatches}, мастей ${suits.size}, полных карт ${suitMatches}")
        }
        lastDiagnosticSummary = report.joinToString(" • ")
        return found.distinctBy { "${it.zone}:${it.card}:${it.x / 8}" }
    }

    private fun extract(bitmap: Bitmap, ink: Ink, top: Int, bottom: Int): List<Blob> {
        val width = bitmap.width
        val height = (bottom - top).coerceAtLeast(1)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, top, width, height)
        val mask = BooleanArray(pixels.size) { i ->
            val c = pixels[i]
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            if (ink == Ink.RED) r > 120 && r > g * 1.18 && r > b * 1.15
            else r < 110 && g < 110 && b < 110
        }
        val visited = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        val out = mutableListOf<Blob>()
        for (start in mask.indices) {
            if (!mask[start] || visited[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start
            visited[start] = true
            var left = width; var right = 0; var yTop = height; var yBottom = 0
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < yTop) yTop = y
                if (y > yBottom) yBottom = y
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx; val ny = y + dy
                    if (nx !in 0 until width || ny !in 0 until height) continue
                    val next = ny * width + nx
                    if (mask[next] && !visited[next]) {
                        visited[next] = true
                        queue[tail++] = next
                    }
                }
            }
            val bw = right - left + 1
            val bh = yBottom - yTop + 1
            if (tail < 60 || bw < 5 || bh < 8 || tail > width * height / 8) continue
            val cropped = BooleanArray(bw * bh)
            for (i in 0 until tail) {
                val index = queue[i]
                val x = index % width - left
                val y = index / width - yTop
                cropped[y * bw + x] = true
            }
            out.add(Blob(left, yTop + top, bw, bh, cropped, ink, tail))
        }
        return out
    }

    private fun isRankSize(blob: Blob, zone: String, bitmap: Bitmap): Boolean {
        val minH = if (zone == "hand") bitmap.height * 0.043f else bitmap.height * 0.022f
        val maxH = if (zone == "hand") bitmap.height * 0.090f else bitmap.height * 0.060f
        val aspect = blob.width.toFloat() / blob.height
        return blob.height in minH.toInt()..maxH.toInt() &&
            blob.width >= bitmap.width * 0.014f &&
            blob.width <= bitmap.width * 0.115f &&
            aspect in 0.16f..0.78f && blob.area >= 180
    }

    private fun isSuitSize(blob: Blob, zone: String, bitmap: Bitmap): Boolean {
        val minH = if (zone == "hand") bitmap.height * 0.025f else bitmap.height * 0.010f
        val maxH = if (zone == "hand") bitmap.height * 0.065f else bitmap.height * 0.040f
        val aspect = blob.width.toFloat() / blob.height
        return blob.height in minH.toInt()..maxH.toInt() &&
            blob.width >= bitmap.width * 0.025f &&
            blob.width <= bitmap.width * 0.13f &&
            aspect in 0.55f..1.45f && blob.area >= 180
    }

    private fun mergeTenDigits(source: List<Blob>): List<Blob> {
        val sorted = source.sortedBy { it.left }
        val used = BooleanArray(sorted.size)
        val result = mutableListOf<Blob>()
        sorted.indices.forEach { index ->
            if (used[index]) return@forEach
            val group = mutableListOf(sorted[index])
            used[index] = true
            var changed = true
            while (changed) {
                changed = false
                val left = group.minOf { it.left }
                val top = group.minOf { it.top }
                val right = group.maxOf { it.left + it.width }
                val bottom = group.maxOf { it.top + it.height }
                for (j in sorted.indices) {
                    if (used[j]) continue
                    val candidate = sorted[j]
                    if (candidate.ink != group.first().ink) continue
                    val overlap = (min(bottom, candidate.top + candidate.height) - max(top, candidate.top)).coerceAtLeast(0)
                    val minHeight = min(bottom - top, candidate.height).coerceAtLeast(1)
                    val gap = max(0, max(left - (candidate.left + candidate.width), candidate.left - right))
                    if (overlap.toFloat() / minHeight > 0.75f &&
                        gap < group.first().height * 0.08f &&
                        abs(candidate.top - top) < group.first().height * 0.04f &&
                        abs(candidate.height - group.first().height) < group.first().height * 0.02f
                    ) {
                        group.add(candidate)
                        used[j] = true
                        changed = true
                        break
                    }
                }
            }
            if (group.size == 1) result.add(group.first()) else result.add(combine(group))
        }
        return result
    }

    private fun combine(group: List<Blob>): Blob {
        val left = group.minOf { it.left }
        val top = group.minOf { it.top }
        val right = group.maxOf { it.left + it.width }
        val bottom = group.maxOf { it.top + it.height }
        val width = right - left
        val height = bottom - top
        val mask = BooleanArray(width * height)
        group.forEach { blob ->
            for (y in 0 until blob.height) for (x in 0 until blob.width) {
                if (blob.mask[y * blob.width + x]) {
                    mask[(blob.top - top + y) * width + blob.left - left + x] = true
                }
            }
        }
        return Blob(left, top, width, height, mask, group.first().ink, group.sumOf { it.area })
    }

    private fun normalize(blob: Blob): BooleanArray {
        val result = BooleanArray(GRID * GRID)
        val scale = min((GRID - 4f) / blob.width, (GRID - 4f) / blob.height)
        val drawW = (blob.width * scale).toInt().coerceAtLeast(1)
        val drawH = (blob.height * scale).toInt().coerceAtLeast(1)
        val offsetX = (GRID - drawW) / 2
        val offsetY = (GRID - drawH) / 2
        for (y in 0 until drawH) for (x in 0 until drawW) {
            val sx = ((x + 0.5f) / drawW * blob.width).toInt().coerceIn(0, blob.width - 1)
            val sy = ((y + 0.5f) / drawH * blob.height).toInt().coerceIn(0, blob.height - 1)
            if (blob.mask[sy * blob.width + sx]) result[(offsetY + y) * GRID + offsetX + x] = true
        }
        return result
    }

    private fun similarity(a: BooleanArray, b: BooleanArray): Double {
        var intersection = 0
        var union = 0
        for (i in a.indices) {
            if (a[i] || b[i]) union++
            if (a[i] && b[i]) intersection++
        }
        return if (union == 0) 0.0 else intersection.toDouble() / union
    }

    private fun classifyRank(blob: Blob): RankMatch? {
        val normalized = normalize(blob)
        val ranked = rankMasks.groupBy({ it.first }, { it.second })
            .map { (rank, masks) -> RankMatch(rank, masks.maxOf { similarity(normalized, it) }) }
            .sortedByDescending { it.score }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)?.score ?: 0.0
        if (best.score < 0.46 || best.score - second < 0.025) return null
        return best
    }

    private fun findSuit(rank: Blob, candidates: List<Blob>, zone: String): SuitMatch? {
        val minTop = if (zone == "table") rank.top - rank.height * 0.15f
            else rank.top + rank.height - rank.height * 0.08f
        val maxTop = if (zone == "table") rank.top + rank.height * 0.95f
            else rank.top + rank.height + rank.height * 0.92f
        val minLeft = rank.left - rank.height * 0.30f
        val maxRight = rank.left + rank.width + rank.height * if (zone == "table") 1.10f else 0.80f
        val local = candidates.filter {
            it.ink == rank.ink &&
                it.top >= minTop && it.top <= maxTop &&
                it.left >= minLeft && it.left <= maxRight
        }
        val allowed = if (rank.ink == Ink.RED) listOf(Suit.HEARTS, Suit.DIAMONDS)
        else listOf(Suit.CLUBS, Suit.SPADES)
        val ranked = local.mapNotNull { blob ->
            val n = normalize(blob)
            val scores = suitMasks.filter { it.first in allowed }
                .map { SuitMatch(it.first, similarity(n, it.second)) }
                .sortedByDescending { it.score }
            val best = scores.firstOrNull() ?: return@mapNotNull null
            val dx = abs((blob.left + blob.width / 2f) - (rank.left + rank.width / 2f))
            val dy = abs(blob.top - (rank.top + rank.height))
            val locationPenalty = (dx / rank.height) * 0.001 + (dy / rank.height) * 0.0005
            best.copy(score = best.score - locationPenalty)
        }.sortedByDescending { it.score }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)?.score ?: 0.0
        if (best.score < 0.52 || best.score - second < 0.025) return null
        return best
    }
}
