package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.LocalIndustrialPalette
import com.example.viewmodel.AccountDeletionState

/**
 * Destructive Danger Zone card placed at the bottom of Admin Settings / Data screen.
 * Triggers a permanent Account Deletion confirmation dialog requiring typing "HAPUS"
 * and Google Sign-In re-authentication before erasing all cloud & local data.
 */
@Composable
fun DeleteAccountDangerCard(
    adminEmail: String,
    accountDeletionState: AccountDeletionState,
    onConfirmDeleteAccount: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    var showConfirmDialog by rememberSaveable { mutableStateOf(false) }

    val isDeleting = accountDeletionState is AccountDeletionState.InProgress
    val shouldShowDialog = showConfirmDialog ||
        isDeleting ||
        accountDeletionState is AccountDeletionState.Error

    Surface(
        color = palette.coral.copy(alpha = 0.08f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, palette.coral.copy(alpha = 0.75f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = "Zona Berbahaya",
                    tint = palette.coralBright,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Zona Berbahaya • Hapus Akun",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.coralBright
                )
            }

            Text(
                text = "Menghapus akun akan menghapus permanen seluruh data ruang kerja Anda (nota pending, riwayat nota disetujui, Buku Stok, perangkat karyawan terhubung, serta profil lokal) dan menutup akun autentikasi Anda. Tindakan ini tidak dapat dibatalkan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = {
                    onDismissError()
                    showConfirmDialog = true
                },
                enabled = !isDeleting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.coral,
                    contentColor = Color.White,
                    disabledContainerColor = palette.coral.copy(alpha = 0.45f),
                    disabledContentColor = Color.White.copy(alpha = 0.7f)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("admin_delete_account_button")
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Menghapus Akun...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(
                        imageVector = Icons.Default.DeleteForever,
                        contentDescription = "Hapus Akun",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Hapus Akun", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (shouldShowDialog) {
        DeleteAccountConfirmDialog(
            adminEmail = adminEmail,
            state = accountDeletionState,
            onDismiss = {
                if (!isDeleting) {
                    showConfirmDialog = false
                    onDismissError()
                }
            },
            onConfirmDelete = onConfirmDeleteAccount
        )
    }
}

@Composable
private fun DeleteAccountConfirmDialog(
    adminEmail: String,
    state: AccountDeletionState,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    var confirmInput by rememberSaveable { mutableStateOf("") }
    val isInProgress = state is AccountDeletionState.InProgress
    val isConfirmMatched = confirmInput.trim().equals("HAPUS", ignoreCase = true)

    AlertDialog(
        onDismissRequest = {
            if (!isInProgress) onDismiss()
        },
        properties = DialogProperties(
            dismissOnBackPress = !isInProgress,
            dismissOnClickOutside = !isInProgress
        ),
        containerColor = palette.surfaceLow,
        icon = {
            Icon(
                imageVector = Icons.Default.DeleteForever,
                contentDescription = "Peringatan Hapus Akun",
                tint = palette.coralBright,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = "Hapus Akun Permanen?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.coralBright
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Tindakan ini bersifat PERMANEN dan tidak dapat dipulihkan. Seluruh data berikut akan dihapus sepenuhnya:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Surface(
                    color = palette.surfaceMid,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "• Ruang kerja gudang, PIN tim & kode pairing karyawan",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• Seluruh antrean nota pending & riwayat nota disetujui",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• Seluruh data Buku Stok, katalog komoditas & alert",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "• Daftar perangkat karyawan, cache lokal & akun login",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (adminEmail.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = palette.amberBright,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Verifikasi ulang Google diperlukan untuk: $adminEmail",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.amberBright
                        )
                    }
                }

                HorizontalDivider(color = palette.border)

                if (state is AccountDeletionState.InProgress) {
                    Surface(
                        color = palette.coral.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.coral)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 3.dp,
                                color = palette.coralBright
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = state.stepMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Mohon jangan tutup aplikasi hingga proses selesai.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    if (state is AccountDeletionState.Error) {
                        Surface(
                            color = palette.coral.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.coral)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = "Kesalahan",
                                    tint = palette.coralBright,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.coralBright
                                )
                            }
                        }
                    }

                    Text(
                        text = "Ketik kata HAPUS di bawah ini untuk mengonfirmasi:",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    OutlinedTextField(
                        value = confirmInput,
                        onValueChange = { confirmInput = it.take(12) },
                        label = { Text("Ketik HAPUS") },
                        placeholder = { Text("HAPUS") },
                        singleLine = true,
                        isError = confirmInput.isNotBlank() && !isConfirmMatched,
                        trailingIcon = {
                            if (isConfirmMatched) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Cocok",
                                    tint = palette.emeraldBright
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = if (isConfirmMatched) palette.emerald else palette.coral,
                            unfocusedBorderColor = if (isConfirmMatched) palette.emerald else palette.border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_account_confirm_input")
                    )

                    if (isConfirmMatched) {
                        Text(
                            text = "Konfirmasi cocok. Menekan tombol di bawah akan membuka jendela verifikasi ulang Google.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emeraldBright
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                enabled = !isInProgress && isConfirmMatched,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.coral,
                    contentColor = Color.White,
                    disabledContainerColor = palette.coral.copy(alpha = 0.35f),
                    disabledContentColor = Color.White.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_delete_account_button")
            ) {
                Text(
                    text = if (isInProgress) "Memproses..." else "Hapus Permanen",
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isInProgress,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cancel_delete_account_button")
            ) {
                Text("Batal")
            }
        }
    )
}
