package com.example.viewmodel

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.os.SystemClock
import com.example.data.ai.ExtractionSource
import com.example.data.ai.InvoiceChecklistExtractor
import com.example.data.ai.ScaleLcdVisionReader
import com.example.data.ble.UniversalScaleManager
import com.example.data.camera.AuditPhotoRepository
import com.example.data.camera.Lcd7SegmentPreprocessor
import com.example.data.export.BackupExportManager
import com.example.data.lan.LanAlertManager
import com.example.data.local.AppDatabase
import com.example.data.local.ApprovedTicketEntity
import com.example.data.local.CommodityEntity
import com.example.data.local.DraftTicketEntity
import com.example.data.local.OcrWeighPreferences
import com.example.data.local.SavedScalePreferences
import com.example.data.local.SessionPreferences
import com.example.BuildConfig
import com.example.data.remote.DriveAuthState
import com.example.data.remote.FirestoreRepository
import com.example.data.remote.GoogleDriveSheetsSync
import android.graphics.Bitmap
import android.provider.OpenableColumns
import com.example.domain.AdminTargetSelection
import com.example.domain.AppUpdateConfig
import com.example.domain.ApprovedTicket
import com.example.domain.AuditCaptureSource
import com.example.domain.AuditPhotoRecord
import com.example.domain.AutoWeighConfig
import com.example.domain.AutoWeighRuntimeState
import com.example.domain.AutoWeighStateMachine
import com.example.domain.BleConnectionStatus
import com.example.domain.BleScaleUiState
import com.example.domain.BookKeeperCsvParser
import com.example.domain.Commodity
import com.example.domain.DefaultCommodities
import com.example.domain.EmployeeAutoRoiLearner
import com.example.domain.GlobalOcrExemplar
import com.example.domain.GlobalOcrStats
import com.example.domain.LanAlert
import com.example.domain.LanPeer
import com.example.domain.MacAddressUtils
import com.example.domain.NormalizedRect
import com.example.domain.NotaMode
import com.example.domain.OcrHistoricalLearningEngine
import com.example.domain.OcrLearningProfile
import com.example.domain.OcrVisionVerifyState
import com.example.domain.OcrVisualExemplarMatcher
import com.example.domain.OcrWeighConfig
import com.example.domain.OcrWeighMode
import com.example.domain.OrderChecklistItem
import com.example.domain.WorkspaceCameraPolicy
import com.example.domain.PairedDevice
import com.example.domain.ParsedCsvPreview
import com.example.domain.PendingTicket
import com.example.domain.PlayTestingTrack
import com.example.domain.SavedScale
import com.example.domain.ScaleDivisorMode
import com.example.domain.SessionConfig
import com.example.domain.StockCategory
import com.example.domain.StockCategoryOverrides
import com.example.domain.StockItem
import com.example.domain.StockMeta
import com.example.domain.StockStatus
import com.example.domain.UserRole
import com.example.domain.WeighingCalculator
import com.example.domain.WeightDecimalPrecision
import com.example.domain.WorkspaceInfo
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

data class PendingSharedInvoiceState(
    val sessionId: String = UUID.randomUUID().toString(),
    val previewBitmap: Bitmap? = null,
    val compressedBase64: String = "",
    val isExtracting: Boolean = false,
    val extractionError: String? = null,
    val extractionSource: ExtractionSource? = null,
    val cloudFallbackNotice: String? = null,
    val invoiceNumber: String = "",
    val recipientName: String = "",
    val extractedItems: List<OrderChecklistItem> = emptyList(),
    val extractionVersion: Int = 0,
    val isFromExternalShare: Boolean = false
)

data class PendingCsvImportState(
    val preview: ParsedCsvPreview,
    val isFromExternalShare: Boolean = false
)

sealed interface AccountDeletionState {
    data object Idle : AccountDeletionState
    data class InProgress(val stepMessage: String) : AccountDeletionState
    data class Error(val message: String) : AccountDeletionState
}

