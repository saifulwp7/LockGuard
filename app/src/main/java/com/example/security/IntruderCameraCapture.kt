package com.example.security

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs

sealed class CaptureResult {
    data class Success(val file: File, val actualFacing: String) : CaptureResult()
    data class Failure(val reason: String) : CaptureResult()
}

/**
 * Headless Camera2 capture engine used both by IntruderCaptureService (background
 * unlock failure) and by the in-app "Run Test Capture" verification button.
 *
 * Uses a brief off-screen SurfaceTexture warm-up pass so front-camera auto-exposure
 * settles before grabbing the final JPEG frame into app-private storage.
 */
object IntruderCameraCapture {

    private const val CAPTURE_TIMEOUT_MS = 10_000L
    private const val WARMUP_MS = 380L
    private const val TARGET_WIDTH = 1280
    private const val TARGET_HEIGHT = 960
    private const val JPEG_QUALITY = 84

    suspend fun capturePhoto(
        context: Context,
        preferFront: Boolean
    ): CaptureResult {
        if (!DeviceAdminHelper.hasCameraPermission(context)) {
            return CaptureResult.Failure("Camera permission is not granted.")
        }

        val result = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
            captureInternal(context.applicationContext, preferFront)
        }
        return result ?: CaptureResult.Failure("Camera capture timed out.")
    }

    @SuppressLint("MissingPermission")
    private suspend fun captureInternal(
        context: Context,
        preferFront: Boolean
    ): CaptureResult = suspendCancellableCoroutine { cont ->
        val completed = AtomicBoolean(false)
        val cameraManager = context.getSystemService(CameraManager::class.java)
        if (cameraManager == null) {
            cont.resume(CaptureResult.Failure("Camera service unavailable on this device."))
            return@suspendCancellableCoroutine
        }

        val selection = selectCamera(cameraManager, preferFront)
        if (selection == null) {
            cont.resume(CaptureResult.Failure("No usable camera sensor found."))
            return@suspendCancellableCoroutine
        }

        val (cameraId, characteristics, actualFacing) = selection
        val thread = HandlerThread("LockGuardCameraThread").apply { start() }
        val handler = Handler(thread.looper)

        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        var imageReader: ImageReader? = null
        var warmupTexture: SurfaceTexture? = null
        var warmupSurface: Surface? = null

        fun cleanup() {
            runCatching { captureSession?.stopRepeating() }
            runCatching { captureSession?.close() }
            runCatching { cameraDevice?.close() }
            runCatching { imageReader?.close() }
            runCatching { warmupSurface?.release() }
            runCatching { warmupTexture?.release() }
            runCatching { thread.quitSafely() }
        }

        fun finish(result: CaptureResult) {
            if (completed.compareAndSet(false, true)) {
                cleanup()
                if (cont.isActive) {
                    cont.resume(result)
                }
            }
        }

        cont.invokeOnCancellation {
            completed.set(true)
            cleanup()
        }

        val jpegSize = pickBestJpegSize(characteristics)
        imageReader = ImageReader.newInstance(
            jpegSize.width,
            jpegSize.height,
            ImageFormat.JPEG,
            2
        ).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer = image.planes[0].buffer
                    val rawBytes = ByteArray(buffer.remaining())
                    buffer.get(rawBytes)
                    val file = saveProcessedJpeg(
                        context = context,
                        rawBytes = rawBytes,
                        characteristics = characteristics,
                        isFront = actualFacing == "FRONT"
                    )
                    finish(CaptureResult.Success(file, actualFacing))
                } catch (e: Exception) {
                    finish(CaptureResult.Failure("Failed to save image: ${e.message ?: "unknown error"}"))
                } finally {
                    image.close()
                }
            }, handler)
        }

        warmupTexture = SurfaceTexture(0).apply {
            setDefaultBufferSize(640, 480)
        }
        warmupSurface = Surface(warmupTexture)

        try {
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        if (completed.get()) {
                            cleanup()
                            return
                        }
                        try {
                            val targets = listOf(warmupSurface!!, imageReader!!.surface)
                            @Suppress("DEPRECATION")
                            camera.createCaptureSession(
                                targets,
                                object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(session: CameraCaptureSession) {
                                        captureSession = session
                                        if (completed.get()) {
                                            cleanup()
                                            return
                                        }
                                        try {
                                            val previewReq = camera.createCaptureRequest(
                                                CameraDevice.TEMPLATE_PREVIEW
                                            ).apply {
                                                addTarget(warmupSurface!!)
                                                set(
                                                    CaptureRequest.CONTROL_MODE,
                                                    CaptureRequest.CONTROL_MODE_AUTO
                                                )
                                                set(
                                                    CaptureRequest.CONTROL_AE_MODE,
                                                    CaptureRequest.CONTROL_AE_MODE_ON
                                                )
                                                set(
                                                    CaptureRequest.CONTROL_AWB_MODE,
                                                    CaptureRequest.CONTROL_AWB_MODE_AUTO
                                                )
                                            }.build()
                                            session.setRepeatingRequest(previewReq, null, handler)

                                            handler.postDelayed({
                                                if (completed.get()) return@postDelayed
                                                try {
                                                    session.stopRepeating()
                                                    val stillReq = camera.createCaptureRequest(
                                                        CameraDevice.TEMPLATE_STILL_CAPTURE
                                                    ).apply {
                                                        addTarget(imageReader!!.surface)
                                                        set(
                                                            CaptureRequest.CONTROL_MODE,
                                                            CaptureRequest.CONTROL_MODE_AUTO
                                                        )
                                                        set(
                                                            CaptureRequest.CONTROL_AE_MODE,
                                                            CaptureRequest.CONTROL_AE_MODE_ON
                                                        )
                                                        set(
                                                            CaptureRequest.CONTROL_AWB_MODE,
                                                            CaptureRequest.CONTROL_AWB_MODE_AUTO
                                                        )
                                                        set(
                                                            CaptureRequest.JPEG_QUALITY,
                                                            JPEG_QUALITY.toByte()
                                                        )
                                                        set(
                                                            CaptureRequest.JPEG_ORIENTATION,
                                                            computeJpegOrientation(context, characteristics)
                                                        )
                                                    }.build()
                                                    session.capture(stillReq, null, handler)
                                                } catch (e: Exception) {
                                                    finish(
                                                        CaptureResult.Failure(
                                                            "Capture trigger failed: ${e.message ?: "camera error"}"
                                                        )
                                                    )
                                                }
                                            }, WARMUP_MS)
                                        } catch (e: Exception) {
                                            finish(
                                                CaptureResult.Failure(
                                                    "Warm-up failed: ${e.message ?: "camera error"}"
                                                )
                                            )
                                        }
                                    }

                                    override fun onConfigureFailed(session: CameraCaptureSession) {
                                        finish(CaptureResult.Failure("Camera session configuration failed."))
                                    }
                                },
                                handler
                            )
                        } catch (e: Exception) {
                            finish(CaptureResult.Failure("Session setup error: ${e.message ?: "unknown"}"))
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        finish(CaptureResult.Failure("Camera disconnected during capture."))
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        val reason = when (error) {
                            ERROR_CAMERA_IN_USE -> "Camera is currently in use by another app."
                            ERROR_MAX_CAMERAS_IN_USE -> "Maximum cameras already open."
                            ERROR_CAMERA_DISABLED -> "Camera is disabled by device policy."
                            ERROR_CAMERA_DEVICE -> "Camera hardware error."
                            ERROR_CAMERA_SERVICE -> "Camera service error."
                            else -> "Camera error code $error."
                        }
                        finish(CaptureResult.Failure(reason))
                    }
                },
                handler
            )
        } catch (e: SecurityException) {
            finish(CaptureResult.Failure("Camera permission denied or restricted by OS."))
        } catch (e: Exception) {
            finish(CaptureResult.Failure("Could not open camera: ${e.message ?: "unknown error"}"))
        }
    }

    private fun selectCamera(
        manager: CameraManager,
        preferFront: Boolean
    ): Triple<String, CameraCharacteristics, String>? {
        val preferredLens = if (preferFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val fallbackLens = if (preferFront) {
            CameraCharacteristics.LENS_FACING_BACK
        } else {
            CameraCharacteristics.LENS_FACING_FRONT
        }

        val ids = runCatching { manager.cameraIdList }.getOrNull().orEmpty()
        var fallback: Triple<String, CameraCharacteristics, String>? = null

        for (id in ids) {
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            val facingLabel = if (facing == CameraCharacteristics.LENS_FACING_FRONT) "FRONT" else "BACK"
            if (facing == preferredLens) {
                return Triple(id, chars, facingLabel)
            }
            if (facing == fallbackLens || fallback == null) {
                fallback = Triple(id, chars, facingLabel)
            }
        }
        return fallback
    }

    private fun pickBestJpegSize(characteristics: CameraCharacteristics): Size {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty()
        if (sizes.isEmpty()) return Size(TARGET_WIDTH, TARGET_HEIGHT)
        val targetPixels = TARGET_WIDTH * TARGET_HEIGHT
        return sizes
            .filter { it.width in 640..1920 && it.height in 480..1440 }
            .minByOrNull { abs(it.width * it.height - targetPixels) }
            ?: sizes.minByOrNull { abs(it.width * it.height - targetPixels) }
            ?: sizes.first()
    }

    private fun computeJpegOrientation(
        context: Context,
        characteristics: CameraCharacteristics
    ): Int {
        val displayRotation = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val deviceDegrees = when (displayRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
        return if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }

    private fun saveProcessedJpeg(
        context: Context,
        rawBytes: ByteArray,
        characteristics: CameraCharacteristics,
        isFront: Boolean
    ): File {
        val dir = File(context.filesDir, "captures").apply { mkdirs() }
        val file = File(dir, "intruder_${System.currentTimeMillis()}.jpg")

        // Decode and mirror front-camera images slightly or bake rotation cleanly so Coil & email clients match
        val rotation = runCatching {
            val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            if (bitmap != null) {
                val matrix = Matrix()
                val sensor = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                val needsRotation = bitmap.width > bitmap.height && (sensor == 90 || sensor == 270)
                if (needsRotation) {
                    matrix.postRotate(if (isFront) -90f else 90f)
                }
                if (isFront) {
                    matrix.postScale(-1f, 1f)
                }
                val finalBitmap = if (!matrix.isIdentity) {
                    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                } else {
                    bitmap
                }
                FileOutputStream(file).use { out ->
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                }
                if (finalBitmap !== bitmap) finalBitmap.recycle()
                bitmap.recycle()
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!rotation) {
            FileOutputStream(file).use { out -> out.write(rawBytes) }
        }
        return file
    }
}
