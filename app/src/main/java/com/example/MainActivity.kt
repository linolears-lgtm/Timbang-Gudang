package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.widget.Toast
import com.example.data.ai.configureAppCheck
import com.example.data.auth.GoogleAuthHelper
import com.example.data.notification.NotificationHelper
import com.example.domain.UserRole
import com.example.ui.screens.AdminShellScreen
import com.example.ui.screens.AuthRoleScreen
import com.example.ui.screens.EmployeeShellScreen
import com.example.ui.theme.TimbangGudangTheme
import com.example.viewmodel.AccountDeletionState
import com.example.viewmodel.TimbangViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var pendingSharedImageUri by mutableStateOf<Uri?>(null)
    private var pendingSharedCsvUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1 (MANDATORY): Configure Firebase App Check with launch intent BEFORE UI, ViewModels, or Firebase ops
        configureAppCheck(this, intent)

        // Register all high-priority Bypass DND notification channels centrally
        NotificationHelper.ensureAllChannels(this)

        handleIncomingShareIntent(intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            TimbangGudangTheme {
                TimbangGudangAppRoot(
                    activity = this,
                    sharedImageUri = pendingSharedImageUri,
                    onConsumeSharedImageUri = { pendingSharedImageUri = null },
                    sharedCsvUri = pendingSharedCsvUri,
                    onConsumeSharedCsvUri = { pendingSharedCsvUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val mime = intent.type?.lowercase().orEmpty()
        val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri == null) return

        // 1. Preserve existing image/* flow strictly untouched
        if (mime.startsWith("image/")) {
            pendingSharedImageUri = uri
            return
        }

        // 2. Route CSV / comma-separated / .csv files to Smart Stock Book CSV import flow
        if (isCsvShare(mime, uri)) {
            pendingSharedCsvUri = uri
        }
    }

    private fun isCsvShare(mime: String, uri: Uri): Boolean {
        if (mime == "text/csv" ||
            mime == "text/comma-separated-values" ||
            mime == "application/csv" ||
            mime == "application/vnd.ms-excel"
        ) {
            return true
        }
        val fileName = resolveSharedFileName(uri).orEmpty().lowercase()
        if (fileName.endsWith(".csv")) return true
        // Some file managers share CSV with text/plain or octet-stream and query/path ending in .csv
        val path = uri.toString().lowercase()
        return path.contains(".csv")
    }

    private fun resolveSharedFileName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }
}

