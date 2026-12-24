package com.durakhelper.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import java.io.FileOutputStream

class ScreenCaptureService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var workerThread: HandlerThread? = null
    private var lastFrameTime = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(PREF_CAPTURE_ACTIVE, true)
            .putBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)
            .putInt(OverlayService.KEY_FRAMES_SCANNED, 0)
            .putString(OverlayService.KEY_ANALYSIS_STATUS, "Захват включён • нажми СТАРТ")
            .apply()
        sendBroadcast(Intent(OverlayService.ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = manager.getMediaProjection(resultCode, resultData)
            startCapture()
        } catch (error: Exception) {
            broadcastStopped()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        workerThread = HandlerThread("screen-capture").also { it.start() }
        val handler = Handler(workerThread!!.looper)
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ source ->
                val now = System.currentTimeMillis()
                if (now - lastFrameTime < 700L) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val paddedBitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    buffer.rewind()
                    paddedBitmap.copyPixelsFromBuffer(buffer)
                    val frame = if (rowPadding == 0) paddedBitmap else {
                        Bitmap.createBitmap(paddedBitmap, 0, 0, width, height).also {
                            paddedBitmap.recycle()
                        }
                    }
                    saveFrame(frame)
                    frame.recycle()
                    lastFrameTime = now
                } catch (_: Exception) {
                    // A malformed frame is ignored; the next frame can still be processed.
                } finally {
                    image.close()
                }
            }, handler)

            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, handler)

            virtualDisplay = mediaProjection?.createVirtualDisplay(
                "DurakHelperScreen",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        }
    }

    private fun saveFrame(bitmap: Bitmap) {
        val output = File(cacheDir, "latest-screen-frame.jpg")
        FileOutputStream(output).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, stream)
        }
        sendBroadcast(
            Intent(ACTION_FRAME)
                .setPackage(packageName)
                .putExtra(EXTRA_FRAME_PATH, output.absolutePath)
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Захват экрана",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Durak Helper AI")
            .setContentText("Захват экрана активен")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
    }

    private fun broadcastStopped() {
        sendBroadcast(Intent(ACTION_STOPPED).setPackage(packageName))
    }

    override fun onDestroy() {
        getSharedPreferences(OverlayService.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(PREF_CAPTURE_ACTIVE, false)
            .putBoolean(OverlayService.KEY_ANALYSIS_ENABLED, false)
            .putString(OverlayService.KEY_ANALYSIS_STATUS, "Захват остановлен")
            .apply()
        sendBroadcast(Intent(OverlayService.ACTION_ANALYSIS_STATE_CHANGED).setPackage(packageName))
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        workerThread?.quitSafely()
        broadcastStopped()
        super.onDestroy()
    }

    companion object {
        const val ACTION_FRAME = "com.durakhelper.app.SCREEN_FRAME"
        const val ACTION_STOPPED = "com.durakhelper.app.SCREEN_CAPTURE_STOPPED"
        const val EXTRA_FRAME_PATH = "frame_path"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val PREF_CAPTURE_ACTIVE = "capture_active"
        private const val CHANNEL_ID = "screen_capture"
        private const val NOTIFICATION_ID = 42
    }
}
