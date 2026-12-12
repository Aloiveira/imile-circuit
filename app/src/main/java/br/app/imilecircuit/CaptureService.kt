package br.app.imilecircuit

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Serviço que grava a tela (MediaProjection) e mostra um botão flutuante.
 * "Capturar" lê a tela atual; "Auto" lê a cada 1,5 s enquanto você rola a lista do iMile.
 */
class CaptureService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "captura"
        var running = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var overlay: View? = null
    private var status: TextView? = null
    private var autoBtn: Button? = null
    private var busy = false
    private var auto = false
    private var width = 0
    private var height = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || running) return START_NOT_STICKY
        startForegroundNow()
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                            else intent.getParcelableExtra(EXTRA_DATA)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        if (projection == null) { stopSelf(); return START_NOT_STICKY }
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }
        }, main)
        startDisplay()
        showOverlay()
        running = true
        return START_NOT_STICKY
    }

    private fun startForegroundNow() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Captura de tela", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("iMile → Circuit capturando")
            .setContentText("Use o botão flutuante sobre o iMile")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    @SuppressLint("WrongConstant")
    private fun startDisplay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            width = b.width(); height = b.height()
            metrics.densityDpi = resources.displayMetrics.densityDpi
        } else {
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels; height = metrics.heightPixels
        }
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay(
            "imile-captura", width, height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, main
        )
    }

    // ---------- botão flutuante ----------
    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun showOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val dp = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply { setColor(Color.argb(225, 29, 43, 216)); cornerRadius = 16 * dp }
        }
        val handle = TextView(this).apply {
            text = "⠿ arrastar"; setTextColor(Color.WHITE); textSize = 11f; gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "0 entregas"; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
        }
        fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label; textSize = 13f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { onClick() }
        }
        box.addView(handle)
        box.addView(btn("Capturar") { capture(manual = true) })
        autoBtn = btn("Auto: não") { toggleAuto() }
        box.addView(autoBtn)
        box.addView(btn("Concluir") { finishCapture() })
        box.addView(status)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 0; y = (220 * dp).toInt() }

        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = ox - (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                    wm.updateViewLayout(box, lp)
                }
            }
            true
        }
        wm.addView(box, lp)
        overlay = box
        updateStatus()
    }

    private fun updateStatus() {
        status?.text = "${Store.all(this).size} entregas"
    }

    private fun toggleAuto() {
        auto = !auto
        autoBtn?.text = if (auto) "Auto: sim" else "Auto: não"
        if (auto) {
            Toast.makeText(this, "Role a lista do iMile devagar", Toast.LENGTH_SHORT).show()
            tick()
        }
    }

    private fun tick() {
        if (!auto) return
        capture(manual = false)
        main.postDelayed({ tick() }, 1500)
    }

    private fun finishCapture() {
        auto = false
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        stopSelf()
    }

    // ---------- captura + leitura ----------
    private fun capture(manual: Boolean) {
        if (busy) return
        val img = reader?.acquireLatestImage()
        if (img == null) {
            if (manual) Toast.makeText(this, "Tela ainda não pronta, tente de novo", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        val full: Bitmap = try {
            val plane = img.planes[0]
            val rowPad = plane.rowStride - plane.pixelStride * img.width
            Bitmap.createBitmap(img.width + rowPad / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                .also { it.copyPixelsFromBuffer(plane.buffer) }
        } catch (e: Exception) {
            busy = false; img.close(); return
        }
        img.close()
        // não ler a área do próprio botão flutuante
        val ov = overlay
        if (ov != null && ov.isAttachedToWindow) {
            val loc = IntArray(2); ov.getLocationOnScreen(loc)
            android.graphics.Canvas(full).drawRect(
                loc[0].toFloat(), loc[1].toFloat(), (loc[0] + ov.width).toFloat(), (loc[1] + ov.height).toFloat(),
                android.graphics.Paint().apply { color = Color.WHITE })
        }
        val bmp = if (full.width != width) Bitmap.createBitmap(full, 0, 0, width.coerceAtMost(full.width), full.height) else full
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { b -> b.lines }.mapNotNull { l ->
                    val r = l.boundingBox ?: return@mapNotNull null
                    OcrLine(l.text, r.left, r.top, r.bottom, l.angle)
                }
                val found = Parser.parse(lines)
                val novas = Store.add(this, found)
                updateStatus()
                if (manual || novas > 0) {
                    val msg = when {
                        novas > 0 -> "+$novas entregas"
                        found.isNotEmpty() -> "Já capturadas"
                        else -> "Nenhuma entrega nesta tela"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
            .addOnFailureListener { if (manual) Toast.makeText(this, "Falha ao ler a tela", Toast.LENGTH_SHORT).show() }
            .addOnCompleteListener { busy = false }
    }

    override fun onDestroy() {
        auto = false
        running = false
        main.removeCallbacksAndMessages(null)
        overlay?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        overlay = null
        display?.release()
        reader?.close()
        projection?.stop()
        super.onDestroy()
    }
}
