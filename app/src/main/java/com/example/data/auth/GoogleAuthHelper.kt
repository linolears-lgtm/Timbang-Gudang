package com.example.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

object GoogleAuthHelper {

    private tailrec fun Context?.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    /** Silent startup auto sign-in using GetGoogleIdOption only (1 option per request). */
    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager,
        onAuthSuccess: () -> Unit,
        onUnauthenticated: () -> Unit,
        scope: CoroutineScope
    ) {
        if (Firebase.auth.currentUser != null) {
            onAuthSuccess()
            return
        }
        val activity = context.findActivity() ?: run {
            onUnauthenticated()
            return
        }
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            onUnauthenticated()
            return
        }
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onUnauthenticated()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onUnauthenticated()
            }
        }
    }

    /** Interactive sign-in using GetSignInWithGoogleOption exclusively (API 36 safe). */
    fun onGoogleSignInClicked(
        context: Context,
        credentialManager: CredentialManager,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        scope: CoroutineScope,
        onAuthCancelled: () -> Unit = {}
    ) {
        val activity = context.findActivity()
        if (activity == null) {
            onAuthError("Konteks Activity tidak tersedia untuk login Google.")
            return
        }
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            onAuthError("Konfigurasi Google Sign-In tidak ditemukan (default_web_client_id).")
            return
        }
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onAuthError("Tipe kredensial Google tidak dikenali (${cred.type}).")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                onAuthCancelled()
                val detail = e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                onAuthError(
                    buildString {
                        append("Login Google dibatalkan atau jendela pemilih akun tertutup.")
                        if (detail != null) append(" Detail: $detail.")
                        append(" Jika jendela langsung menutup sendiri, pastikan akun Google aktif di HP dan sidik jari SHA-1 APK sesuai dengan Firebase Console.")
                    }
                )
            } catch (e: NoCredentialException) {
                Log.w("Auth", "No Google credentials available: ${e.message}", e)
                onAuthError("Tidak ada akun Google yang tersedia di perangkat ini. Tambahkan akun Google di Pengaturan HP lalu coba lagi.")
            } catch (e: GetCredentialProviderConfigurationException) {
                Log.e("Auth", "Credential provider configuration error", e)
                onAuthError("Layanan Google Play Services perlu diperbarui atau belum aktif untuk login Google.")
            } catch (e: GetCredentialException) {
                Log.e("Auth", "Credential Manager error: ${e.type}", e)
                onAuthError(
                    "Gagal autentikasi Google (${e.type}): ${e.errorMessage ?: e.localizedMessage ?: "Periksa koneksi internet & konfigurasi SHA-1."}"
                )
            } catch (e: CancellationException) {
                // Rethrow so LeftCompositionCancellationException on AuthScreen unmount never logs as failure
                throw e
            } catch (e: Exception) {
                Log.e("Auth", "Google Sign-In failed", e)
                onAuthError(
                    "Gagal masuk ke Firebase dengan akun Google: ${e.localizedMessage ?: "Periksa koneksi internet dan coba lagi."}"
                )
            }
        }
    }

    /**
     * Re-authenticates the currently signed-in Firebase user via Jetpack Credential Manager
     * (single GetSignInWithGoogleOption request, Activity context safely unwrapped).
     * Ensures Firebase Auth has a fresh login timestamp before permanent account deletion.
     */
    suspend fun reauthenticateWithGoogle(
        context: Context,
        credentialManager: CredentialManager
    ): Result<Unit> {
        val currentUser = Firebase.auth.currentUser
            ?: return Result.failure(IllegalStateException("Sesi login tidak ditemukan. Silakan masuk kembali."))
        val activity = context.findActivity()
            ?: return Result.failure(IllegalStateException("Konteks Activity tidak tersedia untuk verifikasi ulang Google."))
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            return Result.failure(IllegalStateException("Konfigurasi Google Sign-In tidak ditemukan."))
        }

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred !is CustomCredential || cred.type != TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return Result.failure(IllegalStateException("Tipe kredensial Google tidak dikenali (${cred.type})."))
            }
            val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
            val currentEmail = currentUser.email?.trim().orEmpty()
            val selectedEmail = googleCred.id.trim()
            if (currentEmail.isNotBlank() &&
                selectedEmail.isNotBlank() &&
                !currentEmail.equals(selectedEmail, ignoreCase = true)
            ) {
                return Result.failure(
                    IllegalArgumentException(
                        "Akun Google yang dipilih ($selectedEmail) tidak cocok dengan akun yang sedang login ($currentEmail). Pilih akun yang sama untuk melanjutkan."
                    )
                )
            }
            val firebaseCredential = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            currentUser.reauthenticate(firebaseCredential).await()
            Result.success(Unit)
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google re-authentication cancelled or dismissed: ${e.message}", e)
            Result.failure(
                IllegalStateException("Verifikasi ulang Google dibatalkan. Penghapusan akun dihentikan.")
            )
        } catch (e: NoCredentialException) {
            Log.w("Auth", "No Google credentials available for re-auth: ${e.message}", e)
            Result.failure(
                IllegalStateException("Tidak ada akun Google yang tersedia di perangkat ini untuk verifikasi ulang.")
            )
        } catch (e: GetCredentialProviderConfigurationException) {
            Log.e("Auth", "Credential provider configuration error during re-auth", e)
            Result.failure(
                IllegalStateException("Layanan Google Play Services perlu diperbarui atau belum aktif.")
            )
        } catch (e: GetCredentialException) {
            Log.e("Auth", "Credential Manager error during re-auth: ${e.type}", e)
            Result.failure(
                IllegalStateException(
                    "Gagal verifikasi ulang Google (${e.type}): ${e.errorMessage ?: e.localizedMessage ?: "Periksa koneksi internet."}"
                )
            )
        } catch (e: FirebaseAuthUserCollisionException) {
            Log.w("Auth", "Re-auth account mismatch", e)
            Result.failure(
                IllegalStateException("Akun Google yang dipilih berbeda dengan akun yang sedang aktif.")
            )
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            Log.w("Auth", "Re-auth invalid credentials", e)
            Result.failure(
                IllegalStateException("Kredensial verifikasi ulang tidak valid atau sudah kedaluwarsa. Coba lagi.")
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google re-authentication failed", e)
            Result.failure(
                IllegalStateException(
                    "Gagal verifikasi ulang akun Google: ${e.localizedMessage ?: "Periksa koneksi internet dan coba lagi."}"
                )
            )
        }
    }

    /**
     * Permanently deletes the current Firebase Auth account, with a defense-in-depth fallback
     * re-authentication retry if FirebaseAuthRecentLoginRequiredException is ever thrown.
     */
    suspend fun deleteCurrentAuthAccount(
        context: Context,
        credentialManager: CredentialManager
    ): Result<Unit> {
        val currentUser = Firebase.auth.currentUser
            ?: return Result.failure(IllegalStateException("Akun pengguna tidak ditemukan."))
        return try {
            currentUser.delete().await()
            Result.success(Unit)
        } catch (e: FirebaseAuthRecentLoginRequiredException) {
            Log.w("Auth", "Recent login required during delete(); triggering fallback re-auth", e)
            val reauth = reauthenticateWithGoogle(context, credentialManager)
            if (reauth.isFailure) return reauth
            try {
                Firebase.auth.currentUser?.delete()?.await()
                    ?: return Result.failure(IllegalStateException("Akun pengguna tidak ditemukan setelah verifikasi ulang."))
                Result.success(Unit)
            } catch (retryErr: CancellationException) {
                throw retryErr
            } catch (retryErr: Exception) {
                Log.e("Auth", "Auth account delete failed after re-auth", retryErr)
                Result.failure(
                    IllegalStateException(
                        "Gagal menghapus akun autentikasi setelah verifikasi ulang: ${retryErr.localizedMessage ?: "Coba lagi."}"
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Auth account delete failed", e)
            Result.failure(
                IllegalStateException(
                    "Gagal menghapus akun autentikasi: ${e.localizedMessage ?: "Periksa koneksi internet dan coba lagi."}"
                )
            )
        }
    }

    /** Clears Credential Manager state and signs out of Firebase inside NonCancellable. */
    suspend fun clearCredentialsAndSignOut(credentialManager: CredentialManager) {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
            }
        }
    }

    /** Safe sign-out wrapped in NonCancellable to avoid PERMISSION_DENIED races. */
    fun signOut(
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onBeforeFirebaseSignOut: suspend () -> Unit = {},
        onSignOutComplete: () -> Unit = {}
    ) {
        scope.launch {
            withContext(NonCancellable) {
                try {
                    onBeforeFirebaseSignOut()
                } catch (_: Exception) {
                }
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w("Auth", "Failed to clear credential state: ${e.message}")
                } finally {
                    Firebase.auth.signOut()
                    onSignOutComplete()
                }
            }
        }
    }
}