@Composable
private fun TimbangGudangAppRoot(
    activity: ComponentActivity,
    sharedImageUri: Uri?,
    onConsumeSharedImageUri: () -> Unit,
    sharedCsvUri: Uri?,
    onConsumeSharedCsvUri: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var accountDeletionState by remember { mutableStateOf<AccountDeletionState>(AccountDeletionState.Idle) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            if (!isDeletingAccount) {
                currentUser = auth.currentUser
            }
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose {
            Firebase.auth.removeAuthStateListener(listener)
        }
    }

    // Silent auto-sign-in attempt on startup (single GetGoogleIdOption per request)
    LaunchedEffect(Unit) {
        if (currentUser == null) {
            GoogleAuthHelper.attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
                onUnauthenticated = { },
                scope = scope
            )
        }
    }

    val user = currentUser
    if (user == null || user.uid.isBlank()) {
        AuthRoleScreen(
            signedInEmail = null,
            isBusy = false,
            onGoogleSignedIn = { currentUser = Firebase.auth.currentUser },
            onEnterAdmin = {},
            onPairEmployee = { _, _, _, _ -> },
            onSignOutClick = {}
        )
    } else {
        val uid = user.uid
        // Strictly scope ViewModel and Firestore listeners to authenticated UID
        key(uid) {
            val viewModel: TimbangViewModel = viewModel(
                key = uid,
                factory = TimbangViewModel.provideFactory(context, uid)
            )
            val session by viewModel.sessionConfig.collectAsStateWithLifecycle()
            val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
            val pendingDriveConsent by viewModel.pendingDriveConsent.collectAsStateWithLifecycle()

            val driveConsentLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                viewModel.onDriveConsentResult(activity, result.data)
            }

            LaunchedEffect(pendingDriveConsent) {
                val pi = pendingDriveConsent
                if (pi != null) {
                    driveConsentLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }
            }

            // Deliver shared external invoice image into Admin Quick-Forward sheet
            LaunchedEffect(sharedImageUri, session.role) {
                val uri = sharedImageUri
                if (uri != null) {
                    when (session.role) {
                        UserRole.ADMIN -> {
                            onConsumeSharedImageUri()
                            viewModel.onSharedInvoiceUriReceived(uri, fromExternalShare = true)
                        }
                        UserRole.EMPLOYEE -> {
                            onConsumeSharedImageUri()
                            viewModel.postStatus("Fitur meneruskan gambar nota hanya tersedia di mode Admin.")
                        }
                        UserRole.NONE -> Unit // Keep waiting until Admin enters Admin mode
                    }
                }
            }

            // Deliver shared external Book Keeper CSV into Admin Smart Stock Book import dialog
            LaunchedEffect(sharedCsvUri, session.role) {
                val uri = sharedCsvUri
                if (uri != null) {
                    when (session.role) {
                        UserRole.ADMIN -> {
                            onConsumeSharedCsvUri()
                            viewModel.onCsvUriReceived(uri, fromExternalShare = true)
                        }
                        UserRole.EMPLOYEE -> {
                            onConsumeSharedCsvUri()
                            viewModel.postStatus("Fitur impor CSV Buku Stok hanya tersedia di mode Admin.")
                        }
                        UserRole.NONE -> Unit // Keep waiting until Admin enters Admin mode
                    }
                }
            }

            val performSignOut: () -> Unit = {
                GoogleAuthHelper.signOut(
                    credentialManager = credentialManager,
                    scope = scope,
                    onBeforeFirebaseSignOut = { viewModel.clearSessionBeforeSignOut() },
                    onSignOutComplete = { currentUser = null }
                )
            }

            val performDeleteAccount: () -> Unit = {
                if (!isDeletingAccount) {
                    scope.launch {
                        isDeletingAccount = true
                        try {
                            // 1. Re-authenticate with Google proactively before touching cloud data
                            accountDeletionState = AccountDeletionState.InProgress("Memverifikasi ulang akun Google...")
                            val reauthResult = GoogleAuthHelper.reauthenticateWithGoogle(
                                context = context,
                                credentialManager = credentialManager
                            )
                            if (reauthResult.isFailure) {
                                accountDeletionState = AccountDeletionState.Error(
                                    reauthResult.exceptionOrNull()?.localizedMessage
                                        ?: "Verifikasi ulang akun Google gagal."
                                )
                                return@launch
                            }

                            // 2. Stop live listeners & delete all Cloud Firestore workspace data while auth is active
                            accountDeletionState = AccountDeletionState.InProgress("Menghapus seluruh data ruang kerja dari cloud...")
                            viewModel.stopLiveServicesBeforeAccountDeletion()
                            val cloudDeleteResult = viewModel.deleteAllAdminCloudData()
                            if (cloudDeleteResult.isFailure) {
                                viewModel.resumeAfterAbortedAccountDeletion()
                                accountDeletionState = AccountDeletionState.Error(
                                    "Gagal menghapus data di cloud: ${cloudDeleteResult.exceptionOrNull()?.localizedMessage ?: "Periksa koneksi internet lalu coba lagi."}"
                                )
                                return@launch
                            }

                            // 3. Permanently remove Firebase Authentication account (with fallback re-auth on recent-login error)
                            accountDeletionState = AccountDeletionState.InProgress("Menghapus akun autentikasi permanen...")
                            val authDeleteResult = GoogleAuthHelper.deleteCurrentAuthAccount(
                                context = context,
                                credentialManager = credentialManager
                            )
                            if (authDeleteResult.isFailure) {
                                accountDeletionState = AccountDeletionState.Error(
                                    authDeleteResult.exceptionOrNull()?.localizedMessage
                                        ?: "Gagal menghapus akun autentikasi. Silakan coba lagi."
                                )
                                return@launch
                            }

                            // 4. Wipe local Room DB, DataStore preferences, cache & sign out locally inside NonCancellable
                            withContext(NonCancellable) {
                                accountDeletionState = AccountDeletionState.InProgress("Membersihkan cache & sesi lokal...")
                                viewModel.wipeAllLocalDataAfterAccountDeletion()
                                GoogleAuthHelper.clearCredentialsAndSignOut(credentialManager)
                                accountDeletionState = AccountDeletionState.Idle
                                isDeletingAccount = false
                                currentUser = null
                                Toast.makeText(
                                    context,
                                    "Akun berhasil dihapus",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            accountDeletionState = AccountDeletionState.Error(
                                "Terjadi kesalahan saat menghapus akun: ${e.localizedMessage ?: "Silakan coba lagi."}"
                            )
                        } finally {
                            if (isDeletingAccount) {
                                isDeletingAccount = false
                            }
                        }
                    }
                }
            }

            when (session.role) {
                UserRole.ADMIN -> {
                    AdminShellScreen(
                        viewModel = viewModel,
                        onSignOut = performSignOut,
                        accountDeletionState = accountDeletionState,
                        onConfirmDeleteAccount = performDeleteAccount,
                        onDismissDeleteAccountError = {
                            if (accountDeletionState !is AccountDeletionState.InProgress) {
                                accountDeletionState = AccountDeletionState.Idle
                            }
                        },
                        onReturnToSourceAppInBackground = { toastMessage ->
                            Toast.makeText(
                                context,
                                toastMessage,
                                Toast.LENGTH_SHORT
                            ).show()
                            activity.moveTaskToBack(true)
                        }
                    )
                }
                UserRole.EMPLOYEE -> {
                    if (session.pairedAdminUid.isNotBlank()) {
                        EmployeeShellScreen(
                            viewModel = viewModel,
                            onSignOut = performSignOut
                        )
                    } else {
                        AuthRoleScreen(
                            signedInEmail = user.email ?: user.displayName ?: "Akun Google",
                            isBusy = isBusy,
                            onGoogleSignedIn = {},
                            onEnterAdmin = { viewModel.enterAdminMode() },
                            onPairEmployee = { email, pin, label, onErr ->
                                viewModel.pairAsEmployee(email, pin, label, onErr)
                            },
                            onSignOutClick = performSignOut
                        )
                    }
                }
                UserRole.NONE -> {
                    AuthRoleScreen(
                        signedInEmail = user.email ?: user.displayName ?: "Akun Google",
                        isBusy = isBusy,
                        onGoogleSignedIn = {},
                        onEnterAdmin = { viewModel.enterAdminMode() },
                        onPairEmployee = { email, pin, label, onErr ->
                            viewModel.pairAsEmployee(email, pin, label, onErr)
                        },
                        onSignOutClick = performSignOut
                    )
                }
            }
        }
    }
}
