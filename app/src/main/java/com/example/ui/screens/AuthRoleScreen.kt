package com.example.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Scale
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.auth.GoogleAuthHelper
import com.example.domain.UserRole
import com.example.ui.components.bringIntoViewOnFocus
import com.example.ui.theme.LocalIndustrialPalette

@Composable
fun AuthRoleScreen(
    signedInEmail: String?,
    isBusy: Boolean,
    onGoogleSignedIn: () -> Unit,
    onEnterAdmin: () -> Unit,
    onPairEmployee: (adminEmail: String, pin: String, deviceLabel: String, onError: (String) -> Unit) -> Unit,
    onSignOutClick: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    var selectedRole by remember { mutableStateOf(UserRole.NONE) }
    var isGoogleLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var adminEmailInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var deviceLabelInput by remember {
        mutableStateOf("${Build.MANUFACTURER} ${Build.MODEL}".trim().take(32))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        palette.surfaceLow,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Industrial Brand Hero Header
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, palette.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        color = palette.emeraldContainer,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.5.dp, palette.emerald),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Scale,
                                contentDescription = "Logo Timbang Gudang",
                                tint = palette.emeraldBright,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TIMBANG GUDANG",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Pencatatan Timbangan Hasil Bumi • Tanpa Harga & Tanpa Database Nasabah",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Step 1: Google Sign-In Gate (Mandatory for both Admin & Karyawan)
            if (signedInEmail.isNullOrBlank()) {
                Surface(
                    color = palette.surfaceLow,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, palette.borderStrong)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Autentikasi Akun Google",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Masuk terlebih dahulu menggunakan akun Google di perangkat ini. Setelah masuk, Anda dapat memilih peran Admin atau menghubungkan perangkat sebagai Karyawan.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = {
                                errorMsg = null
                                isGoogleLoading = true
                                GoogleAuthHelper.onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    onAuthSuccess = {
                                        isGoogleLoading = false
                                        onGoogleSignedIn()
                                    },
                                    onAuthError = { msg ->
                                        isGoogleLoading = false
                                        errorMsg = msg
                                    },
                                    scope = scope,
                                    onAuthCancelled = {
                                        isGoogleLoading = false
                                    }
                                )
                            },
                            enabled = !isGoogleLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("google_sign_in_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.emerald,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            if (isGoogleLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = "Masuk Google")
                                Spacer(Modifier.width(10.dp))
                                Text("Masuk dengan Google", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                // Signed in banner
                Surface(
                    color = palette.emeraldContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.emerald)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AKUN GOOGLE AKTIF",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.emeraldBright
                            )
                            Text(
                                text = signedInEmail,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        OutlinedButton(
                            onClick = onSignOutClick,
                            border = BorderStroke(1.dp, palette.borderStrong)
                        ) {
                            Text("Ganti Akun", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Text(
                    text = "PILIH PERAN PERANGKAT INI",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Role Option 1: ADMIN
                RoleSelectionCard(
                    title = "Masuk sebagai ADMIN",
                    description = "Kelola antrean timbangan real-time, potongan kg, master jenis barang (termasuk batas karung), riwayat besar, backup Google Drive/Sheets & panggil layar LAN.",
                    icon = Icons.Default.AdminPanelSettings,
                    accent = palette.emerald,
                    container = palette.emeraldContainer,
                    isSelected = selectedRole == UserRole.ADMIN,
                    testTag = "role_admin_card",
                    onClick = {
                        errorMsg = null
                        selectedRole = UserRole.ADMIN
                    }
                )

                AnimatedVisibility(visible = selectedRole == UserRole.ADMIN) {
                    Button(
                        onClick = onEnterAdmin,
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("confirm_admin_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        if (isBusy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else Text("Buka Ruang Kerja Admin", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }

                // Role Option 2: KARYAWAN
                RoleSelectionCard(
                    title = "Masuk sebagai KARYAWAN",
                    description = "Terhubung ke ruang kerja Admin memakai Email Admin & PIN Tim. Perangkat terkunci penuh di mode Karyawan (Nota 30, Nota 300 & Antrean Pending saja).",
                    icon = Icons.Default.Badge,
                    accent = palette.teal,
                    container = palette.tealContainer,
                    isSelected = selectedRole == UserRole.EMPLOYEE,
                    testTag = "role_employee_card",
                    onClick = {
                        errorMsg = null
                        selectedRole = UserRole.EMPLOYEE
                    }
                )

                AnimatedVisibility(visible = selectedRole == UserRole.EMPLOYEE) {
                    Surface(
                        color = palette.surfaceLow,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, palette.teal)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Hubungkan ke Ruang Kerja Admin",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.tealBright
                            )
                            OutlinedTextField(
                                value = adminEmailInput,
                                onValueChange = { adminEmailInput = it },
                                label = { Text("Email Google Admin") },
                                placeholder = { Text("admin@gmail.com") },
                                leadingIcon = { Icon(Icons.Default.Email, contentDescription = "Email Admin") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bringIntoViewOnFocus(72.dp)
                                    .testTag("employee_admin_email_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.teal,
                                    unfocusedBorderColor = palette.border
                                )
                            )
                            OutlinedTextField(
                                value = pinInput,
                                onValueChange = { pinInput = it.take(24) },
                                label = { Text("PIN / Keypass Tim (dari Admin)") },
                                placeholder = { Text("Masukkan PIN Tim") },
                                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = "PIN Tim") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bringIntoViewOnFocus(72.dp)
                                    .testTag("employee_pin_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.teal,
                                    unfocusedBorderColor = palette.border
                                )
                            )
                            OutlinedTextField(
                                value = deviceLabelInput,
                                onValueChange = { deviceLabelInput = it.take(60) },
                                label = { Text("Nama / Label Perangkat (Opsional)") },
                                placeholder = { Text("Contoh: HP Timbang Depan") },
                                leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = "Label Perangkat") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bringIntoViewOnFocus(84.dp)
                                    .testTag("employee_device_label_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.teal,
                                    unfocusedBorderColor = palette.border
                                )
                            )
                            Button(
                                onClick = {
                                    errorMsg = null
                                    onPairEmployee(adminEmailInput, pinInput, deviceLabelInput) { err ->
                                        errorMsg = err
                                    }
                                },
                                enabled = !isBusy && adminEmailInput.isNotBlank() && pinInput.length >= 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("confirm_employee_pair_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.teal,
                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                )
                            ) {
                                if (isBusy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                else Text("Verifikasi & Kunci Mode Karyawan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !errorMsg.isNullOrBlank()) {
                Surface(
                    color = palette.coralContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.coral)
                ) {
                    Text(
                        text = errorMsg.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.coralBright,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RoleSelectionCard(
    title: String,
    description: String,
    icon: ImageVector,
    accent: Color,
    container: Color,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 84.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        color = if (isSelected) container.copy(alpha = 0.6f) else palette.surfaceLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) accent else palette.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = container,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(28.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
