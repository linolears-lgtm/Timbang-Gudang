package com.example.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoNotDisturbOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsSuggest
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.notification.NotificationHelper
import com.example.data.notification.NotificationOptimizationStatus
import com.example.data.notification.OemBatteryHelper
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography

/**
 * Remembers and automatically refreshes device notification/DND/battery optimization status
 * whenever the Activity resumes from Android system settings.
 */
@Composable
fun rememberNotificationOptimizationStatus(): Pair<NotificationOptimizationStatus, () -> Unit> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var status by remember { mutableStateOf(OemBatteryHelper.readStatus(context)) }

    val refresh = remember(context) {
        {
            NotificationHelper.ensureAllChannels(context)
            status = OemBatteryHelper.readStatus(context)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                status = OemBatteryHelper.readStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    return status to refresh
}

/**
 * Responsive Material 3 card exposing live status and 1-tap settings shortcuts for:
 * (a) Bypass DND policy access,
 * (b) Ignore Battery Optimizations,
 * (c) OEM-specific Autostart / background settings (Xiaomi/Redmi/POCO, vivo/iQOO, OPPO/Realme, Samsung)
 *     with safe fallback to App Info.
 */
@Composable
fun NotificationOptimizationCard(
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val context = LocalContext.current
    val (status, refreshStatus) = rememberNotificationOptimizationStatus()

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        refreshStatus()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("notification_optimization_card"),
        color = palette.surfaceLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (status.allCorePermissionsGranted) palette.emerald else palette.amber
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            val isWide = maxWidth >= 520.dp

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header with live summary badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = "Optimasi Notifikasi",
                            tint = if (status.allCorePermissionsGranted) palette.emeraldBright else palette.amberBright
                        )
                        Text(
                            text = stringResource(R.string.notif_opt_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        color = if (status.allCorePermissionsGranted) palette.emeraldContainer else palette.amberContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (status.allCorePermissionsGranted) "OPTIMAL" else "PERLU ATUR",
                            style = NumericTypography.badgeValue,
                            color = if (status.allCorePermissionsGranted) palette.emeraldBright else palette.amberBright,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.notif_opt_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Detected OEM Manufacturer banner
                Surface(
                    color = palette.surfaceMid,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Merek Perangkat",
                            tint = palette.tealBright,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Perangkat terdeteksi: ${status.vendor.displayName} (${status.rawManufacturer})",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.tealBright
                        )
                    }
                }

                // Android 13+ POST_NOTIFICATIONS row if missing
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !status.notificationsGranted) {
                    OptimizationActionRow(
                        icon = Icons.Default.NotificationsActive,
                        title = "Izin Notifikasi Android",
                        subtitle = "Wajib aktif agar panggilan darurat & order nota muncul di layar.",
                        isGranted = false,
                        actionLabel = "Izinkan",
                        accent = palette.coralBright,
                        isWide = isWide,
                        testTag = "opt_request_post_notifications_button",
                        onClick = {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    )
                }

                // (a) Bypass DND
                OptimizationActionRow(
                    icon = Icons.Default.DoNotDisturbOff,
                    title = "Izin Bypass Jangan Ganggu (DND)",
                    subtitle = "Agar alarm panggilan gudang tetap berbunyi meski HP sedang mode DND / senyap.",
                    isGranted = status.dndBypassGranted,
                    actionLabel = if (status.dndBypassGranted) "Atur Ulang" else "Aktifkan DND",
                    accent = if (status.dndBypassGranted) palette.emeraldBright else palette.amberBright,
                    isWide = isWide,
                    testTag = "opt_dnd_bypass_button",
                    onClick = { OemBatteryHelper.openDndPolicySettings(context) }
                )

                // (b) Ignore Battery Optimizations
                OptimizationActionRow(
                    icon = Icons.Default.BatteryChargingFull,
                    title = "Bebas Optimasi Baterai (Anti-Doze)",
                    subtitle = "Mencegah sistem Android membekukan notifikasi FCM saat layar terkunci lama.",
                    isGranted = status.batteryOptimizationIgnored,
                    actionLabel = if (status.batteryOptimizationIgnored) "Aktif" else "Bebaskan",
                    accent = if (status.batteryOptimizationIgnored) palette.emeraldBright else palette.amberBright,
                    isWide = isWide,
                    testTag = "opt_battery_ignore_button",
                    onClick = { OemBatteryHelper.requestIgnoreBatteryOptimizations(context) }
                )

                // (c) OEM-Specific Autostart / Background Protection
                OptimizationActionRow(
                    icon = Icons.Default.SettingsSuggest,
                    title = "Autostart & Anti-Kill (${status.vendor.displayName})",
                    subtitle = status.vendor.autostartGuide,
                    isGranted = null,
                    actionLabel = "Buka Autostart",
                    accent = palette.tealBright,
                    isWide = isWide,
                    testTag = "opt_oem_autostart_button",
                    onClick = { OemBatteryHelper.openOemAutostartSettings(context) }
                )
            }
        }
    }
}

@Composable
private fun OptimizationActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean?,
    actionLabel: String,
    accent: Color,
    isWide: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        color = palette.surfaceMid,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            when (isGranted) {
                true -> palette.emerald.copy(alpha = 0.55f)
                false -> palette.amber.copy(alpha = 0.7f)
                null -> palette.border
            }
        )
    ) {
        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(22.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    StatusTitleRow(title = title, isGranted = isGranted)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OptimizationActionButton(
                    isGranted = isGranted,
                    actionLabel = actionLabel,
                    accent = accent,
                    testTag = testTag,
                    onClick = onClick
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(22.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        StatusTitleRow(title = title, isGranted = isGranted)
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OptimizationActionButton(
                    isGranted = isGranted,
                    actionLabel = actionLabel,
                    accent = accent,
                    testTag = testTag,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onClick
                )
            }
        }
    }
}

@Composable
private fun StatusTitleRow(title: String, isGranted: Boolean?) {
    val palette = LocalIndustrialPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f, fill = false)
        )
        when (isGranted) {
            true -> Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Aktif",
                tint = palette.emeraldBright,
                modifier = Modifier.size(16.dp)
            )
            false -> Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = "Belum Aktif",
                tint = palette.amberBright,
                modifier = Modifier.size(16.dp)
            )
            null -> Unit
        }
    }
}

@Composable
private fun OptimizationActionButton(
    isGranted: Boolean?,
    actionLabel: String,
    accent: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    if (isGranted == false) {
        Button(
            onClick = onClick,
            modifier = modifier
                .heightIn(min = 48.dp)
                .testTag(testTag),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.amber,
                contentColor = MaterialTheme.colorScheme.onSecondary
            )
        ) {
            Text(actionLabel, fontWeight = FontWeight.Bold)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier
                .heightIn(min = 48.dp)
                .testTag(testTag),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.75f))
        ) {
            Text(actionLabel, color = accent, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Responsive dialog wrapper for Employee workspace so Karyawan can open and configure
 * Bypass DND, Battery Optimization, and OEM Autostart in 1 tap from the TopAppBar.
 */
@Composable
fun NotificationOptimizationDialog(
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth(),
                color = MaterialTheme.colorScheme.background,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, palette.borderStrong)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Pengaturan Notifikasi Perangkat",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_notif_opt_dialog_button")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Tutup")
                        }
                    }

                    NotificationOptimizationCard()

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("done_notif_opt_dialog_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
                    ) {
                        Text("Selesai", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
