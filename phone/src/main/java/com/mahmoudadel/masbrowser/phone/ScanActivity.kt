package com.mahmoudadel.masbrowser.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Reads the QR from the TV screen. The camera permission is asked here, at the moment the
 * user taps the scan button, never on app start.
 */
class ScanActivity : Activity(), TextureView.SurfaceTextureListener {

    private lateinit var texture: TextureView
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler
    private val decoder = MultiFormatReader()

    @Volatile
    private var finished = false
    private var frames = 0
    private var opened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        worker = HandlerThread("scan")
        worker.start()
        handler = Handler(worker.looper)
        decoder.setHints(mapOf<DecodeHintType, Any>(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        buildUi()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 7)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (texture.isAvailable) openCamera()
        } else {
            Toast.makeText(this, "من غير إذن الكاميرا مش هقدر أقرا الـ QR. اكتب الـ IP والـ PIN يدويًا.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onDestroy() {
        closeAll()
        worker.quitSafely()
        super.onDestroy()
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        texture = TextureView(this)
        texture.surfaceTextureListener = this
        root.addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val hint = TextView(this)
        hint.text = "وجّه الكاميرا ناحية الـ QR اللي على شاشة التلفزيون"
        hint.setTextColor(Color.WHITE)
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        hint.setBackgroundColor(0x99000000.toInt())
        hint.setPadding(dp(16), dp(12), dp(16), dp(12))
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.gravity = Gravity.TOP
        root.addView(hint, params)

        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (opened) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(CameraManager::class.java) ?: return
        val ids = manager.cameraIdList
        val id = ids.firstOrNull { backFacing(manager, it) } ?: ids.firstOrNull() ?: return
        opened = true
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    startPreview(manager, device)
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    camera = null
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    camera = null
                }
            }, handler)
        } catch (t: Throwable) {
            Toast.makeText(this, "الكاميرا مش متاحة", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun backFacing(manager: CameraManager, id: String): Boolean = try {
        manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
    } catch (t: Throwable) {
        false
    }

    private fun startPreview(manager: CameraManager, device: CameraDevice) {
        val surfaceTexture = texture.surfaceTexture ?: return
        val map = try {
            manager.getCameraCharacteristics(device.id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        } catch (t: Throwable) {
            null
        }
        val previewSize = map?.getOutputSizes(SurfaceTexture::class.java)?.firstOrNull { it.width <= 1280 && it.height <= 720 } ?: Size(640, 480)
        val analysisSize = map?.getOutputSizes(ImageFormat.YUV_420_888)?.firstOrNull { it.width <= 1280 && it.height <= 720 } ?: Size(640, 480)
        surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val previewSurface = Surface(surfaceTexture)
        val imageReader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 2)
        reader = imageReader
        imageReader.setOnImageAvailableListener({ r -> onFrame(r) }, handler)
        try {
            device.createCaptureSession(listOf(previewSurface, imageReader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(captureSession: CameraCaptureSession) {
                    session = captureSession
                    try {
                        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        builder.addTarget(previewSurface)
                        builder.addTarget(imageReader.surface)
                        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        captureSession.setRepeatingRequest(builder.build(), null, handler)
                    } catch (t: Throwable) {
                    }
                }

                override fun onConfigureFailed(captureSession: CameraCaptureSession) {}
            }, handler)
        } catch (t: Throwable) {
        }
    }

    private fun onFrame(imageReader: ImageReader) {
        val image = try {
            imageReader.acquireLatestImage()
        } catch (t: Throwable) {
            null
        } ?: return
        try {
            if (finished) return
            frames++
            if (frames % 3 != 0) return
            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride
            val buffer = plane.buffer
            val raw = ByteArray(buffer.remaining())
            buffer.get(raw)
            val data = if (rowStride == width) raw else crop(raw, width, height, rowStride)
            if (data != null) decode(data, width, height)
        } catch (t: Throwable) {
        } finally {
            image.close()
        }
    }

    private fun crop(raw: ByteArray, width: Int, height: Int, rowStride: Int): ByteArray? {
        if (raw.size < rowStride * (height - 1) + width) return null
        val out = ByteArray(width * height)
        var offset = 0
        for (row in 0 until height) {
            System.arraycopy(raw, row * rowStride, out, offset, width)
            offset += width
        }
        return out
    }

    private fun decode(data: ByteArray, width: Int, height: Int) {
        try {
            val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val result = decoder.decodeWithState(bitmap)
            val text = result?.text
            if (!text.isNullOrBlank()) done(text)
        } catch (t: Throwable) {
        } finally {
            decoder.reset()
        }
    }

    private fun done(text: String) {
        if (finished) return
        finished = true
        val intent = Intent()
        intent.putExtra(EXTRA_PAYLOAD, text)
        setResult(RESULT_OK, intent)
        runOnUiThread { finish() }
    }

    private fun closeAll() {
        try { session?.close() } catch (t: Throwable) {}
        try { camera?.close() } catch (t: Throwable) {}
        try { reader?.close() } catch (t: Throwable) {}
        session = null
        camera = null
        reader = null
    }

    companion object {
        const val EXTRA_PAYLOAD = "payload"
    }
}
