package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.AutoWeighConfig
import com.example.domain.MacAddressUtils
import com.example.domain.SavedScale
import com.example.domain.ScaleDivisorMode
import com.example.domain.WeightDecimalPrecision
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

private val Context.scaleDataStore: DataStore<Preferences> by preferencesDataStore(name = "timbang_gudang_scales")

data class StoredScalesSnapshot(
    val scales: List<SavedScale> = emptyList(),
    val activeScaleId: String? = null,
    val autoFillEnabled: Boolean = true,
    val decimalPrecision: WeightDecimalPrecision = WeightDecimalPrecision.ONE_DECIMAL_DOWN,
    val autoWeighConfig: AutoWeighConfig = AutoWeighConfig()
)

class SavedScalePreferences(private val context: Context) {

    private object Keys {
        val SAVED_SCALES_JSON = stringPreferencesKey("saved_scales_json")
        val ACTIVE_SCALE_ID = stringPreferencesKey("active_scale_id")
        val AUTO_FILL_ENABLED = booleanPreferencesKey("auto_fill_enabled")
        val DECIMAL_PRECISION = stringPreferencesKey("decimal_precision")

        // Hands-Free Auto-Weighing settings
        val AUTO_WEIGH_ENABLED = booleanPreferencesKey("auto_weigh_enabled")
        val AUTO_WEIGH_MIN_THRESHOLD = doublePreferencesKey("auto_weigh_min_threshold")
        val AUTO_WEIGH_STABILITY_SEC = intPreferencesKey("auto_weigh_stability_sec")
        val AUTO_WEIGH_TOLERANCE = doublePreferencesKey("auto_weigh_tolerance")
        val AUTO_WEIGH_ZERO_RESET = doublePreferencesKey("auto_weigh_zero_reset")
    }

    val snapshotFlow: Flow<StoredScalesSnapshot> = context.scaleDataStore.data.map { prefs ->
        val scales = decodeScalesJson(prefs[Keys.SAVED_SCALES_JSON].orEmpty())
        val savedActiveId = prefs[Keys.ACTIVE_SCALE_ID]
        val validActiveId = savedActiveId?.takeIf { id -> scales.any { it.id == id } }
            ?: scales.firstOrNull()?.id
        StoredScalesSnapshot(
            scales = scales,
            activeScaleId = validActiveId,
            autoFillEnabled = prefs[Keys.AUTO_FILL_ENABLED] ?: true,
            decimalPrecision = WeightDecimalPrecision.fromId(prefs[Keys.DECIMAL_PRECISION]),
            autoWeighConfig = AutoWeighConfig(
                autoWeighEnabled = prefs[Keys.AUTO_WEIGH_ENABLED] ?: false,
                minThresholdWeight = (prefs[Keys.AUTO_WEIGH_MIN_THRESHOLD] ?: 100.0).coerceIn(0.1, 9999.0),
                stabilityDurationSeconds = (prefs[Keys.AUTO_WEIGH_STABILITY_SEC] ?: 5).coerceIn(2, 10),
                stabilityTolerance = (prefs[Keys.AUTO_WEIGH_TOLERANCE] ?: 0.05).coerceIn(0.0, 5.0),
                zeroResetThreshold = (prefs[Keys.AUTO_WEIGH_ZERO_RESET] ?: 0.2).coerceIn(0.0, 50.0)
            )
        )
    }

