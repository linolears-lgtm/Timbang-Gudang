package com.example.ui.components

import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.domain.CameraDockSide
import com.example.domain.FloatingCameraMode
import com.example.domain.SmartCameraUiState
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Draggable, Anti-Keyboard Floating Rear Camera Preview (~100.dp x 135.dp):
 * - Snaps horizontally to top-left or top-right corner on drag release with spring physics.
 * - Vertical position is strictly clamped to the upper safe zone above the IME keyboard (`imePadding()`).
 * - Supports manual Tap-to-Focus with animated focus reticle, Hide (continues running in background),
 *   Turn Off (unbinds camera), and 45s Auto-Sleep wake-on-tap overlay.
 */
@Composable
fun FloatingAuditCameraOverlay(
    cameraState: SmartCameraUiState,
    hasCameraPermission: Boolean,
    onAttachPreviewView: (PreviewView?) -> Unit,
    onTapToFocus: (x: Float, y: Float, width: Float, height: Float) -> Unit,
    onWakeUp: () -> Unit,
    onSetMode: (FloatingCameraMode) -> Unit,
    onRequestPermission: () -> Unit,
    allowTurnOff: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (cameraState.cameraMode != FloatingCameraMode.VISIBLE) {
        // Ensure PreviewView reference is detached when hidden or turned off
        DisposableEffect(Unit) {
            onAttachPreviewView(null)
            onDispose { }
        }
        return
    }

    val palette = LocalIndustrialPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val boxWidthDp = 104.dp
    val boxHeightDp = 138.dp
    val edgeMarginDp = 12.dp
    val topMinDp = 6.dp
    val topMaxDp = 52.dp // Strictly restricted to upper area so grid inputs & keyboard are never covered

    // Capture flash animation pulse
    var showFlash by remember { mutableStateOf(false) }
    LaunchedEffect(cameraState.lastCaptureFlashNonce) {
        if (cameraState.lastCaptureFlashNonce > 0L) {
            showFlash = true
            delay(130L)
            showFlash = false
        }
    }
    val flashAlpha by animateFloatAsState(
        targetValue = if (showFlash) 0.72f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "capture_flash_alpha"
    )

    // Manual Tap-to-Focus reticle visibility
    var showTapReticle by remember { mutableStateOf(false) }
    LaunchedEffect(cameraState.tapFocusNonce) {
        if (cameraState.tapFocusNonce > 0L) {
            showTapReticle = true
            delay(950L)
            showTapReticle = false
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        val parentWidthPx = with(density) { maxWidth.toPx() }
        val parentHeightPx = with(density) { maxHeight.toPx() }
        val boxWidthPx = with(density) { boxWidthDp.toPx() }
        val boxHeightPx = with(density) { boxHeightDp.toPx() }
        val edgeMarginPx = with(density) { edgeMarginDp.toPx() }
        val topMinPx = with(density) { topMinDp.toPx() }
        val topMaxPx = with(density) {
            minOf(topMaxDp.toPx(), (parentHeightPx - boxHeightPx - edgeMarginPx).coerceAtLeast(topMinPx))
        }

        val leftSnapPx = edgeMarginPx
        val rightSnapPx = (parentWidthPx - boxWidthPx - edgeMarginPx).coerceAtLeast(leftSnapPx)

        var dockSide by remember { mutableStateOf(CameraDockSide.RIGHT) }
        val offsetX = remember { Animatable(rightSnapPx) }
        var offsetY by remember { mutableFloatStateOf(topMinPx) }
        var isDragging by remember { mutableStateOf(false) }

        // Keep snapped to chosen edge when screen width / orientation changes
        LaunchedEffect(parentWidthPx, dockSide) {
            if (!isDragging) {
                val target = if (dockSide == CameraDockSide.LEFT) leftSnapPx else rightSnapPx
                offsetX.animateTo(
                    targetValue = target,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
        }
        LaunchedEffect(topMaxPx) {
            offsetY = offsetY.coerceIn(topMinPx, topMaxPx)
        }

        val borderColor = when {
            !hasCameraPermission -> palette.amber
            cameraState.isSleeping -> palette.borderStrong
            cameraState.isCapturing -> palette.amberBright
            cameraState.focusLocked -> palette.emeraldBright
            else -> palette.teal
        }

        Surface(
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), offsetY.roundToInt()) }
                .width(boxWidthDp)
                .height(boxHeightDp)
                .shadow(10.dp, RoundedCornerShape(14.dp))
                .pointerInput(leftSnapPx, rightSnapPx, topMinPx, topMaxPx) {
                    detectDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = {
                            isDragging = false
                            val mid = (leftSnapPx + rightSnapPx) * 0.5f
                            dockSide = if (offsetX.value < mid) CameraDockSide.LEFT else CameraDockSide.RIGHT
                            val snapTarget = if (dockSide == CameraDockSide.LEFT) leftSnapPx else rightSnapPx
                            scope.launch {
                                offsetX.animateTo(
                                    targetValue = snapTarget,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                            val snapTarget = if (dockSide == CameraDockSide.LEFT) leftSnapPx else rightSnapPx
                            scope.launch { offsetX.animateTo(snapTarget) }
                        }
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            val nextX = (offsetX.value + dragAmount.x).coerceIn(leftSnapPx, rightSnapPx)
                            offsetX.snapTo(nextX)
                        }
                        offsetY = (offsetY + dragAmount.y).coerceIn(topMinPx, topMaxPx)
                    }
                }
                .testTag("floating_audit_camera_box"),
            shape = RoundedCornerShape(14.dp),
            color = palette.surfaceLow,
            border = BorderStroke(1.5.dp, borderColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(14.dp))
                    .pointerInput(hasCameraPermission, cameraState.isSleeping) {
                        detectTapGestures { tapOffset ->
                            when {
                                !hasCameraPermission -> onRequestPermission()
                                cameraState.isSleeping -> onWakeUp()
                                else -> onTapToFocus(
                                    tapOffset.x,
                                    tapOffset.y,
                                    size.width.toFloat(),
                                    size.height.toFloat()
                                )
                            }
                        }
                    }
            ) {
                if (hasCameraPermission && !cameraState.isSleeping) {
                    AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).apply {
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                onAttachPreviewView(this)
                            }
                        },
                        update = { view ->
                            onAttachPreviewView(view)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    DisposableEffect(Unit) {
                        onDispose { onAttachPreviewView(null) }
                    }

                    // Locked LCD ROI + ML Kit indicator lock rectangle & manual tap-to-focus reticle overlay
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val lockedRoi = cameraState.lockedRoiRect
                        if (lockedRoi != null) {
                            val lx = lockedRoi.left * size.width
                            val ly = lockedRoi.top * size.height
                            val lw = (lockedRoi.width * size.width).coerceAtLeast(16f)
                            val lh = (lockedRoi.height * size.height).coerceAtLeast(12f)
                            drawRect(
                                color = palette.amberBright.copy(alpha = 0.92f),
                                topLeft = Offset(lx, ly),
                                size = Size(lw, lh),
                                style = Stroke(width = 2.5f)
                            )
                        }

                        val indicator = cameraState.detectedIndicatorBox
                        if (indicator != null) {
                            val rx = indicator.left * size.width
                            val ry = indicator.top * size.height
                            val rw = (indicator.width * size.width).coerceAtLeast(14f)
                            val rh = (indicator.height * size.height).coerceAtLeast(10f)
                            drawRect(
                                color = palette.emeraldBright.copy(alpha = 0.85f),
                                topLeft = Offset(rx, ry),
                                size = Size(rw, rh),
                                style = Stroke(width = 2.5f)
                            )
                        }

                        if (showTapReticle) {
                            cameraState.tapFocusPointNormalized?.let { (nx, ny) ->
                                drawCircle(
                                    color = palette.amberBright,
                                    radius = 18f,
                                    center = Offset(nx * size.width, ny * size.height),
                                    style = Stroke(width = 2.5f)
                                )
                            }
                        }
                    }
                } else if (!hasCameraPermission) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.surfaceMid)
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.PhotoCamera,
                            contentDescription = "Izin Kamera",
                            tint = palette.amberBright,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Izinkan Kamera",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.amberBright,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    // 45s Auto-Sleep overlay
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.surfaceLow.copy(alpha = 0.96f))
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.Bedtime,
                            contentDescription = "Kamera Tidur",
                            tint = palette.tealBright,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Mode Tidur",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Ketuk bangun",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                }

                // Silent capture white flash pulse
                if (flashAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White.copy(alpha = flashAlpha))
                    )
                }

                // Top micro control bar: Hide (background active) & Turn Off
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        !hasCameraPermission -> palette.amberBright
                                        cameraState.isSleeping -> palette.textMuted
                                        cameraState.focusLocked -> palette.emeraldBright
                                        else -> palette.tealBright
                                    }
                                )
                        )
                        val topBadgeLabel = buildString {
                            append(if (cameraState.lockedRoiRect != null) "ROI" else if (cameraState.focusLocked) "AF" else "CAM")
                            if (cameraState.currentZoomRatio > 1.05f) {
                                append(" %.1fx".format(java.util.Locale.US, cameraState.currentZoomRatio))
                            }
                        }
                        Text(
                            text = topBadgeLabel,
                            style = NumericTypography.badgeValue,
                            color = if (cameraState.lockedRoiRect != null) palette.amberBright else Color.White,
                            maxLines = 1
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                                .clickable { onSetMode(FloatingCameraMode.HIDDEN_BACKGROUND) }
                                .semantics { contentDescription = "Sembunyikan pratinjau kamera (tetap aktif di belakang)" }
                                .testTag("camera_hide_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.VisibilityOff,
                                contentDescription = "Hide Kamera",
                                tint = palette.tealBright,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        if (allowTurnOff) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .clickable { onSetMode(FloatingCameraMode.OFF) }
                                    .semantics { contentDescription = "Matikan kamera audit" }
                                    .testTag("camera_off_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Matikan Kamera",
                                    tint = palette.coralBright,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                // Bottom live detected OCR indicator readout chip
                if (hasCameraPermission && !cameraState.isSleeping) {
                    val label = when {
                        cameraState.isCapturing -> "Merekam..."
                        cameraState.detectedTextPreview.isNotBlank() -> cameraState.detectedTextPreview
                        else -> "Ketuk fokus"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CenterFocusStrong,
                            contentDescription = null,
                            tint = if (cameraState.focusLocked) palette.emeraldBright else palette.textMuted,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = label,
                            style = NumericTypography.badgeValue,
                            color = if (cameraState.focusLocked) palette.emeraldBright else Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact status strip integrated into the top of WeighingGridScreen for controlling
 * Smart Floating Camera (Show Preview / Hide-Background / Turn Off / Request Permission / Wake).
 */
@Composable
fun SmartCameraStatusBar(
    cameraState: SmartCameraUiState,
    hasCameraPermission: Boolean,
    capturedPhotoCount: Int,
    onSetMode: (FloatingCameraMode) -> Unit,
    onWakeUp: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenCalibration: () -> Unit = {},
    isEmployeeManagedLock: Boolean = false,
    allowTurnOff: Boolean = true,
    hasAutoLearnedRoi: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val (bg, border, fg, statusText) = when {
        !hasCameraPermission -> Quad(
            palette.amberContainer.copy(alpha = 0.5f),
            palette.amber,
            palette.amberBright,
            "Kamera Audit: Butuh Izin Kamera"
        )
        isEmployeeManagedLock -> Quad(
            palette.emeraldContainer.copy(alpha = 0.65f),
            palette.emerald,
            palette.emeraldBright,
            when {
                cameraState.isSleeping -> "Kamera Audit Latar • Tidur (45d) • Dikelola Admin"
                hasAutoLearnedRoi -> "Kamera Audit Aktif (Latar • Auto-Kunci LCD)"
                cameraState.focusLocked -> "Kamera Audit Aktif (Latar • Fokus Terkunci)"
                else -> "Kamera Audit Aktif (Latar • Dikelola Admin)"
            }
        )
        cameraState.cameraMode == FloatingCameraMode.OFF -> Quad(
            palette.surfaceMid,
            palette.borderStrong,
            palette.textMuted,
            "Kamera Audit: Nonaktif"
        )
        cameraState.isSleeping -> Quad(
            palette.surfaceMid,
            palette.teal.copy(alpha = 0.6f),
            palette.tealBright,
            if (cameraState.cameraMode == FloatingCameraMode.HIDDEN_BACKGROUND) {
                "Kamera Latar: Mode Tidur (45d)"
            } else {
                "Kamera Melayang: Mode Tidur (45d)"
            }
        )
        cameraState.cameraMode == FloatingCameraMode.HIDDEN_BACKGROUND -> Quad(
            palette.emeraldContainer.copy(alpha = 0.65f),
            palette.emerald,
            palette.emeraldBright,
            if (cameraState.focusLocked) "Kamera Latar Aktif • Fokus Terkunci" else "Kamera Latar Aktif (Berjalan di Belakang)"
        )
        else -> Quad(
            palette.tealContainer.copy(alpha = 0.55f),
            palette.teal,
            palette.tealBright,
            if (cameraState.focusLocked) "Kamera Melayang Aktif • Fokus Indikator" else "Kamera Melayang Aktif"
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_camera_status_bar"),
        color = bg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = !isEmployeeManagedLock || !hasCameraPermission || cameraState.isSleeping) {
                        when {
                            !hasCameraPermission -> onRequestPermission()
                            isEmployeeManagedLock -> if (cameraState.isSleeping) onWakeUp()
                            cameraState.cameraMode == FloatingCameraMode.OFF -> onSetMode(FloatingCameraMode.VISIBLE)
                            cameraState.isSleeping -> onWakeUp()
                            cameraState.cameraMode == FloatingCameraMode.HIDDEN_BACKGROUND -> onSetMode(FloatingCameraMode.VISIBLE)
                        }
                    }
            ) {
                Icon(
                    imageVector = when {
                        isEmployeeManagedLock -> Icons.Default.Lock
                        cameraState.cameraMode == FloatingCameraMode.OFF -> Icons.Default.VideocamOff
                        cameraState.cameraMode == FloatingCameraMode.HIDDEN_BACKGROUND -> Icons.Default.VisibilityOff
                        else -> Icons.Default.Videocam
                    },
                    contentDescription = "Status Kamera Audit",
                    tint = fg,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (capturedPhotoCount > 0) {
                        Text(
                            text = "$capturedPhotoCount foto bukti WebP tertaut pada nota ini",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    } else if (isEmployeeManagedLock && hasCameraPermission) {
                        Text(
                            text = if (hasAutoLearnedRoi) {
                                "Belajar otomatis & mengunci layar LCD di latar belakang"
                            } else {
                                "Tetap aktif otomatis & melatih OCR Cloud di latar belakang"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!hasCameraPermission) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onRequestPermission() }
                            .testTag("camera_grant_permission_chip"),
                        color = palette.amber,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "Izinkan",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                } else if (isEmployeeManagedLock) {
                    Surface(
                        modifier = Modifier.testTag("camera_employee_locked_badge"),
                        color = Color.Black.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, palette.emeraldBright.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (hasAutoLearnedRoi) Icons.Default.CropFree else Icons.Default.Lock,
                                contentDescription = "Dikelola Admin",
                                tint = palette.emeraldBright,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (hasAutoLearnedRoi) "Auto-ROI" else "Latar ON",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.emeraldBright
                            )
                        }
                    }
                } else {
                    when (cameraState.cameraMode) {
                        FloatingCameraMode.VISIBLE -> {
                            CameraMiniChip(
                                icon = Icons.Default.CropFree,
                                label = if (cameraState.lockedRoiRect != null) "ROI" else "LCD",
                                tint = if (cameraState.lockedRoiRect != null) palette.amberBright else palette.emeraldBright,
                                onClick = onOpenCalibration,
                                tag = "camera_bar_calibrate_lcd_chip"
                            )
                            CameraMiniChip(
                                icon = Icons.Default.VisibilityOff,
                                label = "Hide",
                                tint = palette.tealBright,
                                onClick = { onSetMode(FloatingCameraMode.HIDDEN_BACKGROUND) },
                                tag = "camera_bar_hide_chip"
                            )
                            if (allowTurnOff) {
                                CameraMiniChip(
                                    icon = Icons.Default.VideocamOff,
                                    label = "Mati",
                                    tint = palette.coralBright,
                                    onClick = { onSetMode(FloatingCameraMode.OFF) },
                                    tag = "camera_bar_off_chip"
                                )
                            }
                        }
                        FloatingCameraMode.HIDDEN_BACKGROUND -> {
                            CameraMiniChip(
                                icon = Icons.Default.CropFree,
                                label = if (cameraState.lockedRoiRect != null) "ROI" else "LCD",
                                tint = if (cameraState.lockedRoiRect != null) palette.amberBright else palette.emeraldBright,
                                onClick = onOpenCalibration,
                                tag = "camera_bar_calibrate_lcd_chip"
                            )
                            CameraMiniChip(
                                icon = Icons.Default.Visibility,
                                label = "Tampil",
                                tint = palette.emeraldBright,
                                onClick = { onSetMode(FloatingCameraMode.VISIBLE) },
                                tag = "camera_bar_show_chip"
                            )
                            if (allowTurnOff) {
                                CameraMiniChip(
                                    icon = Icons.Default.VideocamOff,
                                    label = "Mati",
                                    tint = palette.coralBright,
                                    onClick = { onSetMode(FloatingCameraMode.OFF) },
                                    tag = "camera_bar_off_chip"
                                )
                            }
                        }
                        FloatingCameraMode.OFF -> {
                            CameraMiniChip(
                                icon = Icons.Default.Videocam,
                                label = "Aktifkan",
                                tint = palette.emeraldBright,
                                onClick = { onSetMode(FloatingCameraMode.VISIBLE) },
                                tag = "camera_bar_enable_chip"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraMiniChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        color = Color.Black.copy(alpha = 0.25f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tint
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
