package com.example.data.remote

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.example.R
import com.example.domain.AppUpdateConfig
import com.example.domain.ApprovedTicket
import com.example.domain.AuditCaptureSource
import com.example.domain.AuditPhotoRecord
import com.example.domain.Commodity
import com.example.domain.DefaultCommodities
import com.example.domain.GlobalOcrExemplar
import com.example.domain.LanAlert
import com.example.domain.NotaMode
import com.example.domain.OcrLearningProfile
import com.example.domain.OrderChecklistItem
import com.example.domain.PairedDevice
import com.example.domain.PendingTicket
import com.example.domain.PlayTestingTrack
import com.example.domain.SecurityCrypto
import com.example.domain.StockCategory
import com.example.domain.StockCategoryOverrides
import com.example.domain.StockItem
import com.example.domain.StockMeta
import com.example.domain.StockStatus
import com.example.domain.WeighingCalculator
import com.example.domain.WorkspaceCameraPolicy
import com.example.domain.WorkspaceInfo
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.UUID

class FirestoreRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUid(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Pengguna harus masuk dengan akun Google terlebih dahulu.")
    }

    // ==================== ADMIN WORKSPACE & PIN ====================

    suspend fun ensureAdminWorkspace(workspaceNameDefault: String = "Gudang Utama"): Result<WorkspaceInfo> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Belum login"))
        val email = auth.currentUser?.email?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("Email Google tidak ditemukan"))
        val path = "workspaces/$uid"
        return try {
            val docRef = db.collection("workspaces").document(uid)
            val snap = docRef.get().await()
            if (snap.exists()) {
                Result.success(parseWorkspace(snap))
            } else {
                val defaultPin = "123456"
                val salt = SecurityCrypto.generateHex(12)
                val pinHash = SecurityCrypto.hashPinWithSalt(defaultPin, salt)
                val pairingKey = SecurityCrypto.computePairingKey(email, defaultPin)
                val lanSecret = SecurityCrypto.generateHex(24)

                val wsPayload = mapOf(
                    "adminUid" to uid,
                    "adminEmail" to email,
                    "workspaceName" to workspaceNameDefault.take(80),
                    "pinHash" to pinHash,
                    "pinSalt" to salt,
                    "pairingKey" to pairingKey,
                    "lanSecret" to lanSecret,
                    "pinVersion" to 1,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                val pairingPayload = mapOf(
                    "adminUid" to uid,
                    "workspaceName" to workspaceNameDefault.take(80),
                    "lanSecret" to lanSecret,
                    "pinVersion" to 1,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                val catalogPayload = mapOf(
                    "adminUid" to uid,
                    "commodities" to DefaultCommodities.list.map { commodityToMap(it) },
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                val batch = db.batch()
                batch.set(docRef, wsPayload)
                batch.set(db.collection("pairingCodes").document(pairingKey), pairingPayload)
                batch.set(docRef.collection("config").document("catalog"), catalogPayload)
                batch.commit().await()

                Result.success(
                    WorkspaceInfo(
                        adminUid = uid,
                        adminEmail = email,
                        workspaceName = workspaceNameDefault.take(80),
                        pinHash = pinHash,
                        pinSalt = salt,
                        pairingKey = pairingKey,
                        lanSecret = lanSecret,
                        pinVersion = 1
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeAdminWorkspace(adminUid: String): Flow<WorkspaceInfo?> = flow {
        require(adminUid.isNotBlank())
        val path = "workspaces/$adminUid"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .snapshots()
                .map { snap -> if (snap.exists()) parseWorkspace(snap) else null }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == adminUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateAdminPinAndName(
        currentWorkspace: WorkspaceInfo,
        newPin: String,
        newWorkspaceName: String
    ): Result<WorkspaceInfo> {
        val trimmedPin = newPin.trim()
        val trimmedName = newWorkspaceName.trim().ifEmpty { currentWorkspace.workspaceName }.take(80)
        if (trimmedPin.length < 4 || trimmedPin.length > 24) {
            return Result.failure(IllegalArgumentException("PIN/Keypass harus 4 sampai 24 karakter."))
        }
        val path = "workspaces/${currentWorkspace.adminUid}"
        return try {
            val uid = requireUid()
            require(uid == currentWorkspace.adminUid) { "Hanya Admin pemilik ruang kerja yang dapat mengubah PIN." }

            val newSalt = SecurityCrypto.generateHex(12)
            val newPinHash = SecurityCrypto.hashPinWithSalt(trimmedPin, newSalt)
            val newPairingKey = SecurityCrypto.computePairingKey(currentWorkspace.adminEmail, trimmedPin)
            val newLanSecret = currentWorkspace.lanSecret.ifBlank { SecurityCrypto.generateHex(24) }
            val newVersion = currentWorkspace.pinVersion + 1

            val wsRef = db.collection("workspaces").document(uid)
            val newPairingRef = db.collection("pairingCodes").document(newPairingKey)
            val oldPairingRef = currentWorkspace.pairingKey.takeIf { it.isNotBlank() && it != newPairingKey }
                ?.let { db.collection("pairingCodes").document(it) }

            val batch = db.batch()
            batch.update(
                wsRef,
                mapOf(
                    "workspaceName" to trimmedName,
                    "pinHash" to newPinHash,
                    "pinSalt" to newSalt,
                    "pairingKey" to newPairingKey,
                    "lanSecret" to newLanSecret,
                    "pinVersion" to newVersion,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (oldPairingRef != null) {
                batch.delete(oldPairingRef)
            }
            if (currentWorkspace.pairingKey == newPairingKey) {
                batch.update(
                    newPairingRef,
                    mapOf(
                        "workspaceName" to trimmedName,
                        "lanSecret" to newLanSecret,
                        "pinVersion" to newVersion,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    newPairingRef,
                    mapOf(
                        "adminUid" to uid,
                        "workspaceName" to trimmedName,
                        "lanSecret" to newLanSecret,
                        "pinVersion" to newVersion,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()

            Result.success(
                currentWorkspace.copy(
                    workspaceName = trimmedName,
                    pinHash = newPinHash,
                    pinSalt = newSalt,
                    pairingKey = newPairingKey,
                    lanSecret = newLanSecret,
                    pinVersion = newVersion
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * Permanently deletes ALL Cloud Firestore documents owned by an Admin account while their
     * auth session is still active so strict firestore.rules ownership checks pass:
     * 1. /pairingCodes/{pairingKey} (only if owned by this adminUid)
     * 2. All documents across the 6 listable workspace subcollections in <=450-op batches
     * 3. All 4 explicit /workspaces/{uid}/config/{id} documents
     * 4. The root /workspaces/{uid} document
     */
    suspend fun deleteAllAdminWorkspaceData(adminUid: String): Result<Unit> {
        var currentPath = "workspaces/$adminUid"
        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin pemilik ruang kerja yang dapat menghapus data akun ini." }

            val wsRef = db.collection("workspaces").document(uid)
            val wsSnap = wsRef.get().await()

            // 1. Delete pairing lookup document if present and owned by this Admin
            val pairingKey = wsSnap.getString("pairingKey")?.trim().orEmpty()
            if (pairingKey.isNotBlank()) {
                currentPath = "pairingCodes/$pairingKey"
                val pairingRef = db.collection("pairingCodes").document(pairingKey)
                val pairingSnap = pairingRef.get().await()
                if (pairingSnap.exists() && pairingSnap.getString("adminUid") == uid) {
                    pairingRef.delete().await()
                }
            }

            // 2. Delete all listable subcollections in safe batches (max 450 ops per Firestore batch)
            val listableSubcollections = listOf(
                "stockPrivate",
                "stockPublic",
                "devices",
                "pendingTickets",
                "approvedTickets",
                "alerts"
            )
            for (subName in listableSubcollections) {
                currentPath = "workspaces/$uid/$subName"
                val docs = wsRef.collection(subName).get().await().documents
                docs.chunked(450).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { doc -> batch.delete(doc.reference) }
                    batch.commit().await()
                }
            }

            // 3. Delete explicit config docs (config disallows list) + root workspace doc
            currentPath = "workspaces/$uid/config"
            val finalBatch = db.batch()
            listOf("catalog", "stockMeta", "stockOverrides", "appUpdate").forEach { configId ->
                finalBatch.delete(wsRef.collection("config").document(configId))
            }
            currentPath = "workspaces/$uid"
            finalBatch.delete(wsRef)
            finalBatch.commit().await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, currentPath)
            Result.failure(e)
        }
    }

    // ==================== EMPLOYEE PAIRING & DEVICES ====================

    data class PairingResult(
        val adminUid: String,
        val adminEmail: String,
        val workspaceName: String,
        val deviceLabel: String,
        val lanSecret: String,
        val pairingKey: String
    )

    suspend fun pairEmployeeDevice(
        adminEmailInput: String,
        pinInput: String,
        deviceLabelInput: String
    ): Result<PairingResult> {
        val emailLower = adminEmailInput.trim().lowercase(Locale.US)
        val pin = pinInput.trim()
        if (emailLower.isBlank() || !emailLower.contains("@")) {
            return Result.failure(IllegalArgumentException("Email Admin tidak valid."))
        }
        if (pin.length < 4) {
            return Result.failure(IllegalArgumentException("PIN/Keypass minimal 4 karakter."))
        }
        val pairingKey = SecurityCrypto.computePairingKey(emailLower, pin)
        val lookupPath = "pairingCodes/$pairingKey"
        return try {
            val empUid = requireUid()
            val empEmail = auth.currentUser?.email?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
                ?: "karyawan@device.local"
            val label = deviceLabelInput.trim().ifBlank {
                "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(40).ifBlank { "HP Karyawan" }
            }.take(60)

            val pairingDoc = db.collection("pairingCodes").document(pairingKey).get().await()
            if (!pairingDoc.exists()) {
                return Result.failure(IllegalArgumentException("Email Admin atau PIN/Keypass salah."))
            }

            val adminUid = pairingDoc.getString("adminUid").orEmpty()
            val workspaceName = pairingDoc.getString("workspaceName") ?: "Timbang Gudang"
            val lanSecret = pairingDoc.getString("lanSecret").orEmpty()
            val pinVersion = (pairingDoc.get("pinVersion") as? Number)?.toInt() ?: 1
            if (adminUid.isBlank()) {
                return Result.failure(IllegalStateException("Data ruang kerja Admin tidak lengkap."))
            }

            val deviceRef = db.collection("workspaces").document(adminUid)
                .collection("devices").document(empUid)
            val existingDevice = try {
                deviceRef.get().await()
            } catch (_: Exception) {
                null
            }

            if (existingDevice != null && existingDevice.exists()) {
                deviceRef.update(
                    mapOf(
                        "deviceLabel" to label,
                        "pairingKey" to pairingKey,
                        "pinVersion" to pinVersion,
                        "status" to "active",
                        "appVersionCode" to BuildConfig.VERSION_CODE,
                        "appVersionName" to BuildConfig.VERSION_NAME.take(40),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                deviceRef.set(
                    mapOf(
                        "adminUid" to adminUid,
                        "employeeUid" to empUid,
                        "employeeEmail" to empEmail.take(150),
                        "deviceLabel" to label,
                        "pairingKey" to pairingKey,
                        "status" to "active",
                        "pinVersion" to pinVersion,
                        "appVersionCode" to BuildConfig.VERSION_CODE,
                        "appVersionName" to BuildConfig.VERSION_NAME.take(40),
                        "pairedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(
                PairingResult(
                    adminUid = adminUid,
                    adminEmail = emailLower,
                    workspaceName = workspaceName,
                    deviceLabel = label,
                    lanSecret = lanSecret,
                    pairingKey = pairingKey
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, lookupPath)
            Result.failure(e)
        }
    }

    fun observePairedDevices(adminUid: String): Flow<List<PairedDevice>> = flow {
        val path = "workspaces/$adminUid/devices"
        emitAll(
            db.collection("workspaces").document(adminUid).collection("devices")
                .snapshots()
                .map { snap -> snap.documents.map { parseDevice(it) }.sortedByDescending { it.pairedAtMillis } }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == adminUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMyDeviceStatus(adminUid: String, employeeUid: String): Flow<PairedDevice?> = flow {
        val path = "workspaces/$adminUid/devices/$employeeUid"
        emitAll(
            db.collection("workspaces").document(adminUid).collection("devices").document(employeeUid)
                .snapshots()
                .map { snap -> if (snap.exists()) parseDevice(snap) else null }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == employeeUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateEmployeeLanEndpoint(adminUid: String, ip: String, port: Int): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Belum login"))
        val path = "workspaces/$adminUid/devices/$uid"
        return try {
            db.collection("workspaces").document(adminUid).collection("devices").document(uid)
                .update(
                    mapOf(
                        "lastSeenIp" to ip.take(45),
                        "lastSeenPort" to port.coerceIn(0, 65535),
                        "appVersionCode" to BuildConfig.VERSION_CODE,
                        "appVersionName" to BuildConfig.VERSION_NAME.take(40),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun reportEmployeeAppVersion(
        adminUid: String,
        versionCode: Int = BuildConfig.VERSION_CODE,
        versionName: String = BuildConfig.VERSION_NAME
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Belum login"))
        val path = "workspaces/$adminUid/devices/$uid"
        return try {
            db.collection("workspaces").document(adminUid).collection("devices").document(uid)
                .update(
                    mapOf(
                        "appVersionCode" to versionCode.coerceAtLeast(0),
                        "appVersionName" to versionName.trim().ifBlank { "1.0" }.take(40),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeEmployeeDevice(adminUid: String, employeeUid: String): Result<Unit> {
        val path = "workspaces/$adminUid/devices/$employeeUid"
        return try {
            requireUid()
            db.collection("workspaces").document(adminUid).collection("devices").document(employeeUid)
                .update(
                    mapOf(
                        "status" to "revoked",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteEmployeeDevice(adminUid: String, employeeUid: String): Result<Unit> {
        val path = "workspaces/$adminUid/devices/$employeeUid"
        return try {
            requireUid()
            db.collection("workspaces").document(adminUid).collection("devices").document(employeeUid)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // ==================== MASTER COMMODITY CATALOG ====================

    fun observeCommodityCatalog(adminUid: String): Flow<List<Commodity>> = flow {
        val path = "workspaces/$adminUid/config/catalog"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("config").document("catalog")
                .snapshots()
                .map { snap -> parseCatalog(snap) }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveCommodityCatalog(adminUid: String, commodities: List<Commodity>): Result<Unit> {
        val path = "workspaces/$adminUid/config/catalog"
        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin yang dapat mengubah jenis barang." }
            val bounded = commodities.take(100).mapIndexed { index, c ->
                commodityToMap(c.copy(sortOrder = index))
            }
            val docRef = db.collection("workspaces").document(adminUid)
                .collection("config").document("catalog")
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "commodities" to bounded,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "adminUid" to adminUid,
                        "commodities" to bounded,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ==================== SMART STOCK BOOK (ZERO-TRUST SPLIT) ====================

    fun observeStockMeta(adminUid: String): Flow<StockMeta> = flow {
        val path = "workspaces/$adminUid/config/stockMeta"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("config").document("stockMeta")
                .snapshots()
                .map { snap -> parseStockMeta(snap) }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(StockMeta(allowedCategories = emptySet(), totalItems = 0, lastStockUpdatedAtMillis = null, hasCloudMeta = false))
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeAdminStockItems(adminUid: String): Flow<List<StockItem>> = flow {
        val path = "workspaces/$adminUid/stockPrivate"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("stockPrivate")
                .snapshots()
                .map { snap ->
                    snap.documents
                        .flatMap { parseStockBucket(it, includePrivateCost = true) }
                        .sortedBy { it.name.lowercase(Locale.US) }
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == adminUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeEmployeeStockBucket(adminUid: String, category: StockCategory): Flow<List<StockItem>> = flow {
        val path = "workspaces/$adminUid/stockPublic/${category.id}"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("stockPublic").document(category.id)
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) emptyList()
                    else parseStockBucket(snap, includePrivateCost = false)
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    // Gracefully clear if Admin just revoked this category before listener teardown
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(emptyList())
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun replaceAllStockItems(
        adminUid: String,
        items: List<StockItem>,
        allowedCategories: Set<StockCategory>
    ): Result<Unit> {
        val path = "workspaces/$adminUid/stockPrivate"
        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin yang dapat mengimpor Buku Stok." }

            val wsRef = db.collection("workspaces").document(uid)
            val metaRef = wsRef.collection("config").document("stockMeta")
            val grouped = items.groupBy { it.category }

            val batch = db.batch()
            batch.set(
                metaRef,
                mapOf(
                    "adminUid" to uid,
                    "allowedCategories" to allowedCategories.map { it.id },
                    "totalItems" to items.size,
                    "lastStockUpdatedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            for (cat in StockCategory.entries) {
                val catItems = grouped[cat].orEmpty().take(2000)
                val privateRef = wsRef.collection("stockPrivate").document(cat.id)
                val publicRef = wsRef.collection("stockPublic").document(cat.id)

                batch.set(
                    privateRef,
                    mapOf(
                        "adminUid" to uid,
                        "categoryId" to cat.id,
                        "items" to catItems.map { stockItemToMap(it, includePrivateCost = true) },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    publicRef,
                    mapOf(
                        "adminUid" to uid,
                        "categoryId" to cat.id,
                        "items" to catItems.map { stockItemToMap(it, includePrivateCost = false) },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveStockBucketsAndTimestamp(
        adminUid: String,
        affectedCategories: Set<StockCategory>,
        allItems: List<StockItem>,
        allowedCategories: Set<StockCategory>
    ): Result<Unit> {
        val path = "workspaces/$adminUid/stockPrivate"
        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin yang dapat mengubah Buku Stok." }

            val wsRef = db.collection("workspaces").document(uid)
            val metaRef = wsRef.collection("config").document("stockMeta")
            val grouped = allItems.groupBy { it.category }

            val batch = db.batch()
            batch.set(
                metaRef,
                mapOf(
                    "adminUid" to uid,
                    "allowedCategories" to allowedCategories.map { it.id },
                    "totalItems" to allItems.size,
                    "lastStockUpdatedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            for (cat in affectedCategories) {
                val catItems = grouped[cat].orEmpty().take(2000)
                val privateRef = wsRef.collection("stockPrivate").document(cat.id)
                val publicRef = wsRef.collection("stockPublic").document(cat.id)

                batch.set(
                    privateRef,
                    mapOf(
                        "adminUid" to uid,
                        "categoryId" to cat.id,
                        "items" to catItems.map { stockItemToMap(it, includePrivateCost = true) },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(
                    publicRef,
                    mapOf(
                        "adminUid" to uid,
                        "categoryId" to cat.id,
                        "items" to catItems.map { stockItemToMap(it, includePrivateCost = false) },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateStockCategoryPermissions(
        adminUid: String,
        allowedCategories: Set<StockCategory>,
        currentTotalItems: Int
    ): Result<Unit> {
        val path = "workspaces/$adminUid/config/stockMeta"
        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin yang dapat mengatur izin kategori Karyawan." }

            val metaRef = db.collection("workspaces").document(uid)
                .collection("config").document("stockMeta")
            val existing = metaRef.get().await()
            if (existing.exists()) {
                metaRef.update(
                    mapOf(
                        "allowedCategories" to allowedCategories.map { it.id },
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                metaRef.set(
                    mapOf(
                        "adminUid" to uid,
                        "allowedCategories" to allowedCategories.map { it.id },
                        "totalItems" to currentTotalItems.coerceAtLeast(0),
                        "lastStockUpdatedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ==================== PERSISTENT MANUAL STOCK CATEGORY OVERRIDES ====================

    fun observeStockCategoryOverrides(adminUid: String): Flow<StockCategoryOverrides> = flow {
        val path = "workspaces/$adminUid/config/stockOverrides"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("config").document("stockOverrides")
                .snapshots()
                .map { snap -> parseStockOverrides(snap) }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == adminUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveStockCategoryOverrides(
        adminUid: String,
        overrides: StockCategoryOverrides
    ): Result<Unit> {
        val path = "workspaces/$adminUid/config/stockOverrides"
        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin yang dapat menyimpan pengingat kategori." }

            val byItem = overrides.byItemKey.entries
                .take(5000)
                .associate { it.key to it.value.id }
            val byName = overrides.byName.entries
                .take(5000)
                .associate { it.key to it.value.id }

            val docRef = db.collection("workspaces").document(uid)
                .collection("config").document("stockOverrides")
            docRef.set(
                mapOf(
                    "adminUid" to uid,
                    "overridesByItemKey" to byItem,
                    "overridesByName" to byName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ==================== APP UPDATE PUSH & PLAY STORE TESTING TRACK ====================

    fun observeAppUpdateConfig(adminUid: String): Flow<AppUpdateConfig> = flow {
        val path = "workspaces/$adminUid/config/appUpdate"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("config").document("appUpdate")
                .snapshots()
                .map { snap -> parseAppUpdateConfig(snap) }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(AppUpdateConfig())
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun pushAppUpdateConfig(
        adminUid: String,
        targetVersionCode: Int,
        targetVersionName: String,
        testingTrack: PlayTestingTrack,
        playStoreUrl: String,
        releaseNotes: String
    ): Result<AppUpdateConfig> {
        val cleanUrl = playStoreUrl.trim()
        if (!cleanUrl.startsWith("https://") || cleanUrl.length < 12) {
            return Result.failure(IllegalArgumentException("Link Play Store harus diawali https://"))
        }
        val cleanVerName = targetVersionName.trim().ifBlank { BuildConfig.VERSION_NAME }.take(40)
        val cleanNotes = releaseNotes.trim().take(500)
        val pushId = "upd_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val path = "workspaces/$adminUid/config/appUpdate"

        return try {
            val uid = requireUid()
            require(uid == adminUid) { "Hanya Admin yang dapat mendorong pembaruan aplikasi." }

            val payload = mutableMapOf<String, Any>(
                "adminUid" to uid,
                "targetVersionCode" to targetVersionCode.coerceAtLeast(1),
                "targetVersionName" to cleanVerName,
                "testingTrack" to testingTrack.id,
                "playStoreUrl" to cleanUrl.take(500),
                "pushId" to pushId,
                "pushedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (cleanNotes.isNotBlank()) {
                payload["releaseNotes"] = cleanNotes
            }

            db.collection("workspaces").document(uid)
                .collection("config").document("appUpdate")
                .set(payload)
                .await()

            Result.success(
                AppUpdateConfig(
                    adminUid = uid,
                    targetVersionCode = targetVersionCode.coerceAtLeast(1),
                    targetVersionName = cleanVerName,
                    testingTrack = testingTrack,
                    playStoreUrl = cleanUrl.take(500),
                    releaseNotes = cleanNotes,
                    pushId = pushId,
                    pushedAtMillis = System.currentTimeMillis(),
                    hasConfig = true
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ==================== PENDING WEIGHING TICKETS ====================

    fun observeAllPendingTickets(adminUid: String): Flow<List<PendingTicket>> = flow {
        val path = "workspaces/$adminUid/pendingTickets"
        emitAll(
            db.collection("workspaces").document(adminUid).collection("pendingTickets")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { parsePendingTicket(it) }
                        .sortedByDescending { it.updatedAtMillis }
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == adminUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeEmployeePendingTickets(adminUid: String, employeeUid: String): Flow<List<PendingTicket>> = flow {
        val path = "workspaces/$adminUid/pendingTickets"
        emitAll(
            db.collection("workspaces").document(adminUid).collection("pendingTickets")
                .whereEqualTo("employeeUid", employeeUid)
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { parsePendingTicket(it) }
                        .sortedByDescending { it.updatedAtMillis }
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == employeeUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun submitOrUpdatePendingTicket(
        adminUid: String,
        existingTicketId: String?,
        employeeName: String,
        depositorName: String,
        commodity: Commodity,
        mode: NotaMode,
        weights: List<Double>
    ): Result<String> {
        val cleanWeights = weights.map { WeighingCalculator.round1(it) }.filter { it > 0.0 }.take(mode.maxCells)
        if (depositorName.isBlank()) return Result.failure(IllegalArgumentException("Nama / Penyetor wajib diisi."))
        if (cleanWeights.isEmpty()) return Result.failure(IllegalArgumentException("Minimal 1 kotak timbangan harus terisi."))

        val summary = WeighingCalculator.summarizeWeights(cleanWeights, commodity.sackThresholdKg)
        val ticketId = existingTicketId?.takeIf { it.isNotBlank() } ?: "nt_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val path = "workspaces/$adminUid/pendingTickets/$ticketId"

        return try {
            val uid = requireUid()
            val docRef = db.collection("workspaces").document(adminUid)
                .collection("pendingTickets").document(ticketId)

            if (!existingTicketId.isNullOrBlank()) {
                docRef.update(
                    mapOf(
                        "depositorName" to depositorName.trim().take(100),
                        "commodityId" to commodity.id.take(64),
                        "commodityName" to commodity.name.take(80),
                        "sackThresholdKg" to WeighingCalculator.round1(commodity.sackThresholdKg),
                        "autoSackTareKg" to WeighingCalculator.round1(commodity.autoSackTareKg),
                        "mode" to mode.name,
                        "weights" to cleanWeights,
                        "totalBrutoKg" to summary.totalBrutoKg,
                        "totalSacks" to summary.totalSacks,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "adminUid" to adminUid,
                        "employeeUid" to uid,
                        "employeeName" to employeeName.trim().ifBlank { "Karyawan" }.take(80),
                        "depositorName" to depositorName.trim().take(100),
                        "commodityId" to commodity.id.take(64),
                        "commodityName" to commodity.name.take(80),
                        "sackThresholdKg" to WeighingCalculator.round1(commodity.sackThresholdKg),
                        "autoSackTareKg" to WeighingCalculator.round1(commodity.autoSackTareKg),
                        "mode" to mode.name,
                        "weights" to cleanWeights,
                        "totalBrutoKg" to summary.totalBrutoKg,
                        "totalSacks" to summary.totalSacks,
                        "status" to "PENDING",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(ticketId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePendingTicket(adminUid: String, ticketId: String): Result<Unit> {
        val path = "workspaces/$adminUid/pendingTickets/$ticketId"
        return try {
            requireUid()
            db.collection("workspaces").document(adminUid)
                .collection("pendingTickets").document(ticketId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // ==================== ATOMIC APPROVE (ADMIN ONLY) ====================

    /**
     * Atomically writes ApprovedTicket to Admin-only cloud mirror AND deletes PendingTicket
     * so it vanishes in real time from the Employee device.
     */
    suspend fun approveTicketAtomically(
        approved: ApprovedTicket,
        pendingTicketIdToDelete: String?
    ): Result<Unit> {
        val path = "workspaces/${approved.adminUid}/approvedTickets/${approved.id}"
        return try {
            val uid = requireUid()
            require(uid == approved.adminUid) { "Hanya Admin yang dapat menyetujui nota." }

            val approvedRef = db.collection("workspaces").document(uid)
                .collection("approvedTickets").document(approved.id)

            val payload = mutableMapOf<String, Any>(
                "adminUid" to uid,
                "depositorName" to approved.depositorName.trim().take(100),
                "commodityId" to approved.commodityId.take(64),
                "commodityName" to approved.commodityName.take(80),
                "sackThresholdKg" to WeighingCalculator.round1(approved.sackThresholdKg),
                "mode" to approved.mode.name,
                "weights" to approved.weights.take(300),
                "totalBrutoKg" to WeighingCalculator.round1(approved.totalBrutoKg),
                "totalSacks" to approved.totalSacks,
                "sackTareKg" to WeighingCalculator.round1(approved.sackTareKg),
                "moistureDeductionKg" to WeighingCalculator.round1(approved.moistureDeductionKg),
                "impurityDeductionKg" to WeighingCalculator.round1(approved.impurityDeductionKg),
                "nettoKg" to WeighingCalculator.round1(approved.nettoKg),
                "weigherName" to approved.weigherName.trim().ifBlank { "Admin" }.take(80),
                "approvedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (approved.adminNote.isNotBlank()) {
                payload["adminNote"] = approved.adminNote.trim().take(500)
            }

            val batch = db.batch()
            batch.set(approvedRef, payload)
            if (!pendingTicketIdToDelete.isNullOrBlank()) {
                val pendingRef = db.collection("workspaces").document(uid)
                    .collection("pendingTickets").document(pendingTicketIdToDelete)
                batch.delete(pendingRef)
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchAdminApprovedTickets(adminUid: String): Result<List<ApprovedTicket>> {
        val path = "workspaces/$adminUid/approvedTickets"
        return try {
            val uid = requireUid()
            require(uid == adminUid)
            val snap = db.collection("workspaces").document(uid)
                .collection("approvedTickets").get().await()
            Result.success(snap.documents.mapNotNull { parseApprovedTicket(it) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    // ==================== LAN ALERTS & READ RECEIPTS ====================

    suspend fun sendAlertRecord(
        adminUid: String,
        alertId: String,
        targetEmployeeUid: String,
        targetDeviceLabel: String,
        message: String,
        senderName: String,
        deliveryChannel: String,
        alertType: String = "TEXT",
        invoiceNumber: String = "",
        recipientName: String = "",
        checklistItems: List<OrderChecklistItem> = emptyList(),
        imageBase64: String = ""
    ): Result<Unit> {
        val path = "workspaces/$adminUid/alerts/$alertId"
        return try {
            val uid = requireUid()
            require(uid == adminUid)
            val payload = mutableMapOf<String, Any>(
                "adminUid" to uid,
                "targetEmployeeUid" to targetEmployeeUid.take(128),
                "targetDeviceLabel" to targetDeviceLabel.ifBlank { "Karyawan" }.take(60),
                "message" to message.trim().take(300),
                "senderName" to senderName.ifBlank { "Admin" }.take(80),
                "deliveryChannel" to if (deliveryChannel == "LAN") "LAN" else "FIRESTORE",
                "status" to "unread",
                "sentAt" to FieldValue.serverTimestamp(),
                "alertType" to if (alertType == "ORDER_INVOICE") "ORDER_INVOICE" else "TEXT"
            )
            if (invoiceNumber.isNotBlank()) payload["invoiceNumber"] = invoiceNumber.trim().take(60)
            if (recipientName.isNotBlank()) payload["recipientName"] = recipientName.trim().take(120)
            if (checklistItems.isNotEmpty()) {
                payload["checklistItems"] = checklistItems.take(60).map { item ->
                    mapOf(
                        "id" to item.id.take(40),
                        "name" to item.name.trim().take(120),
                        "quantity" to item.quantity.trim().take(48),
                        "checked" to item.checked
                    )
                }
            }
            if (imageBase64.isNotBlank()) {
                payload["imageBase64"] = imageBase64.take(275_000)
            }

            db.collection("workspaces").document(uid).collection("alerts").document(alertId)
                .set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeAdminAlerts(adminUid: String): Flow<List<LanAlert>> = flow {
        val path = "workspaces/$adminUid/alerts"
        emitAll(
            db.collection("workspaces").document(adminUid).collection("alerts")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { parseAlert(it) }
                        .sortedByDescending { it.sentAtMillis }
                        .take(30)
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == adminUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeEmployeeAlerts(adminUid: String, employeeUid: String): Flow<List<LanAlert>> = flow {
        val path = "workspaces/$adminUid/alerts"
        emitAll(
            db.collection("workspaces").document(adminUid).collection("alerts")
                .whereEqualTo("targetEmployeeUid", employeeUid)
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { parseAlert(it) }
                        .sortedByDescending { it.sentAtMillis }
                        .take(30)
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == employeeUid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun acknowledgeAlert(adminUid: String, alertId: String): Result<Unit> {
        val path = "workspaces/$adminUid/alerts/$alertId"
        return try {
            requireUid()
            db.collection("workspaces").document(adminUid).collection("alerts").document(alertId)
                .update(
                    mapOf(
                        "status" to "read",
                        "acknowledgedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateOrderChecklistItems(
        adminUid: String,
        alertId: String,
        items: List<OrderChecklistItem>
    ): Result<Unit> {
        val path = "workspaces/$adminUid/alerts/$alertId"
        return try {
            requireUid()
            val mapped = items.take(60).map { item ->
                mapOf(
                    "id" to item.id.take(40),
                    "name" to item.name.trim().take(120),
                    "quantity" to item.quantity.trim().take(48),
                    "checked" to item.checked
                )
            }
            db.collection("workspaces").document(adminUid).collection("alerts").document(alertId)
                .update(mapOf("checklistItems" to mapped))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ==================== PARSERS (SAFE COERCION + ESTIMATE) ====================

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? {
        return generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
    }

    private fun commodityToMap(c: Commodity): Map<String, Any> = mapOf(
        "id" to c.id,
        "name" to c.name.take(80),
        "sackThresholdKg" to WeighingCalculator.round1(c.sackThresholdKg),
        "autoSackTareKg" to WeighingCalculator.round1(c.autoSackTareKg),
        "sortOrder" to c.sortOrder
    )

    private fun parseWorkspace(doc: DocumentSnapshot): WorkspaceInfo = WorkspaceInfo(
        adminUid = doc.getString("adminUid") ?: doc.id,
        adminEmail = doc.getString("adminEmail").orEmpty(),
        workspaceName = doc.getString("workspaceName") ?: "Gudang Utama",
        pinHash = doc.getString("pinHash").orEmpty(),
        pinSalt = doc.getString("pinSalt").orEmpty(),
        pairingKey = doc.getString("pairingKey").orEmpty(),
        lanSecret = doc.getString("lanSecret").orEmpty(),
        pinVersion = (doc.get("pinVersion") as? Number)?.toInt() ?: 1
    )

    @Suppress("UNCHECKED_CAST")
    private fun parseCatalog(doc: DocumentSnapshot): List<Commodity> {
        if (!doc.exists()) return DefaultCommodities.list
        val rawList = doc.get("commodities") as? List<*> ?: return DefaultCommodities.list
        val parsed = rawList.mapIndexedNotNull { idx, item ->
            val m = item as? Map<String, Any?> ?: return@mapIndexedNotNull null
            val id = m["id"] as? String ?: return@mapIndexedNotNull null
            val name = m["name"] as? String ?: return@mapIndexedNotNull null
            val threshold = (m["sackThresholdKg"] as? Number)?.toDouble() ?: 80.0
            val tare = (m["autoSackTareKg"] as? Number)?.toDouble() ?: 1.0
            val sort = (m["sortOrder"] as? Number)?.toInt() ?: idx
            Commodity(id, name, threshold, tare, sort)
        }
        return if (parsed.isEmpty()) DefaultCommodities.list else parsed.sortedBy { it.sortOrder }
    }

    private fun parseDevice(doc: DocumentSnapshot): PairedDevice = PairedDevice(
        employeeUid = doc.getString("employeeUid") ?: doc.id,
        employeeEmail = doc.getString("employeeEmail").orEmpty(),
        deviceLabel = doc.getString("deviceLabel") ?: "HP Karyawan",
        status = doc.getString("status") ?: "active",
        pinVersion = (doc.get("pinVersion") as? Number)?.toInt() ?: 1,
        lastSeenIp = doc.getString("lastSeenIp").orEmpty(),
        lastSeenPort = (doc.get("lastSeenPort") as? Number)?.toInt() ?: 0,
        appVersionCode = (doc.get("appVersionCode") as? Number)?.toInt() ?: 0,
        appVersionName = doc.getString("appVersionName").orEmpty(),
        pairedAtMillis = doc.getTimestamp("pairedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
    )

    private fun parsePendingTicket(doc: DocumentSnapshot): PendingTicket? {
        if (!doc.exists()) return null
        val weightsRaw = doc.get("weights") as? List<*> ?: emptyList<Any>()
        val weights = weightsRaw.mapNotNull { (it as? Number)?.toDouble() }
        return PendingTicket(
            id = doc.id,
            adminUid = doc.getString("adminUid").orEmpty(),
            employeeUid = doc.getString("employeeUid").orEmpty(),
            employeeName = doc.getString("employeeName") ?: "Karyawan",
            depositorName = doc.getString("depositorName").orEmpty(),
            commodityId = doc.getString("commodityId").orEmpty(),
            commodityName = doc.getString("commodityName").orEmpty(),
            sackThresholdKg = (doc.get("sackThresholdKg") as? Number)?.toDouble() ?: 80.0,
            autoSackTareKg = (doc.get("autoSackTareKg") as? Number)?.toDouble() ?: 1.0,
            mode = NotaMode.fromRaw(doc.getString("mode")),
            weights = weights,
            totalBrutoKg = (doc.get("totalBrutoKg") as? Number)?.toDouble() ?: 0.0,
            totalSacks = (doc.get("totalSacks") as? Number)?.toInt() ?: 0,
            createdAtMillis = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: System.currentTimeMillis(),
            updatedAtMillis = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: System.currentTimeMillis()
        )
    }

    private fun parseApprovedTicket(doc: DocumentSnapshot): ApprovedTicket? {
        if (!doc.exists()) return null
        val weightsRaw = doc.get("weights") as? List<*> ?: emptyList<Any>()
        val weights = weightsRaw.mapNotNull { (it as? Number)?.toDouble() }
        return ApprovedTicket(
            id = doc.id,
            adminUid = doc.getString("adminUid").orEmpty(),
            depositorName = doc.getString("depositorName").orEmpty(),
            commodityId = doc.getString("commodityId").orEmpty(),
            commodityName = doc.getString("commodityName").orEmpty(),
            sackThresholdKg = (doc.get("sackThresholdKg") as? Number)?.toDouble() ?: 80.0,
            mode = NotaMode.fromRaw(doc.getString("mode")),
            weights = weights,
            totalBrutoKg = (doc.get("totalBrutoKg") as? Number)?.toDouble() ?: 0.0,
            totalSacks = (doc.get("totalSacks") as? Number)?.toInt() ?: 0,
            sackTareKg = (doc.get("sackTareKg") as? Number)?.toDouble() ?: 0.0,
            moistureDeductionKg = (doc.get("moistureDeductionKg") as? Number)?.toDouble() ?: 0.0,
            impurityDeductionKg = (doc.get("impurityDeductionKg") as? Number)?.toDouble() ?: 0.0,
            nettoKg = (doc.get("nettoKg") as? Number)?.toDouble() ?: 0.0,
            adminNote = doc.getString("adminNote").orEmpty(),
            weigherName = doc.getString("weigherName") ?: "Admin",
            approvedAtMillis = doc.getTimestamp("approvedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: System.currentTimeMillis(),
            sheetsSynced = false
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseAlert(doc: DocumentSnapshot): LanAlert? {
        if (!doc.exists()) return null
        val sentTs: Timestamp? = doc.getTimestamp("sentAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        val ackTs: Timestamp? = doc.getTimestamp("acknowledgedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        val rawItems = doc.get("checklistItems") as? List<*> ?: emptyList<Any>()
        val checklist = rawItems.mapIndexedNotNull { idx, entry ->
            val m = entry as? Map<String, Any?> ?: return@mapIndexedNotNull null
            val name = (m["name"] as? String)?.trim().orEmpty()
            if (name.isBlank()) return@mapIndexedNotNull null
            OrderChecklistItem(
                id = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: "it_$idx",
                name = name,
                quantity = (m["quantity"] as? String)?.trim().orEmpty().ifBlank { "1" },
                checked = (m["checked"] as? Boolean) ?: false
            )
        }
        return LanAlert(
            id = doc.id,
            adminUid = doc.getString("adminUid").orEmpty(),
            targetEmployeeUid = doc.getString("targetEmployeeUid").orEmpty(),
            targetDeviceLabel = doc.getString("targetDeviceLabel").orEmpty(),
            message = doc.getString("message").orEmpty(),
            senderName = doc.getString("senderName") ?: "Admin",
            deliveryChannel = doc.getString("deliveryChannel") ?: "FIRESTORE",
            status = doc.getString("status") ?: "unread",
            sentAtMillis = sentTs?.toDate()?.time ?: System.currentTimeMillis(),
            acknowledgedAtMillis = ackTs?.toDate()?.time,
            alertType = doc.getString("alertType") ?: "TEXT",
            invoiceNumber = doc.getString("invoiceNumber").orEmpty(),
            recipientName = doc.getString("recipientName").orEmpty(),
            checklistItems = checklist,
            imageBase64 = doc.getString("imageBase64").orEmpty()
        )
    }

    private fun stockItemToMap(item: StockItem, includePrivateCost: Boolean): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "id" to item.id.take(64),
            "name" to item.name.trim().take(140),
            "category" to item.category.id,
            "status" to item.status.name,
            "uom" to item.uom.trim().take(32),
            "defaultSalePrice" to item.defaultSalePrice.coerceAtLeast(0.0)
        )
        if (item.status != StockStatus.UNKNOWN && item.units != null) {
            map["units"] = item.units
        }
        if (includePrivateCost && item.ratePerUnit != null) {
            map["ratePerUnit"] = item.ratePerUnit.coerceAtLeast(0.0)
        }
        return map
    }

    private fun parseStockMeta(doc: DocumentSnapshot): StockMeta {
        if (!doc.exists()) {
            return StockMeta(
                allowedCategories = StockCategory.entries.toSet(),
                totalItems = 0,
                lastStockUpdatedAtMillis = null,
                hasCloudMeta = false
            )
        }
        val rawAllowed = doc.get("allowedCategories") as? List<*>
        val allowedSet = if (rawAllowed != null) {
            rawAllowed.mapNotNull { it as? String }
                .mapNotNull { id -> StockCategory.entries.firstOrNull { it.id == id } }
                .toSet()
        } else {
            StockCategory.entries.toSet()
        }
        val total = (doc.get("totalItems") as? Number)?.toInt() ?: 0
        val lastUpdated = doc.getTimestamp("lastStockUpdatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time
        return StockMeta(
            allowedCategories = allowedSet,
            totalItems = total,
            lastStockUpdatedAtMillis = lastUpdated,
            hasCloudMeta = true
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseStockBucket(doc: DocumentSnapshot, includePrivateCost: Boolean): List<StockItem> {
        if (!doc.exists()) return emptyList()
        val bucketCat = StockCategory.fromId(doc.getString("categoryId") ?: doc.id)
        val rawItems = doc.get("items") as? List<*> ?: return emptyList()
        return rawItems.mapIndexedNotNull { idx, entry ->
            val m = entry as? Map<String, Any?> ?: return@mapIndexedNotNull null
            val name = (m["name"] as? String)?.trim().orEmpty()
            if (name.isBlank()) return@mapIndexedNotNull null
            val id = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: "${bucketCat.id}_$idx"
            val cat = StockCategory.fromId(m["category"] as? String ?: bucketCat.id)
            val status = StockStatus.fromRaw(m["status"] as? String)
            val unitsRaw = (m["units"] as? Number)?.toDouble()
            val normalizedUnits = when (status) {
                StockStatus.UNKNOWN -> null
                StockStatus.ZERO -> 0.0
                StockStatus.POSITIVE -> unitsRaw ?: 0.0
            }
            val uom = (m["uom"] as? String)?.trim().orEmpty().ifBlank { "Pcs" }
            val rate = if (includePrivateCost) (m["ratePerUnit"] as? Number)?.toDouble() else null
            val sale = (m["defaultSalePrice"] as? Number)?.toDouble() ?: 0.0
            StockItem(
                id = id,
                name = name,
                category = cat,
                status = status,
                units = normalizedUnits,
                uom = uom,
                ratePerUnit = rate,
                defaultSalePrice = sale
            )
        }
    }

    private fun parseStockOverrides(doc: DocumentSnapshot): StockCategoryOverrides {
        if (!doc.exists()) return StockCategoryOverrides()
        val rawByItem = doc.get("overridesByItemKey") as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val rawByName = doc.get("overridesByName") as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val byItem = buildMap {
            rawByItem.forEach { (k, v) ->
                val key = (k as? String)?.trim().orEmpty()
                val catStr = v as? String
                if (key.isNotBlank() && !catStr.isNullOrBlank()) {
                    put(key, StockCategory.fromId(catStr))
                }
            }
        }
        val byName = buildMap {
            rawByName.forEach { (k, v) ->
                val key = (k as? String)?.trim().orEmpty()
                val catStr = v as? String
                if (key.isNotBlank() && !catStr.isNullOrBlank()) {
                    put(key, StockCategory.fromId(catStr))
                }
            }
        }
        return StockCategoryOverrides(byItemKey = byItem, byName = byName)
    }

    private fun parseAppUpdateConfig(doc: DocumentSnapshot): AppUpdateConfig {
        if (!doc.exists()) return AppUpdateConfig()
        val track = PlayTestingTrack.fromId(doc.getString("testingTrack"))
        return AppUpdateConfig(
            adminUid = doc.getString("adminUid").orEmpty(),
            targetVersionCode = (doc.get("targetVersionCode") as? Number)?.toInt() ?: 0,
            targetVersionName = doc.getString("targetVersionName").orEmpty(),
            testingTrack = track,
            playStoreUrl = doc.getString("playStoreUrl").orEmpty(),
            releaseNotes = doc.getString("releaseNotes").orEmpty(),
            pushId = doc.getString("pushId").orEmpty(),
            pushedAtMillis = doc.getTimestamp("pushedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: 0L,
            hasConfig = true
        )
    }

    // ==================== AUDIT PHOTOS (WEBP LIGHTWEIGHT CLOUD SYNC) ====================

    suspend fun uploadAuditPhoto(
        adminUid: String,
        photo: AuditPhotoRecord,
        webpBase64: String
    ): Result<Unit> {
        if (adminUid.isBlank() || photo.photoId.isBlank() || webpBase64.length !in 10..260_000) {
            return Result.failure(IllegalArgumentException("Data foto audit tidak valid untuk sinkronisasi."))
        }
        val path = "workspaces/$adminUid/auditPhotos/${photo.photoId}"
        return try {
            val uid = requireUid()
            val payload = mapOf(
                "adminUid" to adminUid,
                "employeeUid" to uid,
                "ticketId" to photo.ticketScopeId.take(128).ifBlank { "DRAFT" },
                "rowIndex" to photo.rowIndex.coerceIn(0, 299),
                "rowId" to photo.rowId.take(128).ifBlank { "row_${photo.rowIndex}" },
                "weightKg" to photo.weightKg.coerceIn(0.01, 100_000.0),
                "captureSource" to photo.captureSource.id,
                "webpBase64" to webpBase64,
                "fileSizeBytes" to photo.fileSizeBytes.coerceIn(1, 200_000),
                "capturedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("workspaces").document(adminUid)
                .collection("auditPhotos").document(photo.photoId)
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun rebindAuditPhotoTicket(
        adminUid: String,
        photoId: String,
        newTicketId: String
    ): Result<Unit> {
        if (adminUid.isBlank() || photoId.isBlank() || newTicketId.isBlank()) {
            return Result.success(Unit)
        }
        val path = "workspaces/$adminUid/auditPhotos/$photoId"
        return try {
            requireUid()
            db.collection("workspaces").document(adminUid)
                .collection("auditPhotos").document(photoId)
                .update(
                    mapOf(
                        "ticketId" to newTicketId.take(128),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAuditPhoto(adminUid: String, photoId: String): Result<Unit> {
        if (adminUid.isBlank() || photoId.isBlank()) return Result.success(Unit)
        val path = "workspaces/$adminUid/auditPhotos/$photoId"
        return try {
            requireUid()
            db.collection("workspaces").document(adminUid)
                .collection("auditPhotos").document(photoId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchAuditPhotosForTicket(
        adminUid: String,
        ticketId: String,
        employeeUidFilter: String? = null
    ): Result<List<AuditPhotoRecord>> {
        if (adminUid.isBlank() || ticketId.isBlank()) return Result.success(emptyList())
        val path = "workspaces/$adminUid/auditPhotos"
        return try {
            val uid = requireUid()
            val col = db.collection("workspaces").document(adminUid).collection("auditPhotos")
            val query = if (employeeUidFilter != null && uid != adminUid) {
                col.whereEqualTo("employeeUid", employeeUidFilter).whereEqualTo("ticketId", ticketId)
            } else if (uid != adminUid) {
                col.whereEqualTo("employeeUid", uid).whereEqualTo("ticketId", ticketId)
            } else {
                col.whereEqualTo("ticketId", ticketId)
            }
            val snap = query.get().await()
            val items = snap.documents.mapNotNull { doc -> parseAuditPhotoDoc(doc) }
                .sortedBy { it.rowIndex }
            Result.success(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAuditPhotosForTicket(
        adminUid: String,
        ticketId: String,
        employeeUidFilter: String? = null
    ): Result<Int> {
        val fetched = fetchAuditPhotosForTicket(adminUid, ticketId, employeeUidFilter).getOrElse {
            return Result.failure(it)
        }
        if (fetched.isEmpty()) return Result.success(0)
        val path = "workspaces/$adminUid/auditPhotos"
        return try {
            requireUid()
            var deleted = 0
            fetched.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { photo ->
                    val ref = db.collection("workspaces").document(adminUid)
                        .collection("auditPhotos").document(photo.photoId)
                    batch.delete(ref)
                }
                batch.commit().await()
                deleted += chunk.size
            }
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun purgeExpiredAuditPhotos(
        adminUid: String,
        cutoffMillis: Long
    ): Result<Int> {
        if (adminUid.isBlank()) return Result.success(0)
        val path = "workspaces/$adminUid/auditPhotos"
        return try {
            val uid = requireUid()
            val cutoffTs = Timestamp(java.util.Date(cutoffMillis))
            val col = db.collection("workspaces").document(adminUid).collection("auditPhotos")
            val query = if (uid == adminUid) {
                col.whereLessThan("capturedAt", cutoffTs).limit(200)
            } else {
                col.whereEqualTo("employeeUid", uid).whereLessThan("capturedAt", cutoffTs).limit(200)
            }
            val snap = query.get().await()
            if (snap.isEmpty) return Result.success(0)
            val batch = db.batch()
            snap.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
            Result.success(snap.size())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun parseAuditPhotoDoc(doc: DocumentSnapshot): AuditPhotoRecord? {
        if (!doc.exists()) return null
        val ticketId = doc.getString("ticketId") ?: return null
        val rowIndex = (doc.get("rowIndex") as? Number)?.toInt() ?: 0
        val rowId = doc.getString("rowId") ?: "row_$rowIndex"
        val weightKg = (doc.get("weightKg") as? Number)?.toDouble() ?: 0.0
        val source = AuditCaptureSource.fromRaw(doc.getString("captureSource"))
        val base64 = doc.getString("webpBase64").orEmpty()
        val fileSize = (doc.get("fileSizeBytes") as? Number)?.toInt() ?: 0
        val capturedAt = doc.getTimestamp("capturedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
        return AuditPhotoRecord(
            photoId = doc.id,
            ticketScopeId = ticketId,
            rowIndex = rowIndex,
            rowId = rowId,
            weightKg = weightKg,
            captureSource = source,
            localFilePath = "",
            webpBase64 = base64,
            fileSizeBytes = fileSize,
            capturedAtMillis = capturedAt,
            cloudSynced = true,
            driveBackedUp = false
        )
    }

    // ==================== SHARED WORKSPACE HISTORICAL OCR LEARNING PROFILE ====================

    fun observeOcrLearningProfile(adminUid: String): Flow<OcrLearningProfile> = flow {
        val path = "workspaces/$adminUid/ocrProfile/shared"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("ocrProfile").document("shared")
                .snapshots()
                .map { snap -> parseOcrLearningProfile(snap) }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(OcrLearningProfile())
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveOcrLearningProfile(
        adminUid: String,
        profile: OcrLearningProfile
    ): Result<Unit> {
        if (adminUid.isBlank()) return Result.success(Unit)
        val path = "workspaces/$adminUid/ocrProfile/shared"
        return try {
            val uid = requireUid()
            val payload = mapOf(
                "adminUid" to adminUid,
                "updatedByUid" to uid,
                "dominantDecimalPlaces" to profile.dominantDecimalPlaces.coerceIn(0, 3),
                "dominantStepIncrement" to profile.dominantStepIncrement.coerceIn(0.01, 10.0),
                "totalLearnedSamples" to profile.totalLearnedSamples.coerceIn(0, 10_000_000),
                "commodityPriorsJson" to profile.commodityPriorsToJson().take(40_000),
                "tokenCorrectionsJson" to profile.tokenCorrectionsToJson().take(40_000),
                "charConfusionsJson" to profile.charConfusionsToJson().take(8_000),
                "decimalVotesJson" to profile.decimalVotesToJson().take(2_000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("workspaces").document(adminUid)
                .collection("ocrProfile").document("shared")
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun parseOcrLearningProfile(doc: DocumentSnapshot): OcrLearningProfile {
        if (!doc.exists()) return OcrLearningProfile()
        val votes = OcrLearningProfile.parseIntMapJson(doc.getString("decimalVotesJson"))
        val dec = (doc.get("dominantDecimalPlaces") as? Number)?.toInt()?.coerceIn(0, 3) ?: 2
        val step = (doc.get("dominantStepIncrement") as? Number)?.toDouble()?.coerceIn(0.01, 10.0) ?: 0.05
        val total = (doc.get("totalLearnedSamples") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0
        val updatedAt = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
        return OcrLearningProfile(
            dominantDecimalPlaces = dec,
            dominantStepIncrement = step,
            totalLearnedSamples = total,
            commodityPriors = OcrLearningProfile.parseCommodityPriorsJson(doc.getString("commodityPriorsJson")),
            tokenCorrections = OcrLearningProfile.parseTokenCorrectionsJson(doc.getString("tokenCorrectionsJson")),
            charConfusions = OcrLearningProfile.parseIntMapJson(doc.getString("charConfusionsJson")),
            decimalVotes = votes,
            updatedAtMillis = updatedAt
        )
    }

    // ==================== WORKSPACE CAMERA POLICY (ADMIN-CONTROLLED EMPLOYEE LOCK) ====================

    fun observeWorkspaceCameraPolicy(adminUid: String): Flow<WorkspaceCameraPolicy> = flow {
        val path = "workspaces/$adminUid/config/cameraPolicy"
        emitAll(
            db.collection("workspaces").document(adminUid)
                .collection("config").document("cameraPolicy")
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) {
                        WorkspaceCameraPolicy()
                    } else {
                        val updatedAt = snap.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?.toDate()?.time ?: 0L
                        WorkspaceCameraPolicy(
                            allowEmployeeCameraControl = snap.getBoolean("allowEmployeeCameraControl") ?: false,
                            globalOcrContributeEnabled = snap.getBoolean("globalOcrContributeEnabled") ?: true,
                            updatedAtMillis = updatedAt
                        )
                    }
                }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(WorkspaceCameraPolicy())
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveWorkspaceCameraPolicy(
        adminUid: String,
        policy: WorkspaceCameraPolicy
    ): Result<Unit> {
        if (adminUid.isBlank()) return Result.success(Unit)
        val path = "workspaces/$adminUid/config/cameraPolicy"
        return try {
            requireUid()
            val payload = mapOf(
                "adminUid" to adminUid,
                "allowEmployeeCameraControl" to policy.allowEmployeeCameraControl,
                "globalOcrContributeEnabled" to policy.globalOcrContributeEnabled,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("workspaces").document(adminUid)
                .collection("config").document("cameraPolicy")
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ==================== GLOBAL CLOUD OCR LEARNING SHARDS & VISUAL EXEMPLARS ====================

    fun observeGlobalOcrShards(limitCount: Long = 50L): Flow<List<OcrLearningProfile>> = flow {
        val path = "globalOcrShards"
        emitAll(
            db.collection("globalOcrShards")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(limitCount)
                .snapshots()
                .map { snap -> snap.documents.map { parseOcrLearningProfile(it) } }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(emptyList())
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveOwnGlobalOcrShard(profile: OcrLearningProfile): Result<Unit> {
        val uid = runCatching { requireUid() }.getOrNull() ?: return Result.success(Unit)
        val path = "globalOcrShards/$uid"
        return try {
            val payload = mapOf(
                "contributorUid" to uid,
                "dominantDecimalPlaces" to profile.dominantDecimalPlaces.coerceIn(0, 3),
                "dominantStepIncrement" to profile.dominantStepIncrement.coerceIn(0.01, 10.0),
                "totalLearnedSamples" to profile.totalLearnedSamples.coerceIn(0, 10_000_000),
                "commodityPriorsJson" to profile.commodityPriorsToJson().take(40_000),
                "tokenCorrectionsJson" to profile.tokenCorrectionsToJson().take(40_000),
                "charConfusionsJson" to profile.charConfusionsToJson().take(8_000),
                "decimalVotesJson" to profile.decimalVotesToJson().take(2_000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("globalOcrShards").document(uid)
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeGlobalOcrExemplars(limitCount: Long = 40L): Flow<List<GlobalOcrExemplar>> = flow {
        val path = "globalOcrExemplars"
        emitAll(
            db.collection("globalOcrExemplars")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(limitCount)
                .snapshots()
                .map { snap -> snap.documents.mapNotNull { parseGlobalOcrExemplar(it) } }
                .catch { error ->
                    val fsErr = unwrapFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(emptyList())
                        return@catch
                    }
                    if (auth.currentUser != null) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveOwnGlobalOcrExemplar(
        weightKg: Double,
        formattedWeight: String,
        rawOcrText: String,
        commodityName: String,
        visualHashHex: String,
        lcdCropWebpBase64: String,
        captureSource: String
    ): Result<Unit> {
        val uid = runCatching { requireUid() }.getOrNull() ?: return Result.success(Unit)
        if (!weightKg.isFinite() || weightKg <= 0.0 || weightKg > 10_000.0) return Result.success(Unit)
        if (visualHashHex.length != 32 || lcdCropWebpBase64.length !in 10..15_500) return Result.success(Unit)

        val validSource = when (captureSource.uppercase()) {
            "MANUAL", "VOICE", "BLE_AUTOFILL", "BLE_CYCLE", "OCR_MANUAL", "OCR_CYCLE", "GEMINI_VISION" -> captureSource.uppercase()
            else -> "MANUAL"
        }
        val exemplarId = "ex_${uid.take(14)}_${System.currentTimeMillis()}"
        val path = "globalOcrExemplars/$exemplarId"
        return try {
            val payload = mapOf(
                "exemplarId" to exemplarId,
                "contributorUid" to uid,
                "weightKg" to weightKg,
                "formattedWeight" to formattedWeight.trim().ifBlank { WeighingCalculator.formatKg(weightKg) }.take(20),
                "rawOcrText" to rawOcrText.trim().take(40),
                "commodityName" to commodityName.trim().take(60),
                "visualHashHex" to visualHashHex,
                "lcdCropWebpBase64" to lcdCropWebpBase64,
                "captureSource" to validSource,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("globalOcrExemplars").document(exemplarId)
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun parseGlobalOcrExemplar(doc: DocumentSnapshot): GlobalOcrExemplar? {
        if (!doc.exists()) return null
        val id = doc.getString("exemplarId")?.takeIf { it.isNotBlank() } ?: doc.id
        val uid = doc.getString("contributorUid").orEmpty()
        val weight = (doc.get("weightKg") as? Number)?.toDouble() ?: return null
        val hash = doc.getString("visualHashHex").orEmpty()
        val crop = doc.getString("lcdCropWebpBase64").orEmpty()
        if (uid.isBlank() || !weight.isFinite() || weight <= 0.0 || hash.length != 32 || crop.length < 10) return null
        val createdAt = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L
        val updatedAt = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: createdAt
        return GlobalOcrExemplar(
            exemplarId = id,
            contributorUid = uid,
            weightKg = weight,
            formattedWeight = doc.getString("formattedWeight").orEmpty().ifBlank { WeighingCalculator.formatKg(weight) },
            rawOcrText = doc.getString("rawOcrText").orEmpty(),
            commodityName = doc.getString("commodityName").orEmpty(),
            visualHashHex = hash,
            lcdCropWebpBase64 = crop,
            captureSource = doc.getString("captureSource").orEmpty().ifBlank { "MANUAL" },
            createdAtMillis = createdAt,
            updatedAtMillis = updatedAt
        )
    }
}
