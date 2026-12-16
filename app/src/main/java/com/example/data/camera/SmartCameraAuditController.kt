package com.example.data.camera

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.domain.FloatingCameraMode
import com.example.domain.GlobalOcrExemplar
import com.example.domain.NormalizedRect
import com.example.domain.OcrHistoricalLearningEngine
import com.example.domain.OcrIndicatorDetection
import com.example.domain.OcrLearningProfile
import com.example.domain.OcrVisualExemplarMatcher
import com.example.domain.ScaleIndicatorNumberParser
import com.example.domain.SmartCameraUiState
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Smart CameraX + ML Kit Text Recognition Controller:
 * - Supports VISIBLE (PreviewView + Analysis + Capture), HIDDEN_BACKGROUND (Analysis + Capture only),
 *   and OFF (fully unbound), plus temporary full-size Calibration PreviewView for LCD ROI locking.
 * - Real-time 7-segment LCD OCR:
 *   * When `lockedRoiRect` is set: crops & contrast-enhances ONLY the LCD display region via
 *     `Lcd7SegmentPreprocessor` to completely eliminate surrounding cardboard distractors.
 *   * When automatic (no ROI lock): filters cardboard/packaging distractors + tracks static background
 *     labels while scoring candidates with workspace historical commodity & decimal/step priors.
 * - Supports CameraX zoom ratio (`setZoomRatio`), automatic AF/AE lock onto indicator/ROI,
 *   silent instant wide-audit WebP capture, on-demand Gemini Vision snapshot capture, and 45s auto-sleep.
 */
