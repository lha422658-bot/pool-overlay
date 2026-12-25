package com.example.pooloverlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class PoolOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: PoolLinesView
    private lateinit var overlayParams: WindowManager.LayoutParams
    private lateinit var controlPanel: LinearLayout
    private lateinit var modeButton: TextView
    private lateinit var scanButton: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var hasProjection = false
    private var isEditMode = false

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification(withProjection = false)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        overlayView = PoolLinesView(this)
        overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            overlayFlags(editMode = false),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        windowManager.addView(overlayView, overlayParams)

        controlPanel = createControlPanel()
        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 32
            y = 140
        }

        attachDragListener(controlPanel, panelParams)
        windowManager.addView(controlPanel, panelParams)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(MainActivity.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(MainActivity.EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(MainActivity.EXTRA_DATA)
        }

        if (resultCode == Activity.RESULT_OK && data != null && mediaProjection == null) {
            startForegroundWithNotification(withProjection = true)
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = manager.getMediaProjection(resultCode, data)
            hasProjection = mediaProjection != null
        }

        return START_NOT_STICKY
    }

    private fun overlayFlags(editMode: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return if (editMode) base else (base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    }

    private fun createControlPanel(): LinearLayout {
        val bg = GradientDrawable().apply {
            setColor(Color.argb(215, 22, 26, 32))
            cornerRadius = 36f
            setStroke(3, Color.argb(180, 0, 255, 180))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = bg
            setPadding(18, 10, 14, 10)
            gravity = Gravity.CENTER_VERTICAL
        }

        scanButton = TextView(this).apply {
            text = "SCAN"
            setTextColor(Color.rgb(0, 255, 180))
            textSize = 13f
            setPadding(16, 8, 14, 8)
            setOnClickListener { scanCueBallOnce() }
        }

        modeButton = TextView(this).apply {
            text = "LOCK"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(14, 8, 14, 8)
            setOnClickListener { toggleEditMode() }
        }

        val closeButton = TextView(this).apply {
            text = "✕"
            setTextColor(Color.rgb(255, 110, 110))
            textSize = 14f
            setPadding(14, 8, 12, 8)
            setOnClickListener { stopSelf() }
        }

        container.addView(scanButton)
        container.addView(modeButton)
        container.addView(closeButton)
        return container
    }

    private fun scanCueBallOnce() {
        val projection = mediaProjection
        if (!hasProjection || projection == null) {
            Toast.makeText(this, "Нет доступа к захвату экрана", Toast.LENGTH_SHORT).show()
            return
        }

        releaseCapture()

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val display = projection.createVirtualDisplay(
            "PoolOverlayCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )
        virtualDisplay = display

        // Скрываем панель и оверлей на момент снимка, чтобы не мешали поиску белого шара
        controlPanel.visibility = View.INVISIBLE
        overlayView.visibility = View.INVISIBLE

        mainHandler.postDelayed({
            try {
                val image = reader.acquireLatestImage()
                if (image == null) {
                    Toast.makeText(this, "Кадр не получен, повтори SCAN", Toast.LENGTH_SHORT).show()
                    return@postDelayed
                }

                val bitmap = imageToBitmap(image, width, height)
                image.close()

                val found = detectCueBall(bitmap)
                bitmap.recycle()

                if (found != null) {
                    overlayView.cuePos.set(found.x, found.y)
                    overlayView.invalidate()
                    Toast.makeText(this, "Биток найден", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Биток не найден, подстрой в EDIT", Toast.LENGTH_SHORT).show()
                }
            } finally {
                overlayView.visibility = View.VISIBLE
                controlPanel.visibility = View.VISIBLE
                releaseCapture()
            }
        }, 140L)
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap {
        val plane = image.planes[0]
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buffer = plane.buffer

        val raw = Bitmap.createBitmap(rowStride / pixelStride, height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buffer)

        return if (raw.width == width) {
            raw
        } else {
            val cropped = Bitmap.createBitmap(raw, 0, 0, width, height)
            raw.recycle()
            cropped
        }
    }

    private fun detectCueBall(bitmap: Bitmap): PointF? {
        val rect = overlayView.tableRect
        val left = rect.left.toInt().coerceIn(0, bitmap.width - 1)
        val right = rect.right.toInt().coerceIn(left + 1, bitmap.width)
        val top = rect.top.toInt().coerceIn(0, bitmap.height - 1)
        val bottom = rect.bottom.toInt().coerceIn(top + 1, bitmap.height)

        val step = 6
        var sumX = 0L
        var sumY = 0L
        var count = 0

        for (y in top until bottom step step) {
            for (x in left until right step step) {
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val minChannel = minOf(r, g, b)
                val maxChannel = maxOf(r, g, b)
                if (minChannel >= 215 && (maxChannel - minChannel) <= 30) {
                    sumX += x
                    sumY += y
                    count++
                }
            }
        }

        if (count < 8) return null
        return PointF(sumX.toFloat() / count, sumY.toFloat() / count)
    }

    private fun releaseCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
    }

    private fun toggleEditMode() {
        isEditMode = !isEditMode
        overlayView.editMode = isEditMode
        overlayParams.flags = overlayFlags(isEditMode)
        windowManager.updateViewLayout(overlayView, overlayParams)

        modeButton.text = if (isEditMode) "EDIT" else "LOCK"
        modeButton.setTextColor(
            if (isEditMode) Color.rgb(255, 220, 60) else Color.WHITE
        )
    }

    private fun attachDragListener(target: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                    }
                    params.x = (initialX - dx).coerceAtLeast(0)
                    params.y = (initialY + dy).coerceAtLeast(0)
                    windowManager.updateViewLayout(target, params)
                    moved
                }
                MotionEvent.ACTION_UP -> moved
                else -> false
            }
        }
    }

    private fun startForegroundWithNotification(withProjection: Boolean) {
        val channelId = "pool_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Pool Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("Оверлей длинных линий активен")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (withProjection && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                @Suppress("DEPRECATION")
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(1, notification, type)
        } else {
            startForeground(1, notification)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        releaseCapture()
        mediaProjection?.stop()
        mediaProjection = null

        if (::controlPanel.isInitialized) {
            windowManager.removeView(controlPanel)
        }
        if (::overlayView.isInitialized) {
            windowManager.removeView(overlayView)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
