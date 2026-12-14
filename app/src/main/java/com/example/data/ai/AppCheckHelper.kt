package com.example.data.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.util.UUID

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Configures Firebase App Check before Compose UI, ViewModels, or Firebase AI calls.
 * - Debug and sideloaded optimized builds (USE_APP_CHECK_DEBUG == true):
 *   Synchronously persists FIREBASE_APPCHECK_DEBUG_TOKEN from launch intent (for AI Studio
 *   emulator/CI) or generates and persists a stable UUID secret on sideloaded devices via
 *   commit(), then installs DebugAppCheckProviderFactory.
 * - Play Store release builds (USE_APP_CHECK_DEBUG == false):
 *   Installs RecaptchaAppCheckProviderFactory using recaptcha_site_key.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        if (BuildConfig.DEBUG || BuildConfig.USE_APP_CHECK_DEBUG) {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val intentDebugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
            val activeToken = when {
                !intentDebugToken.isNullOrEmpty() -> {
                    // CRITICAL: MUST use commit() instead of apply() so the secret is written
                    // synchronously before DebugAppCheckProviderFactory reads it.
                    prefs.edit()
                        .putString(DEBUG_SECRET_KEY, intentDebugToken)
                        .commit()
                    Log.d(TAG, "App Check debug secret configured from launch Intent.")
                    intentDebugToken
                }
                else -> {
                    val existing = prefs.getString(DEBUG_SECRET_KEY, null)?.trim()
                    if (!existing.isNullOrEmpty()) {
                        existing
                    } else {
                        val generated = UUID.randomUUID().toString()
                        prefs.edit()
                            .putString(DEBUG_SECRET_KEY, generated)
                            .commit()
                        generated
                    }
                }
            }

            Log.i(TAG, "Firebase App Check Debug Token (register in Firebase Console): $activeToken")

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
            val siteKey = when {
                resId != 0 -> runCatching { context.getString(resId) }.getOrDefault("")
                else -> runCatching { context.getString(R.string.recaptcha_site_key) }.getOrDefault("")
            }.trim()

            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                Log.e(TAG, "recaptcha_site_key string resource is missing or blank.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

/**
 * Returns the local Firebase App Check debug token UUID for debug & sideloaded optimized builds,
 * or null in Play Store release builds.
 */
fun getCurrentAppCheckDebugToken(context: Context): String? {
    if (!BuildConfig.DEBUG && !BuildConfig.USE_APP_CHECK_DEBUG) return null
    return try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read App Check debug token", e)
        null
    }
}

/**
 * Forces a fresh App Check token exchange with Firebase to verify whether this device's debug
 * token has already been registered in the Firebase Console.
 */
fun verifyAppCheckToken(onResult: (success: Boolean, message: String) -> Unit) {
    try {
        FirebaseAppCheck.getInstance()
            .getAppCheckToken(true)
            .addOnSuccessListener { token ->
                if (token.token.isNotBlank()) {
                    onResult(true, "Token App Check aktif dan diterima Firebase.")
                } else {
                    onResult(false, "Token kosong. Pastikan debug token sudah didaftarkan di Firebase Console.")
                }
            }
            .addOnFailureListener { err ->
                onResult(
                    false,
                    err.localizedMessage
                        ?: "Token ditolak Firebase. Daftarkan debug token ini di Firebase Console -> App Check."
                )
            }
    } catch (e: Exception) {
        onResult(false, e.localizedMessage ?: "Gagal menguji token App Check.")
    }
}
