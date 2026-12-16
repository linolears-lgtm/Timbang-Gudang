package com.example.data.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import com.example.domain.NormalizedRect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * High-speed On-Device 7-Segment LCD Preprocessor for CameraX `YUV_420_888` frames.
 *
 * When a user locks the LCD ROI box (e.g., around the Avery Weigh-Tronix ZM110 screen showing
 * `52.65` or `53.60`), this engine:
 * 1. Extracts ONLY the Y (luminance) plane inside the ROI — zero expensive YUV->RGB conversion.
 * 2. Rotates the tiny ROI upright using `imageInfo.rotationDegrees`.
 * 3. Applies percentile contrast stretching (clips bottom 4% and top 4% luminance) so dim dark-grey
 *    7-segment digits on silver-grey LCD pop starkly into high-contrast black-on-white.
 * 4. Upscales small ROIs (target width 360..640px) so ML Kit Text Recognition reads fine decimal dots
 *    and 7-segment gaps cleanly at 1.5m–2.5m distance.
 */
object Lcd7SegmentPreprocessor {

    private const val MIN_OCR_ROI_WIDTH_PX = 360
    private const val MAX_OCR_ROI_WIDTH_PX = 640

    /**
     * Extracts and contrast-enhances an upright Bitmap of the locked ROI from a CameraX YUV ImageProxy.
     * Returns null if image dimensions or planes are unavailable.
     */
    fun extractEnhancedRoiBitmap(
        imageProxy: ImageProxy,
        roiNormalizedUpright: NormalizedRect,
        applyContrastBoost: Boolean = true
    ): Bitmap? {
        val rawW = imageProxy.width
        val rawH = imageProxy.height
        val rotation = ((imageProxy.imageInfo.rotationDegrees % 360) + 360) % 360
        if (rawW <= 0 || rawH <= 0 || imageProxy.planes.isEmpty()) return null

        val yPlane = imageProxy.planes[0]
        val yBuffer = yPlane.buffer
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride

        val uprightW = if (rotation == 90 || rotation == 270) rawH else rawW
        val uprightH = if (rotation == 90 || rotation == 270) rawW else rawH

        val cropUprightLeft = (roiNormalizedUpright.left * uprightW).roundToInt().coerceIn(0, uprightW - 2)
        val cropUprightTop = (roiNormalizedUpright.top * uprightH).roundToInt().coerceIn(0, uprightH - 2)
        val cropUprightRight = (roiNormalizedUpright.right * uprightW).roundToInt().coerceIn(cropUprightLeft + 2, uprightW)
        val cropUprightBottom = (roiNormalizedUpright.bottom * uprightH).roundToInt().coerceIn(cropUprightTop + 2, uprightH)

        val outW = (cropUprightRight - cropUprightLeft).coerceAtLeast(2)
        val outH = (cropUprightBottom - cropUprightTop).coerceAtLeast(2)

        // Read Y-luminance directly into upright coordinate space
        val lumas = IntArray(outW * outH)
        val hist = IntArray(256)
        val bufLimit = yBuffer.limit()

        for (uy in 0 until outH) {
            val fullUy = cropUprightTop + uy
            val rowOffset = uy * outW
            for (ux in 0 until outW) {
                val fullUx = cropUprightLeft + ux
                // Map upright (fullUx, fullUy) back to sensor buffer (sx, sy)
                val sx: Int
                val sy: Int
                when (rotation) {
                    90 -> {
                        sx = fullUy
                        sy = (rawH - 1) - fullUx
                    }
                    180 -> {
                        sx = (rawW - 1) - fullUx
                        sy = (rawH - 1) - fullUy
                    }
                    270 -> {
                        sx = (rawW - 1) - fullUy
                        sy = fullUx
                    }
                    else -> {
                        sx = fullUx
                        sy = fullUy
                    }
                }
                val idx = sy * rowStride + sx * pixelStride
                val yVal = if (idx in 0 until bufLimit) (yBuffer.get(idx).toInt() and 0xFF) else 128
                lumas[rowOffset + ux] = yVal
                hist[yVal]++
            }
        }

        // Compute 4th and 96th percentile luminance for adaptive contrast stretch
        var lowCut = 0
        var highCut = 255
        if (applyContrastBoost) {
            val totalPixels = lumas.size
            val lowTarget = (totalPixels * 0.04f).toInt()
            val highTarget = (totalPixels * 0.96f).toInt()
            var acc = 0
            for (i in 0..255) {
                acc += hist[i]
                if (acc >= lowTarget) {
                    lowCut = i
                    break
                }
            }
            acc = 0
            for (i in 0..255) {
                acc += hist[i]
                if (acc >= highTarget) {
                    highCut = i
                    break
                }
            }
            if (highCut - lowCut < 18) {
                lowCut = (lowCut - 12).coerceAtLeast(0)
                highCut = (highCut + 12).coerceAtMost(255)
            }
        }

        val range = (highCut - lowCut).coerceAtLeast(1)
        val pixels = IntArray(lumas.size)
        for (i in lumas.indices) {
            val stretched = if (applyContrastBoost) {
                val norm = ((lumas[i] - lowCut) * 255f / range).coerceIn(0f, 255f)
                // Mild S-curve gamma to deepen dark 7-segment strokes on silver LCD background
                val g = norm / 255f
                val curved = (if (g < 0.5f) 2f * g * g else 1f - 2f * (1f - g) * (1f - g)) * 255f
                curved.roundToInt().coerceIn(0, 255)
            } else {
                lumas[i]
            }
            pixels[i] = (0xFF shl 24) or (stretched shl 16) or (stretched shl 8) or stretched
        }

        val baseBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        baseBitmap.setPixels(pixels, 0, outW, 0, 0, outW, outH)

        // Upscale small LCD crops so ML Kit resolves thin 7-segment gaps & decimal dots
        val targetW = when {
            outW < MIN_OCR_ROI_WIDTH_PX -> MIN_OCR_ROI_WIDTH_PX
            outW > MAX_OCR_ROI_WIDTH_PX -> MAX_OCR_ROI_WIDTH_PX
            else -> outW
        }
        if (targetW == outW) return baseBitmap

        val scale = targetW.toFloat() / outW.toFloat()
        val targetH = max(2, (outH * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(baseBitmap, targetW, targetH, true)
        if (scaled !== baseBitmap && !baseBitmap.isRecycled) {
            baseBitmap.recycle()
        }
        return scaled
    }

    /**
     * Crops an already-upright color Bitmap (e.g. from ImageCapture) to the locked ROI (or
     * detected indicator box with generous padding) for sending a sharp, compact image to Gemini Vision.
     */
    fun cropForGeminiVision(
        uprightBitmap: Bitmap,
        focusBoxNormalized: NormalizedRect?
    ): Bitmap {
        val w = uprightBitmap.width
        val h = uprightBitmap.height
        if (w <= 0 || h <= 0) return uprightBitmap

        val cropped = if (focusBoxNormalized != null && focusBoxNormalized.width > 0.02f && focusBoxNormalized.height > 0.01f) {
            // Pad slightly around the ROI so unit ("kg") and LCD bezel context remain visible to Gemini
            val padX = max(focusBoxNormalized.width * 0.25f, 0.05f)
            val padY = max(focusBoxNormalized.height * 0.35f, 0.05f)
            val left = ((focusBoxNormalized.left - padX).coerceIn(0f, 0.9f) * w).roundToInt()
            val top = ((focusBoxNormalized.top - padY).coerceIn(0f, 0.9f) * h).roundToInt()
            val right = ((focusBoxNormalized.right + padX).coerceIn(0.1f, 1f) * w).roundToInt()
            val bottom = ((focusBoxNormalized.bottom + padY).coerceIn(0.1f, 1f) * h).roundToInt()
            val cw = (right - left).coerceIn(2, w - left)
            val ch = (bottom - top).coerceIn(2, h - top)
            runCatching { Bitmap.createBitmap(uprightBitmap, left, top, cw, ch) }.getOrDefault(uprightBitmap)
        } else {
            uprightBitmap
        }

        // Keep under 960px max side for fast sub-2s Gemini Vision prefill
        val maxSide = max(cropped.width, cropped.height)
        if (maxSide <= 960) return cropped
        val scale = 960f / maxSide.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            cropped,
            max(1, (cropped.width * scale).roundToInt()),
            max(1, (cropped.height * scale).roundToInt()),
            true
        )
        if (scaled !== cropped && cropped !== uprightBitmap && !cropped.isRecycled) {
            cropped.recycle()
        }
        return scaled
    }

    /**
     * Converts a rotated ImageProxy JPEG to an upright Bitmap without wide-audit cropping,
     * used for on-demand Gemini Vision LCD verification.
     */
    fun decodeJpegImageProxyUpright(imageProxy: ImageProxy): Bitmap? {
        return try {
            val buffer = imageProxy.planes.firstOrNull()?.buffer ?: return null
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)

            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            var sample = 1
            while (min(rawW, rawH) / (sample * 2) >= 1200) {
                sample *= 2
            }
            val opts = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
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

    data class LcdVisualExemplarPayload(
        val visualHashHex: String,
        val lcdCropWebpBase64: String
    )

    /**
     * Computes a compact 128-bit (16x8 grayscale average-threshold) perceptual visual hash
     * encoded as a 32-character lowercase hex string. Fast (<0.5ms) and lighting-invariant so
     * on-device OCR can match live 7-segment LCD frames against Global Cloud Exemplars.
     */
    fun computePerceptualHashHex(bitmap: Bitmap): String {
        val w = 16
        val h = 8
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap && !small.isRecycled) small.recycle()

        val lumas = IntArray(pixels.size)
        var sum = 0L
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (r * 77 + g * 150 + b * 29) shr 8
            lumas[i] = y
            sum += y
        }
        val avg = (sum / lumas.size).toInt()
        val hexChars = "0123456789abcdef"
        val sb = StringBuilder(32)
        var nibble = 0
        var bitCount = 0
        for (i in lumas.indices) {
            nibble = (nibble shl 1) or (if (lumas[i] >= avg) 1 else 0)
            bitCount++
            if (bitCount == 4) {
                sb.append(hexChars[nibble and 0xF])
                nibble = 0
                bitCount = 0
            }
        }
        return sb.toString()
    }

