package io.github.aftercolour.lyra.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Notice
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Screen

/** Reads the code that another device shows. The pictures stay in the memory of the phone and are gone at once. */
@Composable
fun CodeScanner(browser: Browser) {
    val activity = browser.activity
    val camera = remember {
        CodeCamera(activity, { text ->
            if (browser.screen == Screen.SCAN && text.startsWith("LYRA:")) {
                browser.screen = Screen.SYNC
                browser.sync.connect(text)
            }
        }) {
            if (browser.screen == Screen.SCAN) browser.screen = Screen.SYNC
            browser.notice = Notice(activity.getString(R.string.sync_camera_failed))
        }
    }
    DisposableEffect(Unit) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) camera.start() else if (event == Lifecycle.Event.ON_STOP) camera.stop()
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            camera.stop()
        }
    }
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        val shape = RoundedCornerShape(28.dp)
        Box(Modifier.widthIn(max = 380.dp).weight(1f, false).aspectRatio(1f).clip(shape).background(Color.Black)) {
            AndroidView({ camera.view }, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().padding(44.dp).border(3.dp, Color.White.copy(alpha = .85f), RoundedCornerShape(20.dp)))
        }
        Label(stringResource(R.string.sync_scan_how), Modifier.widthIn(max = 380.dp), LocalPalette.current.text2, 15.sp, align = TextAlign.Center, lines = 5)
    }
}

/** The camera at the back, with what it sees in [view]. [found] and [failed] are called on the main thread. */
private class CodeCamera(private val context: Context, private val found: (String) -> Unit, private val failed: () -> Unit) {
    val view = TextureView(context)
    private val manager = context.getSystemService(CameraManager::class.java)
    private var id = ""
    private var angle = 0
    private var size = Size(1280, 720)
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var started = false

    init {
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) { if (started && device == null) open() }
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit()
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
        }
    }

    fun start() {
        started = true
        if (view.isAvailable) open()
    }

    fun stop() {
        started = false
        device?.close()
        device = null
        val old = reader
        reader = null
        // On its thread, which may be at the last picture.
        thread?.let { Handler(it.looper).post { old?.close() }; it.quitSafely() }
        thread = null
    }

    private fun fail(why: Any) {
        Log.w("LyraScan", "camera: $why")
        if (!started) return
        stop()
        failed()
    }

    @SuppressLint("MissingPermission")
    private fun open() = try {
        val all = manager.cameraIdList
        id = all.firstOrNull { manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK } ?: all.first()
        val about = manager.getCameraCharacteristics(id)
        angle = about[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90
        // Enough for a code on a screen, and quick to look through.
        val sizes = checkNotNull(about[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]).getOutputSizes(ImageFormat.YUV_420_888)
        size = sizes.filter { it.height in 600..1100 }.minByOrNull { it.width * it.height } ?: sizes.maxBy { it.width * it.height }
        thread = HandlerThread("scan").also { it.start() }
        manager.openCamera(id, context.mainExecutor, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!started || device != null) return camera.close()
                device = camera
                try { show(camera) } catch (e: Exception) { fail(e) }
            }
            override fun onDisconnected(camera: CameraDevice) { if (device === camera) fail("taken") else camera.close() }
            override fun onError(camera: CameraDevice, error: Int) { if (device === camera || device == null) fail(error); camera.close() }
        })
    } catch (e: Exception) { fail(e) }

    private fun show(camera: CameraDevice) {
        val texture = checkNotNull(view.surfaceTexture)
        texture.setDefaultBufferSize(size.width, size.height)
        fit()
        val back = Handler(checkNotNull(thread).looper)
        val pictures = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = pictures
        var done = false
        pictures.setOnImageAvailableListener({ from ->
            val image = runCatching { from.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            // Only the brightness.
            val text = image.use {
                val plane = it.planes[0]
                val bytes = ByteArray(plane.buffer.remaining())
                plane.buffer.get(bytes)
                if (done) null else readCode(bytes, plane.rowStride, it.width, it.height)
            } ?: return@setOnImageAvailableListener
            done = text.startsWith("LYRA:")
            view.post { if (started) found(text) }
        }, back)
        val preview = Surface(texture)
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(preview)
            addTarget(pictures.surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }.build()
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(preview), OutputConfiguration(pictures.surface)),
            context.mainExecutor, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (device === camera) try { session.setRepeatingRequest(request, null, back) } catch (e: Exception) { fail(e) }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) = fail("session")
            }))
    }

    /** The view stretches the picture, which is upright for the phone as it is usually held. */
    private fun fit() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w == 0f || h == 0f) return
        val turn = view.display?.rotation ?: 0
        val (pw, ph) = if (angle % 180 == 0) size.width.toFloat() to size.height.toFloat() else size.height.toFloat() to size.width.toFloat()
        val (tw, th) = if (turn % 2 == 0) pw to ph else ph to pw
        val scale = maxOf(w / tw, h / th)
        view.setTransform(Matrix().apply {
            setScale(pw / w * scale, ph / h * scale, w / 2, h / 2)
            postRotate(-90f * turn, w / 2, h / 2)
        })
    }
}