class SmartCameraAuditController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onIndicatorDetected: (OcrIndicatorDetection?) -> Unit
) {
    companion object {
        private const val TAG = "SmartCameraAudit"
        const val AUTO_SLEEP_TIMEOUT_MS = 45_000L
        private const val OCR_FRAME_INTERVAL_MS = 260L
        private const val AUTO_FOCUS_COOLDOWN_MS = 2_400L
    }

    private val _uiState = MutableStateFlow(SmartCameraUiState())
    val uiState: StateFlow<SmartCameraUiState> = _uiState.asStateFlow()

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val distractorTracker = OcrHistoricalLearningEngine.StaticDistractorTracker()

    private var cameraProvider: ProcessCameraProvider? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var floatingPreviewView: PreviewView? = null
    private var calibrationPreviewView: PreviewView? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    private var watchdogJob: Job? = null
    private val isAnalyzingFrame = AtomicBoolean(false)

    @Volatile
    private var lastActivityRealtimeMs: Long = SystemClock.elapsedRealtime()
    @Volatile
    private var lastOcrProcessedRealtimeMs: Long = 0L
    @Volatile
    private var lastAutoFocusRealtimeMs: Long = 0L
    @Volatile
    private var lastAutoFocusCenter: Pair<Float, Float>? = null
    @Volatile
    private var latestIndicatorBox: NormalizedRect? = null
    @Volatile
    private var latestIndicatorTimestampMs: Long = 0L
    @Volatile
    private var hasPermission: Boolean = false
    @Volatile
    private var isReleased: Boolean = false

    // Live OCR intelligence context updated from ViewModel/UI
    @Volatile
    private var activeCommodityKey: String? = null
    @Volatile
    private var learningProfile: OcrLearningProfile = OcrLearningProfile()
    @Volatile
    private var globalVisualExemplars: List<GlobalOcrExemplar> = emptyList()
    @Volatile
    private var lockedRoiRect: NormalizedRect? = null
    @Volatile
    private var lcdContrastBoostEnabled: Boolean = true
    @Volatile
    private var desiredZoomRatio: Float = 1.0f

    init {
        startIdleWatchdog()
    }

    data class AuditCaptureBundle(
        val auditImage: WideAuditCropEngine.ProcessedAuditImage,
        val indicatorBox: NormalizedRect?,
        val lcdVisualExemplar: Lcd7SegmentPreprocessor.LcdVisualExemplarPayload?
    )

    fun getLatestDetectedIndicatorBox(maxAgeMs: Long = 8_000L): NormalizedRect? {
        val ts = latestIndicatorTimestampMs
        if (ts == 0L || SystemClock.elapsedRealtime() - ts > maxAgeMs) return null
        return latestIndicatorBox
    }

    fun updateOcrContext(
        commodityId: String?,
        commodityName: String? = null,
        profile: OcrLearningProfile,
        globalExemplars: List<GlobalOcrExemplar> = emptyList(),
        lockedRoi: NormalizedRect?,
        zoomRatio: Float,
        contrastBoostEnabled: Boolean
    ) {
        val prevRoi = lockedRoiRect
        val normalizedName = OcrVisualExemplarMatcher.normalizeCommodityKey(commodityName)
        activeCommodityKey = normalizedName.ifBlank { commodityId }
        learningProfile = profile
        globalVisualExemplars = globalExemplars
        lockedRoiRect = lockedRoi
        lcdContrastBoostEnabled = contrastBoostEnabled
        val clampedZoom = zoomRatio.coerceIn(1.0f, _uiState.value.maxZoomRatio.coerceAtLeast(1.0f))
        val zoomChanged = abs(clampedZoom - desiredZoomRatio) > 0.02f
        desiredZoomRatio = clampedZoom

        if (prevRoi != lockedRoi) {
            distractorTracker.reset()
            if (lockedRoi != null) {
                triggerSmartIndicatorFocus(lockedRoi)
            }
        }
        if (zoomChanged) {
            applyZoomToCamera(clampedZoom)
        }
        _uiState.update {
            it.copy(
                lockedRoiRect = lockedRoi,
                currentZoomRatio = clampedZoom
            )
        }
    }

    fun setZoomRatio(zoomRatio: Float) {
        notifyActivity()
        val maxZ = _uiState.value.maxZoomRatio.coerceAtLeast(1.0f)
        val clamped = zoomRatio.coerceIn(1.0f, maxZ)
        desiredZoomRatio = clamped
        applyZoomToCamera(clamped)
        _uiState.update { it.copy(currentZoomRatio = clamped) }
    }

    private fun applyZoomToCamera(ratio: Float) {
        val cam = camera ?: return
        try {
            val zoomState = cam.cameraInfo.zoomState.value
            val minZ = zoomState?.minZoomRatio ?: 1.0f
            val maxZ = zoomState?.maxZoomRatio ?: 4.0f
            cam.cameraControl.setZoomRatio(ratio.coerceIn(minZ, maxZ))
        } catch (e: Exception) {
            Log.w(TAG, "setZoomRatio skipped: ${e.message}")
        }
    }

    fun attachLifecycle(owner: LifecycleOwner, cameraPermissionGranted: Boolean) {
        lifecycleOwner = owner
        hasPermission = cameraPermissionGranted
        notifyActivity()
        if (cameraPermissionGranted && _uiState.value.cameraMode != FloatingCameraMode.OFF) {
            bindCameraIfAllowed()
        } else if (!cameraPermissionGranted) {
            unbindCameraInternal()
        }
    }

    fun attachPreviewView(view: PreviewView?) {
        if (floatingPreviewView === view) return
        floatingPreviewView = view
        if (calibrationPreviewView == null &&
            _uiState.value.cameraMode == FloatingCameraMode.VISIBLE &&
            !_uiState.value.isSleeping &&
            hasPermission
        ) {
            bindCameraIfAllowed()
        }
    }

    /**
     * Attaches (or detaches when null) the larger PreviewView used by the LCD ROI Calibration Dialog.
     * While non-null, it temporarily owns the CameraX Preview surface even if the floating box was hidden.
     */
    fun attachCalibrationPreviewView(view: PreviewView?) {
        if (calibrationPreviewView === view) return
        calibrationPreviewView = view
        notifyActivity()
        if (hasPermission && _uiState.value.cameraMode != FloatingCameraMode.OFF) {
            if (_uiState.value.isSleeping && view != null) {
                _uiState.update { it.copy(isSleeping = false) }
            }
            bindCameraIfAllowed()
        }
    }

    fun setCameraMode(mode: FloatingCameraMode) {
        val prev = _uiState.value.cameraMode
        if (prev == mode && !_uiState.value.isSleeping) return
        notifyActivity()
        _uiState.update {
            it.copy(
                cameraMode = mode,
                isSleeping = false,
                cameraError = null
            )
        }
        when (mode) {
            FloatingCameraMode.OFF -> {
                unbindCameraInternal()
                onIndicatorDetected(null)
            }
            FloatingCameraMode.VISIBLE, FloatingCameraMode.HIDDEN_BACKGROUND -> {
                if (hasPermission) bindCameraIfAllowed()
            }
        }
    }

    fun notifyActivity() {
        lastActivityRealtimeMs = SystemClock.elapsedRealtime()
    }

    fun wakeUp() {
        notifyActivity()
        val state = _uiState.value
        if (state.cameraMode == FloatingCameraMode.OFF || !hasPermission) return
        if (state.isSleeping || !state.isBound) {
            _uiState.update { it.copy(isSleeping = false, cameraError = null) }
            bindCameraIfAllowed()
        }
    }

    fun tapToFocus(x: Float, y: Float, viewWidth: Float, viewHeight: Float) {
        notifyActivity()
        if (_uiState.value.isSleeping) {
            wakeUp()
            return
        }
        val cam = camera ?: return
        if (viewWidth <= 0f || viewHeight <= 0f) return

        val normX = (x / viewWidth).coerceIn(0f, 1f)
        val normY = (y / viewHeight).coerceIn(0f, 1f)
        _uiState.update {
            it.copy(
                tapFocusPointNormalized = normX to normY,
                tapFocusNonce = it.tapFocusNonce + 1L
            )
        }

        try {
            val activePreview = calibrationPreviewView ?: floatingPreviewView
            val factory = activePreview?.meteringPointFactory
                ?: SurfaceOrientedMeteringPointFactory(viewWidth, viewHeight)
            val point = factory.createPoint(x, y)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            )
                .setAutoCancelDuration(5, TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
            lastAutoFocusRealtimeMs = SystemClock.elapsedRealtime()
            lastAutoFocusCenter = normX to normY
        } catch (e: Exception) {
            Log.w(TAG, "Tap-to-focus skipped: ${e.message}")
        }
    }

    /**
     * Triggers an instant, silent (no shutter sound) wide-audit capture compressed to WebP.
     * Automatically wakes the camera if sleeping (waiting briefly for binding to settle).
     */
    suspend fun captureSilentAuditWebp(): WideAuditCropEngine.ProcessedAuditImage? {
        return captureSilentAuditBundle()?.auditImage
    }

    /**
     * Triggers an instant, silent (no shutter sound) wide-audit capture compressed to WebP
     * AND simultaneously extracts the tiny LCD-only visual exemplar crop + 128-bit visual hash
     * for Global Cloud OCR visual learning (single shutter capture, zero extra latency).
     */
    suspend fun captureSilentAuditBundle(): AuditCaptureBundle? {
        if (isReleased || !hasPermission) return null
        val currentMode = _uiState.value.cameraMode
        if (currentMode == FloatingCameraMode.OFF) return null

        wakeUp()

        var captureUseCase = imageCapture
        if (captureUseCase == null) {
            val waitStart = SystemClock.elapsedRealtime()
            while (captureUseCase == null && SystemClock.elapsedRealtime() - waitStart < 900L) {
                delay(60)
                captureUseCase = imageCapture
            }
        }
        val activeCapture = captureUseCase ?: return null

        _uiState.update { it.copy(isCapturing = true) }

        val freshIndicator = if (SystemClock.elapsedRealtime() - latestIndicatorTimestampMs <= 5_000L) {
            latestIndicatorBox
        } else {
            null
        }
        val anchorBox = lockedRoiRect ?: freshIndicator

        val deferred = CompletableDeferred<AuditCaptureBundle?>()
        try {
            activeCapture.takePicture(
                cameraExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bundle = try {
                            // Rewind buffer between upright LCD crop extraction & wide-audit WebP crop
                            val upright = runCatching { Lcd7SegmentPreprocessor.decodeJpegImageProxyUpright(image) }.getOrNull()
                            val visualExemplar = if (upright != null) {
                                try {
                                    Lcd7SegmentPreprocessor.extractVisualExemplarPayload(upright, anchorBox)
                                } finally {
                                    if (!upright.isRecycled) upright.recycle()
                                }
                            } else null

                            image.planes.firstOrNull()?.buffer?.rewind()
                            val processed = WideAuditCropEngine.processImageProxyToWebp(image, anchorBox)
                            if (processed != null) {
                                AuditCaptureBundle(
                                    auditImage = processed,
                                    indicatorBox = freshIndicator ?: anchorBox,
                                    lcdVisualExemplar = visualExemplar
                                )
                            } else null
                        } catch (e: Exception) {
                            Log.w(TAG, "Wide-audit capture bundle failed: ${e.message}")
                            null
                        } finally {
                            image.close()
                        }
                        deferred.complete(bundle)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.w(TAG, "Silent capture error: ${exception.message}")
                        deferred.complete(null)
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "takePicture threw: ${e.message}")
            deferred.complete(null)
        }

        val result = withTimeoutOrNull(4_000L) { deferred.await() }
        _uiState.update {
            it.copy(
                isCapturing = false,
                lastCaptureFlashNonce = if (result != null) it.lastCaptureFlashNonce + 1L else it.lastCaptureFlashNonce
            )
        }
        return result
    }

    /**
     * Captures a high-resolution color snapshot cropped cleanly around the locked LCD ROI
     * (or last detected indicator box) for on-demand Gemini Vision verification ("Cek AI").
     */
    suspend fun captureBitmapForVisionVerify(): Bitmap? {
        if (isReleased || !hasPermission) return null
        if (_uiState.value.cameraMode == FloatingCameraMode.OFF) return null

        wakeUp()

        var captureUseCase = imageCapture
        if (captureUseCase == null) {
            val waitStart = SystemClock.elapsedRealtime()
            while (captureUseCase == null && SystemClock.elapsedRealtime() - waitStart < 1_000L) {
                delay(60)
                captureUseCase = imageCapture
            }
        }
        val activeCapture = captureUseCase ?: return null

        val focusBox = lockedRoiRect ?: if (SystemClock.elapsedRealtime() - latestIndicatorTimestampMs <= 5_000L) {
            latestIndicatorBox
        } else {
            null
        }

        val deferred = CompletableDeferred<Bitmap?>()
        try {
            activeCapture.takePicture(
                cameraExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bmp = try {
                            val upright = Lcd7SegmentPreprocessor.decodeJpegImageProxyUpright(image)
                            if (upright != null) {
                                val cropped = Lcd7SegmentPreprocessor.cropForGeminiVision(upright, focusBox)
                                if (cropped !== upright && !upright.isRecycled) upright.recycle()
                                cropped
                            } else {
                                null
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Vision capture decode failed: ${e.message}")
                            null
                        } finally {
                            image.close()
                        }
                        deferred.complete(bmp)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.w(TAG, "Vision capture error: ${exception.message}")
                        deferred.complete(null)
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "Vision takePicture threw: ${e.message}")
            deferred.complete(null)
        }

        return withTimeoutOrNull(4_500L) { deferred.await() }
    }

    private fun bindCameraIfAllowed() {
        if (isReleased || !hasPermission) return
        val owner = lifecycleOwner ?: return
        val mode = _uiState.value.cameraMode
        if (mode == FloatingCameraMode.OFF || _uiState.value.isSleeping) return

        val mainExecutor = ContextCompat.getMainExecutor(context)
        val existingProvider = cameraProvider
        if (existingProvider != null) {
            mainExecutor.execute { performBind(existingProvider, owner, mode) }
            return
        }

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                performBind(provider, owner, _uiState.value.cameraMode)
            } catch (e: Exception) {
                Log.e(TAG, "CameraProvider init failed: ${e.message}")
                _uiState.update {
                    it.copy(isBound = false, cameraError = "Kamera tidak tersedia: ${e.localizedMessage ?: "error"}")
                }
            }
        }, mainExecutor)
    }

    private fun performBind(
        provider: ProcessCameraProvider,
        owner: LifecycleOwner,
        mode: FloatingCameraMode
    ) {
        if (isReleased || mode == FloatingCameraMode.OFF || _uiState.value.isSleeping || !hasPermission) {
            unbindCameraInternal()
            return
        }

        try {
            provider.unbindAll()

            val selector = CameraSelector.DEFAULT_BACK_CAMERA
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .build()

            val analysisResSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 960),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(analysisResSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .apply {
                    setAnalyzer(cameraExecutor) { imageProxy ->
                        analyzeFrameForIndicator(imageProxy)
                    }
                }

            val activePreviewView = calibrationPreviewView
                ?: if (mode == FloatingCameraMode.VISIBLE) floatingPreviewView else null

            val boundCamera = if (activePreviewView != null) {
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = activePreviewView.surfaceProvider
                }
                provider.bindToLifecycle(owner, selector, preview, analysis, capture)
            } else {
                // HIDDEN_BACKGROUND: keep ImageAnalysis + ImageCapture running silently without Preview surface
                provider.bindToLifecycle(owner, selector, analysis, capture)
            }

            camera = boundCamera
            imageCapture = capture

            val maxZoom = (boundCamera.cameraInfo.zoomState.value?.maxZoomRatio ?: 4.0f).coerceIn(1.0f, 8.0f)
            val clampedZoom = desiredZoomRatio.coerceIn(1.0f, maxZoom)
            applyZoomToCamera(clampedZoom)
            lockedRoiRect?.let { triggerSmartIndicatorFocus(it) }

            _uiState.update {
                it.copy(
                    isBound = true,
                    isSleeping = false,
                    maxZoomRatio = maxZoom,
                    currentZoomRatio = clampedZoom,
                    cameraError = null
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Camera bindToLifecycle failed: ${e.message}")
            camera = null
            imageCapture = null
            _uiState.update {
                it.copy(
                    isBound = false,
                    cameraError = "Gagal memulai kamera belakang"
                )
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrameForIndicator(imageProxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastOcrProcessedRealtimeMs < OCR_FRAME_INTERVAL_MS || !isAnalyzingFrame.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        lastOcrProcessedRealtimeMs = now

        val activeRoi = lockedRoiRect
        val activeCommodity = activeCommodityKey
        val activeProfile = learningProfile
        val activeExemplars = globalVisualExemplars
        val contrastBoost = lcdContrastBoostEnabled

        // Path A: Locked LCD ROI — fast Y-plane crop + adaptive 7-segment contrast stretch + upscale
        var tempRoiBitmap: Bitmap? = null
        var liveRoiVisualHashHex: String? = null
        val inputImage: InputImage
        val coordWidth: Int
        val coordHeight: Int

        if (activeRoi != null) {
            val roiBmp = runCatching {
                Lcd7SegmentPreprocessor.extractEnhancedRoiBitmap(
                    imageProxy = imageProxy,
                    roiNormalizedUpright = activeRoi,
                    applyContrastBoost = contrastBoost
                )
            }.getOrNull()

            if (roiBmp != null) {
                tempRoiBitmap = roiBmp
                if (activeExemplars.isNotEmpty()) {
                    liveRoiVisualHashHex = runCatching { Lcd7SegmentPreprocessor.computePerceptualHashHex(roiBmp) }.getOrNull()
                }
                inputImage = InputImage.fromBitmap(roiBmp, 0)
                coordWidth = roiBmp.width
                coordHeight = roiBmp.height
            } else {
                val mediaImage = imageProxy.image
                if (mediaImage == null) {
                    isAnalyzingFrame.set(false)
                    imageProxy.close()
                    return
                }
                val rotation = imageProxy.imageInfo.rotationDegrees
                coordWidth = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
                coordHeight = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height
                inputImage = InputImage.fromMediaImage(mediaImage, rotation)
            }
        } else {
            val mediaImage = imageProxy.image
            if (mediaImage == null) {
                isAnalyzingFrame.set(false)
                imageProxy.close()
                return
            }
            val rotation = imageProxy.imageInfo.rotationDegrees
            coordWidth = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
            coordHeight = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height
            if (coordWidth <= 0 || coordHeight <= 0) {
                isAnalyzingFrame.set(false)
                imageProxy.close()
                return
            }
            inputImage = InputImage.fromMediaImage(mediaImage, rotation)
        }

        val usedCroppedRoi = tempRoiBitmap != null

        textRecognizer.process(inputImage)
            .addOnSuccessListener(cameraExecutor) { visionText ->
                val candidates = mutableListOf<ScaleIndicatorNumberParser.RawTextCandidate>()
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val rect = line.boundingBox ?: continue
                        val norm = NormalizedRect(
                            left = (rect.left.toFloat() / coordWidth.coerceAtLeast(1)).coerceIn(0f, 1f),
                            top = (rect.top.toFloat() / coordHeight.coerceAtLeast(1)).coerceIn(0f, 1f),
                            right = (rect.right.toFloat() / coordWidth.coerceAtLeast(1)).coerceIn(0f, 1f),
                            bottom = (rect.bottom.toFloat() / coordHeight.coerceAtLeast(1)).coerceIn(0f, 1f)
                        )
                        candidates.add(ScaleIndicatorNumberParser.RawTextCandidate(line.text, norm))
                    }
                }

                var best = OcrHistoricalLearningEngine.selectSmartIndicator(
                    candidates = candidates,
                    activeCommodityId = activeCommodity,
                    profile = activeProfile,
                    lockedRoiRect = if (usedCroppedRoi) activeRoi else null,
                    distractorTracker = if (usedCroppedRoi) null else distractorTracker,
                    nowMs = System.currentTimeMillis()
                )

                // On-device Global Visual Exemplar Fallback: when ML Kit fails to read a dim 7-segment
                // LCD inside the locked/auto-learned ROI, check perceptual visual similarity against
                // Global Cloud LCD Exemplars ("display looks like this -> reads as X").
                if (best == null && activeRoi != null && !liveRoiVisualHashHex.isNullOrBlank() && activeExemplars.isNotEmpty()) {
                    val rawSnippet = candidates.firstOrNull()?.text
                    val visualMatch = OcrVisualExemplarMatcher.findClosestVisualMatch(
                        liveHashHex = liveRoiVisualHashHex,
                        liveRawOcrText = rawSnippet,
                        exemplars = activeExemplars
                    )
                    if (visualMatch != null) {
                        best = OcrIndicatorDetection(
                            weightKg = visualMatch.exemplar.weightKg,
                            rawText = rawSnippet?.takeIf { it.isNotBlank() } ?: visualMatch.exemplar.formattedWeight,
                            normalizedBox = activeRoi,
                            timestampMillis = System.currentTimeMillis()
                        )
                    }
                }

                if (best != null) {
                    latestIndicatorBox = best.normalizedBox
                    latestIndicatorTimestampMs = SystemClock.elapsedRealtime()
                    triggerSmartIndicatorFocus(activeRoi ?: best.normalizedBox)
                    _uiState.update {
                        it.copy(
                            focusLocked = true,
                            detectedIndicatorBox = best.normalizedBox,
                            detectedTextPreview = String.format(java.util.Locale.US, "%.2f", best.weightKg)
                        )
                    }
                    onIndicatorDetected(best)
                } else {
                    if (activeRoi != null) {
                        triggerSmartIndicatorFocus(activeRoi)
                    }
                    val stale = SystemClock.elapsedRealtime() - latestIndicatorTimestampMs > 2_000L
                    if (stale) {
                        _uiState.update {
                            it.copy(
                                focusLocked = false,
                                detectedIndicatorBox = null,
                                detectedTextPreview = ""
                            )
                        }
                        onIndicatorDetected(null)
                    }
                }
            }
            .addOnFailureListener(cameraExecutor) {
                // Non-fatal frame failure — ignore and continue on next frame
            }
            .addOnCompleteListener(cameraExecutor) {
                if (tempRoiBitmap != null && !tempRoiBitmap.isRecycled) {
                    tempRoiBitmap.recycle()
                }
                isAnalyzingFrame.set(false)
                imageProxy.close()
            }
    }

    private fun triggerSmartIndicatorFocus(box: NormalizedRect) {
        val cam = camera ?: return
        val now = SystemClock.elapsedRealtime()
        val prevCenter = lastAutoFocusCenter
        val movedSignificantly = prevCenter == null ||
            abs(prevCenter.first - box.centerX) > 0.08f ||
            abs(prevCenter.second - box.centerY) > 0.08f

        if (!movedSignificantly && now - lastAutoFocusRealtimeMs < AUTO_FOCUS_COOLDOWN_MS) {
            return
        }

        lastAutoFocusRealtimeMs = now
        lastAutoFocusCenter = box.centerX to box.centerY

        try {
            val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
            val meteringPoint = factory.createPoint(box.centerX, box.centerY)
            val action = FocusMeteringAction.Builder(
                meteringPoint,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            )
                .setAutoCancelDuration(5, TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
        } catch (e: Exception) {
            Log.w(TAG, "Smart AF/AE metering skipped: ${e.message}")
        }
    }

    private fun startIdleWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive && !isReleased) {
                delay(2_000L)
                val state = _uiState.value
                if (state.cameraMode != FloatingCameraMode.OFF && !state.isSleeping && state.isBound && calibrationPreviewView == null) {
                    val idleMs = SystemClock.elapsedRealtime() - lastActivityRealtimeMs
                    if (idleMs >= AUTO_SLEEP_TIMEOUT_MS) {
                        withContext(Dispatchers.Main) {
                            unbindCameraInternal()
                            _uiState.update {
                                it.copy(
                                    isSleeping = true,
                                    isBound = false,
                                    focusLocked = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun unbindCameraInternal() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        camera = null
        imageCapture = null
        _uiState.update { it.copy(isBound = false, focusLocked = false) }
    }

    fun release() {
        isReleased = true
        watchdogJob?.cancel()
        unbindCameraInternal()
        floatingPreviewView = null
        calibrationPreviewView = null
        lifecycleOwner = null
        try {
            textRecognizer.close()
        } catch (_: Exception) {
        }
        try {
            cameraExecutor.shutdown()
        } catch (_: Exception) {
        }
    }
}