    suspend fun upsertScale(
        label: String,
        macAddress: String,
        divisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO,
        reverseDigits: Boolean = false,
        serviceUuid: String? = null,
        notifyCharacteristicUuid: String? = null,
        editingId: String? = null,
        setAsActive: Boolean = true
    ): SavedScale {
        val cleanMac = MacAddressUtils.formatMacInput(macAddress)
        val cleanLabel = label.trim().ifBlank { "Timbangan BLE" }.take(40)
        var savedScale = SavedScale(
            id = editingId?.takeIf { it.isNotBlank() }
                ?: "scale_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            label = cleanLabel,
            macAddress = cleanMac,
            divisorMode = divisorMode,
            reverseDigits = reverseDigits,
            serviceUuid = serviceUuid?.takeIf { it.isNotBlank() },
            notifyCharacteristicUuid = notifyCharacteristicUuid?.takeIf { it.isNotBlank() }
        )

        context.scaleDataStore.edit { prefs ->
            val current = decodeScalesJson(prefs[Keys.SAVED_SCALES_JSON].orEmpty()).toMutableList()
            val byIdIdx = editingId?.let { id -> current.indexOfFirst { it.id == id } } ?: -1
            val byMacIdx = current.indexOfFirst {
                it.macAddress.equals(cleanMac, ignoreCase = true) && it.id != savedScale.id
            }

            if (byIdIdx >= 0) {
                val existing = current[byIdIdx]
                savedScale = savedScale.copy(
                    serviceUuid = savedScale.serviceUuid ?: existing.serviceUuid,
                    notifyCharacteristicUuid = savedScale.notifyCharacteristicUuid ?: existing.notifyCharacteristicUuid
                )
                current[byIdIdx] = savedScale
                if (byMacIdx >= 0) {
                    current.removeAt(byMacIdx)
                }
            } else if (byMacIdx >= 0) {
                val existing = current[byMacIdx]
                savedScale = existing.copy(
                    label = cleanLabel,
                    macAddress = cleanMac,
                    divisorMode = divisorMode,
                    reverseDigits = reverseDigits,
                    serviceUuid = savedScale.serviceUuid ?: existing.serviceUuid,
                    notifyCharacteristicUuid = savedScale.notifyCharacteristicUuid ?: existing.notifyCharacteristicUuid
                )
                current[byMacIdx] = savedScale
            } else {
                current.add(savedScale)
            }

            prefs[Keys.SAVED_SCALES_JSON] = encodeScalesJson(current)
            if (setAsActive || prefs[Keys.ACTIVE_SCALE_ID].isNullOrBlank()) {
                prefs[Keys.ACTIVE_SCALE_ID] = savedScale.id
            }
        }
        return savedScale
    }

    suspend fun persistDetectedProtocol(
        scaleId: String,
        serviceUuid: String,
        notifyCharacteristicUuid: String
    ) {
        context.scaleDataStore.edit { prefs ->
            val current = decodeScalesJson(prefs[Keys.SAVED_SCALES_JSON].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.id == scaleId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(
                    serviceUuid = serviceUuid,
                    notifyCharacteristicUuid = notifyCharacteristicUuid
                )
                prefs[Keys.SAVED_SCALES_JSON] = encodeScalesJson(current)
            }
        }
    }

    suspend fun updateScaleCalibration(
        scaleId: String,
        divisorMode: ScaleDivisorMode,
        reverseDigits: Boolean
    ) {
        context.scaleDataStore.edit { prefs ->
            val current = decodeScalesJson(prefs[Keys.SAVED_SCALES_JSON].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.id == scaleId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(
                    divisorMode = divisorMode,
                    reverseDigits = reverseDigits
                )
                prefs[Keys.SAVED_SCALES_JSON] = encodeScalesJson(current)
            }
        }
    }

    suspend fun deleteScale(scaleId: String) {
        deleteScaleByIdOrMac(scaleId = scaleId, macAddress = null)
    }

    suspend fun deleteScaleByIdOrMac(scaleId: String?, macAddress: String?) {
        val normalizedMac = macAddress?.takeIf { it.isNotBlank() }?.let { MacAddressUtils.formatMacInput(it) }
        context.scaleDataStore.edit { prefs ->
            val before = decodeScalesJson(prefs[Keys.SAVED_SCALES_JSON].orEmpty())
            val remaining = before.filterNot { scale ->
                (scaleId != null && scale.id == scaleId) ||
                    (normalizedMac != null && scale.macAddress.equals(normalizedMac, ignoreCase = true))
            }
            prefs[Keys.SAVED_SCALES_JSON] = encodeScalesJson(remaining)
            val currentActiveId = prefs[Keys.ACTIVE_SCALE_ID]
            val activeStillExists = currentActiveId != null && remaining.any { it.id == currentActiveId }
            if (!activeStillExists) {
                val nextId = remaining.firstOrNull()?.id
                if (nextId != null) prefs[Keys.ACTIVE_SCALE_ID] = nextId
                else prefs.remove(Keys.ACTIVE_SCALE_ID)
            }
        }
    }

