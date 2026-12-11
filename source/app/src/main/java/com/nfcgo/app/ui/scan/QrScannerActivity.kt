package com.nfcgo.app.ui.scan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Camera
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 二维码扫描页：相机实时预览 + 本地 ZXing 解码，也可从相册选图识别。
 *
 * 不依赖 CameraX / Play Services，用系统 Camera API（虽然旧，但所有设备都有）。
 * Wi-Fi 写入页通过 ActivityResult 启动它，拿到 `WIFI:...` 文本后解析回填。
 */
class QrScannerActivity : Activity(), SurfaceHolder.Callback, Camera.PreviewCallback {

    companion object {
        const val EXTRA_TEXT = "extra_qr_text"
        private const val REQ_CAMERA = 71
        private const val REQ_PICK_IMAGE = 72
        private const val MAX_IMAGE_SIDE = 2400
    }

    private lateinit var surfaceView: SurfaceView
    private lateinit var box: FrameLayout
    private lateinit var hint: TextView
    private var camera: Camera? = null
    private var previewing = false
    private var previewWidth = 0
    private var previewHeight = 0

    private val worker = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private var lastAttempt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        surfaceView = SurfaceView(this)
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        // 取景框（尺寸会在拿到预览尺寸后按画面比例重算）
        val initialBox = (resources.displayMetrics.widthPixels * 0.68f).toInt()
        box = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(4, Color.parseColor("#80FFFFFF"))
                cornerRadius = 24f * density
            }
        }
        root.addView(
            box,
            FrameLayout.LayoutParams(initialBox, initialBox).apply { gravity = Gravity.CENTER },
        )

        hint = TextView(this).apply {
            text = "将 Wi-Fi 二维码放入框内，自动识别"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(24, 16, 24, 16)
        }
        root.addView(
            hint,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM
                bottomMargin = (24 * density).toInt()
            },
        )

        val gallery = Button(this).apply {
            text = "从相册选择"
            setOnClickListener { openGallery() }
        }
        root.addView(
            gallery,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = (84 * density).toInt()
            },
        )

        val cancel = Button(this).apply {
            text = "取消"
            setOnClickListener { finishCancelled() }
        }
        root.addView(
            cancel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = (16 * density).toInt()
                rightMargin = (16 * density).toInt()
            },
        )

        setContentView(root)

        // targetSdk 37 强制 edge-to-edge：不处理 insets 的话按钮会钻进状态栏 / 手势条。
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        } else {
            surfaceView.holder.addCallback(this)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                surfaceView.holder.addCallback(this)
            } else {
                hint.text = "没有相机权限，仍可从相册选择"
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = openCamera(holder)

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = releaseCamera()

    /** 选一个比例接近屏幕、且不至于糊的预览尺寸（旧代码选最小尺寸，画面会被拉伸得很怪）。 */
    private fun choosePreviewSize(params: Camera.Parameters): Camera.Size? {
        val all = params.supportedPreviewSizes ?: return null
        if (all.isEmpty()) return null
        val dm = resources.displayMetrics
        val screenAspect = dm.widthPixels.toFloat() / dm.heightPixels.toFloat()
        val pool = all.filter { it.width >= 480 && it.height >= 480 && it.width <= 1920 && it.height <= 1920 }
            .ifEmpty { all }
        return pool.minByOrNull { size ->
            // setDisplayOrientation(90) 后，预览帧在屏幕上以 (height × width) 显示
            val shownAspect = size.height.toFloat() / size.width.toFloat()
            val aspectPenalty = abs(shownAspect - screenAspect) * 4f
            val sharpnessPenalty = abs(size.width - 1280).toFloat() / 1280f
            aspectPenalty + sharpnessPenalty
        }
    }

    /** 让 SurfaceView 保持预览画面的真实比例，居中留黑边，而不是铺满拉伸。 */
    private fun adjustSurface() {
        if (previewWidth <= 0 || previewHeight <= 0) return
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val aspect = previewHeight.toFloat() / previewWidth.toFloat()
        val width: Int
        val height: Int
        if (screenW.toFloat() / screenH.toFloat() > aspect) {
            height = screenH
            width = (height * aspect).toInt()
        } else {
            width = screenW
            height = (width / aspect).toInt()
        }
        surfaceView.layoutParams = FrameLayout.LayoutParams(width, height).apply {
            gravity = Gravity.CENTER
        }
        val boxSize = (minOf(width, height) * 0.68f).toInt()
        box.layoutParams = FrameLayout.LayoutParams(boxSize, boxSize).apply {
            gravity = Gravity.CENTER
        }
    }

    /** 按传感器方向算旋转角，正面/反面摄像头都正确。 */
    private fun displayOrientation(): Int {
        val info = Camera.CameraInfo()
        Camera.getCameraInfo(0, info)
        val rotation = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
            (360 - ((info.orientation + rotation) % 360)) % 360
        } else {
            (info.orientation - rotation + 360) % 360
        }
    }

    private fun openCamera(holder: SurfaceHolder) {
        if (camera != null) return
        val c = runCatching { Camera.open() }.getOrNull()
        if (c == null) {
            hint.text = "打不开相机，可从相册选择二维码"
            return
        }
        camera = c
        runCatching {
            val params = c.parameters
            val size = choosePreviewSize(params)
            if (size != null) {
                previewWidth = size.width
                previewHeight = size.height
                params.setPreviewSize(size.width, size.height)
            }
            val focusModes = params.supportedFocusModes ?: emptyList()
            if (focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            } else if (focusModes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                params.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
            }
            c.parameters = params
            adjustSurface()
            c.setPreviewDisplay(holder)
            c.setDisplayOrientation(displayOrientation())
            c.setPreviewCallback(this)
            c.startPreview()
            previewing = true
        }.onFailure {
            hint.text = "相机启动失败：${it.message}，可从相册选择"
            releaseCamera()
        }
    }

    override fun onPreviewFrame(data: ByteArray?, camera: Camera?) {
        val bytes = data ?: return
        if (finished.get() || busy.get()) return
        val now = System.currentTimeMillis()
        if (now - lastAttempt < 220) return
        lastAttempt = now

        val width = previewWidth
        val height = previewHeight
        if (width <= 0 || height <= 0) return
        if (busy.compareAndSet(false, true)) {
            worker.execute {
                try {
                    val text = QrDecoder.decodeYuv(bytes, width, height)
                    if (text != null && !finished.get()) {
                        finished.set(true)
                        runOnUiThread { deliver(text) }
                    }
                } finally {
                    busy.set(false)
                }
            }
        }
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK).apply { type = "image/*" }
        runCatching { startActivityForResult(intent, REQ_PICK_IMAGE) }
            .onFailure { hint.text = "打不开相册：${it.message}" }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK_IMAGE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (finished.get()) return
        hint.text = "正在识别图片…"
        worker.execute {
            val text = runCatching { loadBitmap(uri)?.let { QrDecoder.decodeBitmap(it) } }.getOrNull()
            runOnUiThread {
                when {
                    text == null -> hint.text = "这张图没识别出二维码，换一张试试"
                    !finished.get() -> {
                        finished.set(true)
                        deliver(text)
                    }
                }
            }
        }
    }

    /** 先读边界再按采样率加载，避免大图直接 OOM。 */
    private fun loadBitmap(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        var sample = 1
        while (maxOf(w / sample, h / sample) > MAX_IMAGE_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val scale = maxOf(bitmap.width, bitmap.height) / MAX_IMAGE_SIDE.toFloat()
        return if (scale > 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width / scale).toInt(),
                (bitmap.height / scale).toInt(),
                true,
            )
        } else {
            bitmap
        }
    }

    private fun deliver(text: String) {
        setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_TEXT, text),
        )
        finish()
        overridePendingTransition(0, 0)
    }

    private fun finishCancelled() {
        if (finished.compareAndSet(false, true)) {
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        releaseCamera()
    }

    private fun releaseCamera() {
        val c = camera ?: return
        camera = null
        runCatching { c.setPreviewCallback(null) }
        if (previewing) runCatching { c.stopPreview() }
        previewing = false
        runCatching { c.release() }
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseCamera()
        worker.shutdownNow()
    }
}
