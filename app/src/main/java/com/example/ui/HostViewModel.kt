package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AdminAiAssistant
import com.example.data.model.AdminChatMessage
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.BootstrapPackage
import com.example.data.model.ConsoleLine
import com.example.data.model.CouponCode
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.data.model.ProbeResult
import com.example.data.model.SandboxInventory
import com.example.data.model.UiState
import com.example.data.repository.AdminPolicyStore
import com.example.data.repository.GuestHostDataStore
import com.example.data.repository.HostDataStore
import com.example.security.CryptoVaultManager
import com.example.server.LocalHostServer
import com.example.server.MountedPayload
import com.example.server.ParsedRunnerPlan
import com.example.server.TermuxAutoBootstrapper
import com.example.server.TermuxSandboxManager
import com.example.server.TermuxScriptRunner
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

class HostViewModel(
    private val dataStore: HostDataStore,
    private val vault: CryptoVaultManager,
    private val bootstrapper: TermuxAutoBootstrapper,
    private val sandboxManager: TermuxSandboxManager,
    private val policyStore: AdminPolicyStore,
    private val currentUserId: String,
    private val aiAssistant: AdminAiAssistant = AdminAiAssistant()
) : ViewModel() {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val secureRandom = SecureRandom()

    val isCloudSynced: Boolean = !dataStore.isGuestMode

    val adminPolicy: StateFlow<AdminPayloadPolicy> = policyStore.policy

    private val _sandboxInventory = MutableStateFlow<SandboxInventory?>(null)
    val sandboxInventory: StateFlow<SandboxInventory?> = _sandboxInventory.asStateFlow()

    private val _activeRunnerPlan = MutableStateFlow<ParsedRunnerPlan?>(null)
    val activeRunnerPlan: StateFlow<ParsedRunnerPlan?> = _activeRunnerPlan.asStateFlow()

    private val _redeemFeedback = MutableStateFlow<Pair<Boolean, String>?>(null)
    val redeemFeedback: StateFlow<Pair<Boolean, String>?> = _redeemFeedback.asStateFlow()

    private val _adminChatMessages = MutableStateFlow(
        listOf(
            AdminChatMessage(
                id = "ai_welcome",
                isUser = false,
                text = "SR Admin AI ready. Ask me to inspect the uploaded ZIP/script preview or tap 'AI Auto-Check & Apply' to configure locks & auto-cycle automatically."
            )
        )
    )
    val adminChatMessages: StateFlow<List<AdminChatMessage>> = _adminChatMessages.asStateFlow()

    private val _adminAiBusy = MutableStateFlow(false)
    val adminAiBusy: StateFlow<Boolean> = _adminAiBusy.asStateFlow()

    private val _adminAiError = MutableStateFlow<String?>(null)
    val adminAiError: StateFlow<String?> = _adminAiError.asStateFlow()

    private val _consoleLines = MutableStateFlow<List<ConsoleLine>>(emptyList())
    val consoleLines: StateFlow<List<ConsoleLine>> = _consoleLines.asStateFlow()

    private val _packages = MutableStateFlow<List<BootstrapPackage>>(bootstrapper.loadPackages())
    val packages: StateFlow<List<BootstrapPackage>> = _packages.asStateFlow()

    private val _bootstrapping = MutableStateFlow(false)
    val bootstrapping: StateFlow<Boolean> = _bootstrapping.asStateFlow()

    private val _boundPort = MutableStateFlow(0)
    val boundPort: StateFlow<Int> = _boundPort.asStateFlow()

    private val _serverActive = MutableStateFlow(false)
    val serverActive: StateFlow<Boolean> = _serverActive.asStateFlow()

    private val _probeResult = MutableStateFlow<ProbeResult?>(null)
    val probeResult: StateFlow<ProbeResult?> = _probeResult.asStateFlow()

    private val _actionBanner = MutableStateFlow<String?>(null)
    val actionBanner: StateFlow<String?> = _actionBanner.asStateFlow()

    private val _hasCustomPin = MutableStateFlow(vault.hasCustomPin())
    val hasCustomPin: StateFlow<Boolean> = _hasCustomPin.asStateFlow()

    private val _keepAlive24x7 = MutableStateFlow(true)
    val keepAlive24x7: StateFlow<Boolean> = _keepAlive24x7.asStateFlow()

    private val _overlayEnabled = MutableStateFlow(true)
    val overlayEnabled: StateFlow<Boolean> = _overlayEnabled.asStateFlow()

    private val _pipTriggerCount = MutableStateFlow(0)
    val pipTriggerCount: StateFlow<Int> = _pipTriggerCount.asStateFlow()

    private val _pendingRunnerPlan = MutableStateFlow<ParsedRunnerPlan?>(null)
    val pendingRunnerPlan: StateFlow<ParsedRunnerPlan?> = _pendingRunnerPlan.asStateFlow()

    private val _selectedRouteLabel = MutableStateFlow("Direct 24/7")
    val selectedRouteLabel: StateFlow<String> = _selectedRouteLabel.asStateFlow()

    private val _showAdminPanel = MutableStateFlow(false)
    val showAdminPanel: StateFlow<Boolean> = _showAdminPanel.asStateFlow()

    private val _showRedeemDialog = MutableStateFlow(false)
    val showRedeemDialog: StateFlow<Boolean> = _showRedeemDialog.asStateFlow()

    private val localServer = LocalHostServer(
        scope = viewModelScope,
        onServerLog = { level, source, msg ->
            appendLocalConsole(level, source, msg)
        }
    )

    val configState: StateFlow<UiState<HostConfig>> = dataStore.observeConfig()
        .map<HostConfig?, UiState<HostConfig>> { cfg ->
            val base = cfg ?: HostConfig(userId = currentUserId, operatorName = LOCKED_OPERATOR)
            UiState.Success(base.copy(operatorName = LOCKED_OPERATOR))
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            appendLocalConsole(LogLevel.ERROR, LogSource.CLOUD, rootError.message ?: "Config stream error")
            emit(UiState.Error(rootError.message ?: "Failed to load node configuration"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val filesState: StateFlow<UiState<List<HostedFile>>> = dataStore.observeHostedFiles()
        .map<List<HostedFile>, UiState<List<HostedFile>>> { list ->
            UiState.Success(list.sortedByDescending { it.updatedAt?.seconds ?: 0L })
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            appendLocalConsole(LogLevel.ERROR, LogSource.CLOUD, rootError.message ?: "Cloud sync error")
            emit(UiState.Error(rootError.message ?: "Failed to sync online payload"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val couponsState: StateFlow<UiState<List<CouponCode>>> = dataStore.observeCoupons()
        .map<List<CouponCode>, UiState<List<CouponCode>>> { list ->
            UiState.Success(list.sortedByDescending { it.createdAt?.seconds ?: 0L })
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(UiState.Success(emptyList()))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Success(emptyList())
        )

    private var syncRuntimeJob: Job? = null
    private var watchdogJob: Job? = null
    private var lastMountedSignature: String? = null
    private var lastNotifiedFileId: String? = null
    private var hadMountedPayload: Boolean = false

    @Volatile
    private var userStoppedManually: Boolean = false

    @Volatile
    private var runCreditCharged: Boolean = false

    init {
        initializeEnvironment()
        observeRuntimeSync()
        startAutoRecoveryWatchdog()
    }

    private fun appendBanner() {
        appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "SR TermHost Ready (Operator: SR | Python 3.8–3.13 + AI Guard)")
    }

    private fun initializeEnvironment() {
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            dataStore.updateConfigFields(operatorName = LOCKED_OPERATOR)
            runAutoBootstrap(forceReinstall = false, silent = true)

            if (dataStore is GuestHostDataStore) {
                withContext(Dispatchers.IO) {
                    dataStore.seedDefaultPayloadIfEmpty(
                        fileName = DEFAULT_RUNTIME_FILE_NAME,
                        mimeType = "text/x-shellscript",
                        plainBytes = DEFAULT_RUNTIME_SCRIPT.toByteArray(Charsets.UTF_8)
                    )
                }
            }
        }
    }

    private var lastSharedPayloadId: String? = null

    /**
     * AI Auto-Recovery Supervisor: automatically keeps the 24/7 cycle running and restarts
     * the host daemon if it ever stops unexpectedly — ONLY stops when user taps STOP or LOCK.
     * Automatic cycle ticks and recoveries never consume additional user credits.
     */
    private fun startAutoRecoveryWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = viewModelScope.launch {
            var cycleTicks = 0
            while (isActive) {
                delay(4000L)
                val cfg = (configState.value as? UiState.Success)?.data ?: continue
                if (userStoppedManually || cfg.vaultLocked || cfg.maintenanceMode) {
                    cycleTicks = 0
                    continue
                }
                if (cfg.hostRunning && cfg.onlineConnected) {
                    if (!localServer.isRunning) {
                        appendLocalConsole(
                            LogLevel.WARN,
                            LogSource.HOST,
                            "[AI-GUARD] Unexpected stop detected — auto-restarting 24/7 cycle..."
                        )
                        val activeFile = currentFiles().firstOrNull { it.id == cfg.activeFileId }
                            ?: currentFiles().firstOrNull { it.active }
                            ?: currentFiles().firstOrNull()
                        if (activeFile != null) {
                            mountAndStartServer(cfg, activeFile)
                            lastMountedSignature = "${activeFile.id}:${activeFile.sha256Hash}:${cfg.hostPort}"
                        } else {
                            val port = localServer.start(cfg.hostPort.toInt())
                            _boundPort.value = port
                            _serverActive.value = true
                        }
                    } else {
                        cycleTicks++
                        if (cycleTicks % 8 == 0) {
                            appendLocalConsole(
                                LogLevel.INFO,
                                LogSource.HOST,
                                "[AI-CYCLE] 24/7 sandbox active on 127.0.0.1:${_boundPort.value} (SR Guard OK)"
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observeRuntimeSync() {
        syncRuntimeJob?.cancel()
        syncRuntimeJob = viewModelScope.launch {
            combine(configState, filesState) { cfgState, filesSt ->
                cfgState to filesSt
            }.collect { (cfgState, filesSt) ->
                val cfg = (cfgState as? UiState.Success)?.data ?: return@collect
                val files = (filesSt as? UiState.Success)?.data ?: emptyList()

                localServer.vaultLocked = cfg.vaultLocked
                localServer.maintenanceMode = cfg.maintenanceMode
                localServer.maintenanceMessage = cfg.maintenanceMessage.ifBlank {
                    "System under scheduled maintenance by SR"
                }

                val latestShared = files.firstOrNull {
                    it.id.startsWith(CryptoVaultManager.SHARED_FILE_PREFIX) && it.active
                }
                if (latestShared != null &&
                    lastSharedPayloadId != null &&
                    latestShared.id != lastSharedPayloadId &&
                    cfg.activeFileId != latestShared.id
                ) {
                    lastSharedPayloadId = latestShared.id
                    dataStore.updateConfigFields(activeFileId = latestShared.id)
                } else if (latestShared != null && lastSharedPayloadId == null) {
                    lastSharedPayloadId = latestShared.id
                }

                val activeFile = files.firstOrNull { it.id == cfg.activeFileId }
                    ?: latestShared
                    ?: files.firstOrNull { it.active }
                    ?: files.firstOrNull()

                if (activeFile == null && hadMountedPayload) {
                    hadMountedPayload = false
                    lastNotifiedFileId = null
                    runCreditCharged = false
                    _pendingRunnerPlan.value = null
                    localServer.stop()
                    localServer.wipeMountedPayload()
                    lastMountedSignature = null
                    _boundPort.value = 0
                    _serverActive.value = false
                    appendLocalConsole(
                        LogLevel.WARN,
                        LogSource.CLOUD,
                        "Active payload removed online — host stopped & RAM wiped."
                    )
                    return@collect
                }

                if (activeFile != null && activeFile.id != lastNotifiedFileId && !cfg.vaultLocked) {
                    lastNotifiedFileId = activeFile.id
                    _pendingRunnerPlan.value = null
                    syncFileIntoSandbox(activeFile)
                    if (cfg.hostRunning && !cfg.maintenanceMode) {
                        triggerAutoCycle(activeFile)
                    }
                }

                if (cfg.vaultLocked || cfg.maintenanceMode || !cfg.onlineConnected || !cfg.hostRunning) {
                    if (localServer.isRunning) {
                        localServer.stop()
                    }
                    localServer.wipeMountedPayload()
                    lastMountedSignature = null
                    _boundPort.value = 0
                    _serverActive.value = false
                    return@collect
                }

                if (activeFile != null) {
                    hadMountedPayload = true
                    val sig = "${activeFile.id}:${activeFile.sha256Hash}:${cfg.hostPort}"
                    if (lastMountedSignature != sig || !localServer.isRunning) {
                        mountAndStartServer(cfg, activeFile)
                        lastMountedSignature = sig
                    }
                } else {
                    localServer.wipeMountedPayload()
                    lastMountedSignature = null
                    if (!localServer.isRunning) {
                        val port = localServer.start(cfg.hostPort.toInt())
                        _boundPort.value = port
                        _serverActive.value = true
                    }
                }
            }
        }
    }

    private suspend fun syncFileIntoSandbox(file: HostedFile): SandboxInventory? {
        return try {
            val cipherText = dataStore.resolveCloudCiphertext(file)
            val plainBytes = withContext(Dispatchers.Default) {
                vault.openInMemory(
                    uid = currentUserId,
                    fileId = file.id,
                    cloudCipherBase64 = cipherText,
                    cloudIvBase64 = file.encryptionIv
                )
            }
            try {
                val policy = adminPolicy.value
                val inventory = withContext(Dispatchers.IO) {
                    sandboxManager.syncPayloadToSandbox(
                        fileId = file.id,
                        fileName = file.fileName,
                        plainBytes = plainBytes,
                        autoExtractZip = policy.autoExtractZip,
                        adminAddedFiles = policy.adminAddedFiles
                    )
                }
                _sandboxInventory.value = inventory
                _activeRunnerPlan.value = withContext(Dispatchers.Default) {
                    TermuxScriptRunner.analyzeFileForRunner(file.fileName, plainBytes)
                }
                inventory
            } finally {
                vault.wipeSensitiveMemory(plainBytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun mountAndStartServer(cfg: HostConfig, file: HostedFile) {
        try {
            val cipherText = dataStore.resolveCloudCiphertext(file)
            val plainBytes = withContext(Dispatchers.Default) {
                vault.openInMemory(
                    uid = currentUserId,
                    fileId = file.id,
                    cloudCipherBase64 = cipherText,
                    cloudIvBase64 = file.encryptionIv
                )
            }
            val policy = adminPolicy.value
            val inventory = withContext(Dispatchers.IO) {
                sandboxManager.syncPayloadToSandbox(
                    fileId = file.id,
                    fileName = file.fileName,
                    plainBytes = plainBytes,
                    autoExtractZip = policy.autoExtractZip,
                    adminAddedFiles = policy.adminAddedFiles
                )
            }
            _sandboxInventory.value = inventory
            _activeRunnerPlan.value = withContext(Dispatchers.Default) {
                TermuxScriptRunner.analyzeFileForRunner(file.fileName, plainBytes)
            }
            localServer.mountPayload(
                MountedPayload(
                    fileId = file.id,
                    fileName = file.fileName,
                    mimeType = file.mimeType,
                    bytes = plainBytes,
                    sha256Hex = file.sha256Hash
                )
            )
            if (!localServer.isRunning) {
                val port = localServer.start(cfg.hostPort.toInt())
                _boundPort.value = port
                _serverActive.value = true
            } else {
                _boundPort.value = localServer.boundPort
                _serverActive.value = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            appendLocalConsole(LogLevel.ERROR, LogSource.VAULT, "Failed to decrypt payload: ${e.message}")
        }
    }

    private suspend fun triggerAutoCycle(file: HostedFile) {
        val bytes = try {
            val cipherText = dataStore.resolveCloudCiphertext(file)
            withContext(Dispatchers.Default) {
                vault.openInMemory(
                    uid = currentUserId,
                    fileId = file.id,
                    cloudCipherBase64 = cipherText,
                    cloudIvBase64 = file.encryptionIv
                )
            }
        } catch (e: Exception) {
            appendLocalConsole(LogLevel.ERROR, LogSource.VAULT, "Cannot read encrypted file: ${e.message}")
            return
        }

        val policy = adminPolicy.value
        val inventory = withContext(Dispatchers.IO) {
            sandboxManager.syncPayloadToSandbox(
                fileId = file.id,
                fileName = file.fileName,
                plainBytes = bytes,
                autoExtractZip = policy.autoExtractZip,
                adminAddedFiles = policy.adminAddedFiles
            )
        }
        _sandboxInventory.value = inventory
        if (inventory.isZip && policy.autoExtractZip) {
            appendLocalConsole(
                LogLevel.SUCCESS,
                LogSource.VAULT,
                "Auto-extracted ${inventory.extractedCount} safe files into ${inventory.workspacePath} (delete-protected)."
            )
        }

        val plan = TermuxScriptRunner.analyzeFileForRunner(file.fileName, bytes)
        _activeRunnerPlan.value = plan
        vault.wipeSensitiveMemory(bytes)
        _pendingRunnerPlan.value = null
        TermuxScriptRunner.runAutoCycle(
            plan = plan,
            policy = policy,
            onAutoInstallModule = { mod ->
                if (policy.autoInstallPackages) {
                    bootstrapper.installExtraModule(mod)
                }
            }
        ) { level, source, msg ->
            appendLocalConsole(level, source, msg)
        }
    }

    private suspend fun ensureAndDeductRunCredit(): Boolean {
        if (runCreditCharged) return true
        val cfg = currentConfig()
        if (cfg.credits <= 0L) {
            appendLocalConsole(
                LogLevel.WARN,
                LogSource.TERM,
                "0 Credits remaining (1 Credit = 1 Run). Redeem a coupon code to continue."
            )
            _actionBanner.value = "0 credits left. Redeem a coupon code."
            _redeemFeedback.value = null
            _showRedeemDialog.value = true
            return false
        }
        val remaining = (cfg.credits - 1L).coerceAtLeast(0L)
        val res = dataStore.updateConfigFields(credits = remaining)
        if (res.isFailure) {
            _actionBanner.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to reserve run credit"
            return false
        }
        runCreditCharged = true
        appendLocalConsole(
            LogLevel.INFO,
            LogSource.TERM,
            "Credit used (-1 CR). Remaining balance: $remaining CR."
        )
        return true
    }

    fun runAutoBootstrap(forceReinstall: Boolean = false, silent: Boolean = false) {
        if (_bootstrapping.value) return
        viewModelScope.launch {
            if (!silent) _bootstrapping.value = true
            val result = bootstrapper.runAutoInstall(LOCKED_OPERATOR, forceReinstall) { level, source, msg ->
                if (!silent) appendLocalConsole(level, source, msg)
            }
            _packages.value = result
            _bootstrapping.value = false
            dataStore.updateConfigFields(autoInstalled = true)
            if (!silent) {
                dataStore.appendLog(LogLevel.SUCCESS, LogSource.PKG, "Python 3.8-3.13 & sandbox modules verified for SR")
            }
        }
    }

    fun runActiveFile() {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("Run")
            return
        }
        if (!adminPolicy.value.allowUserStart) {
            blockForPolicy("START is locked by Admin policy.")
            return
        }
        startHost()
    }

    fun selectRunnerMenuOption(optionNumber: String) {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("Option selection")
            return
        }
        val plan = _pendingRunnerPlan.value ?: return
        val chosen = plan.menuOptions.firstOrNull { it.number == optionNumber.trim() }
            ?: run {
                appendLocalConsole(
                    LogLevel.WARN,
                    LogSource.TERM,
                    "Invalid option '$optionNumber'. Enter 1-${plan.menuOptions.size}."
                )
                return
            }

        userStoppedManually = false

        viewModelScope.launch {
            if (!ensureAndDeductRunCredit()) return@launch

            _pendingRunnerPlan.value = null
            _selectedRouteLabel.value = chosen.label
            TermuxScriptRunner.completeWithChoice(plan, chosen) { level, source, msg ->
                appendLocalConsole(level, source, msg)
            }
            dataStore.updateConfigFields(
                onlineConnected = true,
                hostRunning = true,
                autoInstalled = true
            )
            _actionBanner.value = "Running '${plan.fileName}' as SR (AI 24/7)."
        }
    }

    fun toggleKeepAlive24x7(enabled: Boolean) {
        if (currentConfig().maintenanceMode) {
            blockForMaintenance("24/7 Guard")
            return
        }
        _keepAlive24x7.value = enabled
        val msg = if (enabled) {
            "24/7 AI Auto-Guard & WakeLock ENABLED."
        } else {
            "24/7 Background Keeper disabled (foreground-only)."
        }
        appendLocalConsole(LogLevel.INFO, LogSource.HOST, msg)
    }

    fun toggleOverlayEnabled(enabled: Boolean) {
        if (currentConfig().maintenanceMode) {
            blockForMaintenance("Overlay")
            return
        }
        _overlayEnabled.value = enabled
        val msg = if (enabled) {
            "Floating Mini-Overlay ENABLED (Zero overlay permission needed)."
        } else {
            "Auto Mini-Overlay disabled (manual launch & 24/7 service active)."
        }
        appendLocalConsole(LogLevel.INFO, LogSource.HOST, msg)
        _actionBanner.value = msg
    }

    fun requestMiniOverlay() {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("Floating HUD")
            return
        }
        if (!adminPolicy.value.allowUserOverlay) {
            blockForPolicy("HUD Overlay locked by Admin policy.")
            return
        }
        _pipTriggerCount.value = _pipTriggerCount.value + 1
    }

    fun notifyOverlayFallback(message: String) {
        appendLocalConsole(LogLevel.INFO, LogSource.HOST, message)
        _actionBanner.value = message
    }

    fun startHost() {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("START")
            return
        }
        if (!adminPolicy.value.allowUserStart) {
            blockForPolicy("START is locked by Admin policy.")
            return
        }
        if (cfg.vaultLocked) {
            _actionBanner.value = "Vault is locked. Unlock before starting host."
            appendLocalConsole(LogLevel.SEC, LogSource.VAULT, "Start blocked: vault is locked.")
            return
        }
        userStoppedManually = false
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            val refreshedCfg = currentConfig()
            if (!refreshedCfg.hostRunning && !ensureAndDeductRunCredit()) {
                return@launch
            }

            appendLocalConsole(LogLevel.INFO, LogSource.HOST, "Starting SR TermHost sandbox on port ${refreshedCfg.hostPort}...")
            if (adminPolicy.value.autoInstallPackages && !_packages.value.all { it.installed }) {
                val pkgs = bootstrapper.runAutoInstall(LOCKED_OPERATOR, forceReinstall = false) { level, source, msg ->
                    appendLocalConsole(level, source, msg)
                }
                _packages.value = pkgs
            }

            val activeFile = currentFiles().firstOrNull { it.id == refreshedCfg.activeFileId }
                ?: currentFiles().firstOrNull { it.active }
                ?: currentFiles().firstOrNull()

            if (activeFile != null) {
                lastNotifiedFileId = activeFile.id
                hadMountedPayload = true
                mountAndStartServer(refreshedCfg.copy(onlineConnected = true, hostRunning = true), activeFile)
                lastMountedSignature = "${activeFile.id}:${activeFile.sha256Hash}:${refreshedCfg.hostPort}"
                if (adminPolicy.value.autoStartCycle) {
                    triggerAutoCycle(activeFile)
                }
            } else {
                val port = if (localServer.isRunning) localServer.boundPort else localServer.start(refreshedCfg.hostPort.toInt())
                _boundPort.value = port
                _serverActive.value = true
            }

            val res = dataStore.updateConfigFields(
                onlineConnected = true,
                hostRunning = true,
                autoInstalled = true
            )
            if (res.isFailure) {
                appendLocalConsole(
                    LogLevel.WARN,
                    LogSource.CLOUD,
                    "Cloud state sync note: ${res.exceptionOrNull()?.localizedMessage ?: "local runtime active"}"
                )
            }
            val livePort = _boundPort.value.takeIf { it > 0 } ?: localServer.boundPort.takeIf { it > 0 } ?: refreshedCfg.hostPort.toInt()
            _boundPort.value = livePort
            _serverActive.value = true
            appendLocalConsole(
                LogLevel.SUCCESS,
                LogSource.HOST,
                "[STARTED] ● LIVE on 127.0.0.1:$livePort — 24/7 Auto-Cycle & AI Guard ON."
            )
            adminPolicy.value.customStartupNote.takeIf { it.isNotBlank() }?.let { note ->
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "[SR-NOTE] $note")
            }
            _actionBanner.value = "Started & LIVE on port $livePort"
            dataStore.appendLog(LogLevel.SUCCESS, LogSource.HOST, "Auto-cycle daemon started on port $livePort.")
        }
    }

    fun stopHost() {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("STOP")
            return
        }
        if (!adminPolicy.value.allowUserStop) {
            blockForPolicy("STOP is locked by Admin policy (24/7 protected).")
            return
        }
        userStoppedManually = true
        runCreditCharged = false
        viewModelScope.launch {
            _pendingRunnerPlan.value = null
            localServer.stop()
            localServer.wipeMountedPayload()
            lastMountedSignature = null
            _boundPort.value = 0
            _serverActive.value = false
            val res = dataStore.updateConfigFields(hostRunning = false)
            if (res.isSuccess) {
                appendLocalConsole(LogLevel.WARN, LogSource.HOST, "[STOPPED] Host stopped manually by user. Auto-cycle paused.")
                _actionBanner.value = "Host stopped."
                dataStore.appendLog(LogLevel.WARN, LogSource.HOST, "Host daemon stopped.")
            }
        }
    }

    fun restartHost() {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("RESTART")
            return
        }
        if (!adminPolicy.value.allowUserRestart) {
            blockForPolicy("RESTART is locked by Admin policy.")
            return
        }
        if (cfg.vaultLocked) {
            _actionBanner.value = "Unlock vault first to restart host."
            return
        }
        userStoppedManually = false
        viewModelScope.launch {
            if (!cfg.hostRunning && !ensureAndDeductRunCredit()) {
                return@launch
            }
            appendLocalConsole(LogLevel.INFO, LogSource.HOST, "Restarting SR TermHost 24/7 auto-cycle...")
            localServer.stop()
            localServer.wipeMountedPayload()
            lastMountedSignature = null
            _boundPort.value = 0
            _serverActive.value = false

            if (adminPolicy.value.autoInstallPackages) {
                val pkgs = bootstrapper.runAutoInstall(LOCKED_OPERATOR, forceReinstall = false) { level, source, msg ->
                    appendLocalConsole(level, source, msg)
                }
                _packages.value = pkgs
            }

            val activeFile = currentFiles().firstOrNull { it.id == cfg.activeFileId }
                ?: currentFiles().firstOrNull { it.active }
                ?: currentFiles().firstOrNull()

            dataStore.updateConfigFields(
                onlineConnected = true,
                hostRunning = true,
                autoInstalled = true
            )
            if (activeFile != null) {
                lastNotifiedFileId = activeFile.id
                mountAndStartServer(cfg.copy(onlineConnected = true, hostRunning = true), activeFile)
                lastMountedSignature = "${activeFile.id}:${activeFile.sha256Hash}:${cfg.hostPort}"
                if (adminPolicy.value.autoStartCycle) {
                    triggerAutoCycle(activeFile)
                }
            } else {
                val port = localServer.start(cfg.hostPort.toInt())
                _boundPort.value = port
                _serverActive.value = true
            }
            val livePort = _boundPort.value.takeIf { it > 0 } ?: cfg.hostPort.toInt()
            appendLocalConsole(LogLevel.SUCCESS, LogSource.HOST, "[RESTARTED] ● LIVE on 127.0.0.1:$livePort")
            dataStore.appendLog(LogLevel.SUCCESS, LogSource.HOST, "Host daemon restarted cleanly.")
            _actionBanner.value = "Restarted & LIVE on port $livePort."
        }
    }

    fun lockVault(fromAdmin: Boolean = false) {
        val cfg = currentConfig()
        if (cfg.maintenanceMode && !fromAdmin) {
            blockForMaintenance("Vault Lock")
            return
        }
        userStoppedManually = true
        runCreditCharged = false
        viewModelScope.launch {
            _pendingRunnerPlan.value = null
            localServer.vaultLocked = true
            localServer.stop()
            localServer.wipeMountedPayload()
            lastMountedSignature = null
            _boundPort.value = 0
            _serverActive.value = false

            val res = dataStore.updateConfigFields(
                vaultLocked = true,
                hostRunning = false
            )
            if (res.isSuccess) {
                appendLocalConsole(LogLevel.SEC, LogSource.VAULT, "VAULT LOCKED — Decrypted RAM buffer wiped.")
                dataStore.appendLog(LogLevel.SEC, LogSource.VAULT, "Vault locked by operator SR.")
            }
        }
    }

    fun unlockVault(pinInput: String, autoResumeHost: Boolean = false): Boolean {
        if (vault.hasCustomPin() && !vault.verifyLockPin(pinInput)) {
            appendLocalConsole(LogLevel.ERROR, LogSource.VAULT, "Invalid vault PIN attempt.")
            _actionBanner.value = "Incorrect vault PIN."
            return false
        }
        viewModelScope.launch {
            if (autoResumeHost && !ensureAndDeductRunCredit()) {
                localServer.vaultLocked = false
                dataStore.updateConfigFields(vaultLocked = false, hostRunning = false)
                return@launch
            }
            if (autoResumeHost) {
                userStoppedManually = false
            }
            localServer.vaultLocked = false
            val res = dataStore.updateConfigFields(
                vaultLocked = false,
                hostRunning = if (autoResumeHost) true else null
            )
            if (res.isSuccess) {
                appendLocalConsole(LogLevel.SUCCESS, LogSource.VAULT, "Vault unlocked by operator SR.")
                dataStore.appendLog(LogLevel.SEC, LogSource.VAULT, "Vault unlocked.")
            }
        }
        return true
    }

    fun setVaultPin(newPin: String) {
        if (currentConfig().maintenanceMode) {
            blockForMaintenance("PIN Update")
            return
        }
        try {
            vault.setLockPin(newPin)
            _hasCustomPin.value = true
            appendLocalConsole(LogLevel.SEC, LogSource.VAULT, "Custom Vault Lock PIN updated (SHA-256 sealed).")
            _actionBanner.value = "Custom Vault PIN saved."
        } catch (e: Exception) {
            _actionBanner.value = e.message ?: "Invalid PIN"
        }
    }

    fun resetVaultPinToDefault() {
        if (currentConfig().maintenanceMode) {
            blockForMaintenance("PIN Reset")
            return
        }
        vault.clearCustomPin()
        _hasCustomPin.value = false
        appendLocalConsole(LogLevel.SEC, LogSource.VAULT, "Vault Lock PIN reset to quick-unlock mode.")
        _actionBanner.value = "Vault quick-unlock restored."
    }

    fun adminToggleMaintenanceMode(enabled: Boolean) {
        viewModelScope.launch {
            localServer.maintenanceMode = enabled
            if (enabled) {
                userStoppedManually = true
                localServer.stop()
                localServer.wipeMountedPayload()
                lastMountedSignature = null
                _boundPort.value = 0
                _serverActive.value = false
            }
            val res = dataStore.updateConfigFields(
                maintenanceMode = enabled,
                hostRunning = if (enabled) false else null
            )
            if (res.isSuccess) {
                val label = if (enabled) "LOCKED (Admin 1298 Only)" else "DISABLED (Users Active)"
                appendLocalConsole(LogLevel.WARN, LogSource.MAINT, "Admin Maintenance Mode -> $label")
                dataStore.appendLog(LogLevel.WARN, LogSource.MAINT, "Admin Maintenance mode $label")
                _actionBanner.value = if (enabled) {
                    "Maintenance Mode ON — only Admin (1298) active."
                } else {
                    "Maintenance Mode OFF — user controls restored."
                }
            }
        }
    }

    fun updateOperatorAndNodeSettings(
        nodeName: String,
        maintenanceMessage: String,
        portText: String
    ) {
        val cleanNode = nodeName.trim().ifEmpty { "SR-NODE-01" }.take(64)
        val cleanMaint = maintenanceMessage.trim().ifEmpty { "System under scheduled maintenance by SR" }.take(200)
        val port = portText.toLongOrNull()?.takeIf { it in 1024L..65535L } ?: 8090L

        viewModelScope.launch {
            val res = dataStore.updateConfigFields(
                operatorName = LOCKED_OPERATOR,
                nodeName = cleanNode,
                maintenanceMessage = cleanMaint,
                hostPort = port
            )
            if (res.isSuccess) {
                appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "Config saved (operator=SR, node=$cleanNode, port=$port).")
                _actionBanner.value = "Settings saved in encrypted vault."
            } else {
                _actionBanner.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to save settings"
            }
        }
    }

    fun probeLiveHost() {
        viewModelScope.launch {
            val result = localServer.probeEndpoint()
            _probeResult.value = result
            val level = when (result.httpStatus) {
                200 -> LogLevel.SUCCESS
                423 -> LogLevel.SEC
                503 -> LogLevel.WARN
                else -> LogLevel.ERROR
            }
            appendLocalConsole(
                level,
                LogSource.HOST,
                "Probe -> ${result.statusLine} (${result.latencyMs}ms)"
            )
        }
    }

    // --- Hidden Admin Panel, Preview & Policy, Gemini AI & Coupon Operations ---

    fun dismissAdminPanel() {
        _showAdminPanel.value = false
    }

    fun openRedeemDialog() {
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("Coupon Redeem")
            return
        }
        if (!adminPolicy.value.allowUserRedeem) {
            blockForPolicy("Coupon Redeem locked by Admin policy.")
            return
        }
        _redeemFeedback.value = null
        _showRedeemDialog.value = true
    }

    fun dismissRedeemDialog() {
        _redeemFeedback.value = null
        _showRedeemDialog.value = false
    }

    fun clearConsoleLogs() {
        _consoleLines.value = emptyList()
    }

    fun updateAdminPolicy(transform: (AdminPayloadPolicy) -> AdminPayloadPolicy) {
        policyStore.update(transform)
    }

    fun readSandboxFilePreview(relPath: String): String {
        return sandboxManager.readFileInWorkspace(relPath) ?: "(unable to read preview)"
    }

    fun upsertSandboxFile(relPath: String, content: String) {
        val cleanPath = relPath.trim().trimStart('/')
        if (cleanPath.isBlank()) {
            _actionBanner.value = "Enter a valid relative filename."
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                sandboxManager.upsertFileInWorkspace(cleanPath, content)
            }
            if (!saved) {
                _actionBanner.value = "Cannot write prohibited/invalid file path."
                return@launch
            }
            policyStore.update { cur ->
                cur.copy(adminAddedFiles = cur.adminAddedFiles + (cleanPath to content))
            }
            val active = currentFiles().firstOrNull { it.id == currentConfig().activeFileId }
                ?: currentFiles().firstOrNull { it.active }
                ?: currentFiles().firstOrNull()
            if (active != null) {
                syncFileIntoSandbox(active)
            }
            _actionBanner.value = "Saved '$cleanPath' into extracted workspace."
        }
    }

    fun adminTestRunPreview() {
        val active = currentFiles().firstOrNull { it.id == currentConfig().activeFileId }
            ?: currentFiles().firstOrNull { it.active }
            ?: currentFiles().firstOrNull()
        if (active == null) {
            _actionBanner.value = "No active file to test."
            return
        }
        viewModelScope.launch {
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "[ADMIN-PREVIEW] Running test check on '${active.fileName}'...")
            triggerAutoCycle(active)
            _actionBanner.value = "Preview test completed — check console."
        }
    }

    fun sendAdminAiChat(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _adminAiBusy.value) return
        _adminAiError.value = null
        val userMsg = AdminChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = prompt
        )
        val assistantId = UUID.randomUUID().toString()
        val historySnapshot = _adminChatMessages.value.filterNot { it.isError }
        _adminChatMessages.value = _adminChatMessages.value + userMsg + AdminChatMessage(
            id = assistantId,
            isUser = false,
            text = "Thinking..."
        )
        _adminAiBusy.value = true

        viewModelScope.launch {
            try {
                aiAssistant.streamAdminChat(
                    userPrompt = prompt,
                    history = historySnapshot,
                    inventory = _sandboxInventory.value,
                    currentPolicy = adminPolicy.value,
                    maintenanceMode = currentConfig().maintenanceMode
                ).collect { state ->
                    when (state) {
                        UiState.Loading -> Unit
                        is UiState.Success -> {
                            replaceChatMessage(assistantId, state.data, isError = false)
                        }
                        is UiState.Error -> {
                            _adminAiError.value = state.message
                            replaceChatMessage(assistantId, "AI Error: ${state.message}", isError = true)
                        }
                    }
                }
            } finally {
                _adminAiBusy.value = false
            }
        }
    }

    fun applyAiAutoConfig(rawInstruction: String) {
        val instruction = rawInstruction.trim().ifEmpty {
            "Check uploaded file/ZIP preview, enable safe auto-extract & auto-cycle, keep delete protection locked, and optimize user controls."
        }
        if (_adminAiBusy.value) return
        _adminAiError.value = null
        _adminAiBusy.value = true

        val cfg = currentConfig()
        viewModelScope.launch {
            try {
                val res = aiAssistant.autoConfigureFromInstruction(
                    instruction = instruction,
                    inventory = _sandboxInventory.value,
                    currentPolicy = adminPolicy.value,
                    currentMaintenance = cfg.maintenanceMode,
                    currentMaintenanceMsg = cfg.maintenanceMessage
                )
                res.onSuccess { decision ->
                    policyStore.setPolicy(decision.policy)
                    localServer.maintenanceMode = decision.maintenanceMode
                    dataStore.updateConfigFields(
                        maintenanceMode = decision.maintenanceMode,
                        maintenanceMessage = decision.maintenanceMessage
                    )
                    if (decision.maintenanceMode) {
                        userStoppedManually = true
                        localServer.stop()
                        localServer.wipeMountedPayload()
                        _boundPort.value = 0
                        _serverActive.value = false
                    }
                    _adminChatMessages.value = _adminChatMessages.value + AdminChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = "[AI AUTO-APPLIED]\n${decision.summary}\nLocks -> START:${decision.policy.allowUserStart}, STOP:${decision.policy.allowUserStop}, RESTART:${decision.policy.allowUserRestart}, SHELL:${decision.policy.allowUserShell}, HUD:${decision.policy.allowUserOverlay}, MAINT:${decision.maintenanceMode}, DELETE_LOCK:ON"
                    )
                    appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "[AI-ADMIN] ${decision.summary}")
                    _actionBanner.value = "AI configuration applied."
                }.onFailure { err ->
                    val msg = err.localizedMessage ?: "AI auto-configure failed."
                    _adminAiError.value = msg
                    _adminChatMessages.value = _adminChatMessages.value + AdminChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = "AI Auto-Config Error: $msg",
                        isError = true
                    )
                }
            } finally {
                _adminAiBusy.value = false
            }
        }
    }

    private fun replaceChatMessage(id: String, text: String, isError: Boolean) {
        _adminChatMessages.value = _adminChatMessages.value.map { msg ->
            if (msg.id == id) msg.copy(text = text, isError = isError) else msg
        }
    }

    fun uploadHostedFile(fileName: String, mimeType: String, plainBytes: ByteArray) {
        val cleanName = fileName.trim().ifEmpty { "payload.zip" }.take(128)
        if (plainBytes.size > MAX_UPLOAD_BYTES) {
            vault.wipeSensitiveMemory(plainBytes)
            _actionBanner.value = "File exceeds 10 MB encrypted limit."
            return
        }
        val plainSizeBytes = plainBytes.size.toLong()
        viewModelScope.launch {
            val rawSuffix = UUID.randomUUID().toString().replace("-", "").take(12)
            val useSharedCloud = !dataStore.isGuestMode
            val fileId = if (useSharedCloud) {
                "${CryptoVaultManager.SHARED_FILE_PREFIX}$rawSuffix"
            } else {
                "sr_$rawSuffix"
            }
            val envelope = try {
                withContext(Dispatchers.Default) {
                    if (useSharedCloud) {
                        vault.sealSharedAndEncrypt(fileId, plainBytes)
                    } else {
                        vault.sealAndEncrypt(currentUserId, fileId, plainBytes)
                    }
                }
            } finally {
                vault.wipeSensitiveMemory(plainBytes)
            }
            val existingIds = currentFiles().map { it.id }
            val res = dataStore.uploadAndActivateFile(
                fileId = fileId,
                fileName = cleanName,
                mimeType = mimeType,
                sizeBytes = plainSizeBytes,
                envelope = envelope,
                existingFileIdsToDeactivate = existingIds
            )
            if (res.isSuccess) {
                runCreditCharged = false
                lastNotifiedFileId = null
                appendLocalConsole(
                    LogLevel.SUCCESS,
                    LogSource.VAULT,
                    "Uploaded & sealed '$cleanName' ($plainSizeBytes B${if (useSharedCloud) " — Shared Cloud Vault" else ""})."
                )
                _actionBanner.value = "Uploaded '$cleanName' to encrypted vault."
            } else {
                _actionBanner.value = res.exceptionOrNull()?.localizedMessage ?: "Upload failed"
            }
        }
    }

    fun activateExistingFile(file: HostedFile) {
        viewModelScope.launch {
            val res = dataStore.updateConfigFields(activeFileId = file.id)
            if (res.isSuccess) {
                runCreditCharged = false
                lastNotifiedFileId = null
                appendLocalConsole(LogLevel.SUCCESS, LogSource.VAULT, "Activated '${file.fileName}'.")
                _actionBanner.value = "Active file set to '${file.fileName}'."
            }
        }
    }

    fun deleteHostedFile(file: HostedFile) {
        val cfg = currentConfig()
        val wasActive = file.id == cfg.activeFileId || file.active
        viewModelScope.launch {
            val res = dataStore.deleteHostedFile(file.id, wasActive)
            if (res.isSuccess) {
                if (wasActive) runCreditCharged = false
                appendLocalConsole(LogLevel.WARN, LogSource.VAULT, "Deleted payload '${file.fileName}'.")
                _actionBanner.value = "Deleted '${file.fileName}'."
            }
        }
    }

    fun generateCoupon(customCodeOrBlank: String, creditsReward: Long, maxUses: Long) {
        val code = if (customCodeOrBlank.isBlank()) {
            buildRandomSrGamerCode()
        } else {
            customCodeOrBlank.trim().uppercase()
        }
        viewModelScope.launch {
            val res = dataStore.createCoupon(code, creditsReward, maxUses)
            res.onSuccess { created ->
                _actionBanner.value = "Coupon created: ${created.code} (+${created.creditsReward} CR)"
            }.onFailure { err ->
                _actionBanner.value = err.localizedMessage ?: "Failed to create coupon"
            }
        }
    }

    fun autoGenerateCoupons(count: Int, creditsReward: Long, maxUses: Long) {
        val safeCount = count.coerceIn(1, 10)
        viewModelScope.launch {
            val createdList = mutableListOf<String>()
            var lastError: String? = null
            repeat(safeCount) {
                val code = buildRandomSrGamerCode()
                val res = dataStore.createCoupon(code, creditsReward, maxUses)
                res.onSuccess { created -> createdList.add(created.code) }
                    .onFailure { lastError = it.localizedMessage }
            }
            if (createdList.isNotEmpty()) {
                _actionBanner.value = if (createdList.size == 1) {
                    "Auto-generated: ${createdList.first()}"
                } else {
                    "Auto-generated ${createdList.size} coupons (+$creditsReward CR)"
                }
            } else if (lastError != null) {
                _actionBanner.value = lastError
            }
        }
    }

    fun deleteCoupon(code: String) {
        viewModelScope.launch {
            val res = dataStore.deleteCoupon(code)
            if (res.isSuccess) {
                _actionBanner.value = "Coupon '$code' removed."
            }
        }
    }

    fun adjustCredits(newCredits: Long) {
        val clamped = newCredits.coerceIn(0L, 100000L)
        viewModelScope.launch {
            val res = dataStore.updateConfigFields(credits = clamped)
            if (res.isSuccess) {
                _actionBanner.value = "Credits updated to $clamped CR."
            }
        }
    }

    fun redeemCoupon(rawCode: String) {
        val clean = rawCode.trim().uppercase()
        if (clean.isEmpty()) return
        _redeemFeedback.value = null
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            val res = dataStore.redeemCoupon(clean)
            res.onSuccess { added ->
                val updatedTotal = currentConfig().credits
                _redeemFeedback.value = true to "Redeemed '$clean'! +$added CR added (Total: $updatedTotal CR)."
                appendLocalConsole(
                    LogLevel.SUCCESS,
                    LogSource.CLOUD,
                    "Coupon '$clean' redeemed! +$added CR added (Total: $updatedTotal CR)."
                )
                _actionBanner.value = "+$added Credits redeemed!"

                // Optional Admin Auto-Refill: keep active coupon pool stocked
                if (adminPolicy.value.autoRefillCoupons) {
                    val remainingActive = (couponsState.value as? UiState.Success)?.data
                        ?.count { it.usedCount < it.maxUses && it.code != clean } ?: 0
                    if (remainingActive == 0) {
                        dataStore.createCoupon(buildRandomSrGamerCode(), 5L, 10L)
                    }
                }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Invalid or exhausted coupon"
                _redeemFeedback.value = false to msg
                _actionBanner.value = msg
            }
        }
    }

    private fun buildRandomSrGamerCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val suffix = buildString(6) {
            repeat(6) {
                append(chars[secureRandom.nextInt(chars.length)])
            }
        }
        return "SR-GAMER-$suffix"
    }

    fun executeTerminalCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return

        // Secret admin panel trigger: ALWAYS allowed, even during Maintenance Mode
        if (cmd == SECRET_ADMIN_CODE) {
            _showAdminPanel.value = true
            viewModelScope.launch {
                val active = currentFiles().firstOrNull { it.id == currentConfig().activeFileId }
                    ?: currentFiles().firstOrNull { it.active }
                    ?: currentFiles().firstOrNull()
                if (active != null && (_sandboxInventory.value?.fileId != active.id || _activeRunnerPlan.value == null)) {
                    syncFileIntoSandbox(active)
                }
            }
            return
        }

        val cfg = currentConfig()

        // Strict Admin-Only Maintenance Mode: zero user commands or actions execute while locked
        if (cfg.maintenanceMode) {
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)
            blockForMaintenance("Command")
            return
        }

        val pending = _pendingRunnerPlan.value
        if (pending != null && cmd.all { it.isDigit() }) {
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)
            selectRunnerMenuOption(cmd)
            return
        }

        appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)

        val lower = cmd.lowercase(Locale.US)
        when {
            lower == "maintenance on" || lower == "maintenance off" || lower.startsWith("maintenance ") -> {
                appendLocalConsole(LogLevel.SEC, LogSource.MAINT, "[SEC] Maintenance mode can only be controlled by Admin (1298).")
                return
            }
            lower == "help" -> {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.TERM,
                    "Termux Commands: pwd | ls | ls -la | cd <dir> | tree | cat <file> | head <file> | mkdir <dir> | touch <file> | echo | id | uname -a | which python3 | df | free | python3 <file> | bash <file> | pip list | pip install <pkg> | start | stop | restart | status | credits | redeem <CODE> | overlay | probe | clear"
                )
                return
            }
            lower == "whoami" -> {
                appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "SR (Locked Auto-Identity)")
                return
            }
            lower == "credits" -> {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.TERM,
                    "Balance: ${cfg.credits} CR (1 Credit = 1 Run). Type 'redeem <CODE>' or tap CR pill."
                )
                return
            }
            lower.startsWith("redeem") -> {
                val code = cmd.substringAfter("redeem", "").trim()
                if (!adminPolicy.value.allowUserRedeem) {
                    blockForPolicy("Coupon Redeem locked by Admin policy.")
                } else if (code.isEmpty()) {
                    openRedeemDialog()
                } else {
                    redeemCoupon(code)
                }
                return
            }
            lower == "status" -> {
                val portText = if (_serverActive.value) "127.0.0.1:${_boundPort.value}" else "stopped"
                val cwd = sandboxManager.getCurrentPromptDir()
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.HOST,
                    "STATUS=${if (_serverActive.value) "RUNNING" else "IDLE"} ($portText) | CWD=$cwd | CR=${cfg.credits} | FILES=${_sandboxInventory.value?.extractedCount ?: 0}"
                )
                return
            }
            lower == "clear" -> {
                _consoleLines.value = emptyList()
                return
            }
            lower == "host start" || lower == "start" || lower == "connect" || lower == "run" -> {
                startHost()
                return
            }
            lower == "host stop" || lower == "stop" -> {
                stopHost()
                return
            }
            lower == "host restart" || lower == "restart" -> {
                restartHost()
                return
            }
            lower == "lock" -> {
                lockVault()
                return
            }
            lower.startsWith("unlock") -> {
                val pin = cmd.substringAfter("unlock", "").trim()
                unlockVault(pin)
                return
            }
            lower == "overlay" || lower == "pip" -> {
                requestMiniOverlay()
                return
            }
            lower == "overlay on" -> {
                toggleOverlayEnabled(true)
                return
            }
            lower == "overlay off" -> {
                toggleOverlayEnabled(false)
                return
            }
            lower == "probe" || lower == "curl" -> {
                probeLiveHost()
                return
            }
        }

        if (!adminPolicy.value.allowUserShell) {
            blockForPolicy("Termux shell commands locked by Admin policy.")
            return
        }

        when {
            lower == "python" || lower == "python --version" || lower == "python3 --version" || lower == "python versions" -> {
                appendLocalConsole(
                    LogLevel.SUCCESS,
                    LogSource.PKG,
                    "Python Runtimes Ready: ${bootstrapper.listInstalledPythonVersions().joinToString(", ")}"
                )
            }
            lower.matches(PYTHON_VERSION_CMD_REGEX) -> {
                val minor = PYTHON_VERSION_CMD_REGEX.find(lower)?.groupValues?.getOrNull(1) ?: "12"
                val exact = bootstrapper.listInstalledPythonVersions().firstOrNull { it.startsWith("3.$minor") } ?: "3.12.7"
                appendLocalConsole(LogLevel.SUCCESS, LogSource.PKG, "Python $exact (SR Private Sandbox)")
            }
            lower == "pip list" || lower == "pip freeze" -> {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.PKG,
                    "Pip wheels: ${bootstrapper.listInstalledPipPackages().joinToString(", ")}"
                )
            }
            lower.startsWith("pip install ") || lower.startsWith("pkg install ") -> {
                val rawPkg = cmd.substringAfter("install", "").trim()
                if (rawPkg.isEmpty()) {
                    appendLocalConsole(LogLevel.WARN, LogSource.PKG, "Usage: pip install <package>")
                } else {
                    rawPkg.split(" ").filter { it.isNotBlank() && !it.startsWith("-") }.forEach { pkg ->
                        val installed = bootstrapper.installExtraModule(pkg)
                        appendLocalConsole(LogLevel.SUCCESS, LogSource.PKG, "Installed '$installed' in SR sandbox.")
                    }
                }
            }
            lower == "pkg update" || lower == "pkg upgrade" || lower == "auto-setup" -> {
                runAutoBootstrap(forceReinstall = true)
            }
            lower == "env" -> {
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "USER=SR (LOCKED) | HOME=${sandboxManager.getCurrentPromptDir()} | NODE=${cfg.nodeName}")
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "PYTHON=${bootstrapper.listInstalledPythonVersions().joinToString(",")} | CREDITS=${cfg.credits}")
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "DELETE_PROTECTION=LOCKED | CLOUD_SYNC=$isCloudSynced")
            }
            lower.startsWith("python3 ") || lower.startsWith("python ") || lower.startsWith("bash ") || lower.startsWith("sh ") -> {
                val targetFile = cmd.substringAfter(" ").trim()
                val scriptContent = sandboxManager.readFileInWorkspace(targetFile)
                if (scriptContent == null) {
                    appendLocalConsole(LogLevel.ERROR, LogSource.TERM, "$cmd: No such file in ${sandboxManager.getCurrentPromptDir()}")
                } else {
                    viewModelScope.launch {
                        if (!cfg.hostRunning && !ensureAndDeductRunCredit()) return@launch
                        val plan = TermuxScriptRunner.analyzeFileForRunner(targetFile, scriptContent.toByteArray(Charsets.UTF_8))
                        TermuxScriptRunner.runAutoCycle(
                            plan = plan,
                            policy = adminPolicy.value,
                            onAutoInstallModule = { mod -> bootstrapper.installExtraModule(mod) }
                        ) { lvl, src, msg ->
                            appendLocalConsole(lvl, src, msg)
                        }
                    }
                }
            }
            else -> {
                val shellOutput = sandboxManager.executeShellCommand(cmd)
                if (shellOutput != null) {
                    shellOutput.forEach { line ->
                        val lvl = if (line.startsWith("[PROTECTED]")) LogLevel.SEC else LogLevel.INFO
                        appendLocalConsole(lvl, LogSource.TERM, line)
                    }
                } else {
                    appendLocalConsole(LogLevel.WARN, LogSource.TERM, "bash: $cmd: command not found (type 'help')")
                }
            }
        }
    }

    private fun blockForMaintenance(actionLabel: String) {
        val msg = currentConfig().maintenanceMessage.ifBlank { "System under scheduled maintenance by SR" }
        appendLocalConsole(
            LogLevel.WARN,
            LogSource.MAINT,
            "[MAINT-LOCK] $actionLabel disabled — $msg (Admin command only)."
        )
        _actionBanner.value = "Maintenance Mode: Only Admin command works."
    }

    private fun blockForPolicy(reason: String) {
        appendLocalConsole(LogLevel.SEC, LogSource.TERM, "[POLICY] $reason")
        _actionBanner.value = reason
    }

    fun clearBanner() {
        _actionBanner.value = null
    }

    override fun onCleared() {
        super.onCleared()
        watchdogJob?.cancel()
        localServer.wipeMountedPayload()
    }

    private fun currentConfig(): HostConfig =
        (configState.value as? UiState.Success)?.data ?: HostConfig(userId = currentUserId, operatorName = LOCKED_OPERATOR)

    private fun currentFiles(): List<HostedFile> =
        (filesState.value as? UiState.Success)?.data ?: emptyList()

    private fun appendLocalConsole(
        level: LogLevel,
        source: LogSource,
        message: String,
        isPrompt: Boolean = false
    ) {
        val ts = timeFormat.format(Date())
        val entry = ConsoleLine(
            id = UUID.randomUUID().toString(),
            timestampText = ts,
            level = level,
            source = source,
            message = message,
            isCommandPrompt = isPrompt
        )
        _consoleLines.value = (_consoleLines.value + entry).takeLast(180)
    }

    companion object {
        const val LOCKED_OPERATOR = "SR"
        const val MAX_UPLOAD_BYTES = 10 * 1024 * 1024
        private const val SECRET_ADMIN_CODE = "1298"
        private val PYTHON_VERSION_CMD_REGEX = Regex("""^python3\.(8|9|10|11|12|13)(?:\s+--version)?$""")
        private const val DEFAULT_RUNTIME_FILE_NAME = "sr_node_entry.sh"
        private val DEFAULT_RUNTIME_SCRIPT = """
            #!/data/data/com.termux/files/usr/bin/bash
            # SR TermHost Private Encrypted Entrypoint
            Enter your name:
            echo "SR TermHost 24/7 cycle active for ${'$'}NAME"
        """.trimIndent()
    }
}
