package com.keepon.keepon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Front-camera capture with on-device ML Kit face detection.
 *
 *  - Up to [MAX_ATTEMPTS] photos, [RETRY_DELAY_MS] apart, until a face is found.
 *  - Keeps the largest, most central face (the person closest to the phone).
 *  - Applies the camera rotation and mirrors the image like a selfie, then crops around the face.
 *  - Must be called with a visible activity as [LifecycleOwner]: Android refuses camera use in the background.
 *  - Calls back on the main thread, exactly once, with null when no face was found. Never throws.
 */
object FaceCapture {
    private const val TAG = "KEEPON_FACE"
    private const val MAX_ATTEMPTS = 5
    private const val RETRY_DELAY_MS = 1500L
    private const val FACE_PADDING_RATIO = 0.45f
    private const val MIN_FACE_RATIO = 0.12f

    private val executor = Executors.newSingleThreadExecutor()
    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setMinFaceSize(MIN_FACE_RATIO)
                .build()
        )
    }
    private val main = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)

    fun isBusy(): Boolean = inFlight.get()

    fun capture(ctx: Context, lifecycleOwner: LifecycleOwner, onResult: (Bitmap?) -> Unit) {
        if (!inFlight.compareAndSet(false, true)) {
            main.post { onResult(null) }
            return
        }
        attempt(ctx.applicationContext, lifecycleOwner, 1, onResult)
    }

    private fun finish(onResult: (Bitmap?) -> Unit, bitmap: Bitmap?) {
        inFlight.set(false)
        main.post { onResult(bitmap) }
    }

    private fun retryOrFinish(ctx: Context, owner: LifecycleOwner, n: Int, onResult: (Bitmap?) -> Unit) {
        if (n < MAX_ATTEMPTS) {
            main.postDelayed({ attempt(ctx, owner, n + 1, onResult) }, RETRY_DELAY_MS)
        } else {
            finish(onResult, null)
        }
    }

    private fun attempt(ctx: Context, owner: LifecycleOwner, n: Int, onResult: (Bitmap?) -> Unit) {
        val future = try {
            ProcessCameraProvider.getInstance(ctx)
        } catch (e: Exception) {
            finish(onResult, null)
            return
        }
        future.addListener({
            val provider = try {
                future.get()
            } catch (e: Exception) {
                finish(onResult, null)
                return@addListener
            }
            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .build()
            try {
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, imageCapture)
            } catch (e: Exception) {
                Log.w(TAG, "bind failed: ${e.message}")
                finish(onResult, null)
                return@addListener
            }
            imageCapture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bmp = try {
                        image.toBitmapCorrected()
                    } catch (e: Exception) {
                        null
                    } finally {
                        image.close()
                    }
                    if (bmp == null) {
                        main.post { retryOrFinish(ctx, owner, n, onResult) }
                        return
                    }
                    detectAndCrop(bmp) { face ->
                        if (face != null) finish(onResult, face)
                        else main.post { retryOrFinish(ctx, owner, n, onResult) }
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    Log.w(TAG, "capture error: ${exc.message}")
                    main.post { retryOrFinish(ctx, owner, n, onResult) }
                }
            })
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun ImageProxy.toBitmapCorrected(): Bitmap {
        val buffer = planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 } // keep memory small
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: throw IllegalStateException("decode failed")
        val m = Matrix()
        val rot = imageInfo.rotationDegrees
        if (rot != 0) m.postRotate(rot.toFloat())
        m.postScale(-1f, 1f) // mirror the front camera so it reads as a normal selfie
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }

    private fun detectAndCrop(bmp: Bitmap, done: (Bitmap?) -> Unit) {
        try {
            detector.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { faces ->
                    val best = selectBestFace(faces, bmp)
                    done(if (best == null) null else cropWithPadding(bmp, best.boundingBox))
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "face detect failed: ${e.message}")
                    done(null)
                }
        } catch (e: Exception) {
            done(null)
        }
    }

    private fun selectBestFace(faces: List<Face>, bmp: Bitmap): Face? {
        if (faces.isEmpty()) return null
        val frameArea = bmp.width.toFloat() * bmp.height.toFloat()
        val minArea = frameArea * MIN_FACE_RATIO * MIN_FACE_RATIO
        val cx = bmp.width / 2f
        val cy = bmp.height / 2f
        return faces
            .filter { it.boundingBox.width().toFloat() * it.boundingBox.height().toFloat() >= minArea }
            .maxByOrNull { f ->
                val bb = f.boundingBox
                val area = bb.width().toFloat() * bb.height().toFloat()
                val dx = (bb.centerX() - cx) / cx
                val dy = (bb.centerY() - cy) / cy
                val centrality = 1f - min(1f, sqrt(dx * dx + dy * dy))
                area * (0.7f + 0.3f * centrality)
            }
    }

    private fun cropWithPadding(bmp: Bitmap, bb: Rect): Bitmap {
        val pad = (max(bb.width(), bb.height()) * FACE_PADDING_RATIO).toInt()
        val l = (bb.left - pad).coerceAtLeast(0)
        val t = (bb.top - pad).coerceAtLeast(0)
        val r = (bb.right + pad).coerceAtMost(bmp.width)
        val b = (bb.bottom + pad).coerceAtMost(bmp.height)
        return Bitmap.createBitmap(bmp, l, t, max(1, r - l), max(1, b - t))
    }
}
