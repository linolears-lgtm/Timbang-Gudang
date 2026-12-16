package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.GlobalOcrExemplar
import com.example.domain.NormalizedRect
import com.example.domain.OcrLearningProfile
import com.example.domain.OcrWeighConfig
import com.example.domain.OcrWeighMode
import com.example.domain.WeightDecimalPrecision
import com.example.domain.WorkspaceCameraPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.ocrWeighDataStore by preferencesDataStore(name = "ocr_weigh_prefs")

class OcrWeighPreferences(private val context: Context) {

    private object Keys {
        val MODE = stringPreferencesKey("ocr_mode")
        val MIN_THRESHOLD = doublePreferencesKey("ocr_min_threshold")
        val STABILITY_SECONDS = intPreferencesKey("ocr_stability_seconds")
        val STABILITY_TOLERANCE = doublePreferencesKey("ocr_stability_tolerance")
        val ZERO_RESET_THRESHOLD = doublePreferencesKey("ocr_zero_reset_threshold")
        val DECIMAL_PRECISION = stringPreferencesKey("ocr_decimal_precision")
        val AUTO_FILL_STABLE_OK = booleanPreferencesKey("ocr_auto_fill_stable_ok")
        val LOCKED_ROI = stringPreferencesKey("ocr_locked_roi")
        val AUTO_LEARNED_ROI = stringPreferencesKey("ocr_auto_learned_roi")
        val CAMERA_ZOOM_RATIO = floatPreferencesKey("ocr_camera_zoom_ratio")
        val LCD_CONTRAST_BOOST = booleanPreferencesKey("ocr_lcd_contrast_boost")
        val CACHED_LEARNING_PROFILE = stringPreferencesKey("ocr_cached_learning_profile")
        val CACHED_GLOBAL_PROFILE = stringPreferencesKey("ocr_cached_global_profile")
        val CACHED_GLOBAL_EXEMPLARS = stringPreferencesKey("ocr_cached_global_exemplars")
        val CACHED_CAMERA_POLICY = stringPreferencesKey("ocr_cached_camera_policy")
    }

    val configFlow: Flow<OcrWeighConfig> = context.ocrWeighDataStore.data.map { prefs ->
        OcrWeighConfig(
            mode = OcrWeighMode.fromId(prefs[Keys.MODE]),
            minThresholdWeight = (prefs[Keys.MIN_THRESHOLD] ?: 5.0).coerceIn(0.1, 10_000.0),
            stabilityDurationSeconds = (prefs[Keys.STABILITY_SECONDS] ?: 3).coerceIn(1, 30),
            stabilityTolerance = (prefs[Keys.STABILITY_TOLERANCE] ?: 0.2).coerceIn(0.0, 10.0),
            zeroResetThreshold = (prefs[Keys.ZERO_RESET_THRESHOLD] ?: 0.5).coerceIn(0.0, 50.0),
            decimalPrecision = WeightDecimalPrecision.fromId(prefs[Keys.DECIMAL_PRECISION]),
            autoFillOnStableOk = prefs[Keys.AUTO_FILL_STABLE_OK] ?: false,
            lockedRoiRect = parseRoi(prefs[Keys.LOCKED_ROI]),
            cameraZoomRatio = (prefs[Keys.CAMERA_ZOOM_RATIO] ?: 1.0f).coerceIn(1.0f, 8.0f),
            lcdContrastBoostEnabled = prefs[Keys.LCD_CONTRAST_BOOST] ?: true
        )
    }

    val cachedLearningProfileFlow: Flow<OcrLearningProfile> = context.ocrWeighDataStore.data.map { prefs ->
        OcrLearningProfile.fromLocalCacheJson(prefs[Keys.CACHED_LEARNING_PROFILE])
    }

    val cachedGlobalProfileFlow: Flow<OcrLearningProfile> = context.ocrWeighDataStore.data.map { prefs ->
        OcrLearningProfile.fromLocalCacheJson(prefs[Keys.CACHED_GLOBAL_PROFILE])
    }

    val cachedGlobalExemplarsFlow: Flow<List<GlobalOcrExemplar>> = context.ocrWeighDataStore.data.map { prefs ->
        GlobalOcrExemplar.listFromCacheJson(prefs[Keys.CACHED_GLOBAL_EXEMPLARS])
    }

    val cachedCameraPolicyFlow: Flow<WorkspaceCameraPolicy> = context.ocrWeighDataStore.data.map { prefs ->
        WorkspaceCameraPolicy.fromCacheJson(prefs[Keys.CACHED_CAMERA_POLICY])
    }

    val autoLearnedRoiFlow: Flow<NormalizedRect?> = context.ocrWeighDataStore.data.map { prefs ->
        parseRoi(prefs[Keys.AUTO_LEARNED_ROI])
    }

