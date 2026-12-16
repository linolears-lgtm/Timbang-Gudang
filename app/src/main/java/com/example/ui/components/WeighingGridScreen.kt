package com.example.ui.components

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.camera.SmartCameraAuditController
import com.example.data.local.DraftTicketEntity
import com.example.domain.AuditCaptureSource
import com.example.domain.AuditPhotoRecord
import com.example.domain.AutoWeighPhase
import com.example.domain.AutoWeighRuntimeState
import com.example.domain.AutoWeighStateMachine
import com.example.domain.BleConnectionStatus
import com.example.domain.BleDiscoveredDevice
import com.example.domain.BleScaleUiState
import com.example.domain.Commodity
import com.example.domain.FloatingCameraMode
import com.example.domain.GlobalOcrExemplar
import com.example.domain.GlobalOcrStats
import com.example.domain.NormalizedRect
import com.example.domain.NotaMode
import com.example.domain.OcrIndicatorDetection
import com.example.domain.OcrLearningProfile
import com.example.domain.OcrVisionVerifyState
import com.example.domain.OcrWeighConfig
import com.example.domain.OcrWeighMode
import com.example.domain.OcrWeighUiState
import com.example.domain.OcrWeightSmoother
import com.example.domain.PendingTicket
import com.example.domain.WeighingCalculator
import com.example.domain.WeightDecimalPrecision
import com.example.domain.WorkspaceCameraPolicy
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Lightweight, minimal-recomposition weighing grid for Nota 30 (2 blocks x 15 cells)
 * and Nota 300 (10 paginated tabs x 30 cells).
 *
 * Column-major warehouse tally sheet order:
 * Row 1: #1  | #6  | #11
 * Row 2: #2  | #7  | #12
 * Row 3: #3  | #8  | #13
 * Row 4: #4  | #9  | #14
 * Row 5: #5  | #10 | #15
 * Sub  : Σ1-5| Σ6-10| Σ11-15
 *
 * Includes non-stop hands-free Indonesian voice input with TTS readback ("... lanjutkan"),
 * live RMS feedback bar, and voice commands ("hapus"/"ulang", "kosongkan", "selesai"/"stop").
 */
