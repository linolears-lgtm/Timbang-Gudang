package com.example.data.camera

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.data.local.AuditPhotoDao
import com.example.data.local.AuditPhotoEntity
import com.example.data.remote.DriveAuditPhotoUploadItem
import com.example.data.remote.FirestoreRepository
import com.example.domain.AuditCaptureSource
import com.example.domain.AuditPhotoRecord
import com.example.domain.WeighingCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Local-first + Async Cloud Sync Repository for Wide-Audit WebP Photos:
 * - Saves compressed WebP (~25-45 KB) into app-private `filesDir/audit_photos/` (zero storage permissions).
 * - Replaces/deletes old local + cloud photos automatically when a cell is overwritten or cleared.
 * - Rebinds draft photos to final pending/approved ticket IDs upon submit/approval.
 * - Hydrates local WebP cache when Admin inspects Employee tickets from Firestore.
 * - Auto-purges photos older than 45 days locally and in Firestore.
 */
class AuditPhotoRepository(
    private val context: Context,
    private val dao: AuditPhotoDao,
    private val firestoreRepo: FirestoreRepository
) {
    companion object {
        private const val TAG = "AuditPhotoRepo"
        const val RETENTION_DAYS = 45L
        const val RETENTION_MILLIS = RETENTION_DAYS * 24L * 60L * 60L * 1000L
        private const val PHOTO_DIR_NAME = "audit_photos"
    }

    private fun photoDir(): File {
        val dir = File(context.filesDir, PHOTO_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun observePhotosForScope(ticketScopeId: String): Flow<Map<Int, AuditPhotoRecord>> {
        return dao.observeForTicket(ticketScopeId).map { list ->
            list.groupBy { it.rowIndex }
                .mapValues { (_, items) -> items.first().toDomain() }
        }
    }

    /**
     * Saves a newly captured WebP audit photo locally first, replaces any previous photo for
     * the same cell (deleting old local file + cloud doc), and uploads asynchronously to Firestore.
     */
    suspend fun saveAndSyncCapturedPhoto(
        adminUid: String,
        ticketScopeId: String,
        rowIndex: Int,
        rowId: String,
        weightKg: Double,
        captureSource: AuditCaptureSource,
        webpBytes: ByteArray
    ): AuditPhotoRecord = withContext(Dispatchers.IO) {
        // 1. Delete previous photo(s) for this exact cell (overwrite cleanup)
        deletePhotosForCell(adminUid = adminUid, ticketScopeId = ticketScopeId, rowIndex = rowIndex)

        // 2. Write WebP to app-private internal storage
        val photoId = "ap_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        val file = File(photoDir(), "$photoId.webp")
        file.writeBytes(webpBytes)

        val now = System.currentTimeMillis()
        val entity = AuditPhotoEntity(
            photoId = photoId,
            ticketScopeId = ticketScopeId,
            rowIndex = rowIndex,
            rowId = rowId,
            weightKg = weightKg,
            captureSource = captureSource.id,
            localFilePath = file.absolutePath,
            fileSizeBytes = webpBytes.size,
            capturedAtMillis = now,
            cloudSynced = false,
            driveBackedUp = false
        )
        dao.upsert(entity)

        // 3. Upload asynchronously to Firestore if workspace cloud sync is configured
        var synced = false
        if (adminUid.isNotBlank()) {
            val base64 = Base64.encodeToString(webpBytes, Base64.NO_WRAP)
            val uploadRes = firestoreRepo.uploadAuditPhoto(
                adminUid = adminUid,
                photo = entity.toDomain(webpBase64 = base64),
                webpBase64 = base64
            )
            if (uploadRes.isSuccess) {
                dao.markCloudSynced(photoId)
                synced = true
            } else {
                Log.w(TAG, "Deferred cloud sync for $photoId: ${uploadRes.exceptionOrNull()?.message}")
            }
        }
        entity.copy(cloudSynced = synced).toDomain()
    }

    /**
     * Removes any audit photo attached to a specific cell (on clear, overwrite, or voice undo),
     * deleting both the local WebP file and the Firestore document.
     */
    suspend fun deletePhotosForCell(
        adminUid: String,
        ticketScopeId: String,
        rowIndex: Int
    ) = withContext(Dispatchers.IO) {
        val existing = dao.getForCell(ticketScopeId, rowIndex)
        if (existing.isEmpty()) return@withContext
        existing.forEach { item ->
            runCatching { File(item.localFilePath).delete() }
            dao.deleteById(item.photoId)
            if (adminUid.isNotBlank()) {
                firestoreRepo.deleteAuditPhoto(adminUid, item.photoId)
            }
        }
    }

    /**
     * Deletes all audit photos associated with a draft or deleted ticket (local + cloud).
     */
    suspend fun deleteAllPhotosForTicket(
        adminUid: String,
        ticketScopeId: String,
        employeeUidFilter: String? = null
    ) = withContext(Dispatchers.IO) {
        val local = dao.getForTicket(ticketScopeId)
        local.forEach { item ->
            runCatching { File(item.localFilePath).delete() }
            if (adminUid.isNotBlank()) {
                firestoreRepo.deleteAuditPhoto(adminUid, item.photoId)
            }
        }
        dao.deleteForTicket(ticketScopeId)
        if (adminUid.isNotBlank()) {
            firestoreRepo.deleteAuditPhotosForTicket(adminUid, ticketScopeId, employeeUidFilter)
        }
    }

    /**
     * Rebinds photos from draft scope (e.g. "DRAFT_NOTA_30") or pending ticket ID to the new
     * pending/approved ticket ID and syncs any pending uploads to Firestore.
     */
    suspend fun rebindTicketScope(
        adminUid: String,
        fromScopeId: String,
        toTicketId: String
    ) = withContext(Dispatchers.IO) {
        if (fromScopeId == toTicketId || toTicketId.isBlank()) return@withContext
        val local = dao.getForTicket(fromScopeId)
        if (local.isEmpty()) return@withContext

        dao.rebindScope(local.map { it.photoId }, toTicketId)

        if (adminUid.isNotBlank()) {
            for (item in local) {
                if (item.cloudSynced) {
                    firestoreRepo.rebindAuditPhotoTicket(adminUid, item.photoId, toTicketId)
                } else {
                    val file = File(item.localFilePath)
                    if (file.exists()) {
                        val bytes = file.readBytes()
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        val updated = item.copy(ticketScopeId = toTicketId).toDomain(b64)
                        val res = firestoreRepo.uploadAuditPhoto(adminUid, updated, b64)
                        if (res.isSuccess) dao.markCloudSynced(item.photoId)
                    }
                }
            }
        }
    }

    /**
     * Loads all audit photos for a pending or approved ticket: returns local cached entries immediately
     * if present, and fetches from Firestore to hydrate local WebP files if missing (e.g. Admin viewing
     * Employee's submitted ticket).
     */
    suspend fun loadPhotosForTicket(
        adminUid: String,
        ticketId: String,
        employeeUidFilter: String? = null
    ): List<AuditPhotoRecord> = withContext(Dispatchers.IO) {
        val localEntities = dao.getForTicket(ticketId).filter { File(it.localFilePath).exists() }
        if (adminUid.isBlank()) {
            return@withContext localEntities.map { it.toDomain() }
        }

        val remote = firestoreRepo.fetchAuditPhotosForTicket(adminUid, ticketId, employeeUidFilter)
            .getOrElse { return@withContext localEntities.map { it.toDomain() } }

        val mergedById = linkedMapOf<String, AuditPhotoRecord>()
        localEntities.forEach { mergedById[it.photoId] = it.toDomain() }

        for (r in remote) {
            val existing = mergedById[r.photoId]
            if (existing != null && File(existing.localFilePath).exists()) continue
            if (r.webpBase64.isNotBlank()) {
                val decoded = runCatching { Base64.decode(r.webpBase64, Base64.DEFAULT) }.getOrNull()
                if (decoded != null && decoded.isNotEmpty()) {
                    val file = File(photoDir(), "${r.photoId}.webp")
                    runCatching { file.writeBytes(decoded) }
                    val entity = AuditPhotoEntity(
                        photoId = r.photoId,
                        ticketScopeId = ticketId,
                        rowIndex = r.rowIndex,
                        rowId = r.rowId,
                        weightKg = r.weightKg,
                        captureSource = r.captureSource.id,
                        localFilePath = file.absolutePath,
                        fileSizeBytes = decoded.size,
                        capturedAtMillis = r.capturedAtMillis,
                        cloudSynced = true,
                        driveBackedUp = false
                    )
                    dao.upsert(entity)
                    mergedById[r.photoId] = entity.toDomain()
                }
            }
        }

        mergedById.values.sortedBy { it.rowIndex }
    }

    /**
     * Retries uploading any locally saved photos that were captured offline.
     */
    suspend fun flushUnsyncedPhotos(adminUid: String) = withContext(Dispatchers.IO) {
        if (adminUid.isBlank()) return@withContext
        val unsynced = dao.getUnsynced()
        for (item in unsynced) {
            val file = File(item.localFilePath)
            if (!file.exists()) {
                dao.deleteById(item.photoId)
                continue
            }
            val bytes = file.readBytes()
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val res = firestoreRepo.uploadAuditPhoto(adminUid, item.toDomain(b64), b64)
            if (res.isSuccess) dao.markCloudSynced(item.photoId)
        }
    }

    /**
     * Prepares Drive upload items for unbacked-up audit photos of a ticket.
     */
    suspend fun buildDriveUploadItemsForTicket(
        adminUid: String,
        ticketId: String,
        depositorName: String
    ): List<DriveAuditPhotoUploadItem> = withContext(Dispatchers.IO) {
        // Ensure remote photos are hydrated locally first
        loadPhotosForTicket(adminUid, ticketId, employeeUidFilter = null)
        val pending = dao.getUnbackedUpForDrive(ticketId)
        val datePrefix = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val safeDepositor = depositorName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24).ifBlank { "Nota" }

        pending.mapNotNull { entity ->
            val file = File(entity.localFilePath)
            if (!file.exists()) return@mapNotNull null
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@mapNotNull null
            val weightStr = WeighingCalculator.formatKg(entity.weightKg).replace('.', '_')
            DriveAuditPhotoUploadItem(
                photoId = entity.photoId,
                fileName = "${datePrefix}_${safeDepositor}_Karung${entity.rowIndex + 1}_${weightStr}kg.webp",
                webpBytes = bytes
            )
        }
    }

    suspend fun markDriveBackedUp(photoIds: List<String>) = withContext(Dispatchers.IO) {
        if (photoIds.isNotEmpty()) dao.markDriveBackedUp(photoIds)
    }

    /**
     * 45-Day Automatic Purge (Local WebP files + Room rows + Firestore auditPhotos).
     */
    suspend fun purgeOlderThan45Days(adminUid: String): Int = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - RETENTION_MILLIS
        val expiredLocal = dao.getOlderThan(cutoff)
        var purgedCount = 0

        expiredLocal.forEach { entity ->
            runCatching { File(entity.localFilePath).delete() }
            purgedCount++
        }
        if (expiredLocal.isNotEmpty()) {
            dao.deleteByIds(expiredLocal.map { it.photoId })
        }

        // Also sweep any orphaned files in filesDir/audit_photos older than 45 days
        photoDir().listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                if (runCatching { file.delete() }.getOrDefault(false)) purgedCount++
            }
        }

        if (adminUid.isNotBlank()) {
            val cloudPurged = firestoreRepo.purgeExpiredAuditPhotos(adminUid, cutoff).getOrDefault(0)
            purgedCount += cloudPurged
        }
        purgedCount
    }
}