    /**
     * Extracts a tiny LCD-only WebP crop (<= 220px wide, <= 14.5 KB Base64) + 128-bit visual hash
     * from a captured upright photo or audit WebP bytes, strictly excluding surrounding sacks/people.
     */
    fun extractVisualExemplarPayload(
        uprightBitmap: Bitmap,
        indicatorBox: NormalizedRect?
    ): LcdVisualExemplarPayload? {
        val w = uprightBitmap.width
        val h = uprightBitmap.height
        if (w < 16 || h < 16) return null

        val box = indicatorBox?.takeIf { it.width > 0.02f && it.height > 0.01f }
            ?: NormalizedRect(0.20f, 0.12f, 0.80f, 0.42f)

        val padX = max(box.width * 0.25f, 0.04f)
        val padY = max(box.height * 0.35f, 0.04f)
        val left = ((box.left - padX).coerceIn(0f, 0.90f) * w).roundToInt()
        val top = ((box.top - padY).coerceIn(0f, 0.90f) * h).roundToInt()
        val right = ((box.right + padX).coerceIn(0.10f, 1f) * w).roundToInt()
        val bottom = ((box.bottom + padY).coerceIn(0.10f, 1f) * h).roundToInt()
        val cw = (right - left).coerceIn(4, w - left)
        val ch = (bottom - top).coerceIn(4, h - top)

        val cropped = runCatching { Bitmap.createBitmap(uprightBitmap, left, top, cw, ch) }.getOrNull()
            ?: return null

        val targetW = min(cropped.width, 220).coerceAtLeast(32)
        val targetH = max(16, (cropped.height * (targetW.toFloat() / cropped.width.toFloat())).roundToInt())
            .coerceAtMost(140)

        val resized = if (cropped.width != targetW || cropped.height != targetH) {
            Bitmap.createScaledBitmap(cropped, targetW, targetH, true).also {
                if (it !== cropped && !cropped.isRecycled) cropped.recycle()
            }
        } else {
            cropped
        }

        return try {
            val hashHex = computePerceptualHashHex(resized)
            val baos = java.io.ByteArrayOutputStream()
            val format = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            var quality = 58
            var b64 = ""
            while (quality >= 25) {
                baos.reset()
                resized.compress(format, quality, baos)
                b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                if (b64.length in 10..14_500) break
                quality -= 12
            }
            if (b64.length !in 10..15_500 || hashHex.length != 32) {
                null
            } else {
                LcdVisualExemplarPayload(visualHashHex = hashHex, lcdCropWebpBase64 = b64)
            }
        } catch (_: Exception) {
            null
        } finally {
            if (!resized.isRecycled) resized.recycle()
        }
    }
}