@Composable
fun WeighingGridScreen(
    mode: NotaMode,
    commodities: List<Commodity>,
    editingTicket: PendingTicket? = null,
    primaryActionLabel: String,
    isSubmitting: Boolean = false,
    onLoadDraft: suspend () -> DraftTicketEntity?,
    onSaveDraft: (editingId: String, depositor: String, commodityId: String, cells: List<String>) -> Unit,
    onClearDraft: () -> Unit,
    onCancelEdit: (() -> Unit)? = null,
    bleState: BleScaleUiState = BleScaleUiState(),
    hasBleScanPermissionsProvider: () -> Boolean = { true },
    hasBleConnectPermissions: Boolean = true,
    hasBleConnectPermissionsProvider: () -> Boolean = { hasBleConnectPermissions },
    bleScanPermissions: Array<String> = emptyArray(),
    bleConnectPermissions: Array<String> = emptyArray(),
    isBluetoothEnabled: Boolean = true,
    isBluetoothEnabledProvider: () -> Boolean = { isBluetoothEnabled },
    isBleSupported: Boolean = true,
    manualBleCaptureSignal: Pair<Long, String>? = null,
    onOpenScaleManager: () -> Unit = {},
    onStartBleScan: () -> Unit = {},
    onStopBleScan: () -> Unit = {},
    onConnectActiveScale: () -> Unit = {},
    onSaveAndConnectBleCandidate: (BleDiscoveredDevice) -> Unit = {},
    onRemoveFailedBleScale: (scaleId: String?, macAddress: String?) -> Unit = { _, _ -> },
    onClearBleError: () -> Unit = {},
    onDisconnectBleScale: () -> Unit = {},
    onSetWeighingBleModeActive: (Boolean) -> Unit = {},
    onSetAutoWeighEnabled: (Boolean) -> Unit = {},
    onSetDecimalPrecision: (WeightDecimalPrecision) -> Unit = {},
    onSetAutoWeighMinThreshold: (Double) -> Unit = {},
    onSetAutoWeighStabilityDuration: (Int) -> Unit = {},
    onSetAutoWeighTolerance: (Double) -> Unit = {},
    onSetAutoWeighZeroReset: (Double) -> Unit = {},
    onResetAutoWeighCycle: () -> Unit = {},
    auditPhotosByRow: Map<Int, AuditPhotoRecord> = emptyMap(),
    onSaveAuditPhoto: (ticketScopeId: String, rowIndex: Int, rowId: String, weightKg: Double, source: AuditCaptureSource, webpBytes: ByteArray) -> Unit = { _, _, _, _, _, _ -> },
    onDeleteAuditPhotoForCell: (ticketScopeId: String, rowIndex: Int) -> Unit = { _, _ -> },
    ocrWeighConfig: OcrWeighConfig = OcrWeighConfig(),
    onSetOcrWeighMode: (OcrWeighMode) -> Unit = {},
    onUpdateOcrWeighConfig: ((OcrWeighConfig) -> OcrWeighConfig) -> Unit = {},
    ocrLearningProfile: OcrLearningProfile = OcrLearningProfile(),
    ocrVisionVerifyState: OcrVisionVerifyState = OcrVisionVerifyState.Idle,
    isEmployeeMode: Boolean = false,
    workspaceCameraPolicy: WorkspaceCameraPolicy = WorkspaceCameraPolicy(),
    globalOcrExemplars: List<GlobalOcrExemplar> = emptyList(),
    globalOcrStats: GlobalOcrStats = GlobalOcrStats(),
    autoLearnedEmployeeRoi: NormalizedRect? = null,
    onSaveOcrCalibration: (NormalizedRect?, Float, Boolean) -> Unit = { _, _, _ -> },
    onRecordSilentOcrLearning: (commodityId: String?, weightKg: Double, rawOcrText: String?, commodityName: String?) -> Unit = { _, _, _, _ -> },
    onContributeVisualExemplar: (weightKg: Double, rawOcrText: String?, commodityName: String?, captureSource: String, visualHashHex: String, lcdCropWebpBase64: String) -> Unit = { _, _, _, _, _, _ -> },
    onObserveEmployeeAutoRoi: (detectedBox: NormalizedRect?, confirmedWeightKg: Double, detectedWeightKg: Double?) -> Unit = { _, _, _ -> },
    onVerifyWithGeminiVision: (bitmap: Bitmap, commodityId: String?, commodityName: String?, lastRawOcrText: String?, onVerified: (Double) -> Unit) -> Unit = { _, _, _, _, _ -> },
    onClearOcrVisionVerifyState: () -> Unit = {},
    onSubmit: (depositorName: String, commodity: Commodity, weights: List<Double>) -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val ticketScopeId = remember(mode, editingTicket?.id) {
        editingTicket?.id?.takeIf { it.isNotBlank() } ?: "DRAFT_${mode.name}"
    }

    var depositorName by remember(mode, editingTicket?.id) {
        mutableStateOf(editingTicket?.depositorName.orEmpty())
    }
    var selectedCommodityId by remember(mode, editingTicket?.id, commodities) {
        mutableStateOf(
            editingTicket?.commodityId?.takeIf { id -> commodities.any { it.id == id } }
                ?: commodities.firstOrNull()?.id.orEmpty()
        )
    }
    val selectedCommodity by remember(selectedCommodityId, commodities) {
        derivedStateOf {
            commodities.firstOrNull { it.id == selectedCommodityId } ?: commodities.firstOrNull()
        }
    }

    // Isolated cell array of size 30 or 300 — editing cell i only updates index i
    val cells = remember(mode, editingTicket?.id) {
        mutableStateListOf<String>().apply {
            repeat(mode.maxCells) { idx ->
                val preset = editingTicket?.weights?.getOrNull(idx)
                add(if (preset != null && preset > 0.0) WeighingCalculator.formatCellDisplay(preset) else "")
            }
        }
    }

    var activeBlockTab by remember(mode, editingTicket?.id) { mutableIntStateOf(0) }
    var focusedCellIndex by remember(mode, editingTicket?.id) { mutableIntStateOf(0) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var lastVoiceUndoSnapshot by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }

    // Bluetooth auto-targeting, guided auto-setup wizard & 3-second stability lock state
    var isBleTargetMode by remember(mode, editingTicket?.id) { mutableStateOf(false) }
    var showBleAutoSetupWizard by remember(mode, editingTicket?.id) { mutableStateOf(false) }
    var stableCandidateFormatted by remember { mutableStateOf("") }
    var stableElapsedMs by remember { mutableLongStateOf(0L) }
    var hasSignaledReady by remember { mutableStateOf(false) }
    var stabilityResetNonce by remember { mutableIntStateOf(0) }

    val toneGenerator = remember {
        try {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
        } catch (_: Exception) {
            null
        }
    }
    DisposableEffect(toneGenerator) {
        onDispose {
            try {
                toneGenerator?.release()
            } catch (_: Exception) {
            }
        }
    }

    // Smart Floating Auto-Capture Camera + ML Kit OCR Live Weighing Engine
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val ocrSmoother = remember(mode, editingTicket?.id) { OcrWeightSmoother(windowSize = 4) }
    var latestOcrDetection by remember { mutableStateOf<OcrIndicatorDetection?>(null) }
    var latestSmoothedOcrKg by remember { mutableStateOf<Double?>(null) }
    var ocrStableAnchorKg by remember { mutableStateOf<Double?>(null) }
    var ocrStableElapsedMs by remember { mutableLongStateOf(0L) }
    var ocrStableAutoFilledForHold by remember { mutableStateOf(false) }
    var ocrAutoCycleRuntime by remember(mode, editingTicket?.id) { mutableStateOf(AutoWeighRuntimeState()) }
    var showOcrSettingsDialog by remember { mutableStateOf(false) }
    var showLcdCalibrationDialog by remember { mutableStateOf(false) }
    var inspectingPhotoRowIndex by remember { mutableStateOf<Int?>(null) }
    var lastRawOcrText by remember { mutableStateOf<String?>(null) }
    var lastRawOcrTimestampMs by remember { mutableLongStateOf(0L) }

    // 1.5s anti-spam debounce & BLE full-auto back-to-zero capture lock
    var lastAutoCaptureRealtimeMs by remember { mutableLongStateOf(0L) }
    var bleCyclePhotoLocked by remember(mode, editingTicket?.id) { mutableStateOf(false) }

    val cameraController = remember(context) {
        SmartCameraAuditController(
            context = context.applicationContext,
            scope = coroutineScope,
            onIndicatorDetected = { detection ->
                latestOcrDetection = detection
                if (detection != null) {
                    lastRawOcrText = detection.rawText
                    lastRawOcrTimestampMs = SystemClock.elapsedRealtime()
                    val smoothed = ocrSmoother.push(detection.weightKg)
                    latestSmoothedOcrKg = smoothed
                } else {
                    latestSmoothedOcrKg = null
                }
            }
        )
    }
    val cameraUiState by cameraController.uiState.collectAsStateWithLifecycle()

    val isEmployeeCameraLocked = isEmployeeMode && !workspaceCameraPolicy.allowEmployeeCameraControl
    val allowCameraTurnOff = !isEmployeeMode
    val allowCameraCalibration = !isEmployeeCameraLocked

    LaunchedEffect(lifecycleOwner, hasCameraPermission) {
        cameraController.attachLifecycle(lifecycleOwner, hasCameraPermission)
    }

    // Enforce Admin-managed Employee Camera Policy:
    // - Employee camera is ALWAYS ON (never OFF)
    // - By default (allowEmployeeCameraControl == false): locked to HIDDEN_BACKGROUND (no preview, no Bidik LCD edit)
    // - When Admin unlocks (allowEmployeeCameraControl == true): Employee may toggle VISIBLE/HIDDEN and edit Bidik LCD, still cannot turn OFF.
    LaunchedEffect(isEmployeeMode, workspaceCameraPolicy.allowEmployeeCameraControl, cameraUiState.cameraMode) {
        if (isEmployeeMode) {
            if (!workspaceCameraPolicy.allowEmployeeCameraControl) {
                if (cameraUiState.cameraMode != FloatingCameraMode.HIDDEN_BACKGROUND) {
                    cameraController.setCameraMode(FloatingCameraMode.HIDDEN_BACKGROUND)
                }
                showLcdCalibrationDialog = false
            } else if (cameraUiState.cameraMode == FloatingCameraMode.OFF) {
                cameraController.setCameraMode(FloatingCameraMode.HIDDEN_BACKGROUND)
            }
        }
    }

    val effectiveLockedRoi = remember(isEmployeeCameraLocked, ocrWeighConfig.lockedRoiRect, autoLearnedEmployeeRoi) {
        if (isEmployeeCameraLocked) {
            autoLearnedEmployeeRoi
        } else {
            ocrWeighConfig.lockedRoiRect ?: autoLearnedEmployeeRoi
        }
    }

    LaunchedEffect(
        selectedCommodity?.id,
        selectedCommodity?.name,
        ocrLearningProfile,
        globalOcrExemplars,
        effectiveLockedRoi,
        ocrWeighConfig.cameraZoomRatio,
        ocrWeighConfig.lcdContrastBoostEnabled
    ) {
        cameraController.updateOcrContext(
            commodityId = selectedCommodity?.id,
            commodityName = selectedCommodity?.name,
            profile = ocrLearningProfile,
            globalExemplars = globalOcrExemplars,
            lockedRoi = effectiveLockedRoi,
            zoomRatio = ocrWeighConfig.cameraZoomRatio,
            contrastBoostEnabled = ocrWeighConfig.lcdContrastBoostEnabled
        )
    }
    DisposableEffect(cameraController) {
        onDispose { cameraController.release() }
    }

    /**
     * Unified Auto-Capture Trigger for all input modes:
     * MANUAL, VOICE, BLE_AUTOFILL, BLE_CYCLE, OCR_MANUAL, OCR_CYCLE.
     * - Silently trains the Global Cloud OCR profile on every confirmed weight (> 0),
     *   even when camera is off/sleeping or within capture debounce.
     * - Captures silent wide-audit WebP + compact LCD visual exemplar in a single shutter,
     *   feeds Employee autonomous Auto-ROI locking, and uploads visual exemplars to Global Cloud OCR.
     */
    fun onWeightCaptured(
        weight: Double,
        source: String,
        rowId: String,
        rowIndex: Int
    ) {
        if (weight <= 0.0) return

        // Silent passive learning from every confirmed input (pairs with recent OCR text within 12s)
        val now = SystemClock.elapsedRealtime()
        val recentRawOcr = lastRawOcrText?.takeIf { now - lastRawOcrTimestampMs <= 12_000L }
        val commName = selectedCommodity?.name
        onRecordSilentOcrLearning(selectedCommodity?.id, weight, recentRawOcr, commName)

        if (!hasCameraPermission) return
        if (cameraUiState.cameraMode == FloatingCameraMode.OFF) return
        if (now - lastAutoCaptureRealtimeMs < 1_500L) return
        lastAutoCaptureRealtimeMs = now

        val captureSource = AuditCaptureSource.fromRaw(source)
        val detectedWeightAtCapture = latestOcrDetection?.weightKg
        coroutineScope.launch {
            val bundle = cameraController.captureSilentAuditBundle() ?: return@launch
            onSaveAuditPhoto(
                ticketScopeId,
                rowIndex,
                rowId,
                weight,
                captureSource,
                bundle.auditImage.webpBytes
            )
            val box = bundle.indicatorBox ?: cameraController.getLatestDetectedIndicatorBox()
            if (box != null) {
                onObserveEmployeeAutoRoi(box, weight, detectedWeightAtCapture)
            }
            val exemplar = bundle.lcdVisualExemplar
            if (exemplar != null) {
                onContributeVisualExemplar(
                    weight,
                    recentRawOcr,
                    commName,
                    captureSource.id,
                    exemplar.visualHashHex,
                    exemplar.lcdCropWebpBase64
                )
            }
        }
    }

    val voiceController = remember(mode, editingTicket?.id) {
        ContinuousVoiceController(
            context = context,
            onApplyNumbers = { numbers ->
                cameraController.wakeUp()
                // Fill sequentially starting at focused empty cell (or next empty cell down the column)
                var startIdx = if (focusedCellIndex in cells.indices && cells[focusedCellIndex].isBlank()) {
                    focusedCellIndex
                } else {
                    val nextFromFocus = (focusedCellIndex until cells.size).firstOrNull { cells[it].isBlank() }
                    nextFromFocus ?: cells.indexOfFirst { it.isBlank() }
                }
                if (startIdx < 0) {
                    VoiceApplyOutcome(
                        filledNumbers = emptyList(),
                        isGridFull = true,
                        summaryMessage = "Semua kotak ${mode.label} sudah terisi penuh."
                    )
                } else {
                    val undoList = mutableListOf<Pair<Int, String>>()
                    val filled = mutableListOf<Double>()
                    for (num in numbers) {
                        if (startIdx >= cells.size) break
                        val targetIdx = startIdx
                        undoList.add(targetIdx to cells[targetIdx])
                        cells[targetIdx] = WeighingCalculator.formatCellDisplay(num)
                        filled.add(num)
                        // Mode 2 (VOICE): silent capture linked to the filled row before focus advances
                        onWeightCaptured(
                            weight = num,
                            source = AuditCaptureSource.VOICE.id,
                            rowId = "${ticketScopeId}_r$targetIdx",
                            rowIndex = targetIdx
                        )
                        startIdx++
                    }
                    lastVoiceUndoSnapshot = undoList
                    val nextEmpty = (startIdx until cells.size).firstOrNull { cells[it].isBlank() }
                        ?: cells.indexOfFirst { it.isBlank() }
                    val isFull = nextEmpty < 0
                    val nextFocus = if (nextEmpty >= 0) nextEmpty else (startIdx - 1).coerceIn(0, cells.lastIndex)
                    focusedCellIndex = nextFocus
                    if (mode == NotaMode.NOTA_300) {
                        activeBlockTab = nextFocus / 30
                    }
                    val firstCellNo = (undoList.firstOrNull()?.first ?: 0) + 1
                    val lastCellNo = (undoList.lastOrNull()?.first ?: 0) + 1
                    val cellRange = if (firstCellNo == lastCellNo) "#$firstCellNo" else "#$firstCellNo–#$lastCellNo"
                    val formattedNums = filled.joinToString(", ") { WeighingCalculator.formatKg(it) }
                    VoiceApplyOutcome(
                        filledNumbers = filled,
                        isGridFull = isFull,
                        summaryMessage = "Masuk $cellRange: $formattedNums kg • Target berikut: #${focusedCellIndex + 1}"
                    )
                }
            },
            onUndoLast = {
                if (lastVoiceUndoSnapshot.isEmpty()) {
                    false
                } else {
                    val firstIdx = lastVoiceUndoSnapshot.first().first
                    lastVoiceUndoSnapshot.forEach { (idx, prev) ->
                        if (idx in cells.indices) {
                            cells[idx] = prev
                            if (prev.isBlank()) {
                                onDeleteAuditPhotoForCell(ticketScopeId, idx)
                            }
                        }
                    }
                    focusedCellIndex = firstIdx.coerceIn(0, cells.lastIndex)
                    if (mode == NotaMode.NOTA_300) {
                        activeBlockTab = focusedCellIndex / 30
                    }
                    lastVoiceUndoSnapshot = emptyList()
                    true
                }
            },
            onClearFocused = {
                if (focusedCellIndex in cells.indices) {
                    lastVoiceUndoSnapshot = listOf(focusedCellIndex to cells[focusedCellIndex])
                    cells[focusedCellIndex] = ""
                    onDeleteAuditPhotoForCell(ticketScopeId, focusedCellIndex)
                }
            },
            onHapticTick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        )
    }

    // Mode 2 (VOICE): wake up camera and lock focus as soon as microphone/voice mode activates
    LaunchedEffect(voiceController.isVoiceModeActive) {
        if (voiceController.isVoiceModeActive) {
            cameraController.wakeUp()
        }
    }

    DisposableEffect(voiceController) {
        onDispose {
            voiceController.destroy()
        }
    }

    // Load saved local draft if not editing an existing pending ticket
    LaunchedEffect(mode, editingTicket?.id) {
        if (editingTicket == null) {
            val draft = onLoadDraft()
            if (draft != null) {
                depositorName = draft.depositorName
                if (draft.commodityId.isNotBlank() && commodities.any { it.id == draft.commodityId }) {
                    selectedCommodityId = draft.commodityId
                }
                val parsed = draft.weightsCsv.split(",")
                for (i in 0 until minOf(cells.size, parsed.size)) {
                    cells[i] = parsed[i]
                }
                val firstBlank = cells.indexOfFirst { it.isBlank() }
                if (firstBlank >= 0) {
                    focusedCellIndex = firstBlank
                }
            }
        }
    }

    // Debounced lightweight draft persistence
    val draftTrigger by remember {
        derivedStateOf {
            "$depositorName|$selectedCommodityId|${cells.count { it.isNotBlank() }}|${cells.joinToString(",")}"
        }
    }
    LaunchedEffect(draftTrigger) {
        if (editingTicket == null) {
            delay(500)
            onSaveDraft("", depositorName, selectedCommodityId, cells.toList())
        }
    }

    // Derived grand totals (recomputed cleanly without recomposing individual cells)
    val grandSummary by remember(selectedCommodity) {
        derivedStateOf {
            val threshold = selectedCommodity?.sackThresholdKg ?: 80.0
            val numeric = cells.map { WeighingCalculator.parseWeightInput(it) }
            WeighingCalculator.summarizeWeights(numeric, threshold)
        }
    }

    // Derived per-block summary for the active 30-cell page (Nota 300)
    val activeBlockSummary by remember(activeBlockTab, selectedCommodity) {
        derivedStateOf {
            val start = activeBlockTab * 30
            val end = minOf(start + 30, cells.size)
            val threshold = selectedCommodity?.sackThresholdKg ?: 80.0
            val sub = (start until end).map { WeighingCalculator.parseWeightInput(cells[it]) }
            WeighingCalculator.summarizeWeights(sub, threshold)
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) voiceController.startNonStop()
    }

    var pendingBleConnectAfterPerm by remember { mutableStateOf(false) }
    val bleEnableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (pendingBleConnectAfterPerm) {
            pendingBleConnectAfterPerm = false
            onConnectActiveScale()
        }
    }
    val blePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        if (granted && pendingBleConnectAfterPerm) {
            if (!isBluetoothEnabled) {
                bleEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                pendingBleConnectAfterPerm = false
                onConnectActiveScale()
            }
        } else {
            pendingBleConnectAfterPerm = false
        }
    }

    fun triggerSafeBleConnect() {
        if (bleState.activeScale == null) {
            onOpenScaleManager()
            return
        }
        if (!hasBleConnectPermissions) {
            pendingBleConnectAfterPerm = true
            blePermLauncher.launch(bleConnectPermissions)
        } else if (!isBluetoothEnabled) {
            pendingBleConnectAfterPerm = true
            bleEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            onConnectActiveScale()
        }
    }

    // Apply single manual reading capture when user taps "Gunakan Berat Sekarang" in ScaleManagerDialog
    LaunchedEffect(manualBleCaptureSignal?.first) {
        val captured = manualBleCaptureSignal?.second ?: return@LaunchedEffect
        if (captured.isNotBlank() && focusedCellIndex in cells.indices) {
            val capturedIdx = focusedCellIndex
            cells[capturedIdx] = captured
            val w = WeighingCalculator.parseWeightInput(captured)
            if (w > 0.0) {
                onWeightCaptured(w, AuditCaptureSource.BLE_AUTOFILL.id, "${ticketScopeId}_r$capturedIdx", capturedIdx)
            }
            val nextEmpty = ((capturedIdx + 1) until cells.size).firstOrNull { cells[it].isBlank() }
                ?: (0 until capturedIdx).firstOrNull { cells[it].isBlank() }
            if (nextEmpty != null) {
                focusedCellIndex = nextEmpty
                if (mode == NotaMode.NOTA_300) {
                    activeBlockTab = nextEmpty / 30
                }
            }
            stabilityResetNonce++
        }
    }

    val isBleConnected = bleState.connectionStatus == BleConnectionStatus.CONNECTED
    val isAutoWeighMode = bleState.autoWeighConfig.autoWeighEnabled
    val liveBleFormatted = if (bleState.liveReading != null) bleState.formattedLiveWeightForPrecision() else ""
    val liveBleKg = if (bleState.liveReading != null) bleState.roundedLiveWeightKgForPrecision() else 0.0

    // Keep ViewModel Auto-Weigh state machine synced with active Bluetooth weighing mode on this screen
    LaunchedEffect(isBleTargetMode) {
        onSetWeighingBleModeActive(isBleTargetMode)
    }
    DisposableEffect(Unit) {
        onDispose {
            onSetWeighingBleModeActive(false)
        }
    }

    // Mode 3 & 4 (BLE): wake camera as soon as weight rises/moves or crosses threshold
    LaunchedEffect(liveBleKg, isBleTargetMode, bleState.autoWeighRuntime.phase) {
        if (isBleTargetMode && (liveBleKg > 0.2 || bleState.autoWeighRuntime.phase == AutoWeighPhase.STABILIZING)) {
            cameraController.wakeUp()
        }
        // Unlock BLE Full-Auto photo cycle ONLY once weight returns to 0.0 (WAITING_FOR_LOAD)
        if (bleState.autoWeighRuntime.phase == AutoWeighPhase.WAITING_FOR_LOAD) {
            bleCyclePhotoLocked = false
        }
    }

    // Consume single auto-capture events emitted by AutoWeighStateMachine in ViewModel (Mode 4 - BLE_CYCLE)
    var lastHandledAutoCaptureNonce by remember(mode, editingTicket?.id) {
        mutableLongStateOf(bleState.autoWeighRuntime.captureNonce)
    }
    LaunchedEffect(bleState.autoWeighRuntime.captureNonce, isBleTargetMode) {
        val nonce = bleState.autoWeighRuntime.captureNonce
        val captured = bleState.autoWeighRuntime.lastCapturedWeightFormatted
        if (isBleTargetMode && nonce > lastHandledAutoCaptureNonce && !captured.isNullOrBlank()) {
            lastHandledAutoCaptureNonce = nonce
            if (focusedCellIndex in cells.indices) {
                val capturedIdx = focusedCellIndex
                cells[capturedIdx] = captured
                val w = WeighingCalculator.parseWeightInput(captured)
                if (w > 0.0 && !bleCyclePhotoLocked) {
                    bleCyclePhotoLocked = true
                    onWeightCaptured(w, AuditCaptureSource.BLE_CYCLE.id, "${ticketScopeId}_r$capturedIdx", capturedIdx)
                }
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
                } catch (_: Exception) {
                }
                val nextEmpty = ((capturedIdx + 1) until cells.size).firstOrNull { cells[it].isBlank() }
                    ?: (0 until capturedIdx).firstOrNull { cells[it].isBlank() }
                if (nextEmpty != null) {
                    focusedCellIndex = nextEmpty
                    if (mode == NotaMode.NOTA_300) {
                        activeBlockTab = nextEmpty / 30
                    }
                }
            }
        } else if (nonce > lastHandledAutoCaptureNonce) {
            lastHandledAutoCaptureNonce = nonce
        }
    }

    // Mode 3 (BLE_AUTOFILL): 3-second stability lock when Bluetooth Mode is ON and Full-Auto is OFF
    LaunchedEffect(
        isBleTargetMode,
        isAutoWeighMode,
        isBleConnected,
        focusedCellIndex,
        liveBleFormatted,
        liveBleKg,
        stabilityResetNonce
    ) {
        if (!isBleTargetMode || isAutoWeighMode || !isBleConnected || liveBleKg <= 0.0 || liveBleFormatted.isBlank()) {
            stableCandidateFormatted = ""
            stableElapsedMs = 0L
            hasSignaledReady = false
            return@LaunchedEffect
        }
        val startMs = SystemClock.elapsedRealtime()
        stableCandidateFormatted = liveBleFormatted
        stableElapsedMs = 0L
        hasSignaledReady = false

        while (true) {
            delay(100L)
            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
            stableElapsedMs = elapsed.coerceAtMost(3000L)
            if (elapsed >= 3000L && !hasSignaledReady) {
                hasSignaledReady = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 130)
                } catch (_: Exception) {
                }
                // If autoFillEnabled is ON, capture & fill immediately upon stability
                if (bleState.autoFillEnabled && focusedCellIndex in cells.indices) {
                    val targetIdx = focusedCellIndex
                    cells[targetIdx] = liveBleFormatted
                    onWeightCaptured(liveBleKg, AuditCaptureSource.BLE_AUTOFILL.id, "${ticketScopeId}_r$targetIdx", targetIdx)
                }
            }
        }
    }

    val isBleStableReady = isBleTargetMode &&
        !isAutoWeighMode &&
        isBleConnected &&
        liveBleKg > 0.0 &&
        liveBleFormatted == stableCandidateFormatted &&
        stableElapsedMs >= 3000L

    // Optional Mode 5: Camera OCR Live Weighing Loop (STABLE_OK & Continuous AUTO_CYCLE)
    val isCameraOcrActive = hasCameraPermission &&
        cameraUiState.cameraMode != FloatingCameraMode.OFF &&
        !cameraUiState.isSleeping &&
        ocrWeighConfig.mode != OcrWeighMode.OFF

    fun commitOcrCapturedWeight(weightKg: Double, source: AuditCaptureSource) {
        if (focusedCellIndex !in cells.indices || weightKg <= 0.0) return
        val formatted = ocrWeighConfig.decimalPrecision.formatWeight(weightKg)
        val rounded = ocrWeighConfig.decimalPrecision.applyRoundDown(weightKg)
        val targetIdx = focusedCellIndex
        cells[targetIdx] = formatted
        onWeightCaptured(rounded, source.id, "${ticketScopeId}_r$targetIdx", targetIdx)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        } catch (_: Exception) {
        }
        val nextEmpty = ((targetIdx + 1) until cells.size).firstOrNull { cells[it].isBlank() }
            ?: (0 until targetIdx).firstOrNull { cells[it].isBlank() }
        if (nextEmpty != null) {
            focusedCellIndex = nextEmpty
            if (mode == NotaMode.NOTA_300) {
                activeBlockTab = nextEmpty / 30
            }
        }
    }

    LaunchedEffect(ocrWeighConfig, isCameraOcrActive) {
        if (!isCameraOcrActive) {
            ocrStableAnchorKg = null
            ocrStableElapsedMs = 0L
            ocrStableAutoFilledForHold = false
            ocrAutoCycleRuntime = AutoWeighRuntimeState()
            return@LaunchedEffect
        }
        var lastTick = SystemClock.elapsedRealtime()
        while (true) {
            delay(100L)
            val now = SystemClock.elapsedRealtime()
            val delta = (now - lastTick).coerceIn(0L, 500L)
            lastTick = now

            val liveOcr = latestSmoothedOcrKg
            if (liveOcr != null && liveOcr >= ocrWeighConfig.minThresholdWeight) {
                cameraController.notifyActivity()
            }

            if (ocrWeighConfig.mode == OcrWeighMode.AUTO_CYCLE) {
                val output = AutoWeighStateMachine.step(
                    currentState = ocrAutoCycleRuntime,
                    liveWeightKg = liveOcr ?: 0.0,
                    isConnected = liveOcr != null,
                    config = ocrWeighConfig.toAutoWeighConfig(),
                    precision = ocrWeighConfig.decimalPrecision,
                    deltaMs = delta
                )
                ocrAutoCycleRuntime = output.nextState
                val capturedKg = output.capturedWeightKg
                if (capturedKg != null && capturedKg > 0.0) {
                    commitOcrCapturedWeight(capturedKg, AuditCaptureSource.OCR_CYCLE)
                }
            } else if (ocrWeighConfig.mode == OcrWeighMode.STABLE_OK) {
                val reqMs = ocrWeighConfig.stabilityDurationSeconds.coerceIn(1, 30) * 1000L
                if (liveOcr == null || liveOcr < ocrWeighConfig.minThresholdWeight) {
                    ocrStableAnchorKg = null
                    ocrStableElapsedMs = 0L
                    ocrStableAutoFilledForHold = false
                } else {
                    val anchor = ocrStableAnchorKg
                    if (anchor == null || abs(liveOcr - anchor) > ocrWeighConfig.stabilityTolerance) {
                        ocrStableAnchorKg = liveOcr
                        ocrStableElapsedMs = 0L
                        ocrStableAutoFilledForHold = false
                    } else {
                        val nextElapsed = (ocrStableElapsedMs + delta).coerceAtMost(reqMs)
                        val becameStable = ocrStableElapsedMs < reqMs && nextElapsed >= reqMs
                        ocrStableElapsedMs = nextElapsed
                        if (becameStable) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            try {
                                toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                            } catch (_: Exception) {
                            }
                            if (ocrWeighConfig.autoFillOnStableOk && !ocrStableAutoFilledForHold) {
                                ocrStableAutoFilledForHold = true
                                commitOcrCapturedWeight(liveOcr, AuditCaptureSource.OCR_MANUAL)
                            }
                        }
                    }
                }
            }
        }
    }

    val ocrUiState = remember(
        ocrWeighConfig,
        latestSmoothedOcrKg,
        latestOcrDetection,
        ocrStableElapsedMs,
        ocrAutoCycleRuntime
    ) {
        val reqMs = ocrWeighConfig.stabilityDurationSeconds.coerceIn(1, 30) * 1000L
        OcrWeighUiState(
            config = ocrWeighConfig,
            liveWeightKg = latestSmoothedOcrKg,
            formattedLiveWeight = latestSmoothedOcrKg?.let { ocrWeighConfig.decimalPrecision.formatWeight(it) } ?: "--",
            rawText = latestOcrDetection?.rawText.orEmpty(),
            isDetected = latestSmoothedOcrKg != null,
            isStableOk = ocrWeighConfig.mode == OcrWeighMode.STABLE_OK && latestSmoothedOcrKg != null && ocrStableElapsedMs >= reqMs,
            stableOkElapsedMs = ocrStableElapsedMs,
            autoCycleRuntime = ocrAutoCycleRuntime
        )
    }

    val pageStart = if (mode == NotaMode.NOTA_300) activeBlockTab * 30 else 0
    val focusRequesters = remember(mode, activeBlockTab) { List(30) { FocusRequester() } }
    val accentColor = if (mode == NotaMode.NOTA_300) palette.teal else palette.emerald
    val animatedRms by animateFloatAsState(
        targetValue = if (voiceController.voicePhase == VoicePhase.LISTENING) voiceController.rmsLevel else 0.15f,
        animationSpec = tween(durationMillis = 120),
        label = "voice_rms_bar"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
        // Editing Banner if modifying a PENDING ticket
        if (editingTicket != null) {
            Surface(
                color = palette.amberContainer,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, palette.amber)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Mengedit Nota PENDING • ${editingTicket.depositorName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.amberBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (onCancelEdit != null) {
                        OutlinedButton(
                            onClick = onCancelEdit,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = BorderStroke(1.dp, palette.amber)
                        ) {
                            Text("Batal Edit", color = palette.amberBright, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // BLE Weight Scale Status Pill (always visible at top of Nota 30 / Nota 300 weighing area)
        ScaleStatusPill(
            bleState = bleState,
            onOpenManager = onOpenScaleManager,
            onQuickConnect = { triggerSafeBleConnect() },
            onQuickDisconnect = {
                isBleTargetMode = false
                onDisconnectBleScale()
            }
        )

        // Smart Floating Camera Control Bar (Admin-managed lock for Employee mode, full controls for Admin)
        SmartCameraStatusBar(
            cameraState = cameraUiState,
            hasCameraPermission = hasCameraPermission,
            capturedPhotoCount = auditPhotosByRow.size,
            isEmployeeManagedLock = isEmployeeCameraLocked,
            allowTurnOff = allowCameraTurnOff,
            hasAutoLearnedRoi = autoLearnedEmployeeRoi != null,
            onSetMode = { requestedMode ->
                val safeMode = when {
                    isEmployeeCameraLocked -> FloatingCameraMode.HIDDEN_BACKGROUND
                    !allowCameraTurnOff && requestedMode == FloatingCameraMode.OFF -> FloatingCameraMode.HIDDEN_BACKGROUND
                    else -> requestedMode
                }
                cameraController.setCameraMode(safeMode)
            },
            onWakeUp = { cameraController.wakeUp() },
            onRequestPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
            onOpenCalibration = {
                if (!allowCameraCalibration) return@SmartCameraStatusBar
                if (!hasCameraPermission) {
                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    if (cameraUiState.cameraMode == FloatingCameraMode.OFF) {
                        cameraController.setCameraMode(FloatingCameraMode.VISIBLE)
                    } else {
                        cameraController.wakeUp()
                    }
                    showLcdCalibrationDialog = true
                }
            }
        )

        // Top Summary Readout Strip (Bruto, Karung, Terisi)
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "TOTAL BRUTO (${mode.label.uppercase()})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${WeighingCalculator.formatKg(grandSummary.totalBrutoKg)} kg",
                        style = NumericTypography.heroWeight,
                        color = accentColor
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricPill(
                        label = "KARUNG",
                        value = "${grandSummary.totalSacks}",
                        accent = palette.amberBright,
                        container = palette.amberContainer
                    )
                    MetricPill(
                        label = "TERISI",
                        value = "${grandSummary.filledCount}/${mode.maxCells}",
                        accent = palette.tealBright,
                        container = palette.tealContainer
                    )
                }
            }
        }

        // Header Inputs: Nama/Penyetor (free text) & Jenis Barang (locked dropdown from Admin)
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, palette.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = depositorName,
                    onValueChange = { depositorName = it.take(100) },
                    label = { Text("Nama / Penyetor (Teks Bebas)") },
                    placeholder = { Text("Contoh: Pak Ahmad / Blok Timur") },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = "Penyetor") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(72.dp)
                        .testTag("depositor_name_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = palette.border
                    )
                )

                // Locked Commodity Dropdown (Admin-configured only)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { dropdownExpanded = true }
                            .testTag("commodity_dropdown"),
                        color = palette.surfaceMid,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.borderStrong)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.Inventory2,
                                    contentDescription = "Jenis Barang",
                                    tint = palette.amberBright
                                )
                                Column {
                                    Text(
                                        text = selectedCommodity?.name ?: "Pilih Jenis Barang",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    val th = selectedCommodity?.sackThresholdKg ?: 80.0
                                    Text(
                                        text = "Batas 1 karung: ≤ ${WeighingCalculator.formatKg(th)} kg (> ${WeighingCalculator.formatKg(th)} kg = 2 karung)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                Icons.Default.ArrowDropDown,
                                contentDescription = "Pilih Barang",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = dropdownExpanded,
                        onDismissRequest = { dropdownExpanded = false },
                        modifier = Modifier
                            .background(palette.surfaceHigh)
                            .heightIn(max = 340.dp)
                    ) {
                        commodities.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = item.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (item.id == selectedCommodityId) palette.emeraldBright else MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            text = "≤${WeighingCalculator.formatKg(item.sackThresholdKg)} kg",
                                            style = NumericTypography.badgeValue,
                                            color = palette.amberBright
                                        )
                                    }
                                },
                                onClick = {
                                    selectedCommodityId = item.id
                                    dropdownExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        }

        // Voice + Bluetooth Target + Utility Action Bar (responsive for phones & tablets)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    if (voiceController.isVoiceModeActive) {
                        voiceController.stopNonStop(spokenFarewell = false)
                    } else {
                        isBleTargetMode = false
                        val granted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) voiceController.startNonStop()
                        else audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 50.dp)
                    .testTag("voice_input_button"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (voiceController.isVoiceModeActive) palette.coral else palette.tealContainer,
                    contentColor = if (voiceController.isVoiceModeActive) MaterialTheme.colorScheme.onError else palette.tealBright
                ),
                border = BorderStroke(
                    1.5.dp,
                    if (voiceController.isVoiceModeActive) palette.coralBright else palette.teal
                )
            ) {
                Icon(
                    imageVector = if (voiceController.isVoiceModeActive) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = "Suara Non-Stop",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (voiceController.isVoiceModeActive) "Stop Suara" else "Suara TTS",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Button(
                onClick = {
                    if (isBleTargetMode) {
                        isBleTargetMode = false
                    } else {
                        if (voiceController.isVoiceModeActive) {
                            voiceController.stopNonStop(spokenFarewell = false)
                        }
                        if (isBleConnected) {
                            isBleTargetMode = true
                        } else {
                            showBleAutoSetupWizard = true
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 50.dp)
                    .testTag("ble_target_mode_button"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isBleTargetMode) palette.emeraldContainer else palette.surfaceMid,
                    contentColor = if (isBleTargetMode) palette.emeraldBright else MaterialTheme.colorScheme.onSurface
                ),
                border = BorderStroke(
                    1.5.dp,
                    if (isBleTargetMode) palette.emeraldBright else palette.borderStrong
                )
            ) {
                Icon(
                    imageVector = if (isBleConnected) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                    contentDescription = "Mode Konek Bluetooth",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isBleTargetMode) "Stop BLE" else "Mode Bluetooth",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (lastVoiceUndoSnapshot.isNotEmpty()) {
                FilledTonalButton(
                    onClick = {
                        val firstIdx = lastVoiceUndoSnapshot.first().first
                        lastVoiceUndoSnapshot.forEach { (idx, prev) ->
                            if (idx in cells.indices) cells[idx] = prev
                        }
                        focusedCellIndex = firstIdx.coerceIn(0, cells.lastIndex)
                        if (mode == NotaMode.NOTA_300) activeBlockTab = focusedCellIndex / 30
                        lastVoiceUndoSnapshot = emptyList()
                    },
                    modifier = Modifier.heightIn(min = 50.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = palette.amberContainer,
                        contentColor = palette.amberBright
                    )
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo Suara", modifier = Modifier.size(18.dp))
                }
            }

            OutlinedButton(
                onClick = {
                    if (voiceController.isVoiceModeActive) voiceController.stopNonStop(spokenFarewell = false)
                    for (i in cells.indices) cells[i] = ""
                    depositorName = ""
                    lastVoiceUndoSnapshot = emptyList()
                    voiceController.clearFeedback()
                    focusedCellIndex = 0
                    activeBlockTab = 0
                    stabilityResetNonce++
                    onResetAutoWeighCycle()
                    onClearDraft()
                },
                modifier = Modifier
                    .heightIn(min = 50.dp)
                    .testTag("clear_grid_button"),
                border = BorderStroke(1.dp, palette.borderStrong),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = "Bersihkan", tint = palette.coralBright)
            }
        }

        // Bluetooth Sub-Mode Switcher (Manual OK vs Auto-Timbang) + Global Round-Down Precision + Live HUD
        AnimatedVisibility(visible = isBleTargetMode) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BluetoothModeAndPrecisionStrip(
                    autoWeighEnabled = isAutoWeighMode,
                    decimalPrecision = bleState.decimalPrecision,
                    onSetAutoWeighEnabled = onSetAutoWeighEnabled,
                    onSetDecimalPrecision = onSetDecimalPrecision
                )

                if (isAutoWeighMode) {
                    AutoWeighStatusCard(
                        bleState = bleState,
                        targetCellNumber = focusedCellIndex + 1,
                        onSetMinThreshold = onSetAutoWeighMinThreshold,
                        onSetStabilityDuration = onSetAutoWeighStabilityDuration,
                        onSetTolerance = onSetAutoWeighTolerance,
                        onSetZeroReset = onSetAutoWeighZeroReset,
                        onOpenScaleManager = onOpenScaleManager,
                        onReconnect = { triggerSafeBleConnect() }
                    )
                } else {
                    BluetoothWeighingTargetHud(
                        bleState = bleState,
                        targetCellNumber = focusedCellIndex + 1,
                        stableElapsedMs = stableElapsedMs,
                        isStableReady = isBleStableReady,
                        onConfirmOk = { confirmedWeight ->
                            if (focusedCellIndex in cells.indices) {
                                val targetIdx = focusedCellIndex
                                cells[targetIdx] = confirmedWeight
                                val w = WeighingCalculator.parseWeightInput(confirmedWeight)
                                if (w > 0.0) {
                                    onWeightCaptured(w, AuditCaptureSource.BLE_AUTOFILL.id, "${ticketScopeId}_r$targetIdx", targetIdx)
                                }
                                val nextEmpty = ((targetIdx + 1) until cells.size).firstOrNull { cells[it].isBlank() }
                                    ?: (0 until targetIdx).firstOrNull { cells[it].isBlank() }
                                if (nextEmpty != null) {
                                    focusedCellIndex = nextEmpty
                                    if (mode == NotaMode.NOTA_300) {
                                        activeBlockTab = nextEmpty / 30
                                    }
                                }
                                stabilityResetNonce++
                            }
                        },
                        onOpenScaleManager = onOpenScaleManager,
                        onReconnect = { triggerSafeBleConnect() }
                    )
                }
            }
        }

        // Optional Camera OCR Weighing Card (Stable OK & Continuous Auto-Cycle)
        OcrWeighControlCard(
            ocrState = ocrUiState,
            targetCellNumber = focusedCellIndex + 1,
            cameraActive = hasCameraPermission && cameraUiState.cameraMode != FloatingCameraMode.OFF,
            onSetMode = { newOcrMode ->
                if (newOcrMode != OcrWeighMode.OFF) {
                    isBleTargetMode = false
                    if (cameraUiState.cameraMode == FloatingCameraMode.OFF) {
                        cameraController.setCameraMode(
                            if (isEmployeeCameraLocked) FloatingCameraMode.HIDDEN_BACKGROUND else FloatingCameraMode.VISIBLE
                        )
                    } else {
                        cameraController.wakeUp()
                    }
                }
                ocrAutoCycleRuntime = AutoWeighRuntimeState()
                ocrStableAnchorKg = null
                ocrStableElapsedMs = 0L
                ocrStableAutoFilledForHold = false
                onSetOcrWeighMode(newOcrMode)
            },
            onConfirmStableOk = { confirmedKg ->
                commitOcrCapturedWeight(confirmedKg, AuditCaptureSource.OCR_MANUAL)
                ocrStableAnchorKg = null
                ocrStableElapsedMs = 0L
                ocrStableAutoFilledForHold = false
            },
            onResetCycle = {
                ocrAutoCycleRuntime = AutoWeighRuntimeState()
            },
            onOpenSettings = { showOcrSettingsDialog = true },
            learningProfile = ocrLearningProfile,
            globalOcrStats = globalOcrStats,
            allowCalibration = allowCameraCalibration,
            visionVerifyState = ocrVisionVerifyState,
            onOpenCalibration = {
                if (!allowCameraCalibration) return@OcrWeighControlCard
                if (!hasCameraPermission) {
                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    cameraController.wakeUp()
                    showLcdCalibrationDialog = true
                }
            },
            onRequestGeminiCheck = {
                coroutineScope.launch {
                    cameraController.wakeUp()
                    val bmp = cameraController.captureBitmapForVisionVerify() ?: return@launch
                    val recentRaw = lastRawOcrText?.takeIf {
                        SystemClock.elapsedRealtime() - lastRawOcrTimestampMs <= 12_000L
                    }
                    onVerifyWithGeminiVision(
                        bmp,
                        selectedCommodity?.id,
                        selectedCommodity?.name,
                        recentRaw
                    ) { verifiedKg ->
                        latestSmoothedOcrKg = verifiedKg
                        commitOcrCapturedWeight(verifiedKg, AuditCaptureSource.OCR_MANUAL)
                    }
                }
            },
            onClearVisionVerify = onClearOcrVisionVerifyState
        )

        // Live Hands-Free Voice HUD (Active wave meter, target cell indicator, phase badge & transcript)
        AnimatedVisibility(visible = voiceController.isVoiceModeActive || !voiceController.feedbackText.isNullOrBlank()) {
            val isSpeaking = voiceController.voicePhase == VoicePhase.SPEAKING
            val hudColor = when {
                isSpeaking -> palette.amberContainer
                voiceController.isVoiceModeActive -> palette.emeraldContainer.copy(alpha = 0.72f)
                else -> palette.tealContainer.copy(alpha = 0.65f)
            }
            val hudBorder = when {
                isSpeaking -> palette.amber
                voiceController.isVoiceModeActive -> palette.emerald
                else -> palette.teal
            }
            val hudTextColor = when {
                isSpeaking -> palette.amberBright
                voiceController.isVoiceModeActive -> palette.emeraldBright
                else -> palette.tealBright
            }

            Surface(
                color = hudColor,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, hudBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(hudTextColor)
                            )
                            Icon(
                                imageVector = if (isSpeaking) Icons.Default.RecordVoiceOver else Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = hudTextColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = when (voiceController.voicePhase) {
                                    VoicePhase.LISTENING -> "MENDENGARKAN NON-STOP"
                                    VoicePhase.SPEAKING -> "MEMBACA ULANG → LANJUTKAN"
                                    VoicePhase.IDLE -> "STATUS SUARA"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = hudTextColor
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Target #${focusedCellIndex + 1}",
                                style = NumericTypography.badgeValue,
                                color = hudTextColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    if (voiceController.isVoiceModeActive) {
                        // Live sound-level bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.45f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(animatedRms.coerceIn(0.06f, 1f))
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(hudTextColor)
                            )
                        }
                    }

                    Text(
                        text = voiceController.feedbackText.orEmpty().ifBlank {
                            "Ucapkan angka timbangan (cth: '52 koma 5'), 'hapus', atau 'selesai'."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Nota 300 Paginated Block Tabs (10 lightweight tabs x 30 cells)
        if (mode == NotaMode.NOTA_300) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (tab in 0 until 10) {
                        val start = tab * 30
                        val filledInTab = (start until start + 30).count {
                            WeighingCalculator.parseWeightInput(cells[it]) > 0.0
                        }
                        val selected = tab == activeBlockTab
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { activeBlockTab = tab }
                                .heightIn(min = 48.dp)
                                .testTag("nota300_tab_$tab"),
                            color = if (selected) palette.teal else palette.surfaceMid,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) palette.tealBright else if (filledInTab > 0) palette.amber else palette.border
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "Blok ${tab + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${start + 1}-${start + 30}" + if (filledInTab > 0) " ($filledInTab)" else "",
                                    style = NumericTypography.badgeValue,
                                    color = if (selected) MaterialTheme.colorScheme.onTertiary else palette.amberBright
                                )
                            }
                        }
                    }
                }

                // Active Block Subtotal Bar
                Surface(
                    color = palette.surfaceMid,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.teal.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Subtotal Blok ${activeBlockTab + 1} (#${pageStart + 1}–#${pageStart + 30})",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.tealBright
                        )
                        Text(
                            text = "${WeighingCalculator.formatKg(activeBlockSummary.totalBrutoKg)} kg • ${activeBlockSummary.totalSacks} krg",
                            style = NumericTypography.cellValue,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 2 Sub-Blocks of 15 cells rendered in COLUMN-MAJOR order (5 rows x 3 cols):
        // Row 0: #1, #6, #11 | Row 1: #2, #7, #12 | ... | Row 4: #5, #10, #15
        // Immediately followed by per-column Subtotal cells directly beneath #5, #10, #15!
        val thresholdKg = selectedCommodity?.sackThresholdKg ?: 80.0
        for (subBlock in 0 until 2) {
            val subStart = pageStart + subBlock * 15
            val subBlockSummary by remember(subStart, thresholdKg) {
                derivedStateOf {
                    val vals = (subStart until subStart + 15).map { WeighingCalculator.parseWeightInput(cells[it]) }
                    WeighingCalculator.summarizeWeights(vals, thresholdKg)
                }
            }

            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "KOTAK #${subStart + 1} – #${subStart + 15}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "TOTAL ${WeighingCalculator.formatKg(subBlockSummary.totalBrutoKg)} kg (${subBlockSummary.totalSacks} krg)",
                            style = NumericTypography.badgeValue,
                            color = accentColor
                        )
                    }

                    HorizontalDivider(color = palette.border)

                    // 5 rows x 3 columns (Column-Major: col 0 = 1..5, col 1 = 6..10, col 2 = 11..15)
                    for (row in 0 until 5) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (col in 0 until 3) {
                                val localIdx = subBlock * 15 + col * 5 + row
                                val globalIdx = pageStart + localIdx
                                val isLiveTarget = isBleTargetMode &&
                                    isBleConnected &&
                                    bleState.autoFillEnabled &&
                                    focusedCellIndex == globalIdx
                                val cellPhoto = auditPhotosByRow[globalIdx]
                                WeighingCellItem(
                                    indexNumber = globalIdx + 1,
                                    value = cells[globalIdx],
                                    sackThresholdKg = thresholdKg,
                                    isFocused = focusedCellIndex == globalIdx,
                                    isBleLiveTarget = isLiveTarget,
                                    isBleStableReady = isLiveTarget && isBleStableReady,
                                    liveBlePreview = if (isLiveTarget && liveBleFormatted.isNotBlank()) liveBleFormatted else null,
                                    hasAuditPhoto = cellPhoto != null,
                                    onInspectPhoto = if (cellPhoto != null) {
                                        { inspectingPhotoRowIndex = globalIdx }
                                    } else {
                                        null
                                    },
                                    accentColor = accentColor,
                                    focusRequester = focusRequesters[localIdx],
                                    onFocused = {
                                        focusedCellIndex = globalIdx
                                        cameraController.notifyActivity()
                                    },
                                    onValueChange = { raw ->
                                        cameraController.wakeUp()
                                        val sanitized = WeighingCalculator.sanitizeDecimalText(raw)
                                        cells[globalIdx] = sanitized
                                        if (sanitized.isBlank() && cellPhoto != null) {
                                            onDeleteAuditPhotoForCell(ticketScopeId, globalIdx)
                                        }
                                    },
                                    onNext = {
                                        // Mode 1 (MANUAL): Keyboard Enter/Next/Done captures silent photo before moving focus
                                        val parsedKg = WeighingCalculator.parseWeightInput(cells[globalIdx])
                                        if (parsedKg > 0.0) {
                                            onWeightCaptured(
                                                weight = parsedKg,
                                                source = AuditCaptureSource.MANUAL.id,
                                                rowId = "${ticketScopeId}_r$globalIdx",
                                                rowIndex = globalIdx
                                            )
                                        } else if (cellPhoto != null) {
                                            onDeleteAuditPhotoForCell(ticketScopeId, globalIdx)
                                        }
                                        val nextLocal = localIdx + 1
                                        if (nextLocal < 30) {
                                            focusRequesters[nextLocal].requestFocus()
                                        } else if (mode == NotaMode.NOTA_300 && activeBlockTab < 9) {
                                            activeBlockTab++
                                            focusedCellIndex = activeBlockTab * 30
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Per-Column Subtotal Row directly underneath #5, #10, #15 (and #20, #25, #30, etc.)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (col in 0 until 3) {
                            val colStartGlobal = subStart + col * 5
                            val colSummary by remember(colStartGlobal, thresholdKg) {
                                derivedStateOf {
                                    val vals = (colStartGlobal until colStartGlobal + 5)
                                        .map { WeighingCalculator.parseWeightInput(cells[it]) }
                                    WeighingCalculator.summarizeWeights(vals, thresholdKg)
                                }
                            }
                            ColumnSubtotalBox(
                                rangeLabel = "SUB ${colStartGlobal + 1}–${colStartGlobal + 5}",
                                totalKg = colSummary.totalBrutoKg,
                                sacks = colSummary.totalSacks,
                                accentColor = accentColor,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("col_subtotal_${colStartGlobal + 1}_${colStartGlobal + 5}")
                            )
                        }
                    }
                }
            }
        }

        // Primary Submit Action Button
        val canSubmit = depositorName.isNotBlank() && grandSummary.filledCount > 0 && selectedCommodity != null && !isSubmitting
        Button(
            onClick = {
                if (voiceController.isVoiceModeActive) voiceController.stopNonStop(spokenFarewell = false)
                val comm = selectedCommodity ?: return@Button
                val numeric = cells.map { WeighingCalculator.parseWeightInput(it) }.filter { it > 0.0 }
                onSubmit(depositorName.trim(), comm, numeric)
            },
            enabled = canSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .testTag("submit_weighing_button"),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.emerald,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Icon(
                imageVector = if (editingTicket != null) Icons.Default.CheckCircle else Icons.AutoMirrored.Filled.Send,
                contentDescription = primaryActionLabel
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (isSubmitting) "Mengirim..." else "$primaryActionLabel (${WeighingCalculator.formatKg(grandSummary.totalBrutoKg)} kg • ${grandSummary.totalSacks} Krg)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(16.dp))
        }

        // Draggable, Anti-Keyboard Floating Rear Camera Preview Overlay (hidden when Admin locks Employee camera)
        if (!isEmployeeCameraLocked) {
            FloatingAuditCameraOverlay(
                cameraState = cameraUiState,
                hasCameraPermission = hasCameraPermission,
                allowTurnOff = allowCameraTurnOff,
                onAttachPreviewView = { view -> cameraController.attachPreviewView(view) },
                onTapToFocus = { x, y, w, h -> cameraController.tapToFocus(x, y, w, h) },
                onWakeUp = { cameraController.wakeUp() },
                onSetMode = { requestedMode ->
                    val safeMode = if (!allowCameraTurnOff && requestedMode == FloatingCameraMode.OFF) {
                        FloatingCameraMode.HIDDEN_BACKGROUND
                    } else {
                        requestedMode
                    }
                    cameraController.setCameraMode(safeMode)
                },
                onRequestPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) }
            )
        }
    }

    if (showOcrSettingsDialog) {
        OcrWeighSettingsDialog(
            config = ocrWeighConfig,
            onSave = { updated ->
                onUpdateOcrWeighConfig { updated }
                showOcrSettingsDialog = false
            },
            onDismiss = { showOcrSettingsDialog = false }
        )
    }

    if (showLcdCalibrationDialog) {
        LcdCalibrationRoiDialog(
            cameraState = cameraUiState,
            initialRoi = ocrWeighConfig.lockedRoiRect,
            initialZoomRatio = ocrWeighConfig.cameraZoomRatio,
            initialContrastBoost = ocrWeighConfig.lcdContrastBoostEnabled,
            visionVerifyState = ocrVisionVerifyState,
            onAttachCalibrationPreview = { view -> cameraController.attachCalibrationPreviewView(view) },
            onPreviewZoomChange = { zoom -> cameraController.setZoomRatio(zoom) },
            onRequestGeminiCheck = {
                coroutineScope.launch {
                    cameraController.wakeUp()
                    val bmp = cameraController.captureBitmapForVisionVerify() ?: return@launch
                    val recentRaw = lastRawOcrText?.takeIf {
                        SystemClock.elapsedRealtime() - lastRawOcrTimestampMs <= 12_000L
                    }
                    onVerifyWithGeminiVision(
                        bmp,
                        selectedCommodity?.id,
                        selectedCommodity?.name,
                        recentRaw
                    ) { verifiedKg ->
                        latestSmoothedOcrKg = verifiedKg
                    }
                }
            },
            onSaveCalibration = { roi, zoom, contrastBoost ->
                onSaveOcrCalibration(roi, zoom, contrastBoost)
                cameraController.setZoomRatio(zoom)
                showLcdCalibrationDialog = false
            },
            onDismiss = {
                cameraController.setZoomRatio(ocrWeighConfig.cameraZoomRatio)
                showLcdCalibrationDialog = false
            }
        )
    }

    val inspectRow = inspectingPhotoRowIndex
    if (inspectRow != null) {
        val sortedPhotos = remember(auditPhotosByRow) {
            auditPhotosByRow.values.sortedBy { it.rowIndex }
        }
        val initialIdx = sortedPhotos.indexOfFirst { it.rowIndex == inspectRow }.coerceAtLeast(0)
        if (sortedPhotos.isNotEmpty()) {
            AuditPhotoLightboxDialog(
                photos = sortedPhotos,
                initialIndex = initialIdx,
                onDismiss = { inspectingPhotoRowIndex = null }
            )
        } else {
            inspectingPhotoRowIndex = null
        }
    }

    if (showBleAutoSetupWizard) {
        BluetoothAutoSetupWizardDialog(
            bleState = bleState,
            hasScanPermissions = hasBleScanPermissionsProvider,
            hasConnectPermissions = hasBleConnectPermissionsProvider,
            scanPermissions = bleScanPermissions,
            isBluetoothEnabled = isBluetoothEnabledProvider,
            isBleSupported = isBleSupported,
            onStartScan = onStartBleScan,
            onStopScan = onStopBleScan,
            onConnectActiveScale = onConnectActiveScale,
            onSaveAndConnectCandidate = onSaveAndConnectBleCandidate,
            onRemoveFailedScale = onRemoveFailedBleScale,
            onClearError = onClearBleError,
            onOpenFullScaleManager = {
                showBleAutoSetupWizard = false
                isBleTargetMode = true
                onOpenScaleManager()
            },
            onReadyToWeigh = {
                showBleAutoSetupWizard = false
                isBleTargetMode = true
            },
            onDismiss = {
                showBleAutoSetupWizard = false
            }
        )
    }
}

