package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.AdminTargetSelection
import com.example.domain.SessionConfig
import com.example.domain.UserRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "timbang_gudang_session")

class SessionPreferences(private val context: Context) {

    private object Keys {
        val ROLE = stringPreferencesKey("role")
        val PAIRED_ADMIN_UID = stringPreferencesKey("paired_admin_uid")
        val PAIRED_ADMIN_EMAIL = stringPreferencesKey("paired_admin_email")
        val WORKSPACE_NAME = stringPreferencesKey("workspace_name")
        val DEVICE_LABEL = stringPreferencesKey("device_label")
        val LAN_SECRET = stringPreferencesKey("lan_secret")
        val PAIRING_KEY = stringPreferencesKey("pairing_key")
        val DRIVE_FOLDER_ID = stringPreferencesKey("drive_folder_id")
        val SPREADSHEET_ID = stringPreferencesKey("spreadsheet_id")
        val AUTO_SYNC_SHEETS = booleanPreferencesKey("auto_sync_sheets")
        val LAST_ALERT_TARGET_ALL = booleanPreferencesKey("last_alert_target_all")
        val LAST_ALERT_TARGET_UIDS = stringSetPreferencesKey("last_alert_target_uids")
    }

    val sessionFlow: Flow<SessionConfig> = context.sessionDataStore.data.map { prefs ->
        val role = UserRole.entries.firstOrNull { it.name == prefs[Keys.ROLE] } ?: UserRole.NONE
        SessionConfig(
            role = role,
            pairedAdminUid = prefs[Keys.PAIRED_ADMIN_UID].orEmpty(),
            pairedAdminEmail = prefs[Keys.PAIRED_ADMIN_EMAIL].orEmpty(),
            workspaceName = prefs[Keys.WORKSPACE_NAME] ?: "Timbang Gudang",
            deviceLabel = prefs[Keys.DEVICE_LABEL].orEmpty(),
            lanSecret = prefs[Keys.LAN_SECRET].orEmpty(),
            pairingKey = prefs[Keys.PAIRING_KEY].orEmpty(),
            driveFolderId = prefs[Keys.DRIVE_FOLDER_ID].orEmpty(),
            spreadsheetId = prefs[Keys.SPREADSHEET_ID].orEmpty(),
            autoSyncSheets = prefs[Keys.AUTO_SYNC_SHEETS] ?: true
        )
    }

    val lastAdminTargetSelectionFlow: Flow<AdminTargetSelection> = context.sessionDataStore.data.map { prefs ->
        val isAll = prefs[Keys.LAST_ALERT_TARGET_ALL] ?: true
        val uids = prefs[Keys.LAST_ALERT_TARGET_UIDS]
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()
        if (isAll || uids.isEmpty()) {
            AdminTargetSelection(selectAll = true, selectedUids = emptySet())
        } else {
            AdminTargetSelection(selectAll = false, selectedUids = uids)
        }
    }

    suspend fun current(): SessionConfig = sessionFlow.first()

    suspend fun saveLastAdminTargetSelection(selection: AdminTargetSelection) {
        context.sessionDataStore.edit { prefs ->
            prefs[Keys.LAST_ALERT_TARGET_ALL] = selection.selectAll
            if (selection.selectAll) {
                prefs.remove(Keys.LAST_ALERT_TARGET_UIDS)
            } else {
                prefs[Keys.LAST_ALERT_TARGET_UIDS] = selection.selectedUids
            }
        }
    }

    suspend fun saveAdminRole(workspaceName: String = "Timbang Gudang") {
        context.sessionDataStore.edit { prefs ->
            prefs[Keys.ROLE] = UserRole.ADMIN.name
            prefs[Keys.WORKSPACE_NAME] = workspaceName
        }
    }

    suspend fun saveEmployeePairing(
        adminUid: String,
        adminEmail: String,
        workspaceName: String,
        deviceLabel: String,
        lanSecret: String,
        pairingKey: String
    ) {
        context.sessionDataStore.edit { prefs ->
            prefs[Keys.ROLE] = UserRole.EMPLOYEE.name
            prefs[Keys.PAIRED_ADMIN_UID] = adminUid
            prefs[Keys.PAIRED_ADMIN_EMAIL] = adminEmail
            prefs[Keys.WORKSPACE_NAME] = workspaceName
            prefs[Keys.DEVICE_LABEL] = deviceLabel
            prefs[Keys.LAN_SECRET] = lanSecret
            prefs[Keys.PAIRING_KEY] = pairingKey
        }
    }

    suspend fun saveDriveSheetsConfig(folderId: String, spreadsheetId: String) {
        context.sessionDataStore.edit { prefs ->
            prefs[Keys.DRIVE_FOLDER_ID] = folderId
            prefs[Keys.SPREADSHEET_ID] = spreadsheetId
        }
    }

    suspend fun setAutoSyncSheets(enabled: Boolean) {
        context.sessionDataStore.edit { prefs ->
            prefs[Keys.AUTO_SYNC_SHEETS] = enabled
        }
    }

    suspend fun clearSession() {
        context.sessionDataStore.edit { prefs ->
            prefs[Keys.ROLE] = UserRole.NONE.name
            prefs.remove(Keys.PAIRED_ADMIN_UID)
            prefs.remove(Keys.PAIRED_ADMIN_EMAIL)
            prefs.remove(Keys.DEVICE_LABEL)
            prefs.remove(Keys.LAN_SECRET)
            prefs.remove(Keys.PAIRING_KEY)
        }
    }

    suspend fun clearAll() {
        context.sessionDataStore.edit { prefs ->
            prefs.clear()
        }
    }
}