    suspend fun saveCachedLearningProfile(profile: OcrLearningProfile) {
        context.ocrWeighDataStore.edit { prefs ->
            prefs[Keys.CACHED_LEARNING_PROFILE] = profile.toLocalCacheJson()
        }
    }

    suspend fun saveCachedGlobalProfile(profile: OcrLearningProfile) {
        context.ocrWeighDataStore.edit { prefs ->
            prefs[Keys.CACHED_GLOBAL_PROFILE] = profile.toLocalCacheJson()
        }
    }

    suspend fun saveCachedGlobalExemplars(exemplars: List<GlobalOcrExemplar>) {
        context.ocrWeighDataStore.edit { prefs ->
            prefs[Keys.CACHED_GLOBAL_EXEMPLARS] = GlobalOcrExemplar.listToCacheJson(exemplars)
        }
    }

    suspend fun saveCachedCameraPolicy(policy: WorkspaceCameraPolicy) {
        context.ocrWeighDataStore.edit { prefs ->
            prefs[Keys.CACHED_CAMERA_POLICY] = policy.toCacheJson()
        }
    }

    suspend fun saveAutoLearnedRoi(roi: NormalizedRect?) {
        context.ocrWeighDataStore.edit { prefs ->
            if (roi != null) {
                prefs[Keys.AUTO_LEARNED_ROI] = "${roi.left},${roi.top},${roi.right},${roi.bottom}"
            } else {
                prefs.remove(Keys.AUTO_LEARNED_ROI)
            }
        }
    }

    suspend fun updateConfig(transform: (OcrWeighConfig) -> OcrWeighConfig) {
        context.ocrWeighDataStore.edit { prefs ->
            val current = OcrWeighConfig(
                mode = OcrWeighMode.fromId(prefs[Keys.MODE]),
                minThresholdWeight = (prefs[Keys.MIN_THRESHOLD] ?: 5.0).coerceIn(0.1, 10_000.0),
                stabilityDurationSeconds = (prefs[Keys.STABILITY_SECONDS] ?: 3).coerceIn(1, 30),
                stabilityTolerance = (prefs[Keys.STABILITY_TOLERANCE] ?: 0.2).coerceIn(0.0, 10.0),
                zeroResetThreshold = (prefs[Keys.ZERO_RESET_THRESHOLD] ?: 0.5).coerceIn(0.0, 50.0),
                decimalPrecision = WeightDecimalPrecision.fromId(prefs[Keys.DECIMAL_PRECISION]),
                autoFillOnStableOk = prefs[Keys.AUTO_FILL_STABLE_OK] ?: false,
                lockedRoiRect = parseRoi(prefs[Keys.LOCKED_ROI]),
                cameraZoomRatio = (prefs[Keys.CAMERA_ZOOM_RATIO] ?: 1.0f).coerceIn(1.0f, 8.0f),
                lcdContrastBoostEnabled = prefs[Keys.LCD_CONTRAST_BOOST] ?: true
            )
            val updated = transform(current)
            prefs[Keys.MODE] = updated.mode.id
            prefs[Keys.MIN_THRESHOLD] = updated.minThresholdWeight.coerceIn(0.1, 10_000.0)
            prefs[Keys.STABILITY_SECONDS] = updated.stabilityDurationSeconds.coerceIn(1, 30)
            prefs[Keys.STABILITY_TOLERANCE] = updated.stabilityTolerance.coerceIn(0.0, 10.0)
            prefs[Keys.ZERO_RESET_THRESHOLD] = updated.zeroResetThreshold.coerceIn(0.0, 50.0)
            prefs[Keys.DECIMAL_PRECISION] = updated.decimalPrecision.id
            prefs[Keys.AUTO_FILL_STABLE_OK] = updated.autoFillOnStableOk
            val roi = updated.lockedRoiRect
            if (roi != null) {
                prefs[Keys.LOCKED_ROI] = "${roi.left},${roi.top},${roi.right},${roi.bottom}"
            } else {
                prefs.remove(Keys.LOCKED_ROI)
            }
            prefs[Keys.CAMERA_ZOOM_RATIO] = updated.cameraZoomRatio.coerceIn(1.0f, 8.0f)
            prefs[Keys.LCD_CONTRAST_BOOST] = updated.lcdContrastBoostEnabled
        }
    }

    private fun parseRoi(raw: String?): NormalizedRect? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',').mapNotNull { it.toFloatOrNull() }
        if (parts.size != 4) return null
        val l = parts[0].coerceIn(0f, 0.92f)
        val t = parts[1].coerceIn(0f, 0.92f)
        val r = parts[2].coerceIn(l + 0.06f, 1f)
        val b = parts[3].coerceIn(t + 0.04f, 1f)
        return NormalizedRect(l, t, r, b)
    }
}

