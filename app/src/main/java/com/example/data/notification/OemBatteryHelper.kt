package com.example.data.notification

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

enum class OemVendor(
    val displayName: String,
    val autostartGuide: String
) {
    XIAOMI(
        displayName = "Xiaomi / Redmi / POCO",
        autostartGuide = "Aktifkan Mulai Otomatis (Autostart) & pilih 'Tidak ada pembatasan' pada Penghemat Baterai."
    ),
    VIVO(
        displayName = "vivo / iQOO",
        autostartGuide = "Izinkan Mulai Otomatis (Autostart) & penggunaan daya latar belakang tinggi di iManager."
    ),
    OPPO(
        displayName = "OPPO / Realme / OnePlus",
        autostartGuide = "Aktifkan Izinkan Mulai Otomatis (Auto-launch) & izinkan aktivitas latar belakang."
    ),
    SAMSUNG(
        displayName = "Samsung",
        autostartGuide = "Tambahkan Timbang Gudang ke daftar 'Aplikasi tidak pernah tidur' (Never sleeping apps) & pilih Baterai Tidak Dibatasi."
    ),
    GENERIC(
        displayName = "Android Standar",
        autostartGuide = "Pastikan Baterai diatur ke 'Tidak dibatasi' dan notifikasi layar kunci diaktifkan di Info Aplikasi."
    )
}

data class NotificationOptimizationStatus(
    val notificationsGranted: Boolean,
    val dndBypassGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val vendor: OemVendor,
    val rawManufacturer: String
) {
    val allCorePermissionsGranted: Boolean
        get() = notificationsGranted && dndBypassGranted && batteryOptimizationIgnored
}

/**
 * Centralized OEM anti-kill & battery/DND exemption helper.
 * Detects device manufacturer and provides safe try-catch shortcuts with guaranteed fallback
 * to ACTION_APPLICATION_DETAILS_SETTINGS.
 */
object OemBatteryHelper {

    private const val TAG = "OemBatteryHelper"

    fun detectVendor(manufacturer: String = Build.MANUFACTURER.orEmpty()): OemVendor {
        val m = manufacturer.trim().lowercase(Locale.US)
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemVendor.XIAOMI
            m.contains("vivo") || m.contains("iqoo") -> OemVendor.VIVO
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> OemVendor.OPPO
            m.contains("samsung") -> OemVendor.SAMSUNG
            else -> OemVendor.GENERIC
        }
    }

    fun isNotificationPermissionGranted(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun readStatus(context: Context): NotificationOptimizationStatus {
        val raw = Build.MANUFACTURER.orEmpty().ifBlank { "Android" }
        return NotificationOptimizationStatus(
            notificationsGranted = isNotificationPermissionGranted(context),
            dndBypassGranted = NotificationHelper.isDndBypassGranted(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context),
            vendor = detectVendor(raw),
            rawManufacturer = raw
        )
    }

    /** Opens Do Not Disturb Policy Access settings with safe fallback to App Info. */
    fun openDndPolicySettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafelyOrFallback(context, intent)
    }

    /** Requests Ignore Battery Optimizations directly, falling back to battery settings or App Info. */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context) {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(directIntent)
            return
        } catch (e: Exception) {
            Log.w(TAG, "Direct ignore battery optimizations intent failed: ${e.message}")
        }

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivitySafelyOrFallback(context, listIntent)
    }

    /** Opens OEM-specific Autostart / Background Activity settings with safe try-catch fallback. */
    fun openOemAutostartSettings(context: Context) {
        val vendor = detectVendor()
        val candidateIntents = buildOemAutostartIntents(vendor)

        for (intent in candidateIntents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                if (resolved != null) {
                    context.startActivity(intent)
                    return
                }
            } catch (e: Exception) {
                Log.w(TAG, "OEM autostart intent failed (${intent.component}): ${e.message}")
            }
        }

        // Guaranteed safe fallback to App Info screen
        openAppDetailsSettings(context)
    }

    internal fun buildOemAutostartIntents(vendor: OemVendor): List<Intent> {
        return when (vendor) {
            OemVendor.XIAOMI -> listOf(
                componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                componentIntent("com.miui.securitycenter", "com.miui.powercenter.PowerSettings")
            )
            OemVendor.VIVO -> listOf(
                componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                componentIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
            )
            OemVendor.OPPO -> listOf(
                componentIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                componentIntent("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                componentIntent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                componentIntent("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity")
            )
            OemVendor.SAMSUNG -> listOf(
                componentIntent("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                componentIntent("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                componentIntent("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
            )
            OemVendor.GENERIC -> emptyList()
        }
    }

    fun openAppDetailsSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open ACTION_APPLICATION_DETAILS_SETTINGS: ${e.message}")
        }
    }

    private fun startActivitySafelyOrFallback(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Primary settings intent failed (${intent.action}), falling back to App Info: ${e.message}")
            openAppDetailsSettings(context)
        }
    }

    private fun componentIntent(pkg: String, cls: String): Intent {
        return Intent().setComponent(ComponentName(pkg, cls))
    }
}
