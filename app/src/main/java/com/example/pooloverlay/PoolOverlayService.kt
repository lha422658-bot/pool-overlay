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
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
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
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class PoolOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: PoolLinesView
    private lateinit var overlayParams: WindowManager.LayoutParams
    private lateinit var controlPanel: LinearLayout
    private lateinit var autoButton: TextView
    private lateinit var scanButton: TextView
    private lateinit var modeButton: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var scanThread: HandlerThread? = null
    private var scanHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureWidth = 0
    private var captureHeight = 0

    private var hasProjection = false
    private var isEditMode = false
    private var isAutoScan = false
    private val isProcessingFrame = AtomicBoolean(false)

    private val scanIntervalMs = 350L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post {
                isAutoScan = false
                updateAutoButtonUi()
                hasProjection = false
                releaseCaptureSession()
                mediaProjection = null
            }
        }
    }

    private val autoScanRunnable = object : Runnable {
        override fun run() {
            if (!isAutoScan) return
            if (!isEditMode && hasProjection) {
                triggerFrameAnalysis()
            }
            mainHandler.postDelayed(this, scanIntervalMs)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification(withProjection = false)

        scanThread = HandlerThread("PoolOverlayScanThread").apply { start() }
        scanHandler = Handler(scanThread!!.looper)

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
            try {
                startForegroundWithNotification(withProjection = true)
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = manager.getMediaProjection(resultCode, data)
                if (projection != null) {
                    projection.registerCallback(projectionCallback, mainHandler)
                    mediaProjection = projection
                    hasProjection = true
                    ensureCaptureSession()
                }
            } catch (_: Exception) {
                hasProjection = false
                Toast.makeText(this, "Захват экрана недоступен", Toast.LENGTH_SHORT).show()
            }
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
            setPadding(16, 10, 12, 10)
            gravity = Gravity.CENTER_VERTICAL
        }

        autoButton = TextView(this).apply {
            text = "AUTO"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(14, 8, 12, 8)
            setOnClickListener { toggleAutoScan() }
        }

        scanButton = TextView(this).apply {
            text = "SCAN"
            setTextColor(Color.rgb(