    suspend fun setActiveScale(scaleId: String) {
        context.scaleDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_SCALE_ID] = scaleId
        }
    }

    suspend fun setAutoFillEnabled(enabled: Boolean) {
        context.scaleDataStore.edit { prefs ->
            prefs[Keys.AUTO_FILL_ENABLED] = enabled
        }
    }

    suspend fun setDecimalPrecision(precision: WeightDecimalPrecision) {
        context.scaleDataStore.edit { prefs ->
            prefs[Keys.DECIMAL_PRECISION] = precision.id
        }
    }

    suspend fun updateAutoWeighConfig(transform: (AutoWeighConfig) -> AutoWeighConfig) {
        context.scaleDataStore.edit { prefs ->
            val current = AutoWeighConfig(
                autoWeighEnabled = prefs[Keys.AUTO_WEIGH_ENABLED] ?: false,
                minThresholdWeight = (prefs[Keys.AUTO_WEIGH_MIN_THRESHOLD] ?: 100.0).coerceIn(0.1, 9999.0),
                stabilityDurationSeconds = (prefs[Keys.AUTO_WEIGH_STABILITY_SEC] ?: 5).coerceIn(2, 10),
                stabilityTolerance = (prefs[Keys.AUTO_WEIGH_TOLERANCE] ?: 0.05).coerceIn(0.0, 5.0),
                zeroResetThreshold = (prefs[Keys.AUTO_WEIGH_ZERO_RESET] ?: 0.2).coerceIn(0.0, 50.0)
            )
            val updated = transform(current)
            prefs[Keys.AUTO_WEIGH_ENABLED] = updated.autoWeighEnabled
            prefs[Keys.AUTO_WEIGH_MIN_THRESHOLD] = updated.minThresholdWeight.coerceIn(0.1, 9999.0)
            prefs[Keys.AUTO_WEIGH_STABILITY_SEC] = updated.stabilityDurationSeconds.coerceIn(2, 10)
            prefs[Keys.AUTO_WEIGH_TOLERANCE] = updated.stabilityTolerance.coerceIn(0.0, 5.0)
            prefs[Keys.AUTO_WEIGH_ZERO_RESET] = updated.zeroResetThreshold.coerceIn(0.0, 50.0)
        }
    }

    suspend fun clearAll() {
        context.scaleDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private fun decodeScalesJson(raw: String): List<SavedScale> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val mac = MacAddressUtils.formatMacInput(obj.optString("macAddress"))
                    if (id.isBlank() || !MacAddressUtils.isValidMac(mac)) continue
                    val label = obj.optString("label").trim().ifBlank { "Timbangan ${i + 1}" }
                    val legacyDivisor = obj.optDouble("divisor", 100.0)
                    val divisorMode = ScaleDivisorMode.fromId(
                        id = obj.optString("divisorMode").takeIf { it.isNotBlank() },
                        legacyDivisor = legacyDivisor
                    )
                    val reverseDigits = obj.optBoolean("reverseDigits", false)
                    val serviceUuid = obj.optString("serviceUuid").takeIf { it.isNotBlank() }
                    val charUuid = obj.optString("notifyCharacteristicUuid").takeIf { it.isNotBlank() }
                    add(
                        SavedScale(
                            id = id,
                            label = label,
                            macAddress = mac.uppercase(Locale.US),
                            divisorMode = divisorMode,
                            reverseDigits = reverseDigits,
                            serviceUuid = serviceUuid,
                            notifyCharacteristicUuid = charUuid
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeScalesJson(scales: List<SavedScale>): String {
        val arr = JSONArray()
        scales.forEach { scale ->
            arr.put(
                JSONObject().apply {
                    put("id", scale.id)
                    put("label", scale.label)
                    put("macAddress", scale.macAddress)
                    put("divisor", scale.divisor)
                    put("divisorMode", scale.divisorMode.id)
                    put("reverseDigits", scale.reverseDigits)
                    if (!scale.serviceUuid.isNullOrBlank()) {
                        put("serviceUuid", scale.serviceUuid)
                    }
                    if (!scale.notifyCharacteristicUuid.isNullOrBlank()) {
                        put("notifyCharacteristicUuid", scale.notifyCharacteristicUuid)
                    }
                }
            )
        }
        return arr.toString()
    }
}
