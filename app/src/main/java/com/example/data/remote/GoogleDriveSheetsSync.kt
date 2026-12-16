package com.example.data.remote

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.domain.ApprovedTicket
import com.example.domain.Commodity
import com.example.domain.WeighingCalculator
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed interface DriveAuthState {
    data class Authorized(val accessToken: String) : DriveAuthState
    data class NeedsConsent(val pendingIntent: PendingIntent) : DriveAuthState
    data class Error(val message: String) : DriveAuthState
}

data class SheetsSyncResult(
    val folderId: String,
    val spreadsheetId: String,
    val syncedCount: Int,
    val message: String
)

data class DriveAuditPhotoUploadItem(
    val photoId: String,
    val fileName: String,
    val webpBytes: ByteArray
)

data class DrivePhotoBackupResult(
    val folderId: String,
    val uploadedPhotoIds: List<String>,
    val message: String
)

/**
 * Direct OAuth2 Google Drive v3 & Google Sheets v4 sync using Admin's personal Google account
 * with least-privilege scopes: drive.file and spreadsheets.
 */
class GoogleDriveSheetsSync(private val context: Context) {

    companion object {
        private const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        private const val SCOPE_SHEETS = "https://www.googleapis.com/auth/spreadsheets"
        private const val FOLDER_NAME = "Timbang Gudang"
        private const val AUDIT_PHOTOS_FOLDER_NAME = "Foto Audit Timbangan"
        private const val SHEET_TITLE = "Timbang Gudang - Data Operasional"
        private const val TAB_SUMMARY = "Ringkasan Harian & Komoditas"
        private const val TAB_APPROVED = "Riwayat Nota Approved"
        private const val TAB_COMMODITIES = "Daftar Jenis Barang"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun requestAuthorization(): DriveAuthState {
        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SCOPE_DRIVE_FILE), Scope(SCOPE_SHEETS)))
                .build()
            val result = Identity.getAuthorizationClient(context).authorize(request).await()
            if (result.hasResolution()) {
                val pi = result.pendingIntent
                if (pi != null) DriveAuthState.NeedsConsent(pi)
                else DriveAuthState.Error("Izin Google Drive/Sheets diperlukan.")
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) DriveAuthState.Authorized(token)
                else DriveAuthState.Error("Token akses Google Drive/Sheets kosong.")
            }
        } catch (e: Exception) {
            DriveAuthState.Error(e.localizedMessage ?: "Gagal meminta otorisasi Google Drive & Sheets.")
        }
    }

    fun extractTokenFromConsentResult(activity: Activity, data: Intent?): Result<String> {
        return try {
            val authResult = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (!token.isNullOrBlank()) Result.success(token)
            else Result.failure(IllegalStateException("Otorisasi Google Drive/Sheets dibatalkan."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncAllToDriveAndSheets(
        accessToken: String,
        existingFolderId: String,
        existingSpreadsheetId: String,
        approvedTickets: List<ApprovedTicket>,
        commodities: List<Commodity>
    ): Result<SheetsSyncResult> = withContext(Dispatchers.IO) {
        try {
            val folderId = ensureDriveFolder(accessToken, existingFolderId)
            val spreadsheetId = ensureSpreadsheetInFolder(accessToken, folderId, existingSpreadsheetId)

            // 1. Update Tab 1: Ringkasan Harian & Komoditas
            val summaryRows = buildSummaryRows(approvedTickets)
            overwriteSheetTab(accessToken, spreadsheetId, TAB_SUMMARY, summaryRows)

            // 2. Update Tab 2: Riwayat Nota Approved (no prices/rupiah)
            val approvedRows = buildApprovedRows(approvedTickets)
            overwriteSheetTab(accessToken, spreadsheetId, TAB_APPROVED, approvedRows)

            // 3. Update Tab 3: Daftar Jenis Barang
            val commodityRows = buildCommodityRows(commodities)
            overwriteSheetTab(accessToken, spreadsheetId, TAB_COMMODITIES, commodityRows)

            Result.success(
                SheetsSyncResult(
                    folderId = folderId,
                    spreadsheetId = spreadsheetId,
                    syncedCount = approvedTickets.size,
                    message = "Berhasil sinkron ${approvedTickets.size} nota & ${commodities.size} barang ke Google Sheets."
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun ensureDriveFolder(token: String, existingFolderId: String): String {
        if (existingFolderId.isNotBlank() && checkDriveFileExists(token, existingFolderId)) {
            return existingFolderId
        }
        val query = URLEncoder.encode(
            "name='$FOLDER_NAME' and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(searchReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val id = files.getJSONObject(0).optString("id")
                    if (id.isNotBlank()) return id
                }
            }
        }

        val createBody = JSONObject().apply {
            put("name", FOLDER_NAME)
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString().toRequestBody(JSON_MEDIA)

        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $token")
            .post(createBody)
            .build()
        client.newCall(createReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Gagal membuat folder Drive (${resp.code}): $bodyStr")
            return JSONObject(bodyStr).getString("id")
        }
    }

    private fun ensureSpreadsheetInFolder(token: String, folderId: String, existingSpreadsheetId: String): String {
        if (existingSpreadsheetId.isNotBlank() && checkDriveFileExists(token, existingSpreadsheetId)) {
            return existingSpreadsheetId
        }
        val query = URLEncoder.encode(
            "name='$SHEET_TITLE' and mimeType='application/vnd.google-apps.spreadsheet' and '$folderId' in parents and trashed=false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(searchReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val id = files.getJSONObject(0).optString("id")
                    if (id.isNotBlank()) return id
                }
            }
        }

        // Create Spreadsheet with all 3 required tabs
        val sheetsArray = JSONArray().apply {
            put(JSONObject().put("properties", JSONObject().put("title", TAB_SUMMARY)))
            put(JSONObject().put("properties", JSONObject().put("title", TAB_APPROVED)))
            put(JSONObject().put("properties", JSONObject().put("title", TAB_COMMODITIES)))
        }
        val createSheetBody = JSONObject().apply {
            put("properties", JSONObject().put("title", SHEET_TITLE))
            put("sheets", sheetsArray)
        }.toString().toRequestBody(JSON_MEDIA)

        val createReq = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets")
            .header("Authorization", "Bearer $token")
            .post(createSheetBody)
            .build()

        val spreadsheetId = client.newCall(createReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Gagal membuat Google Sheets (${resp.code}): $bodyStr")
            JSONObject(bodyStr).getString("spreadsheetId")
        }

        // Move spreadsheet into the Timbang Gudang Drive folder
        val moveReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$spreadsheetId?addParents=$folderId&fields=id,parents")
            .header("Authorization", "Bearer $token")
            .patch("{}".toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(moveReq).execute().close()

        return spreadsheetId
    }

    private fun checkDriveFileExists(token: String, fileId: String): Boolean {
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?fields=id,trashed")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val obj = JSONObject(resp.body?.string().orEmpty())
                !obj.optBoolean("trashed", false)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun overwriteSheetTab(token: String, spreadsheetId: String, tabName: String, rows: List<List<String>>) {
        val encodedRange = URLEncoder.encode("'$tabName'!A1:M", "UTF-8")
        // Clear existing range first
        val clearReq = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/$spreadsheetId/values/$encodedRange:clear")
            .header("Authorization", "Bearer $token")
            .post("{}".toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(clearReq).execute().close()

        val valuesJson = JSONArray()
        for (row in rows) {
            val rowJson = JSONArray()
            row.forEach { rowJson.put(it) }
            valuesJson.put(rowJson)
        }
        val updateBody = JSONObject().apply {
            put("range", "'$tabName'!A1")
            put("majorDimension", "ROWS")
            put("values", valuesJson)
        }.toString().toRequestBody(JSON_MEDIA)

        val putRange = URLEncoder.encode("'$tabName'!A1", "UTF-8")
        val updateReq = Request.Builder()
            .url("https://sheets.googleapis.com/v4/spreadsheets/$spreadsheetId/values/$putRange?valueInputOption=USER_ENTERED")
            .header("Authorization", "Bearer $token")
            .put(updateBody)
            .build()
        client.newCall(updateReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gagal menulis tab $tabName (${resp.code}): ${resp.body?.string().orEmpty()}")
            }
        }
    }

    private fun buildSummaryRows(tickets: List<ApprovedTicket>): List<List<String>> {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val rows = mutableListOf(
            listOf("Tanggal", "Jenis Barang", "Jumlah Nota", "Total Karung", "Total Bruto (kg)", "Total Potongan (kg)", "Total Netto (kg)")
        )
        val grouped = tickets.groupBy { Pair(dayFmt.format(Date(it.approvedAtMillis)), it.commodityName) }
            .toSortedMap(compareByDescending<Pair<String, String>> { it.first }.thenBy { it.second })

        for ((key, list) in grouped) {
            val totalSacks = list.sumOf { it.totalSacks }
            val bruto = WeighingCalculator.round1(list.sumOf { it.totalBrutoKg })
            val totalDed = WeighingCalculator.round1(list.sumOf { it.sackTareKg + it.moistureDeductionKg + it.impurityDeductionKg })
            val netto = WeighingCalculator.round1(list.sumOf { it.nettoKg })
            rows.add(
                listOf(
                    key.first,
                    key.second,
                    list.size.toString(),
                    totalSacks.toString(),
                    WeighingCalculator.formatKg(bruto),
                    WeighingCalculator.formatKg(totalDed),
                    WeighingCalculator.formatKg(netto)
                )
            )
        }
        return rows
    }

    private fun buildApprovedRows(tickets: List<ApprovedTicket>): List<List<String>> {
        val tsFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val rows = mutableListOf(
            listOf(
                "ID Nota",
                "Tanggal & Jam",
                "Nama / Penyetor",
                "Jenis Barang",
                "Mode",
                "Jumlah Karung",
                "Total Bruto (kg)",
                "Pot. Karung (kg)",
                "Pot. Kadar Air (kg)",
                "Pot. Kotoran (kg)",
                "Berat Bersih / Netto (kg)",
                "Penimbang",
                "Catatan Admin"
            )
        )
        for (t in tickets) {
            rows.add(
                listOf(
                    t.id,
                    tsFmt.format(Date(t.approvedAtMillis)),
                    t.depositorName,
                    t.commodityName,
                    t.mode.label,
                    t.totalSacks.toString(),
                    WeighingCalculator.formatKg(t.totalBrutoKg),
                    WeighingCalculator.formatKg(t.sackTareKg),
                    WeighingCalculator.formatKg(t.moistureDeductionKg),
                    WeighingCalculator.formatKg(t.impurityDeductionKg),
                    WeighingCalculator.formatKg(t.nettoKg),
                    t.weigherName,
                    t.adminNote
                )
            )
        }
        return rows
    }

    private fun buildCommodityRows(commodities: List<Commodity>): List<List<String>> {
        val rows = mutableListOf(
            listOf("ID", "Nama Barang", "Batas 1 Karung (kg)", "Potongan Karung Otomatis (kg)")
        )
        for (c in commodities) {
            rows.add(
                listOf(
                    c.id,
                    c.name,
                    WeighingCalculator.formatKg(c.sackThresholdKg),
                    WeighingCalculator.formatKg(c.autoSackTareKg)
                )
            )
        }
        return rows
    }

    suspend fun backupAuditPhotosToDrive(
        accessToken: String,
        existingRootFolderId: String,
        items: List<DriveAuditPhotoUploadItem>
    ): Result<DrivePhotoBackupResult> = withContext(Dispatchers.IO) {
        try {
            if (items.isEmpty()) {
                return@withContext Result.success(
                    DrivePhotoBackupResult(
                        folderId = existingRootFolderId,
                        uploadedPhotoIds = emptyList(),
                        message = "Semua foto audit sudah di-backup ke Google Drive."
                    )
                )
            }
            val rootFolderId = ensureDriveFolder(accessToken, existingRootFolderId)
            val photosFolderId = ensureSubFolder(accessToken, rootFolderId, AUDIT_PHOTOS_FOLDER_NAME)
            val uploadedIds = mutableListOf<String>()

            for (item in items) {
                val ok = uploadWebpMultipart(
                    token = accessToken,
                    parentFolderId = photosFolderId,
                    fileName = item.fileName,
                    webpBytes = item.webpBytes
                )
                if (ok) uploadedIds.add(item.photoId)
            }

            Result.success(
                DrivePhotoBackupResult(
                    folderId = rootFolderId,
                    uploadedPhotoIds = uploadedIds,
                    message = "Berhasil backup ${uploadedIds.size}/${items.size} foto audit ke Google Drive ($AUDIT_PHOTOS_FOLDER_NAME)."
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun ensureSubFolder(token: String, parentFolderId: String, folderName: String): String {
        val query = URLEncoder.encode(
            "name='$folderName' and '$parentFolderId' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(searchReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val id = files.getJSONObject(0).optString("id")
                    if (id.isNotBlank()) return id
                }
            }
        }

        val createBody = JSONObject().apply {
            put("name", folderName)
            put("mimeType", "application/vnd.google-apps.folder")
            put("parents", JSONArray().put(parentFolderId))
        }.toString().toRequestBody(JSON_MEDIA)

        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $token")
            .post(createBody)
            .build()
        client.newCall(createReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gagal membuat subfolder Drive (${resp.code}): $bodyStr")
            }
            return JSONObject(bodyStr).getString("id")
        }
    }

    private fun uploadWebpMultipart(
        token: String,
        parentFolderId: String,
        fileName: String,
        webpBytes: ByteArray
    ): Boolean {
        val boundary = "timbang_webp_${System.currentTimeMillis()}"
        val metadataJson = JSONObject().apply {
            put("name", fileName)
            put("parents", JSONArray().put(parentFolderId))
            put("mimeType", "image/webp")
        }.toString()

        val prefix = buildString {
            append("--$boundary\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadataJson)
            append("\r\n--$boundary\r\n")
            append("Content-Type: image/webp\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

        val combined = ByteArray(prefix.size + webpBytes.size + suffix.size)
        System.arraycopy(prefix, 0, combined, 0, prefix.size)
        System.arraycopy(webpBytes, 0, combined, prefix.size, webpBytes.size)
        System.arraycopy(suffix, 0, combined, prefix.size + webpBytes.size, suffix.size)

        val body = combined.toRequestBody("multipart/related; boundary=$boundary".toMediaType())
        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()

        return client.newCall(req).execute().use { it.isSuccessful }
    }
}