@Composable
private fun ColumnSubtotalBox(
    rangeLabel: String,
    totalKg: Double,
    sacks: Int,
    accentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val hasWeight = totalKg > 0.0
    Surface(
        modifier = modifier,
        color = if (hasWeight) palette.surfaceHigh else palette.surfaceMid.copy(alpha = 0.7f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasWeight) accentColor.copy(alpha = 0.75f) else palette.border
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = rangeLabel,
                    style = NumericTypography.badgeValue,
                    color = palette.textMuted,
                    maxLines = 1
                )
                if (sacks > 0) {
                    Text(
                        text = "${sacks}k",
                        style = NumericTypography.badgeValue,
                        color = palette.amberBright,
                        maxLines = 1
                    )
                }
            }
            Text(
                text = "${WeighingCalculator.formatKg(totalKg)} kg",
                style = NumericTypography.cellValue,
                fontWeight = FontWeight.Bold,
                color = if (hasWeight) accentColor else palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    container: androidx.compose.ui.graphics.Color
) {
    Surface(
        color = container,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = accent)
            Text(text = value, style = NumericTypography.totalWeight, color = accent)
        }
    }
}

@Composable
private fun WeighingCellItem(
    indexNumber: Int,
    value: String,
    sackThresholdKg: Double,
    isFocused: Boolean,
    isBleLiveTarget: Boolean = false,
    isBleStableReady: Boolean = false,
    liveBlePreview: String? = null,
    hasAuditPhoto: Boolean = false,
    onInspectPhoto: (() -> Unit)? = null,
    accentColor: androidx.compose.ui.graphics.Color,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onValueChange: (String) -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val shownText = liveBlePreview ?: value
    val parsed = WeighingCalculator.parseWeightInput(shownText)
    val isTwoSacks = parsed > sackThresholdKg
    val borderColor = when {
        isBleStableReady -> palette.emeraldBright
        isBleLiveTarget -> palette.amberBright
        isFocused -> accentColor
        isTwoSacks -> palette.amber
        parsed > 0.0 -> palette.borderStrong
        else -> palette.border
    }

    Box(
        modifier = modifier
            .bringIntoViewOnFocus(84.dp)
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    isBleStableReady -> palette.emeraldContainer.copy(alpha = 0.55f)
                    isBleLiveTarget -> palette.amberContainer.copy(alpha = 0.35f)
                    parsed > 0.0 -> palette.surfaceMid
                    else -> palette.surfaceLow
                }
            )
            .border(
                width = if (isFocused || isTwoSacks || isBleLiveTarget) 1.5.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "#$indexNumber",
                        style = NumericTypography.badgeValue,
                        color = if (isBleStableReady) palette.emeraldBright else if (isBleLiveTarget) palette.amberBright else if (isFocused) accentColor else palette.textMuted
                    )
                    if (hasAuditPhoto && onInspectPhoto != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(palette.tealContainer.copy(alpha = 0.75f))
                                .clickable(onClick = onInspectPhoto)
                                .padding(horizontal = 3.dp, vertical = 1.dp)
                                .testTag("cell_photo_badge_$indexNumber"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.CameraAlt,
                                contentDescription = "Lihat Foto Bukti #$indexNumber",
                                tint = palette.tealBright,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
                when {
                    isBleStableReady -> {
                        Text(
                            text = "OK",
                            style = NumericTypography.badgeValue,
                            color = palette.emeraldBright
                        )
                    }
                    isBleLiveTarget -> {
                        Text(
                            text = "BLE",
                            style = NumericTypography.badgeValue,
                            color = palette.amberBright
                        )
                    }
                    isTwoSacks -> {
                        Text(
                            text = "2 KRG",
                            style = NumericTypography.badgeValue,
                            color = palette.amberBright
                        )
                    }
                }
            }
            BasicTextField(
                value = shownText,
                onValueChange = { if (!isBleLiveTarget) onValueChange(it) },
                readOnly = isBleLiveTarget,
                singleLine = true,
                textStyle = NumericTypography.cellValue.copy(
                    color = if (isTwoSacks) palette.amberBright else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End
                ),
                cursorBrush = SolidColor(accentColor),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next
                ),
                keyboardActions = KeyboardActions(
                    onNext = { onNext() },
                    onDone = { onNext() }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { if (it.isFocused) onFocused() }
                    .testTag("weight_cell_$indexNumber"),
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = "0.0",
                                style = NumericTypography.cellValue,
                                color = palette.textMuted.copy(alpha = 0.45f)
                            )
                        }
                        inner()
                    }
                }
            )
        }
    }
}
