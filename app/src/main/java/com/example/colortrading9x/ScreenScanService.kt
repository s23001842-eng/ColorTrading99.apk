package com.example.colortrading9x

import android.app.*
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
import android.os.*
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class ScreenScanService : Service() {

    companion object {
        const val ACTION_START = "ACTION_START_SCAN"
        const val ACTION_STOP = "ACTION_STOP_SCAN"
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_DATA = "EXTRA_DATA"
        var onDigitsScanned: ((String) -> Unit)? = null
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastScanTime = 0L
    private var isProcessing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopProjection()
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            startProjection(resultCode, data)
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "screen_scan_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Screen Auto Scan", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("COLUR TRADING 9X")
            .setContentText("অটো স্ক্রিন স্ক্যান চালু আছে...")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(101, notification)
        }
    }

    private fun extractResultFiveDigits(visionText: Text): List<String>? {
        val lines = visionText.textBlocks.flatMap { it.lines }.map { it.text.trim() }

        // ১. আগে History টেবিলের Period সারিগুলো (যেমন 20261212... + রেজাল্ট) খোঁজা
        val periodDigits = mutableListOf<String>()
        val periodRegex = Regex("202[0-9*]{6,}")
        for (line in lines) {
            if (periodRegex.containsMatchIn(line)) {
                val withoutPeriod = line.replace(periodRegex, " ")
                val nums = Regex("\\b[0-9]\\b").findAll(withoutPeriod).map { it.value }.toList()
                // যদি এক সারিতেই ৫টি নম্বর থাকে (যেমন 5D গেমে: 5 9 5 9 6)
                if (nums.size == 5) {
                    return nums
                }
                if (nums.isNotEmpty()) {
                    periodDigits.add(nums.first())
                }
            }
        }
        if (periodDigits.size >= 5) {
            return periodDigits.take(5)
        }

        // ২. নাহলে ওপরের ৫টি বল বা রেজাল্ট সারি খোঁজা (টাইমার ":" ও ০-৯ বাটন সারি বাদ দিয়ে)
        for (line in lines) {
            if (line.contains(":")) continue
            val nums = Regex("\\b[0-9]\\b").findAll(line).map { it.value }.toList()
            if (nums.size == 5) {
                return nums
            }
        }
        return null
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = manager.getMediaProjection(resultCode, data)

        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopProjection()
            }
        }, Handler(Looper.getMainLooper()))

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val now = System.currentTimeMillis()
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener

            try {
                if (!isProcessing && now - lastScanTime >= 3000) {
                    lastScanTime = now
                    isProcessing = true

                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width

                    val rawBitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    rawBitmap.copyPixelsFromBuffer(buffer)
                    val screenBitmap = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
                    rawBitmap.recycle()

                    val inputImage = InputImage.fromBitmap(screenBitmap, 0)
                    recognizer.process(inputImage)
                        .addOnSuccessListener { visionText ->
                            val picked = extractResultFiveDigits(visionText)
                            if (picked != null && picked.size == 5) {
                                onDigitsScanned?.invoke(picked.joinToString(","))
                            }
                        }
                        .addOnCompleteListener {
                            screenBitmap.recycle()
                            isProcessing = false
                        }
                }
            } finally {
                image.close()
            }
        }, Handler(Looper.getMainLooper()))

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "9XAutoScan",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    private fun stopProjection() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
    }

    override fun onDestroy() {
        stopProjection()
        super.onDestroy()
    }
}