class TimbangViewModel(
    private val appContext: Context,
    private val currentUserId: String,
    private val firestoreRepo: FirestoreRepository,
    private val database: AppDatabase,
    private val sessionPrefs: SessionPreferences,
    private val driveSheetsSync: GoogleDriveSheetsSync,
    private val lanAlertManager: LanAlertManager,
    private val invoiceExtractor: InvoiceChecklistExtractor = InvoiceChecklistExtractor(),
    private val scaleVisionReader: ScaleLcdVisionReader = ScaleLcdVisionReader(),
    private val savedScalePrefs: SavedScalePreferences = SavedScalePreferences(appContext),
    private val ocrWeighPrefs: OcrWeighPreferences = OcrWeighPreferences(appContext),
    private val auditPhotoRepo: AuditPhotoRepository = AuditPhotoRepository(
        context = appContext,
        dao = database.auditPhotoDao(),
        firestoreRepo = firestoreRepo
    ),
    scaleManagerOverride: UniversalScaleManager? = null
) : ViewModel() {

    private val alexaScaleManager: UniversalScaleManager = scaleManagerOverride ?: UniversalScaleManager(
        context = appContext,
        onProtocolPersisted = { scaleId, serviceUuid, charUuid ->
            viewModelScope.launch {
                savedScalePrefs.persistDetectedProtocol(scaleId, serviceUuid, charUuid)
            }
        }
    )

    val sessionConfig: StateFlow<SessionConfig> = sessionPrefs.sessionFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SessionConfig())

    val ocrWeighConfig: StateFlow<OcrWeighConfig> = ocrWeighPrefs.configFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OcrWeighConfig())

    private val _localOcrShard = MutableStateFlow(OcrLearningProfile())
    private val _remoteGlobalShards = MutableStateFlow<List<OcrLearningProfile>>(emptyList())

    private val _ocrLearningProfile = MutableStateFlow(OcrLearningProfile())
    val ocrLearningProfile: StateFlow<OcrLearningProfile> = _ocrLearningProfile.asStateFlow()

    private val _globalOcrExemplars = MutableStateFlow<List<GlobalOcrExemplar>>(emptyList())
    val globalOcrExemplars: StateFlow<List<GlobalOcrExemplar>> = _globalOcrExemplars.asStateFlow()

    private val _globalOcrStats = MutableStateFlow(GlobalOcrStats())
    val globalOcrStats: StateFlow<GlobalOcrStats> = _globalOcrStats.asStateFlow()

    private val _workspaceCameraPolicy = MutableStateFlow(WorkspaceCameraPolicy())
    val workspaceCameraPolicy: StateFlow<WorkspaceCameraPolicy> = _workspaceCameraPolicy.asStateFlow()

    private val _autoLearnedEmployeeRoi = MutableStateFlow<NormalizedRect?>(null)
    val autoLearnedEmployeeRoi: StateFlow<NormalizedRect?> = _autoLearnedEmployeeRoi.asStateFlow()

    private var employeeAutoRoiLearner = EmployeeAutoRoiLearner()

    private val _ocrVisionVerifyState = MutableStateFlow<OcrVisionVerifyState>(OcrVisionVerifyState.Idle)
    val ocrVisionVerifyState: StateFlow<OcrVisionVerifyState> = _ocrVisionVerifyState.asStateFlow()

    private val _isBackingUpPhotosDrive = MutableStateFlow(false)
    val isBackingUpPhotosDrive: StateFlow<Boolean> = _isBackingUpPhotosDrive.asStateFlow()

    private val _autoWeighRuntime = MutableStateFlow(AutoWeighRuntimeState())
    private val _isWeighingBleModeActive = MutableStateFlow(false)

    val bleUiState: StateFlow<BleScaleUiState> = combine(
        savedScalePrefs.snapshotFlow,
        alexaScaleManager.runtimeState,
        _autoWeighRuntime
    ) { stored, runtime, autoWeighRt ->
        val active = stored.scales.firstOrNull { it.id == stored.activeScaleId }
            ?: stored.scales.firstOrNull()
        BleScaleUiState(
            savedScales = stored.scales,
            activeScaleId = active?.id,
            connectionStatus = runtime.connectionStatus,
            liveReading = runtime.liveReading,
            lastRawText = runtime.lastRawText,
            activeServiceUuid = runtime.activeServiceUuid ?: active?.serviceUuid,
            activeCharacteristicUuid = runtime.activeCharacteristicUuid ?: active?.notifyCharacteristicUuid,
            probingStatusText = runtime.probingStatusText,
            autoFillEnabled = stored.autoFillEnabled,
            decimalPrecision = stored.decimalPrecision,
            autoWeighConfig = stored.autoWeighConfig,
            autoWeighRuntime = autoWeighRt,
            isScanning = runtime.isScanning,
            discoveredDevices = runtime.discoveredDevices,
            errorMessage = runtime.errorMessage
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BleScaleUiState())

    val localCommodities: StateFlow<List<Commodity>> = database.commodityDao().observeAll()
        .map { list -> if (list.isEmpty()) DefaultCommodities.list else list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DefaultCommodities.list)

    val approvedHistory: StateFlow<List<ApprovedTicket>> = database.approvedTicketDao()
        .observeForAdmin(currentUserId)
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _workspaceInfo = MutableStateFlow<WorkspaceInfo?>(null)
    val workspaceInfo: StateFlow<WorkspaceInfo?> = _workspaceInfo.asStateFlow()

    private val _remoteCommodities = MutableStateFlow<List<Commodity>>(DefaultCommodities.list)
    val commodities: StateFlow<List<Commodity>> = _remoteCommodities.asStateFlow()

    private val _pendingTickets = MutableStateFlow<List<PendingTicket>>(emptyList())
    val pendingTickets: StateFlow<List<PendingTicket>> = _pendingTickets.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<PairedDevice>>(emptyList())
    val pairedDevices: StateFlow<List<PairedDevice>> = _pairedDevices.asStateFlow()

    private val _adminAlerts = MutableStateFlow<List<LanAlert>>(emptyList())
    val adminAlerts: StateFlow<List<LanAlert>> = _adminAlerts.asStateFlow()

    private val _activeInterruptAlert = MutableStateFlow<LanAlert?>(null)
    val activeInterruptAlert: StateFlow<LanAlert?> = _activeInterruptAlert.asStateFlow()

    private val _activeQuietOrderView = MutableStateFlow<LanAlert?>(null)
    val activeQuietOrderView: StateFlow<LanAlert?> = _activeQuietOrderView.asStateFlow()

    private val _employeeRecentOrders = MutableStateFlow<List<LanAlert>>(emptyList())
    val employeeRecentOrders: StateFlow<List<LanAlert>> = _employeeRecentOrders.asStateFlow()

    private val _pendingSharedInvoice = MutableStateFlow<PendingSharedInvoiceState?>(null)
    val pendingSharedInvoice: StateFlow<PendingSharedInvoiceState?> = _pendingSharedInvoice.asStateFlow()

    private val _stockMeta = MutableStateFlow(StockMeta())
    val stockMeta: StateFlow<StockMeta> = _stockMeta.asStateFlow()

    private val _stockItems = MutableStateFlow<List<StockItem>>(emptyList())
    val stockItems: StateFlow<List<StockItem>> = _stockItems.asStateFlow()

    private val _stockOverrides = MutableStateFlow(StockCategoryOverrides())
    val stockOverrides: StateFlow<StockCategoryOverrides> = _stockOverrides.asStateFlow()

    private val _pendingCsvImport = MutableStateFlow<PendingCsvImportState?>(null)
    val pendingCsvImport: StateFlow<PendingCsvImportState?> = _pendingCsvImport.asStateFlow()

    private val _appUpdateConfig = MutableStateFlow(AppUpdateConfig())
    val appUpdateConfig: StateFlow<AppUpdateConfig> = _appUpdateConfig.asStateFlow()

    private val _dismissedUpdatePushId = MutableStateFlow("")
    val dismissedUpdatePushId: StateFlow<String> = _dismissedUpdatePushId.asStateFlow()

    private val _isDeviceRevoked = MutableStateFlow(false)
    val isDeviceRevoked: StateFlow<Boolean> = _isDeviceRevoked.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isSyncingSheets = MutableStateFlow(false)
    val isSyncingSheets: StateFlow<Boolean> = _isSyncingSheets.asStateFlow()

    private val _pendingDriveConsent = MutableStateFlow<PendingIntent?>(null)
    val pendingDriveConsent: StateFlow<PendingIntent?> = _pendingDriveConsent.asStateFlow()

    val lanPeers: StateFlow<List<LanPeer>> = lanAlertManager.discoveredPeers
    val isScanningLan: StateFlow<Boolean> = lanAlertManager.isScanning

    private val _adminTargetSelection = MutableStateFlow(AdminTargetSelection())
    val adminTargetSelection: StateFlow<AdminTargetSelection> = _adminTargetSelection.asStateFlow()

    private val acknowledgedAlertIds = mutableSetOf<String>()
    private var roleJobs = mutableListOf<Job>()
    private var invoiceExtractionJob: Job? = null
    private var ocrProfileSyncJob: Job? = null
    private var ocrVisionVerifyJob: Job? = null
    private var lastExemplarUploadRealtimeMs: Long = 0L
    private var pendingAutoSyncAfterConsent = false
    private var pendingDrivePhotoBackupAfterConsent: Pair<String, String>? = null
    @Volatile
    private var suppressRoleRebind = false

    init {
        viewModelScope.launch {
            seedLocalCommoditiesIfEmpty()
        }
        viewModelScope.launch {
            ocrWeighPrefs.cachedLearningProfileFlow.collect { cached ->
                if (cached.totalLearnedSamples > 0 || cached.tokenCorrections.isNotEmpty()) {
                    _localOcrShard.value = _localOcrShard.value.mergeWith(cached)
                    recomputeActiveGlobalOcrModel()
                }
            }
        }
        viewModelScope.launch {
            ocrWeighPrefs.cachedGlobalProfileFlow.collect { cachedGlobal ->
                if (cachedGlobal.totalLearnedSamples > 0 && _remoteGlobalShards.value.isEmpty()) {
                    _ocrLearningProfile.value = _ocrLearningProfile.value.mergeWith(cachedGlobal)
                }
            }
        }
        viewModelScope.launch {
            ocrWeighPrefs.cachedGlobalExemplarsFlow.collect { cachedEx ->
                if (cachedEx.isNotEmpty() && _globalOcrExemplars.value.isEmpty()) {
                    _globalOcrExemplars.value = cachedEx
                    _globalOcrStats.value = _globalOcrStats.value.copy(exemplarCount = cachedEx.size)
                }
            }
        }
        viewModelScope.launch {
            ocrWeighPrefs.cachedCameraPolicyFlow.collect { cachedPolicy ->
                if (_workspaceCameraPolicy.value.updatedAtMillis == 0L) {
                    _workspaceCameraPolicy.value = cachedPolicy
                }
            }
        }
        viewModelScope.launch {
            ocrWeighPrefs.autoLearnedRoiFlow.collect { savedAutoRoi ->
                if (savedAutoRoi != null && _autoLearnedEmployeeRoi.value == null) {
                    _autoLearnedEmployeeRoi.value = savedAutoRoi
                    employeeAutoRoiLearner = EmployeeAutoRoiLearner(savedAutoRoi)
                }
            }
        }
        viewModelScope.launch {
            runCatching { sessionPrefs.lastAdminTargetSelectionFlow.first() }.onSuccess { saved ->
                val availableUids = AdminTargetSelection.buildRecipientOptions(_pairedDevices.value, lanPeers.value)
                    .map { it.employeeUid }
                    .toSet()
                _adminTargetSelection.value = if (availableUids.isNotEmpty()) {
                    saved.reconcileSavedWithAvailable(availableUids)
                } else {
                    saved
                }
            }
        }
        viewModelScope.launch {
            sessionPrefs.sessionFlow.collect { cfg ->
                rebindRoleListeners(cfg)
            }
        }
        startAutoWeighStateMachineLoop()
    }

    private fun startAutoWeighStateMachineLoop() {
        // Immediate reaction on every incoming weight packet (catches rapid fluctuation immediately)
        viewModelScope.launch {
            alexaScaleManager.runtimeState
                .map { it.liveReading }
                .distinctUntilChanged()
                .collect {
                    stepAutoWeigh(deltaMs = 0L)
                }
        }
        // Periodic 100ms ticker for smooth stability countdown & 500ms zero-reset confirmation
        viewModelScope.launch {
            var lastTickMs = SystemClock.elapsedRealtime()
            while (isActive) {
                delay(100L)
                val nowMs = SystemClock.elapsedRealtime()
                val delta = (nowMs - lastTickMs).coerceIn(0L, 500L)
                lastTickMs = nowMs
                stepAutoWeigh(deltaMs = delta)
            }
        }
    }

    private fun stepAutoWeigh(deltaMs: Long) {
        val ui = bleUiState.value
        val activeWeighing = _isWeighingBleModeActive.value
        val isConnected = ui.connectionStatus == BleConnectionStatus.CONNECTED && ui.liveReading != null
        val liveKg = ui.liveReading?.weightKg ?: 0.0
        val effectiveConfig = if (activeWeighing) {
            ui.autoWeighConfig
        } else {
            ui.autoWeighConfig.copy(autoWeighEnabled = false)
        }
        val output = AutoWeighStateMachine.step(
            currentState = _autoWeighRuntime.value,
            liveWeightKg = liveKg,
            isConnected = isConnected,
            config = effectiveConfig,
            precision = ui.decimalPrecision,
            deltaMs = deltaMs
        )
        if (output.nextState != _autoWeighRuntime.value) {
            _autoWeighRuntime.value = output.nextState
        }
    }

    private suspend fun seedLocalCommoditiesIfEmpty() {
        val existing = database.commodityDao().getAllOnce()
        if (existing.isEmpty()) {
            database.commodityDao().upsertAll(DefaultCommodities.list.map { CommodityEntity.fromDomain(it) })
        } else {
            _remoteCommodities.value = existing.map { it.toDomain() }
        }
    }

    private fun cancelRoleJobs() {
        roleJobs.forEach { it.cancel() }
        roleJobs.clear()
        lanAlertManager.stopAdminLanDiscovery()
        lanAlertManager.stopEmployeeLanReceiver()
    }

    private fun rebindRoleListeners(cfg: SessionConfig) {
        if (suppressRoleRebind) return
        cancelRoleJobs()
        _isDeviceRevoked.value = false
        if (currentUserId.isBlank()) return

        when (cfg.role) {
            UserRole.ADMIN -> {
                startAdminBindings()
                launchAuditPhotoMaintenance(currentUserId)
                launchOcrLearningBindings(currentUserId)
            }
            UserRole.EMPLOYEE -> {
                if (cfg.pairedAdminUid.isNotBlank()) {
                    startEmployeeBindings(cfg)
                    launchAuditPhotoMaintenance(cfg.pairedAdminUid)
                    launchOcrLearningBindings(cfg.pairedAdminUid)
                }
            }
            UserRole.NONE -> Unit
        }
    }

    private fun launchAuditPhotoMaintenance(targetAdminUid: String) {
        roleJobs += viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                auditPhotoRepo.purgeOlderThan45Days(targetAdminUid)
                auditPhotoRepo.flushUnsyncedPhotos(targetAdminUid)
            }
        }
    }

    private fun recomputeActiveGlobalOcrModel() {
        val remoteShards = _remoteGlobalShards.value
        val localShard = _localOcrShard.value
        val mergedGlobal = OcrVisualExemplarMatcher.mergeGlobalShards(
            remoteShards = remoteShards,
            localShard = localShard
        )
        _ocrLearningProfile.value = mergedGlobal
        _globalOcrStats.value = _globalOcrStats.value.copy(
            contributorCount = maxOf(remoteShards.size, if (localShard.totalLearnedSamples > 0) 1 else 0),
            totalGlobalSamples = mergedGlobal.totalLearnedSamples,
            exemplarCount = _globalOcrExemplars.value.size
        )
    }

    private fun launchOcrLearningBindings(targetAdminUid: String) {
        // 1. Live Admin-controlled Workspace Camera Policy (Employee hide/lock & Global OCR opt-out)
        roleJobs += viewModelScope.launch {
            firestoreRepo.observeWorkspaceCameraPolicy(targetAdminUid)
                .catch { /* Keep cached policy offline */ }
                .collect { policy ->
                    _workspaceCameraPolicy.value = policy
                    withContext(Dispatchers.IO) {
                        runCatching { ocrWeighPrefs.saveCachedCameraPolicy(policy) }
                    }
                }
        }

        // 2. Global Cloud OCR Community Shards (used fully by ALL app users)
        roleJobs += viewModelScope.launch {
            firestoreRepo.observeGlobalOcrShards(limitCount = 50L)
                .catch { /* Offline cache remains active */ }
                .collect { shards ->
                    _remoteGlobalShards.value = shards
                    recomputeActiveGlobalOcrModel()
                    _globalOcrStats.value = _globalOcrStats.value.copy(
                        isSynced = true,
                        lastSyncedMillis = System.currentTimeMillis()
                    )
                    withContext(Dispatchers.IO) {
                        runCatching { ocrWeighPrefs.saveCachedGlobalProfile(_ocrLearningProfile.value) }
                    }
                }
        }

        // 3. Global Cloud Visual LCD Exemplars (display crop + ground-truth weight for on-device & Gemini Vision few-shot)
        roleJobs += viewModelScope.launch {
            firestoreRepo.observeGlobalOcrExemplars(limitCount = 40L)
                .catch { /* Offline cache remains active */ }
                .collect { exemplars ->
                    _globalOcrExemplars.value = exemplars
                    _globalOcrStats.value = _globalOcrStats.value.copy(
                        exemplarCount = exemplars.size,
                        isSynced = true,
                        lastSyncedMillis = System.currentTimeMillis()
                    )
                    withContext(Dispatchers.IO) {
                        runCatching { ocrWeighPrefs.saveCachedGlobalExemplars(exemplars) }
                    }
                }
        }

        // 4. Legacy workspace OCR profile fallback merge into local shard
        roleJobs += viewModelScope.launch {
            firestoreRepo.observeOcrLearningProfile(targetAdminUid)
                .catch { /* Non-fatal if offline */ }
                .collect { remote ->
                    val mergedLocal = _localOcrShard.value.mergeWith(remote)
                    if (mergedLocal != _localOcrShard.value) {
                        _localOcrShard.value = mergedLocal
                        recomputeActiveGlobalOcrModel()
                    }
                }
        }

        // 5. Passive bootstrap from historical Approved + Pending weighing tickets (using normalized commodity name)
        roleJobs += viewModelScope.launch {
            combine(approvedHistory, pendingTickets) { approved, pending ->
                val map = LinkedHashMap<String, MutableList<Double>>()
                approved.forEach { t ->
                    val key = OcrVisualExemplarMatcher.normalizeCommodityKey(t.commodityName).ifBlank { t.commodityId }
                    if (key.isNotBlank() && t.weights.isNotEmpty()) {
                        map.getOrPut(key) { mutableListOf() }.addAll(t.weights)
                    }
                }
                pending.forEach { t ->
                    val key = OcrVisualExemplarMatcher.normalizeCommodityKey(t.commodityName).ifBlank { t.commodityId }
                    if (key.isNotBlank() && t.weights.isNotEmpty()) {
                        map.getOrPut(key) { mutableListOf() }.addAll(t.weights)
                    }
                }
                map
            }.collect { weightsByCommodity ->
                if (weightsByCommodity.isEmpty()) return@collect
                val currentLocal = _localOcrShard.value
                val bootstrapped = OcrHistoricalLearningEngine.bootstrapFromHistoricalTickets(
                    current = currentLocal,
                    weightsByCommodity = weightsByCommodity
                )
                if (bootstrapped.totalLearnedSamples > currentLocal.totalLearnedSamples ||
                    bootstrapped.commodityPriors != currentLocal.commodityPriors
                ) {
                    _localOcrShard.value = bootstrapped
                    recomputeActiveGlobalOcrModel()
                    scheduleOcrProfilePersistence(targetAdminUid, bootstrapped)
                }
            }
        }
    }

    private fun scheduleOcrProfilePersistence(targetAdminUid: String, localShard: OcrLearningProfile) {
        ocrProfileSyncJob?.cancel()
        ocrProfileSyncJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching { ocrWeighPrefs.saveCachedLearningProfile(localShard) }
            runCatching { ocrWeighPrefs.saveCachedGlobalProfile(_ocrLearningProfile.value) }
            delay(1_800L) // Debounce rapid consecutive sack inputs into one Firestore write
            if (targetAdminUid.isNotBlank()) {
                firestoreRepo.saveOcrLearningProfile(targetAdminUid, localShard)
            }
            if (_workspaceCameraPolicy.value.globalOcrContributeEnabled) {
                firestoreRepo.saveOwnGlobalOcrShard(localShard)
            }
        }
    }

    private fun startAdminBindings() {
        // Ensure workspace exists in Firestore & mirror cloud approved tickets locally
        roleJobs += viewModelScope.launch {
            firestoreRepo.ensureAdminWorkspace().onSuccess { ws ->
                _workspaceInfo.value = ws
                sessionPrefs.saveAdminRole(ws.workspaceName)
            }.onFailure { err ->
                postStatus("Gagal inisialisasi ruang kerja: ${err.localizedMessage}")
            }
            firestoreRepo.fetchAdminApprovedTickets(currentUserId).onSuccess { cloudList ->
                if (cloudList.isNotEmpty()) {
                    val localMap = database.approvedTicketDao().getAllForAdmin(currentUserId).associateBy { it.id }
                    val merged = cloudList.map { c ->
                        val local = localMap[c.id]
                        ApprovedTicketEntity.fromDomain(c.copy(sheetsSynced = local?.sheetsSynced ?: false))
                    }
                    database.approvedTicketDao().upsertAll(merged)
                }
            }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeAdminWorkspace(currentUserId)
                .catch { handleFlowError(it, "ruang kerja") }
                .collect { ws -> if (ws != null) _workspaceInfo.value = ws }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeCommodityCatalog(currentUserId)
                .catch { handleFlowError(it, "jenis barang") }
                .collect { items ->
                    _remoteCommodities.value = items
                    database.commodityDao().deleteAll()
                    database.commodityDao().upsertAll(items.map { CommodityEntity.fromDomain(it) })
                }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeAllPendingTickets(currentUserId)
                .catch { handleFlowError(it, "antrean timbangan") }
                .collect { _pendingTickets.value = it }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observePairedDevices(currentUserId)
                .catch { handleFlowError(it, "perangkat karyawan") }
                .collect { devices ->
                    _pairedDevices.value = devices
                    val currentSel = _adminTargetSelection.value
                    if (!currentSel.selectAll && currentSel.selectedUids.isNotEmpty()) {
                        val availableUids = AdminTargetSelection.buildRecipientOptions(devices, lanPeers.value)
                            .map { it.employeeUid }
                            .toSet()
                        if (availableUids.isNotEmpty()) {
                            val reconciled = currentSel.reconcileSavedWithAvailable(availableUids)
                            if (reconciled != currentSel) {
                                _adminTargetSelection.value = reconciled
                                viewModelScope.launch(Dispatchers.IO) {
                                    runCatching { sessionPrefs.saveLastAdminTargetSelection(reconciled) }
                                }
                            }
                        }
                    }
                }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeAdminAlerts(currentUserId)
                .catch { handleFlowError(it, "riwayat panggilan LAN") }
                .collect { _adminAlerts.value = it }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeStockMeta(currentUserId)
                .catch { handleFlowError(it, "pengaturan Buku Stok") }
                .collect { _stockMeta.value = it }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeAdminStockItems(currentUserId)
                .catch { handleFlowError(it, "Buku Stok") }
                .collect { _stockItems.value = it }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeStockCategoryOverrides(currentUserId)
                .catch { handleFlowError(it, "pengingat kategori stok") }
                .collect { _stockOverrides.value = it }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeAppUpdateConfig(currentUserId)
                .catch { handleFlowError(it, "pengaturan pembaruan aplikasi") }
                .collect { _appUpdateConfig.value = it }
        }

        lanAlertManager.startAdminLanDiscovery(currentUserId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startEmployeeBindings(cfg: SessionConfig) {
        val adminUid = cfg.pairedAdminUid
        roleJobs += viewModelScope.launch {
            firestoreRepo.observeMyDeviceStatus(adminUid, currentUserId)
                .catch { handleFlowError(it, "status perangkat") }
                .collect { dev ->
                    if (dev == null || dev.status != "active") {
                        _isDeviceRevoked.value = true
                    } else {
                        _isDeviceRevoked.value = false
                    }
                }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeCommodityCatalog(adminUid)
                .catch { handleFlowError(it, "daftar barang Admin") }
                .collect { items ->
                    _remoteCommodities.value = items
                    database.commodityDao().deleteAll()
                    database.commodityDao().upsertAll(items.map { CommodityEntity.fromDomain(it) })
                }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeEmployeePendingTickets(adminUid, currentUserId)
                .catch { handleFlowError(it, "antrean pending saya") }
                .collect { _pendingTickets.value = it }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeEmployeeAlerts(adminUid, currentUserId)
                .catch { handleFlowError(it, "peringatan & order") }
                .collect { alerts ->
                    // Track acknowledged order alerts silently for calm re-opening
                    val readOrders = alerts.filter { it.isOrderInvoice && (it.status == "read" || it.id in acknowledgedAlertIds) }
                    _employeeRecentOrders.value = readOrders

                    // Keep currently open quiet order viewer live-synced without ringing
                    val openQuiet = _activeQuietOrderView.value
                    if (openQuiet != null) {
                        val updated = alerts.firstOrNull { it.id == openQuiet.id }
                        if (updated != null) {
                            _activeQuietOrderView.value = updated
                        }
                    }

                    // Mark any already-read alerts in acknowledgedAlertIds so delayed LAN packets never re-ring
                    alerts.filter { it.status == "read" }.forEach { acknowledgedAlertIds.add(it.id) }

                    // Trigger interrupt ONLY for genuinely unread & unacknowledged alerts
                    val latestUnread = alerts.firstOrNull { it.status == "unread" && it.id !in acknowledgedAlertIds }
                    if (latestUnread != null) {
                        triggerEmployeeInterrupt(latestUnread)
                    }
                }
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeStockMeta(adminUid)
                .catch { handleFlowError(it, "izin Buku Stok") }
                .collect { _stockMeta.value = it }
        }

        // Report currently installed app version immediately on binding so Admin always sees live version
        roleJobs += viewModelScope.launch {
            firestoreRepo.reportEmployeeAppVersion(
                adminUid = adminUid,
                versionCode = BuildConfig.VERSION_CODE,
                versionName = BuildConfig.VERSION_NAME
            )
        }

        roleJobs += viewModelScope.launch {
            firestoreRepo.observeAppUpdateConfig(adminUid)
                .catch { handleFlowError(it, "info pembaruan aplikasi") }
                .collect { _appUpdateConfig.value = it }
        }

        // Dynamically subscribe ONLY to categories permitted by Admin; revoked categories vanish immediately.
        roleJobs += viewModelScope.launch {
            _stockMeta
                .map { meta ->
                    if (!meta.hasCloudMeta) emptyList()
                    else meta.allowedCategories.sortedBy { it.ordinal }
                }
                .distinctUntilChanged()
                .flatMapLatest { allowedCats ->
                    if (allowedCats.isEmpty()) {
                        flowOf(emptyList())
                    } else {
                        combine(
                            allowedCats.map { cat ->
                                firestoreRepo.observeEmployeeStockBucket(adminUid, cat)
                            }
                        ) { buckets ->
                            buckets.flatMap { it }.sortedBy { it.name.lowercase(Locale.US) }
                        }
                    }
                }
                .catch { handleFlowError(it, "Buku Stok Karyawan") }
                .collect { _stockItems.value = it }
        }

        // Start local NSD broadcaster + TCP/HTTP server so Admin can detect & alert via LAN directly
        lanAlertManager.startEmployeeLanReceiver(
            adminUid = adminUid,
            employeeUid = currentUserId,
            deviceLabel = cfg.deviceLabel.ifBlank { "HP Karyawan" },
            lanSecret = cfg.lanSecret,
            onEndpointReady = { ip, port ->
                viewModelScope.launch {
                    firestoreRepo.updateEmployeeLanEndpoint(adminUid, ip, port)
                }
            },
            onIncomingLanAlert = { alert ->
                triggerEmployeeInterrupt(alert)
            }
        )
    }

    private fun triggerEmployeeInterrupt(alert: LanAlert) {
        if (alert.id in acknowledgedAlertIds) return
        if (alert.status == "read") {
            acknowledgedAlertIds.add(alert.id)
            return
        }
        val current = _activeInterruptAlert.value
        if (current?.id == alert.id) return
        _activeInterruptAlert.value = alert
        lanAlertManager.startInterruptFeedback(alert)
    }

    fun acknowledgeActiveAlert() {
        val alert = _activeInterruptAlert.value ?: return
        // Immediately lock this ID and silence ALL ringtone, vibration, and system notification
        acknowledgedAlertIds.add(alert.id)
        _activeInterruptAlert.value = null
        lanAlertManager.stopInterruptFeedback()

        // If this is a forwarded invoice/order, immediately open the SILENT checklist + image viewer!
        if (alert.isOrderInvoice) {
            val quietCopy = alert.copy(status = "read", acknowledgedAtMillis = System.currentTimeMillis())
            _activeQuietOrderView.value = quietCopy
            if (_employeeRecentOrders.value.none { it.id == quietCopy.id }) {
                _employeeRecentOrders.value = listOf(quietCopy) + _employeeRecentOrders.value
            }
        }

        val adminUid = sessionConfig.value.pairedAdminUid
        if (adminUid.isNotBlank()) {
            viewModelScope.launch {
                firestoreRepo.acknowledgeAlert(adminUid, alert.id)
            }
        }
    }

    fun openQuietOrder(order: LanAlert) {
        // Strictly silent — guarantees alarm is stopped and never plays
        acknowledgedAlertIds.add(order.id)
        lanAlertManager.stopInterruptFeedback()
        _activeQuietOrderView.value = order
    }

    fun closeQuietOrder() {
        _activeQuietOrderView.value = null
    }

    fun toggleOrderChecklistItem(alertId: String, itemId: String) {
        val currentOpen = _activeQuietOrderView.value?.takeIf { it.id == alertId }
            ?: _employeeRecentOrders.value.firstOrNull { it.id == alertId }
            ?: return
        val updatedItems = currentOpen.checklistItems.map { item ->
            if (item.id == itemId) item.copy(checked = !item.checked) else item
        }
        val updatedOrder = currentOpen.copy(checklistItems = updatedItems)
        if (_activeQuietOrderView.value?.id == alertId) {
            _activeQuietOrderView.value = updatedOrder
        }
        _employeeRecentOrders.value = _employeeRecentOrders.value.map {
            if (it.id == alertId) updatedOrder else it
        }

        val adminUid = sessionConfig.value.pairedAdminUid
        if (adminUid.isNotBlank()) {
            viewModelScope.launch {
                firestoreRepo.updateOrderChecklistItems(adminUid, alertId, updatedItems)
            }
        }
    }

    // ==================== ROLE ACTIVATION & PAIRING ====================

    fun enterAdminMode() {
        viewModelScope.launch {
            _isBusy.value = true
            sessionPrefs.saveAdminRole()
            _isBusy.value = false
        }
    }

    fun pairAsEmployee(
        adminEmail: String,
        pin: String,
        deviceLabel: String,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = firestoreRepo.pairEmployeeDevice(adminEmail, pin, deviceLabel)
            _isBusy.value = false
            result.onSuccess { paired ->
                sessionPrefs.saveEmployeePairing(
                    adminUid = paired.adminUid,
                    adminEmail = paired.adminEmail,
                    workspaceName = paired.workspaceName,
                    deviceLabel = paired.deviceLabel,
                    lanSecret = paired.lanSecret,
                    pairingKey = paired.pairingKey
                )
                postStatus("Terhubung ke ruang kerja ${paired.workspaceName}")
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Gagal terhubung ke ruang kerja Admin.")
            }
        }
    }

    suspend fun clearSessionBeforeSignOut() {
        cancelRoleJobs()
        lanAlertManager.stopInterruptFeedback()
        _stockOverrides.value = StockCategoryOverrides()
        _appUpdateConfig.value = AppUpdateConfig()
        _dismissedUpdatePushId.value = ""
        sessionPrefs.clearSession()
    }

    /** Stops live Firestore listeners, BLE connection, and LAN/alert services prior to wiping cloud data. */
    fun stopLiveServicesBeforeAccountDeletion() {
        suppressRoleRebind = true
        cancelRoleJobs()
        invoiceExtractionJob?.cancel()
        invoiceExtractionJob = null
        lanAlertManager.stopInterruptFeedback()
        alexaScaleManager.stopScan()
        alexaScaleManager.disconnect()
    }

    /** Resumes role listeners if cloud deletion failed before Auth deletion so Admin can retry safely. */
    fun resumeAfterAbortedAccountDeletion() {
        suppressRoleRebind = false
        rebindRoleListeners(sessionConfig.value)
    }

    /** Deletes all Admin workspace documents and subcollections from Cloud Firestore while authenticated. */
    suspend fun deleteAllAdminCloudData(): Result<Unit> {
        return firestoreRepo.deleteAllAdminWorkspaceData(currentUserId)
    }

    /** Wipes all local Room tables, DataStore preferences, and temporary cache after Auth deletion. */
    suspend fun wipeAllLocalDataAfterAccountDeletion() {
        suppressRoleRebind = true
        cancelRoleJobs()
        lanAlertManager.stopInterruptFeedback()
        alexaScaleManager.stopScan()
        alexaScaleManager.disconnect()

        _workspaceInfo.value = null
        _pendingTickets.value = emptyList()
        _pairedDevices.value = emptyList()
        _adminAlerts.value = emptyList()
        _stockOverrides.value = StockCategoryOverrides()
        _appUpdateConfig.value = AppUpdateConfig()
        _dismissedUpdatePushId.value = ""

        withContext(Dispatchers.IO) {
            try {
                database.commodityDao().deleteAll()
                database.approvedTicketDao().deleteAll()
                database.draftTicketDao().deleteAll()
                database.auditPhotoDao().deleteAll()
                java.io.File(appContext.filesDir, "audit_photos").deleteRecursively()
            } catch (_: Exception) {
            }
            try {
                appContext.cacheDir?.listFiles()?.forEach { child ->
                    child.deleteRecursively()
                }
            } catch (_: Exception) {
            }
        }
        try {
            sessionPrefs.clearAll()
        } catch (_: Exception) {
        }
        try {
            savedScalePrefs.clearAll()
        } catch (_: Exception) {
        }
    }

    // ==================== ADMIN: PIN & DEVICES ====================

    fun updateTeamPin(newPin: String, workspaceName: String) {
        val ws = _workspaceInfo.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            firestoreRepo.updateAdminPinAndName(ws, newPin, workspaceName)
                .onSuccess { updated ->
                    _workspaceInfo.value = updated
                    sessionPrefs.saveAdminRole(updated.workspaceName)
                    postStatus("PIN Tim & nama gudang berhasil diperbarui.")
                }
                .onFailure { postStatus(it.localizedMessage ?: "Gagal memperbarui PIN.") }
            _isBusy.value = false
        }
    }

    fun revokeDevice(employeeUid: String) {
        viewModelScope.launch {
            firestoreRepo.revokeEmployeeDevice(currentUserId, employeeUid)
                .onSuccess { postStatus("Akses perangkat karyawan telah dicabut.") }
                .onFailure { postStatus("Gagal mencabut akses: ${it.localizedMessage}") }
        }
    }

    fun removeDevice(employeeUid: String) {
        viewModelScope.launch {
            firestoreRepo.deleteEmployeeDevice(currentUserId, employeeUid)
                .onSuccess { postStatus("Perangkat dihapus dari daftar.") }
                .onFailure { postStatus("Gagal menghapus perangkat: ${it.localizedMessage}") }
        }
    }

    // ==================== ADMIN: MASTER COMMODITIES (EDITABLE THRESHOLD & TARE) ====================

    fun saveCommodity(
        existingId: String?,
        name: String,
        sackThresholdKg: Double,
        autoSackTareKg: Double
    ) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            postStatus("Nama jenis barang wajib diisi.")
            return
        }
        if (sackThresholdKg <= 0.0) {
            postStatus("Batas berat 1 karung harus lebih dari 0 kg.")
            return
        }
        val currentList = _remoteCommodities.value.toMutableList()
        val id = existingId?.takeIf { it.isNotBlank() }
            ?: cleanName.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").take(32) + "_" + UUID.randomUUID().toString().take(4)

        val updatedItem = Commodity(
            id = id,
            name = cleanName.take(80),
            sackThresholdKg = WeighingCalculator.round1(sackThresholdKg),
            autoSackTareKg = WeighingCalculator.round1(autoSackTareKg.coerceAtLeast(0.0)),
            sortOrder = currentList.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: currentList.size
        )

        val idx = currentList.indexOfFirst { it.id == id }
        if (idx >= 0) currentList[idx] = updatedItem else currentList.add(updatedItem)

        persistCommodities(currentList, "Jenis barang '${updatedItem.name}' tersimpan & tersinkronisasi.")
    }

    fun deleteCommodity(commodityId: String) {
        val currentList = _remoteCommodities.value.filterNot { it.id == commodityId }
        if (currentList.isEmpty()) {
            postStatus("Minimal harus ada 1 jenis barang.")
            return
        }
        persistCommodities(currentList, "Jenis barang dihapus.")
    }

    fun resetDefaultCommodities() {
        persistCommodities(DefaultCommodities.list, "13 jenis barang bawaan dipulihkan.")
    }

    private fun persistCommodities(items: List<Commodity>, successMsg: String) {
        val ordered = items.mapIndexed { i, c -> c.copy(sortOrder = i) }
        _remoteCommodities.value = ordered
        viewModelScope.launch {
            database.commodityDao().deleteAll()
            database.commodityDao().upsertAll(ordered.map { CommodityEntity.fromDomain(it) })
            firestoreRepo.saveCommodityCatalog(currentUserId, ordered)
                .onSuccess { postStatus(successMsg) }
                .onFailure { postStatus("Tersimpan lokal, gagal sinkron cloud: ${it.localizedMessage}") }
        }
    }

    // ==================== LIGHTWEIGHT WEIGHING DRAFTS ====================

    suspend fun loadDraft(mode: NotaMode): DraftTicketEntity? {
        return database.draftTicketDao().getDraft(mode.name)
    }

    fun saveDraft(mode: NotaMode, editingPendingId: String, depositorName: String, commodityId: String, weights: List<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            val csv = weights.joinToString(",") { it.replace(",", ".") }
            database.draftTicketDao().saveDraft(
                DraftTicketEntity(
                    draftKey = mode.name,
                    editingPendingId = editingPendingId,
                    depositorName = depositorName,
                    commodityId = commodityId,
                    weightsCsv = csv,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
        }
    }

    fun clearDraft(mode: NotaMode, deleteAuditPhotos: Boolean = true) {
        val targetAdminUid = activeWorkspaceAdminUid()
        viewModelScope.launch(Dispatchers.IO) {
            database.draftTicketDao().clearDraft(mode.name)
            if (deleteAuditPhotos) {
                auditPhotoRepo.deleteAllPhotosForTicket(
                    adminUid = targetAdminUid,
                    ticketScopeId = "DRAFT_${mode.name}",
                    employeeUidFilter = if (sessionConfig.value.role == UserRole.ADMIN) null else currentUserId
                )
            }
        }
    }

    // ==================== EMPLOYEE PENDING SUBMISSION & EDIT ====================

    fun submitEmployeePendingTicket(
        editingTicketId: String?,
        depositorName: String,
        commodity: Commodity,
        mode: NotaMode,
        weights: List<Double>,
        onSuccess: () -> Unit
    ) {
        val cfg = sessionConfig.value
        val targetAdminUid = if (cfg.role == UserRole.ADMIN) currentUserId else cfg.pairedAdminUid
        if (targetAdminUid.isBlank()) {
            postStatus("Belum terhubung ke ruang kerja Admin.")
            return
        }
        val weigherLabel = if (cfg.role == UserRole.ADMIN) {
            Firebase.auth.currentUser?.displayName ?: "Admin"
        } else {
            cfg.deviceLabel.ifBlank { Firebase.auth.currentUser?.displayName ?: "Karyawan" }
        }

        viewModelScope.launch {
            _isBusy.value = true
            firestoreRepo.submitOrUpdatePendingTicket(
                adminUid = targetAdminUid,
                existingTicketId = editingTicketId,
                employeeName = weigherLabel,
                depositorName = depositorName,
                commodity = commodity,
                mode = mode,
                weights = weights
            ).onSuccess { submittedTicketId ->
                val fromScope = editingTicketId?.takeIf { it.isNotBlank() } ?: "DRAFT_${mode.name}"
                auditPhotoRepo.rebindTicketScope(targetAdminUid, fromScope, submittedTicketId)
                database.draftTicketDao().clearDraft(mode.name)
                postStatus(if (editingTicketId.isNullOrBlank()) "Nota terkirim ke Antrean Admin!" else "Perubahan nota berhasil diperbarui!")
                onSuccess()
            }.onFailure { err ->
                postStatus(err.localizedMessage ?: "Gagal mengirim nota.")
            }
            _isBusy.value = false
        }
    }

    fun cancelPendingTicket(ticketId: String) {
        val cfg = sessionConfig.value
        val targetAdminUid = if (cfg.role == UserRole.ADMIN) currentUserId else cfg.pairedAdminUid
        if (targetAdminUid.isBlank()) return
        viewModelScope.launch {
            firestoreRepo.deletePendingTicket(targetAdminUid, ticketId)
                .onSuccess {
                    auditPhotoRepo.deleteAllPhotosForTicket(
                        adminUid = targetAdminUid,
                        ticketScopeId = ticketId,
                        employeeUidFilter = if (cfg.role == UserRole.ADMIN) null else currentUserId
                    )
                    postStatus("Nota dibatalkan & dihapus dari antrean.")
                }
                .onFailure { postStatus("Gagal membatalkan nota: ${it.localizedMessage}") }
        }
    }

    // ==================== ADMIN APPROVAL (OPTIONAL DECIMAL KG DEDUCTIONS, NO %, NO PRICE) ====================

    fun approveTicket(
        pendingTicketId: String?,
        depositorName: String,
        commodity: Commodity,
        mode: NotaMode,
        weights: List<Double>,
        sackTareKg: Double,
        moistureDeductionKg: Double,
        impurityDeductionKg: Double,
        adminNote: String,
        weigherName: String,
        onApproved: (ApprovedTicket) -> Unit
    ) {
        val cleanWeights = weights.map { WeighingCalculator.round1(it) }.filter { it > 0.0 }
        if (depositorName.isBlank() || cleanWeights.isEmpty()) {
            postStatus("Nama penyetor dan minimal 1 berat wajib terisi.")
            return
        }
        val summary = WeighingCalculator.summarizeWeights(cleanWeights, commodity.sackThresholdKg)
        val netto = WeighingCalculator.calculateNetto(
            totalBrutoKg = summary.totalBrutoKg,
            sackTareKg = sackTareKg,
            moistureDeductionKg = moistureDeductionKg,
            impurityDeductionKg = impurityDeductionKg
        )
        val approved = ApprovedTicket(
            id = "ap_${UUID.randomUUID().toString().replace("-", "").take(16)}",
            adminUid = currentUserId,
            depositorName = depositorName.trim(),
            commodityId = commodity.id,
            commodityName = commodity.name,
            sackThresholdKg = WeighingCalculator.round1(commodity.sackThresholdKg),
            mode = mode,
            weights = cleanWeights,
            totalBrutoKg = summary.totalBrutoKg,
            totalSacks = summary.totalSacks,
            sackTareKg = WeighingCalculator.round1(sackTareKg.coerceAtLeast(0.0)),
            moistureDeductionKg = WeighingCalculator.round1(moistureDeductionKg.coerceAtLeast(0.0)),
            impurityDeductionKg = WeighingCalculator.round1(impurityDeductionKg.coerceAtLeast(0.0)),
            nettoKg = netto,
            adminNote = adminNote.trim().take(500),
            weigherName = weigherName.ifBlank { "Admin" },
            approvedAtMillis = System.currentTimeMillis(),
            sheetsSynced = false
        )

        viewModelScope.launch {
            _isBusy.value = true
            // 1. Always persist permanently to Admin's local Room SQLite first (offline-safe!)
            database.approvedTicketDao().upsert(ApprovedTicketEntity.fromDomain(approved))

            // 2. Rebind audit photos from pending/draft scope to the permanent approved ticket ID
            val sourceScope = pendingTicketId?.takeIf { it.isNotBlank() } ?: "DRAFT_${mode.name}"
            auditPhotoRepo.rebindTicketScope(currentUserId, sourceScope, approved.id)
            if (pendingTicketId.isNullOrBlank()) {
                database.draftTicketDao().clearDraft(mode.name)
            }

            // 3. Atomically mirror to Admin-only Firestore & remove from Employee pending queue
            firestoreRepo.approveTicketAtomically(approved, pendingTicketId)
                .onFailure { err ->
                    postStatus("Tersimpan lokal HP Admin, sinkron Firestore tertunda: ${err.localizedMessage}")
                }

            _isBusy.value = false
            postStatus("Nota disetujui! Netto ${WeighingCalculator.formatKg(approved.nettoKg)} kg tersimpan.")
            onApproved(approved)

            // 4. Auto-sync to Admin's Google Drive & Sheets if enabled (silent if already authorized)
            if (sessionConfig.value.autoSyncSheets) {
                triggerGoogleSheetsSync(interactiveConsent = false)
            }
        }
    }

    // ==================== GOOGLE DRIVE & SHEETS SYNC ====================

    fun setAutoSyncSheets(enabled: Boolean) {
        viewModelScope.launch {
            sessionPrefs.setAutoSyncSheets(enabled)
            postStatus(if (enabled) "Sinkronisasi otomatis Google Sheets AKTIF." else "Sinkronisasi Google Sheets diubah ke mode manual.")
        }
    }

    fun triggerGoogleSheetsSync(interactiveConsent: Boolean = true) {
        viewModelScope.launch {
            _isSyncingSheets.value = true
            when (val authState = driveSheetsSync.requestAuthorization()) {
                is DriveAuthState.Authorized -> {
                    performSheetsUploadWithToken(authState.accessToken)
                }
                is DriveAuthState.NeedsConsent -> {
                    if (interactiveConsent) {
                        pendingAutoSyncAfterConsent = true
                        _pendingDriveConsent.value = authState.pendingIntent
                    } else {
                        // Silent auto-sync skips UI interruption until Admin grants consent in Data Center
                        _isSyncingSheets.value = false
                    }
                }
                is DriveAuthState.Error -> {
                    _isSyncingSheets.value = false
                    if (interactiveConsent) postStatus(authState.message)
                }
            }
        }
    }

    fun onDriveConsentResult(activity: Activity, data: Intent?) {
        _pendingDriveConsent.value = null
        val res = driveSheetsSync.extractTokenFromConsentResult(activity, data)
        res.onSuccess { token ->
            if (pendingAutoSyncAfterConsent) {
                pendingAutoSyncAfterConsent = false
                viewModelScope.launch { performSheetsUploadWithToken(token) }
            }
            val pendingPhotoTarget = pendingDrivePhotoBackupAfterConsent
            if (pendingPhotoTarget != null) {
                pendingDrivePhotoBackupAfterConsent = null
                viewModelScope.launch {
                    performDrivePhotoBackupWithToken(
                        token = token,
                        ticketId = pendingPhotoTarget.first,
                        depositorName = pendingPhotoTarget.second
                    )
                }
            }
        }.onFailure { err ->
            pendingAutoSyncAfterConsent = false
            pendingDrivePhotoBackupAfterConsent = null
            _isSyncingSheets.value = false
            _isBackingUpPhotosDrive.value = false
            postStatus(err.localizedMessage ?: "Otorisasi Google Drive/Sheets dibatalkan.")
        }
    }

    private suspend fun performSheetsUploadWithToken(token: String) {
        _isSyncingSheets.value = true
        val cfg = sessionPrefs.current()
        val allApproved = database.approvedTicketDao().getAllForAdmin(currentUserId).map { it.toDomain() }
        val allCommodities = _remoteCommodities.value

        driveSheetsSync.syncAllToDriveAndSheets(
            accessToken = token,
            existingFolderId = cfg.driveFolderId,
            existingSpreadsheetId = cfg.spreadsheetId,
            approvedTickets = allApproved,
            commodities = allCommodities
        ).onSuccess { result ->
            sessionPrefs.saveDriveSheetsConfig(result.folderId, result.spreadsheetId)
            if (allApproved.isNotEmpty()) {
                database.approvedTicketDao().markSynced(allApproved.map { it.id })
            }
            postStatus(result.message)
        }.onFailure { err ->
            postStatus("Sinkronisasi Google Sheets gagal: ${err.localizedMessage}")
        }
        _isSyncingSheets.value = false
    }

    // ==================== SAF BACKUP / RESTORE / CSV EXPORT ====================

    fun exportBackupJsonToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val allApproved = database.approvedTicketDao().getAllForAdmin(currentUserId).map { it.toDomain() }
            val json = BackupExportManager.buildBackupJson(_remoteCommodities.value, allApproved)
            val res = BackupExportManager.writeTextToSafUri(appContext, uri, json)
            withContext(Dispatchers.Main) {
                res.onSuccess { postStatus("Backup JSON lengkap (${allApproved.size} nota) berhasil diekspor.") }
                    .onFailure { postStatus("Gagal ekspor JSON: ${it.localizedMessage}") }
            }
        }
    }

    fun restoreBackupJsonFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val textRes = BackupExportManager.readTextFromSafUri(appContext, uri)
            textRes.onSuccess { text ->
                val parsedRes = BackupExportManager.parseBackupJson(text, currentUserId)
                parsedRes.onSuccess { restored ->
                    if (restored.commodities.isNotEmpty()) {
                        database.commodityDao().deleteAll()
                        database.commodityDao().upsertAll(restored.commodities.map { CommodityEntity.fromDomain(it) })
                        _remoteCommodities.value = restored.commodities
                        firestoreRepo.saveCommodityCatalog(currentUserId, restored.commodities)
                    }
                    if (restored.approvedTickets.isNotEmpty()) {
                        database.approvedTicketDao().upsertAll(restored.approvedTickets.map { ApprovedTicketEntity.fromDomain(it) })
                    }
                    withContext(Dispatchers.Main) {
                        postStatus("Restore berhasil: ${restored.approvedTickets.size} nota & ${restored.commodities.size} barang.")
                    }
                }.onFailure { err ->
                    withContext(Dispatchers.Main) { postStatus(err.localizedMessage ?: "File backup tidak valid.") }
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { postStatus("Gagal membaca file: ${err.localizedMessage}") }
            }
        }
    }

    fun exportApprovedCsvToUri(uri: Uri, filteredTickets: List<ApprovedTicket>? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val tickets = filteredTickets ?: database.approvedTicketDao().getAllForAdmin(currentUserId).map { it.toDomain() }
            val csv = BackupExportManager.buildApprovedCsv(tickets)
            val res = BackupExportManager.writeTextToSafUri(appContext, uri, csv)
            withContext(Dispatchers.Main) {
                res.onSuccess { postStatus("Ekspor CSV/Excel (${tickets.size} nota) berhasil disimpan.") }
                    .onFailure { postStatus("Gagal ekspor CSV: ${it.localizedMessage}") }
            }
        }
    }

    // ==================== ADMIN LAN SCAN & INTERRUPT ALERT SENDING ====================

    fun rescanLan() {
        lanAlertManager.startAdminLanDiscovery(currentUserId)
        postStatus("Memindai perangkat Karyawan di Wi-Fi / LAN yang sama...")
    }

    fun updateAdminTargetSelection(selection: AdminTargetSelection) {
        _adminTargetSelection.value = selection
        // Persist valid selections (ALL or >=1 chosen employee) so Admin's last choice is remembered across launches
        if (selection.selectAll || selection.selectedUids.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { sessionPrefs.saveLastAdminTargetSelection(selection) }
            }
        }
    }

    fun sendInterruptAlert(
        selection: AdminTargetSelection,
        message: String
    ) {
        val cleanMsg = message.trim()
        if (cleanMsg.isBlank()) {
            postStatus("Tulis atau pilih pesan peringatan terlebih dahulu.")
            return
        }
        val senderName = Firebase.auth.currentUser?.displayName ?: _workspaceInfo.value?.workspaceName ?: "Admin Gudang"
        val lanSecret = _workspaceInfo.value?.lanSecret.orEmpty()
        val activeDevices = _pairedDevices.value.filter { it.status == "active" }
        val peersByUid = lanPeers.value.associateBy { it.employeeUid }

        val targets: List<Pair<String, String>> = AdminTargetSelection.resolveDispatchTargets(
            selection = selection,
            pairedDevices = _pairedDevices.value,
            lanPeers = lanPeers.value
        )

        if (targets.isEmpty()) {
            postStatus(
                if (!selection.selectAll && selection.selectedUids.isEmpty()) {
                    "Pilih minimal 1 karyawan tujuan terlebih dahulu."
                } else {
                    "Belum ada perangkat Karyawan aktif yang terdeteksi."
                }
            )
            return
        }

        updateAdminTargetSelection(selection)

        viewModelScope.launch {
            _isBusy.value = true
            var lanSuccessCount = 0
            var totalSent = 0

            for ((empUid, label) in targets) {
                val alertId = "al_${UUID.randomUUID().toString().replace("-", "").take(14)}"
                val peer = peersByUid[empUid]
                val dev = activeDevices.firstOrNull { it.employeeUid == empUid }
                val ip = peer?.ipAddress?.takeIf { it.isNotBlank() } ?: dev?.lastSeenIp.orEmpty()
                val port = peer?.port?.takeIf { it > 0 } ?: dev?.lastSeenPort ?: 0

                val deliveredDirectLan = if (ip.isNotBlank() && port > 0) {
                    lanAlertManager.sendDirectLanAlert(
                        ipAddress = ip,
                        port = port,
                        alertId = alertId,
                        adminUid = currentUserId,
                        senderName = senderName,
                        message = cleanMsg,
                        lanSecret = lanSecret
                    )
                } else {
                    false
                }

                if (deliveredDirectLan) lanSuccessCount++
                val channel = if (deliveredDirectLan) "LAN" else "FIRESTORE"

                // Always record in Firestore for fallback delivery & real-time "Sudah Dibaca" confirmation
                firestoreRepo.sendAlertRecord(
                    adminUid = currentUserId,
                    alertId = alertId,
                    targetEmployeeUid = empUid,
                    targetDeviceLabel = label,
                    message = cleanMsg,
                    senderName = senderName,
                    deliveryChannel = channel
                ).onSuccess { totalSent++ }
            }

            _isBusy.value = false
            postStatus(
                if (lanSuccessCount > 0) "Peringatan layar terkirim ke $totalSent perangkat ($lanSuccessCount via LAN langsung)."
                else "Peringatan layar terkirim ke $totalSent perangkat (via sinkronisasi cloud)."
            )
        }
    }

    // ==================== ADMIN SHARED INVOICE -> AI CHECKLIST -> FORWARD ====================

    fun onSharedInvoiceUriReceived(uri: Uri, fromExternalShare: Boolean = false) {
        invoiceExtractionJob?.cancel()
        invoiceExtractionJob = viewModelScope.launch {
            val sessionId = UUID.randomUUID().toString()
            _pendingSharedInvoice.value = PendingSharedInvoiceState(
                sessionId = sessionId,
                isExtracting = true,
                isFromExternalShare = fromExternalShare
            )
            val prepRes = InvoiceChecklistExtractor.prepareImageFromUri(appContext, uri)
            prepRes.onFailure { err ->
                _pendingSharedInvoice.value = null
                postStatus(err.localizedMessage ?: "Gagal membuka gambar nota yang dibagikan.")
            }.onSuccess { prepared ->
                _pendingSharedInvoice.value = PendingSharedInvoiceState(
                    sessionId = sessionId,
                    previewBitmap = prepared.previewBitmap,
                    compressedBase64 = prepared.compressedBase64,
                    isExtracting = true,
                    isFromExternalShare = fromExternalShare
                )
                runInvoiceChecklistExtraction(sessionId, prepared.previewBitmap)
            }
        }
    }

    fun retrySharedInvoiceExtraction() {
        val current = _pendingSharedInvoice.value ?: return
        val bmp = current.previewBitmap ?: return
        invoiceExtractionJob?.cancel()
        invoiceExtractionJob = viewModelScope.launch {
            _pendingSharedInvoice.value = current.copy(
                isExtracting = true,
                extractionError = null,
                cloudFallbackNotice = null
            )
            runInvoiceChecklistExtraction(current.sessionId, bmp)
        }
    }

    fun runOfflineOcrExtraction() {
        val current = _pendingSharedInvoice.value ?: return
        val bmp = current.previewBitmap ?: return
        invoiceExtractionJob?.cancel()
        invoiceExtractionJob = viewModelScope.launch {
            _pendingSharedInvoice.value = current.copy(
                isExtracting = true,
                extractionError = null,
                cloudFallbackNotice = null
            )
            val res = invoiceExtractor.extractChecklistOfflineOnly(bmp)
            val latest = _pendingSharedInvoice.value ?: return@launch
            if (latest.sessionId != current.sessionId) return@launch

            res.onSuccess { order ->
                _pendingSharedInvoice.value = latest.copy(
                    isExtracting = false,
                    extractionError = null,
                    extractionSource = order.source,
                    cloudFallbackNotice = null,
                    invoiceNumber = order.invoiceNumber.ifBlank { latest.invoiceNumber },
                    recipientName = order.recipientName.ifBlank { latest.recipientName },
                    extractedItems = order.items,
                    extractionVersion = latest.extractionVersion + 1
                )
            }.onFailure { err ->
                _pendingSharedInvoice.value = latest.copy(
                    isExtracting = false,
                    extractionError = err.localizedMessage ?: "OCR lokal tidak menemukan daftar barang.",
                    extractionVersion = latest.extractionVersion + 1
                )
            }
        }
    }

    private suspend fun runInvoiceChecklistExtraction(sessionId: String, bitmap: Bitmap) {
        val extracted = invoiceExtractor.extractChecklist(bitmap)
        val latest = _pendingSharedInvoice.value ?: return
        if (latest.sessionId != sessionId) return

        extracted.onSuccess { order ->
            _pendingSharedInvoice.value = latest.copy(
                isExtracting = false,
                extractionError = null,
                extractionSource = order.source,
                cloudFallbackNotice = order.cloudFallbackReason,
                invoiceNumber = order.invoiceNumber,
                recipientName = order.recipientName,
                extractedItems = order.items,
                extractionVersion = latest.extractionVersion + 1
            )
        }.onFailure { err ->
            _pendingSharedInvoice.value = latest.copy(
                isExtracting = false,
                extractionError = err.localizedMessage ?: "Gagal membaca nota otomatis.",
                extractionSource = null,
                cloudFallbackNotice = null,
                extractionVersion = latest.extractionVersion + 1
            )
        }
    }

    fun dismissSharedInvoice() {
        invoiceExtractionJob?.cancel()
        invoiceExtractionJob = null
        _pendingSharedInvoice.value = null
    }

    fun forwardInvoiceOrder(
        selection: AdminTargetSelection,
        invoiceNumber: String,
        recipientName: String,
        noteMessage: String,
        items: List<OrderChecklistItem>,
        onDispatchedToBackground: () -> Unit = {}
    ) {
        val sharedState = _pendingSharedInvoice.value ?: return
        val senderName = Firebase.auth.currentUser?.displayName ?: _workspaceInfo.value?.workspaceName ?: "Admin Gudang"
        val lanSecret = _workspaceInfo.value?.lanSecret.orEmpty()
        val activeDevices = _pairedDevices.value.filter { it.status == "active" }
        val peersByUid = lanPeers.value.associateBy { it.employeeUid }

        val targets: List<Pair<String, String>> = AdminTargetSelection.resolveDispatchTargets(
            selection = selection,
            pairedDevices = _pairedDevices.value,
            lanPeers = lanPeers.value
        )

        if (targets.isEmpty()) {
            postStatus(
                if (!selection.selectAll && selection.selectedUids.isEmpty()) {
                    "Pilih minimal 1 karyawan tujuan terlebih dahulu."
                } else {
                    "Belum ada perangkat Karyawan aktif yang terhubung."
                }
            )
            return
        }

        updateAdminTargetSelection(selection)

        val cleanMessage = noteMessage.trim().ifBlank {
            if (recipientName.isNotBlank()) "Order baru: $recipientName" else "Order / Nota baru dari Admin"
        }.take(300)

        val compressedImage = sharedState.compressedBase64
        val fromExternalShare = sharedState.isFromExternalShare

        // For external share intents, immediately close popup & return Admin to the sharing app
        // while the LAN + Firestore upload completes reliably in the background.
        if (fromExternalShare) {
            invoiceExtractionJob?.cancel()
            invoiceExtractionJob = null
            _pendingSharedInvoice.value = null
            onDispatchedToBackground()
        }

        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                if (!fromExternalShare) _isBusy.value = true
                var lanSuccessCount = 0
                var totalSent = 0

                for ((empUid, label) in targets) {
                    val alertId = "ord_${UUID.randomUUID().toString().replace("-", "").take(14)}"
                    val peer = peersByUid[empUid]
                    val dev = activeDevices.firstOrNull { it.employeeUid == empUid }
                    val ip = peer?.ipAddress?.takeIf { it.isNotBlank() } ?: dev?.lastSeenIp.orEmpty()
                    val port = peer?.port?.takeIf { it > 0 } ?: dev?.lastSeenPort ?: 0

                    val deliveredDirectLan = if (ip.isNotBlank() && port > 0) {
                        lanAlertManager.sendDirectLanAlert(
                            ipAddress = ip,
                            port = port,
                            alertId = alertId,
                            adminUid = currentUserId,
                            senderName = senderName,
                            message = cleanMessage,
                            lanSecret = lanSecret,
                            alertType = "ORDER_INVOICE",
                            invoiceNumber = invoiceNumber,
                            recipientName = recipientName,
                            checklistItems = items,
                            imageBase64 = compressedImage
                        )
                    } else {
                        false
                    }

                    if (deliveredDirectLan) lanSuccessCount++
                    val channel = if (deliveredDirectLan) "LAN" else "FIRESTORE"

                    firestoreRepo.sendAlertRecord(
                        adminUid = currentUserId,
                        alertId = alertId,
                        targetEmployeeUid = empUid,
                        targetDeviceLabel = label,
                        message = cleanMessage,
                        senderName = senderName,
                        deliveryChannel = channel,
                        alertType = "ORDER_INVOICE",
                        invoiceNumber = invoiceNumber,
                        recipientName = recipientName,
                        checklistItems = items,
                        imageBase64 = compressedImage
                    ).onSuccess { totalSent++ }
                }

                if (!fromExternalShare) {
                    _isBusy.value = false
                    _pendingSharedInvoice.value = null
                }
                postStatus(
                    if (lanSuccessCount > 0) "Order nota diteruskan ke $totalSent karyawan ($lanSuccessCount via LAN langsung)."
                    else "Order nota diteruskan ke $totalSent karyawan (via sinkronisasi cloud)."
                )
            }
        }
    }

    // ==================== SMART STOCK BOOK & BOOK KEEPER CSV IMPORT ====================

    fun onCsvUriReceived(uri: Uri, fromExternalShare: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val fileName = resolveDisplayName(uri) ?: "Inventory Summary.csv"
            val textRes = BackupExportManager.readTextFromSafUri(appContext, uri)
            textRes.onFailure { err ->
                withContext(Dispatchers.Main) {
                    postStatus("Gagal membaca file CSV: ${err.localizedMessage ?: "izin file ditolak"}")
                }
            }.onSuccess { rawCsv ->
                val parsed = BookKeeperCsvParser.parseCsv(
                    rawCsv = rawCsv,
                    fileName = fileName,
                    categoryOverrides = _stockOverrides.value
                )
                withContext(Dispatchers.Main) {
                    parsed.onSuccess { preview ->
                        _pendingCsvImport.value = PendingCsvImportState(
                            preview = preview,
                            isFromExternalShare = fromExternalShare
                        )
                    }.onFailure { err ->
                        postStatus(err.localizedMessage ?: "Format CSV Book Keeper tidak valid.")
                    }
                }
            }
        }
    }

    fun dismissPendingCsvImport() {
        _pendingCsvImport.value = null
    }

    fun confirmImportPendingCsv(onDispatchedToBackground: () -> Unit = {}) {
        val pending = _pendingCsvImport.value ?: return
        val fromExternalShare = pending.isFromExternalShare
        val overrides = _stockOverrides.value
        val items = pending.preview.items.map { item ->
            val remembered = overrides.resolveOverride(item.name, item.uom)
            if (remembered != null && remembered != item.category) {
                item.copy(category = remembered)
            } else {
                item
            }
        }
        val rememberedAppliedCount = items.count { overrides.hasOverride(it.name, it.uom) }
        val allowedCategories = _stockMeta.value.allowedCategories

        if (fromExternalShare) {
            _pendingCsvImport.value = null
            onDispatchedToBackground()
        }

        viewModelScope.launch {
            withContext(kotlinx.coroutines.NonCancellable) {
                if (!fromExternalShare) _isBusy.value = true
                firestoreRepo.replaceAllStockItems(
                    adminUid = currentUserId,
                    items = items,
                    allowedCategories = allowedCategories
                ).onSuccess {
                    if (!fromExternalShare) {
                        _pendingCsvImport.value = null
                    }
                    val overrideSuffix = if (rememberedAppliedCount > 0) {
                        " • $rememberedAppliedCount kategori edit Admin dipertahankan"
                    } else ""
                    postStatus(
                        "Buku Stok diperbarui: ${items.size} barang diimpor " +
                            "(${pending.preview.unknownCount} perlu cek fisik '?'$overrideSuffix)."
                    )
                }.onFailure { err ->
                    postStatus("Gagal mengimpor CSV Buku Stok: ${err.localizedMessage}")
                }
                if (!fromExternalShare) _isBusy.value = false
            }
        }
    }

    fun saveStockItem(
        existingId: String?,
        name: String,
        category: StockCategory,
        status: StockStatus,
        units: Double?,
        uom: String,
        ratePerUnit: Double?,
        defaultSalePrice: Double,
        rememberCategory: Boolean = true
    ) {
        val cleanName = BookKeeperCsvParser.cleanItemName(name)
        val cleanUom = uom.trim()
        if (cleanName.isBlank()) {
            postStatus("Nama barang wajib diisi.")
            return
        }
        if (cleanUom.isBlank()) {
            postStatus("Satuan (UOM) wajib diisi.")
            return
        }

        val normalizedStatus: StockStatus
        val normalizedUnits: Double?
        when (status) {
            StockStatus.UNKNOWN -> {
                normalizedStatus = StockStatus.UNKNOWN
                normalizedUnits = null
            }
            StockStatus.ZERO -> {
                normalizedStatus = StockStatus.ZERO
                normalizedUnits = 0.0
            }
            StockStatus.POSITIVE -> {
                val u = units ?: 0.0
                if (u < 0.0) {
                    normalizedStatus = StockStatus.UNKNOWN
                    normalizedUnits = null
                } else if (u == 0.0) {
                    normalizedStatus = StockStatus.ZERO
                    normalizedUnits = 0.0
                } else {
                    normalizedStatus = StockStatus.POSITIVE
                    normalizedUnits = u
                }
            }
        }

        val currentAll = _stockItems.value.toMutableList()
        val oldItem = existingId?.let { id -> currentAll.firstOrNull { it.id == id } }
        val itemId = existingId?.takeIf { it.isNotBlank() }
            ?: "stk_${UUID.randomUUID().toString().replace("-", "").take(14)}"

        val updated = StockItem(
            id = itemId,
            name = cleanName.take(140),
            category = category,
            status = normalizedStatus,
            units = normalizedUnits,
            uom = cleanUom.take(32),
            ratePerUnit = ratePerUnit?.coerceAtLeast(0.0),
            defaultSalePrice = defaultSalePrice.coerceAtLeast(0.0)
        )

        val idx = currentAll.indexOfFirst { it.id == itemId }
        if (idx >= 0) currentAll[idx] = updated else currentAll.add(updated)

        val affected = buildSet {
            add(category)
            if (oldItem != null) add(oldItem.category)
        }

        val prevOverrides = _stockOverrides.value
        val nextOverrides = if (rememberCategory) {
            prevOverrides.withOverride(updated.name, updated.uom, category)
        } else {
            prevOverrides
                .let { if (oldItem != null) it.withoutOverride(oldItem.name, oldItem.uom) else it }
                .withoutOverride(updated.name, updated.uom)
        }
        val overridesChanged = nextOverrides != prevOverrides
        if (overridesChanged) {
            _stockOverrides.value = nextOverrides
        }

        viewModelScope.launch {
            _isBusy.value = true
            val bucketResult = firestoreRepo.saveStockBucketsAndTimestamp(
                adminUid = currentUserId,
                affectedCategories = affected,
                allItems = currentAll,
                allowedCategories = _stockMeta.value.allowedCategories
            )
            if (overridesChanged) {
                firestoreRepo.saveStockCategoryOverrides(currentUserId, nextOverrides)
            }
            bucketResult.onSuccess {
                val rememberedNote = if (rememberCategory && overridesChanged) " Kategori diingat untuk impor CSV berikutnya." else ""
                postStatus(
                    if (oldItem == null) "Barang '${updated.name}' ditambahkan ke Buku Stok.$rememberedNote"
                    else "Data '${updated.name}' berhasil diperbarui.$rememberedNote"
                )
            }.onFailure { err ->
                postStatus("Gagal menyimpan barang: ${err.localizedMessage}")
            }
            _isBusy.value = false
        }
    }

    fun deleteStockItem(itemId: String) {
        val currentAll = _stockItems.value
        val target = currentAll.firstOrNull { it.id == itemId } ?: return
        val remaining = currentAll.filterNot { it.id == itemId }

        viewModelScope.launch {
            _isBusy.value = true
            firestoreRepo.saveStockBucketsAndTimestamp(
                adminUid = currentUserId,
                affectedCategories = setOf(target.category),
                allItems = remaining,
                allowedCategories = _stockMeta.value.allowedCategories
            ).onSuccess {
                postStatus("Barang '${target.name}' dihapus dari Buku Stok.")
            }.onFailure { err ->
                postStatus("Gagal menghapus barang: ${err.localizedMessage}")
            }
            _isBusy.value = false
        }
    }

    fun toggleStockCategoryPermission(category: StockCategory, allowed: Boolean) {
        val nextSet = _stockMeta.value.allowedCategories.toMutableSet().apply {
            if (allowed) add(category) else remove(category)
        }
        _stockMeta.value = _stockMeta.value.copy(allowedCategories = nextSet)
        viewModelScope.launch {
            firestoreRepo.updateStockCategoryPermissions(
                adminUid = currentUserId,
                allowedCategories = nextSet,
                currentTotalItems = _stockItems.value.size
            ).onSuccess {
                postStatus(
                    if (allowed) "Izin kategori '${category.displayName}' diaktifkan untuk Karyawan."
                    else "Akses Karyawan ke kategori '${category.displayName}' dicabut."
                )
            }.onFailure { err ->
                postStatus("Gagal mengubah izin kategori: ${err.localizedMessage}")
            }
        }
    }

    // ==================== APP UPDATE PUSH & PLAY STORE TESTING TRACK ====================

    fun pushAppUpdateToEmployees(
        testingTrack: PlayTestingTrack,
        playStoreUrl: String,
        releaseNotes: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            firestoreRepo.pushAppUpdateConfig(
                adminUid = currentUserId,
                targetVersionCode = BuildConfig.VERSION_CODE,
                targetVersionName = BuildConfig.VERSION_NAME,
                testingTrack = testingTrack,
                playStoreUrl = playStoreUrl,
                releaseNotes = releaseNotes
            ).onSuccess { cfg ->
                _appUpdateConfig.value = cfg
                postStatus("Pembaruan v${cfg.targetVersionName} (${cfg.testingTrack.label}) berhasil didorong ke Karyawan.")
            }.onFailure { err ->
                postStatus("Gagal mendorong pembaruan: ${err.localizedMessage}")
            }
            _isBusy.value = false
        }
    }

    fun dismissEmployeeUpdateDialog(pushId: String) {
        if (pushId.isNotBlank()) {
            _dismissedUpdatePushId.value = pushId
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val colIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (colIdx >= 0) cursor.getString(colIdx) else null
                } else null
            } ?: uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    private fun handleFlowError(error: Throwable, section: String) {
        val fsErr = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
        val root = fsErr ?: error
        postStatus("Gagal memuat $section: ${root.localizedMessage ?: "cek koneksi internet"}")
    }

    // ==================== UNIVERSAL BLE WEIGHT SCALE & AUTO-WEIGH ====================

    fun requiredBleScanPermissions(): Array<String> = alexaScaleManager.requiredScanPermissions()

    fun requiredBleConnectPermissions(): Array<String> = alexaScaleManager.requiredConnectPermissions()

    fun hasBleScanPermissions(): Boolean = alexaScaleManager.hasScanPermissions()

    fun hasBleConnectPermissions(): Boolean = alexaScaleManager.hasConnectPermissions()

    fun isBleSupported(): Boolean = alexaScaleManager.isBleSupported()

    fun isBluetoothEnabled(): Boolean = alexaScaleManager.isBluetoothEnabled()

    fun startBleScan() = alexaScaleManager.startScan()

    fun stopBleScan() = alexaScaleManager.stopScan()

    fun clearBleError() = alexaScaleManager.clearError()

    fun setWeighingBleModeActive(active: Boolean) {
        _isWeighingBleModeActive.value = active
        if (!active) {
            resetAutoWeighCycle()
        }
    }

    fun resetAutoWeighCycle() {
        _autoWeighRuntime.value = _autoWeighRuntime.value.copy(
            phase = com.example.domain.AutoWeighPhase.WAITING_FOR_LOAD,
            anchorWeightKg = 0.0,
            stabilizingElapsedMs = 0L,
            zeroHoldElapsedMs = 0L
        )
    }

    fun connectActiveScale() {
        val active = bleUiState.value.activeScale
        if (active == null) {
            postStatus("Tambahkan timbangan BLE terlebih dahulu.")
            return
        }
        alexaScaleManager.connect(active)
    }

    fun switchAndConnectScale(scale: SavedScale) {
        viewModelScope.launch {
            savedScalePrefs.setActiveScale(scale.id)
        }
        alexaScaleManager.connect(scale)
    }

    fun disconnectBleScale() {
        alexaScaleManager.disconnect()
        resetAutoWeighCycle()
    }

    fun saveBleScale(
        label: String,
        macAddress: String,
        divisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO,
        reverseDigits: Boolean = false,
        serviceUuid: String? = null,
        notifyCharacteristicUuid: String? = null,
        editingId: String? = null,
        connectImmediately: Boolean = true
    ) {
        val formattedMac = MacAddressUtils.formatMacInput(macAddress)
        if (!MacAddressUtils.isValidMac(formattedMac)) {
            postStatus("Format alamat MAC tidak valid (gunakan XX:XX:XX:XX:XX:XX).")
            return
        }
        viewModelScope.launch {
            val saved = savedScalePrefs.upsertScale(
                label = label,
                macAddress = formattedMac,
                divisorMode = divisorMode,
                reverseDigits = reverseDigits,
                serviceUuid = serviceUuid,
                notifyCharacteristicUuid = notifyCharacteristicUuid,
                editingId = editingId,
                setAsActive = true
            )
            alexaScaleManager.updateActiveScaleFormat(saved.id, saved.divisorMode, saved.reverseDigits)
            postStatus("Timbangan '${saved.label}' ($formattedMac) tersimpan.")
            if (connectImmediately && alexaScaleManager.hasConnectPermissions() && alexaScaleManager.isBluetoothEnabled()) {
                alexaScaleManager.connect(saved)
            }
        }
    }

    fun updateActiveScaleCalibration(
        scaleId: String,
        divisorMode: ScaleDivisorMode,
        reverseDigits: Boolean
    ) {
        alexaScaleManager.updateActiveScaleFormat(scaleId, divisorMode, reverseDigits)
        viewModelScope.launch {
            savedScalePrefs.updateScaleCalibration(scaleId, divisorMode, reverseDigits)
        }
    }

    fun deleteBleScale(scaleId: String) {
        if (alexaScaleManager.runtimeState.value.connectedScaleId == scaleId) {
            alexaScaleManager.disconnect()
        }
        viewModelScope.launch {
            savedScalePrefs.deleteScale(scaleId)
            postStatus("Timbangan dihapus dari daftar.")
        }
    }

    /**
     * Used by BluetoothAutoSetupWizardDialog to save an auto-selected BLE candidate
     * and immediately initiate GATT connection + probing without noisy toast spam.
     */
    fun saveAndConnectAutoSetupCandidate(device: com.example.domain.BleDiscoveredDevice) {
        alexaScaleManager.stopScan()
        val formattedMac = MacAddressUtils.formatMacInput(device.macAddress)
        if (!MacAddressUtils.isValidMac(formattedMac)) return
        val label = device.name.trim().ifBlank { "Timbangan BLE" }.take(32)
        viewModelScope.launch {
            val saved = savedScalePrefs.upsertScale(
                label = label,
                macAddress = formattedMac,
                divisorMode = ScaleDivisorMode.AUTO,
                reverseDigits = false,
                setAsActive = true
            )
            alexaScaleManager.updateActiveScaleFormat(saved.id, saved.divisorMode, saved.reverseDigits)
            if (alexaScaleManager.hasConnectPermissions() && alexaScaleManager.isBluetoothEnabled()) {
                alexaScaleManager.connect(saved)
            }
        }
    }

    /**
     * Used by BluetoothAutoSetupWizardDialog when a scale fails to produce a >0 kg reading
     * within the verification window: disconnects cleanly and removes it from saved scales.
     */
    fun removeFailedAutoSetupScale(scaleId: String?, macAddress: String?) {
        alexaScaleManager.disconnect()
        viewModelScope.launch {
            savedScalePrefs.deleteScaleByIdOrMac(scaleId = scaleId, macAddress = macAddress)
        }
    }

    fun setBleAutoFillEnabled(enabled: Boolean) {
        viewModelScope.launch {
            savedScalePrefs.setAutoFillEnabled(enabled)
        }
    }

    fun setWeightDecimalPrecision(precision: WeightDecimalPrecision) {
        viewModelScope.launch {
            savedScalePrefs.setDecimalPrecision(precision)
        }
    }

    fun setAutoWeighEnabled(enabled: Boolean) {
        resetAutoWeighCycle()
        viewModelScope.launch {
            savedScalePrefs.updateAutoWeighConfig { it.copy(autoWeighEnabled = enabled) }
        }
    }

    fun setAutoWeighMinThreshold(kg: Double) {
        val safe = kg.coerceIn(0.1, 9999.0)
        viewModelScope.launch {
            savedScalePrefs.updateAutoWeighConfig { it.copy(minThresholdWeight = safe) }
        }
    }

    fun setAutoWeighStabilityDuration(seconds: Int) {
        val safe = seconds.coerceIn(2, 10)
        viewModelScope.launch {
            savedScalePrefs.updateAutoWeighConfig { it.copy(stabilityDurationSeconds = safe) }
        }
    }

    fun setAutoWeighTolerance(kg: Double) {
        val safe = kg.coerceIn(0.0, 5.0)
        viewModelScope.launch {
            savedScalePrefs.updateAutoWeighConfig { it.copy(stabilityTolerance = safe) }
        }
    }

    fun setAutoWeighZeroReset(kg: Double) {
        val safe = kg.coerceIn(0.0, 50.0)
        viewModelScope.launch {
            savedScalePrefs.updateAutoWeighConfig { it.copy(zeroResetThreshold = safe) }
        }
    }

    // ==================== SMART AUDIT CAMERA & OPTIONAL OCR AUTO-WEIGH ====================

    private fun activeWorkspaceAdminUid(): String {
        val cfg = sessionConfig.value
        return if (cfg.role == UserRole.ADMIN) currentUserId else cfg.pairedAdminUid
    }

    fun observeAuditPhotosForScope(ticketScopeId: String): kotlinx.coroutines.flow.Flow<Map<Int, AuditPhotoRecord>> {
        return auditPhotoRepo.observePhotosForScope(ticketScopeId)
    }

    suspend fun loadAuditPhotosForTicket(ticketId: String): List<AuditPhotoRecord> {
        val cfg = sessionConfig.value
        val targetAdminUid = activeWorkspaceAdminUid()
        val empFilter = if (cfg.role == UserRole.ADMIN) null else currentUserId
        return auditPhotoRepo.loadPhotosForTicket(
            adminUid = targetAdminUid,
            ticketId = ticketId,
            employeeUidFilter = empFilter
        )
    }

    fun saveCapturedAuditPhoto(
        ticketScopeId: String,
        rowIndex: Int,
        rowId: String,
        weightKg: Double,
        source: AuditCaptureSource,
        webpBytes: ByteArray
    ) {
        val targetAdminUid = activeWorkspaceAdminUid()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                auditPhotoRepo.saveAndSyncCapturedPhoto(
                    adminUid = targetAdminUid,
                    ticketScopeId = ticketScopeId,
                    rowIndex = rowIndex,
                    rowId = rowId,
                    weightKg = weightKg,
                    captureSource = source,
                    webpBytes = webpBytes
                )
            }
        }
    }

    fun deleteAuditPhotoForCell(ticketScopeId: String, rowIndex: Int) {
        val targetAdminUid = activeWorkspaceAdminUid()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                auditPhotoRepo.deletePhotosForCell(
                    adminUid = targetAdminUid,
                    ticketScopeId = ticketScopeId,
                    rowIndex = rowIndex
                )
            }
        }
    }

    fun triggerDrivePhotoBackupForTicket(ticketId: String, depositorName: String) {
        if (sessionConfig.value.role != UserRole.ADMIN) return
        viewModelScope.launch {
            _isBackingUpPhotosDrive.value = true
            when (val authState = driveSheetsSync.requestAuthorization()) {
                is DriveAuthState.Authorized -> {
                    performDrivePhotoBackupWithToken(authState.accessToken, ticketId, depositorName)
                }
                is DriveAuthState.NeedsConsent -> {
                    pendingDrivePhotoBackupAfterConsent = ticketId to depositorName
                    _pendingDriveConsent.value = authState.pendingIntent
                }
                is DriveAuthState.Error -> {
                    _isBackingUpPhotosDrive.value = false
                    postStatus(authState.message)
                }
            }
        }
    }

    private suspend fun performDrivePhotoBackupWithToken(
        token: String,
        ticketId: String,
        depositorName: String
    ) {
        _isBackingUpPhotosDrive.value = true
        val cfg = sessionPrefs.current()
        val items = auditPhotoRepo.buildDriveUploadItemsForTicket(
            adminUid = currentUserId,
            ticketId = ticketId,
            depositorName = depositorName
        )
        driveSheetsSync.backupAuditPhotosToDrive(
            accessToken = token,
            existingRootFolderId = cfg.driveFolderId,
            items = items
        ).onSuccess { result ->
            if (result.folderId.isNotBlank() && result.folderId != cfg.driveFolderId) {
                sessionPrefs.saveDriveSheetsConfig(result.folderId, cfg.spreadsheetId)
            }
            auditPhotoRepo.markDriveBackedUp(result.uploadedPhotoIds)
            postStatus(result.message)
        }.onFailure { err ->
            postStatus("Backup foto ke Google Drive gagal: ${err.localizedMessage}")
        }
        _isBackingUpPhotosDrive.value = false
    }

    fun setOcrWeighMode(mode: OcrWeighMode) {
        viewModelScope.launch {
            ocrWeighPrefs.updateConfig { it.copy(mode = mode) }
            // Avoid dual auto-fill conflict: pause BLE full-auto when Camera OCR Auto-Cycle is enabled
            if (mode == OcrWeighMode.AUTO_CYCLE && bleUiState.value.autoWeighConfig.autoWeighEnabled) {
                savedScalePrefs.updateAutoWeighConfig { it.copy(autoWeighEnabled = false) }
            }
        }
    }

    fun updateOcrWeighConfig(transform: (OcrWeighConfig) -> OcrWeighConfig) {
        viewModelScope.launch {
            ocrWeighPrefs.updateConfig(transform)
        }
    }

    fun saveOcrCalibration(
        lockedRoiRect: NormalizedRect?,
        cameraZoomRatio: Float,
        lcdContrastBoostEnabled: Boolean
    ) {
        viewModelScope.launch {
            ocrWeighPrefs.updateConfig {
                it.copy(
                    lockedRoiRect = lockedRoiRect,
                    cameraZoomRatio = cameraZoomRatio.coerceIn(1.0f, 8.0f),
                    lcdContrastBoostEnabled = lcdContrastBoostEnabled
                )
            }
        }
    }

    fun updateWorkspaceCameraPolicy(
        allowEmployeeCameraControl: Boolean? = null,
        globalOcrContributeEnabled: Boolean? = null
    ) {
        val adminUid = activeWorkspaceAdminUid()
        if (adminUid.isBlank()) return
        val current = _workspaceCameraPolicy.value
        val updated = current.copy(
            allowEmployeeCameraControl = allowEmployeeCameraControl ?: current.allowEmployeeCameraControl,
            globalOcrContributeEnabled = globalOcrContributeEnabled ?: current.globalOcrContributeEnabled,
            updatedAtMillis = System.currentTimeMillis()
        )
        _workspaceCameraPolicy.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { ocrWeighPrefs.saveCachedCameraPolicy(updated) }
            firestoreRepo.saveWorkspaceCameraPolicy(adminUid, updated).onSuccess {
                val msg = when {
                    allowEmployeeCameraControl == true -> "Karyawan diizinkan melihat pratinjau & atur Bidik LCD."
                    allowEmployeeCameraControl == false -> "Kamera karyawan dikunci otomatis pada mode Hide (latar belakang)."
                    globalOcrContributeEnabled == true -> "Kontribusi pembelajaran OCR Cloud Global diaktifkan."
                    globalOcrContributeEnabled == false -> "Kontribusi upload Cloud Global dimatikan (tetap menerima model global)."
                    else -> "Kebijakan kamera & OCR diperbarui."
                }
                postStatus(msg)
            }.onFailure { err ->
                postStatus("Gagal menyimpan kebijakan kamera: ${err.localizedMessage}")
            }
        }
    }

    /**
     * Silently learns from every confirmed weight across Manual, Voice, BLE, OCR, cell overwrite,
     * and Gemini Vision verification — updates the local shard, merges into the Global Cloud model,
     * and uploads to `/globalOcrShards/{uid}` when Global OCR contribution is active.
     */
    fun recordSilentOcrLearning(
        commodityId: String?,
        confirmedWeightKg: Double,
        rawOcrText: String? = null,
        commodityName: String? = null
    ) {
        if (!confirmedWeightKg.isFinite() || confirmedWeightKg <= 0.0 || confirmedWeightKg > 10_000.0) return
        val normalizedCommKey = OcrVisualExemplarMatcher.normalizeCommodityKey(commodityName)
            .ifBlank { commodityId.orEmpty() }
        val updatedShard = OcrHistoricalLearningEngine.learnFromConfirmedWeight(
            current = _localOcrShard.value,
            commodityId = normalizedCommKey.ifBlank { null },
            confirmedWeightKg = confirmedWeightKg,
            rawOcrText = rawOcrText
        )
        _localOcrShard.value = updatedShard
        recomputeActiveGlobalOcrModel()
        scheduleOcrProfilePersistence(activeWorkspaceAdminUid(), updatedShard)
    }

    /**
     * Uploads a supervised visual LCD crop exemplar (tiny LCD-only WebP + 128-bit perceptual hash +
     * raw OCR + confirmed ground-truth weight + commodity name — zero ticket PII) into the Global
     * Cloud OCR learning database so ALL app users benefit immediately.
     */
    fun contributeGlobalVisualExemplar(
        weightKg: Double,
        rawOcrText: String?,
        commodityName: String?,
        captureSource: String,
        visualHashHex: String,
        lcdCropWebpBase64: String,
        forceImmediate: Boolean = false
    ) {
        if (!_workspaceCameraPolicy.value.globalOcrContributeEnabled) return
        if (!weightKg.isFinite() || weightKg <= 0.0 || weightKg > 10_000.0) return
        val now = SystemClock.elapsedRealtime()
        if (!forceImmediate && now - lastExemplarUploadRealtimeMs < 6_000L) return
        lastExemplarUploadRealtimeMs = now

        val formatted = WeighingCalculator.formatKg(weightKg)
        viewModelScope.launch(Dispatchers.IO) {
            firestoreRepo.saveOwnGlobalOcrExemplar(
                weightKg = weightKg,
                formattedWeight = formatted,
                rawOcrText = rawOcrText.orEmpty(),
                commodityName = commodityName.orEmpty(),
                visualHashHex = visualHashHex,
                lcdCropWebpBase64 = lcdCropWebpBase64,
                captureSource = captureSource
            )
        }
    }

    /**
     * Feeds a captured indicator bounding box from an Employee phone (even in hidden background mode)
     * into the autonomous Auto-ROI learner so the phone locks onto the scale LCD automatically.
     */
    fun observeEmployeeAutoRoiCapture(
        detectedBox: NormalizedRect?,
        confirmedWeightKg: Double,
        detectedWeightKg: Double?
    ) {
        if (detectedBox == null || confirmedWeightKg <= 0.0) return
        val prev = _autoLearnedEmployeeRoi.value
        val next = employeeAutoRoiLearner.observeCaptureIndicatorBox(
            detectedBox = detectedBox,
            confirmedWeightKg = confirmedWeightKg,
            detectedWeightKg = detectedWeightKg
        )
        if (next != null && next != prev) {
            _autoLearnedEmployeeRoi.value = next
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { ocrWeighPrefs.saveAutoLearnedRoi(next) }
            }
        }
    }

    /**
     * Optional on-demand Gemini Vision LCD verification ("Cek AI") for blurry/glared/distant screens.
     * Injects up to 3 relevant Global Cloud visual LCD exemplars as multimodal few-shot examples,
     * transparently reports real errors, and automatically feeds verified visual exemplars back
     * into the Global Cloud OCR learning database for all app users.
     */
    fun verifyScaleDisplayWithGeminiVision(
        bitmap: Bitmap,
        commodityId: String?,
        commodityName: String?,
        lastRawOcrText: String?,
        onVerifiedWeight: (Double) -> Unit
    ) {
        ocrVisionVerifyJob?.cancel()
        ocrVisionVerifyJob = viewModelScope.launch {
            _ocrVisionVerifyState.value = OcrVisionVerifyState.Analyzing
            try {
                val profile = _ocrLearningProfile.value
                val normalizedCommKey = OcrVisualExemplarMatcher.normalizeCommodityKey(commodityName)
                    .ifBlank { commodityId.orEmpty() }
                val prior = normalizedCommKey.takeIf { it.isNotBlank() }?.let { profile.commodityPriors[it] }
                val liveHash = withContext(Dispatchers.Default) {
                    runCatching { Lcd7SegmentPreprocessor.computePerceptualHashHex(bitmap) }.getOrNull()
                }
                val fewShot = OcrVisualExemplarMatcher.selectFewShotExemplars(
                    exemplars = _globalOcrExemplars.value,
                    commodityName = commodityName,
                    liveRawOcrText = lastRawOcrText,
                    liveHashHex = liveHash,
                    maxCount = 3
                )
                val result = scaleVisionReader.readScaleDisplay(
                    bitmap = bitmap,
                    commodityName = commodityName,
                    commodityPrior = prior,
                    profile = profile,
                    fewShotExemplars = fewShot
                )
                result.onSuccess { read ->
                    _ocrVisionVerifyState.value = OcrVisionVerifyState.Success(
                        weightKg = read.weightKg,
                        rawDisplayText = read.rawDisplayText,
                        confidence = read.confidence,
                        unit = read.unit
                    )
                    // Close the global learning loop: train both statistical shard AND visual LCD exemplar!
                    recordSilentOcrLearning(
                        commodityId = commodityId,
                        confirmedWeightKg = read.weightKg,
                        rawOcrText = lastRawOcrText?.takeIf { it.isNotBlank() } ?: read.rawDisplayText,
                        commodityName = commodityName
                    )
                    val visualPayload = withContext(Dispatchers.Default) {
                        runCatching { Lcd7SegmentPreprocessor.extractVisualExemplarPayload(bitmap, null) }.getOrNull()
                    }
                    if (visualPayload != null) {
                        contributeGlobalVisualExemplar(
                            weightKg = read.weightKg,
                            rawOcrText = lastRawOcrText?.takeIf { it.isNotBlank() } ?: read.rawDisplayText,
                            commodityName = commodityName,
                            captureSource = "GEMINI_VISION",
                            visualHashHex = visualPayload.visualHashHex,
                            lcdCropWebpBase64 = visualPayload.lcdCropWebpBase64,
                            forceImmediate = true
                        )
                    }
                    onVerifiedWeight(read.weightKg)
                }.onFailure { err ->
                    _ocrVisionVerifyState.value = OcrVisionVerifyState.Error(
                        err.localizedMessage ?: "Gagal memverifikasi angka timbangan dengan AI."
                    )
                }
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
    }

    fun clearOcrVisionVerifyState() {
        _ocrVisionVerifyState.value = OcrVisionVerifyState.Idle
    }

    fun postStatus(msg: String) {
        _statusMessage.value = msg
    }

    fun clearStatus() {
        _statusMessage.value = null
    }

    override fun onCleared() {
        cancelRoleJobs()
        lanAlertManager.stopInterruptFeedback()
        alexaScaleManager.release()
        super.onCleared()
    }

    companion object {
        fun provideFactory(context: Context, userId: String): ViewModelProvider.Factory {
            val appCtx = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TimbangViewModel(
                        appContext = appCtx,
                        currentUserId = userId,
                        firestoreRepo = FirestoreRepository(appCtx),
                        database = AppDatabase.getInstance(appCtx),
                        sessionPrefs = SessionPreferences(appCtx),
                        driveSheetsSync = GoogleDriveSheetsSync(appCtx),
                        lanAlertManager = LanAlertManager(appCtx),
                        savedScalePrefs = SavedScalePreferences(appCtx)
                    ) as T
                }
            }
        }
    }
}
