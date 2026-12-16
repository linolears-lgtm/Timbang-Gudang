package com.example.data.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import androidx.camera.core.ImageProxy
import com.example.domain.NormalizedRect
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Wide-Audit Crop & WebP Compression Engine:
 * 1. Converts CameraX JPEG ImageProxy into upright portrait Bitmap.
 * 2. Smart Framing: anchors upper boundary on the ML Kit indicator bounding box and expands
 *    widely downward to encompass the entire sack/cargo on the scale platform (trimming only
 *    dead upper/side margins). Falls back to full-frame portrait if indicator is undetected.
 * 3. Resizes max width to 600px (preserving aspect ratio) and compresses to WEBP_LOSSY at 65%
 *    quality (~25 KB - 45 KB per audit photo).
 */
object WideAuditCropEngine {

    const val MAX_WIDTH_PX = 600
    const val WEBP_QUALITY = 65

    data class ProcessedAuditImage(
        val webpBytes: ByteArray,
        val widthPx: Int,
        val heightPx: Int
    )

    fun processImageProxyToWebp(
        imageProxy: ImageProxy,
        indicatorBoxNormalized: NormalizedRect?
    ): ProcessedAuditImage? {
        val rawBitmap = decodeImageProxyToUprightBitmap(imageProxy) ?: return null
        return try {
            processBitmapToWebp(rawBitmap, indicatorBoxNormalized)
        } finally {
            if (!rawBitmap.isRecycled) rawBitmap.recycle()
        }
    }

    fun processBitmapToWebp(
        uprightBitmap: Bitmap,
        indicatorBoxNormalized: NormalizedRect?
    ): ProcessedAuditImage? {
        val cropped = applyWideAuditCrop(uprightBitmap, indicatorBoxNormalized)
        val scaled = scaleToMaxWidth(cropped, MAX_WIDTH_PX)
        if (scaled !== cropped && cropped !== uprightBitmap && !cropped.isRecycled) {
            cropped.recycle()
        }

        return try {
            val out = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            val ok = scaled.compress(format, WEBP_QUALITY, out)
            if (!ok) return null
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) return null
            ProcessedAuditImage(
                webpBytes = bytes,
                widthPx = scaled.width,
                heightPx = scaled.height
            )
        } finally {
            if (scaled !== uprightBitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    /**
     * Wide-Audit Framing:
     * - Indicator bounding box anchors the top edge (with breathing room so indicator bezel is intact).
     * - Expands all the way down to bottom (1.0) so the sack/cargo on the platform is captured in full.
     * - Keeps generous horizontal width (min 78% of frame width) around the indicator/platform axis
     *   so wide sacks are never cropped out while trimming only excess empty side/ceiling space.
     * - If indicator is undetected or positioned too low (< 35% height remaining below), returns full frame.
     */
    private fun applyWideAuditCrop(
        source: Bitmap,
        indicatorBox: NormalizedRect?
    ): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0 || indicatorBox == null) return source

        // If indicator sits very low in the frame, full-frame portrait is safer to capture both indicator & sack
        if (indicatorBox.top > 0.62f || indicatorBox.width <= 0.01f || indicatorBox.height <= 0.01f) {
            return source
        }

        val topMargin = max(indicatorBox.height * 0.85f, 0.07f)
        val cropTopNorm = (indicatorBox.top - topMargin).coerceIn(0f, 0.45f)
        val cropBottomNorm = 1.0f // Always expand fully downward to capture the sack on the platform

        // Wide horizontal window centered on indicator/platform (min 78% width, expanded for wide indicators)
        val desiredHalfWidth = max(0.39f, indicatorBox.width * 1.85f)
        val centerX = indicatorBox.centerX.coerceIn(0.25f, 0.75f)
        var cropLeftNorm = (centerX - desiredHalfWidth).coerceIn(0f, 0.22f)
        var cropRightNorm = (centerX + desiredHalfWidth).coerceIn(0.78f, 1f)
        if (cropRightNorm - cropLeftNorm < 0.75f) {
            cropLeftNorm = 0f
            cropRightNorm = 1f
        }

        val cropX = (cropLeftNorm * w).roundToInt().coerceIn(0, w - 1)
        val cropY = (cropTopNorm * h).roundToInt().coerceIn(0, h - 1)
        val cropW = ((cropRightNorm - cropLeftNorm) * w).roundToInt().coerceIn(1, w - cropX)
        val cropH = ((cropBottomNorm - cropTopNorm) * h).roundToInt().coerceIn(1, h - cropY)

        // Avoid redundant allocation if crop is nearly the entire frame
        if (cropX <= 4 && cropY <= 4 && cropW >= w - 8 && cropH >= h - 8) {
            return source
        }

        return try {
            Bitmap.createBitmap(source, cropX, cropY, cropW, cropH)
        } catch (_: Exception) {
            source
        }
    }

    private fun scaleToMaxWidth(source: Bitmap, maxWidthPx: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxWidthPx || w <= 0 || h <= 0) return source
        val scale = maxWidthPx.toFloat() / w.toFloat()
        val targetW = maxWidthPx
        val targetH = max(1, (h * scale).roundToInt())
        return try {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } catch (_: Exception) {
            source
        }
    }

    private fun decodeImageProxyToUprightBitmap(imageProxy: ImageProxy): Bitmap? {
        return try {
            val buffer = imageProxy.planes.firstOrNull()?.buffer ?: return null
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)

            // Downsample aggressively during decode if full sensor JPEG is huge (e.g. 12MP-48MP)
            // Target ~1200px before wide-audit crop to keep RAM low and processing sub-100ms
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            val rawW = boundsOpts.outWidth
            val rawH = boundsOpts.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            var inSampleSize = 1
            val minDim = min(rawW, rawH)
            while (minDim / (inSampleSize * 2) >= 900) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            val rotation = imageProxy.imageInfo.rotationDegrees
            if (rotation == 0) {
                decoded
            } else {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded && !decoded.isRecycled) decoded.recycle()
                rotated
            }
        } catch (_: Exception) {
            null
        }
    }
}
