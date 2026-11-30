package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.BootstrapPackage
import com.example.data.model.ConsoleLine
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.data.model.ProbeResult
import com.example.data.model.UiState
import com.example.data.repository.GuestHostDataStore
import com.example.data.repository.HostDataStore
import com.example.security.CryptoVaultManager
import com.example.server.LocalHostServer
import com.example.server.MountedPayload
import com.example.server.ParsedRunnerPlan
import com.example.server.TermuxAutoBootstrapper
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

class HostViewModel(
    private val dataStore: HostDataStore,
    private val vault: CryptoVaultManager,
    private val bootstrapper: TermuxAutoBootstrapper,
    private val currentUserId: String
) : ViewModel() {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    val isCloudSynced: Boolean = !dataStore.isGuestMode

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

    private val _pendingRunnerPlan = MutableStateFlow<ParsedRunnerPlan?>(null)
    val pendingRunnerPlan: StateFlow<ParsedRunnerPlan?> = _pendingRunnerPlan.asStateFlow()

    private val _selectedRouteLabel = MutableStateFlow("India (IN-MUM)")
    val selectedRouteLabel: StateFlow<String> = _selectedRouteLabel.asStateFlow()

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

    private var syncRuntimeJob: Job? = null
    private var watchdogJob: Job? = null
    private var lastMountedSignature: String? = null
    private var lastNotifiedFileId: String? = null
    private var hadMountedPayload: Boolean = false

    @Volatile
    private var userStoppedManually: Boolean = false

    init {
        appendBanner()
        initializeEnvironment()
        observeRuntimeSync()
        startAutoRecoveryWatchdog()
    }

    private fun appendBanner() {
        appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "Terminal Ready - Tap START.")
        appendLocalConsole(LogLevel.INFO, LogSource.TERM, "Operator: SR (Locked) | AI 24/7 Auto-Guard Armed")
        appendLocalConsole(
            LogLevel.INFO,
            LogSource.CLOUD,
            if (isCloudSynced) {
                "Firebase Online Sync: CONNECTED (Admin add/update/delete active)"
            } else {
                "Private AES-256-GCM Sandbox — zero files in device storage."
            }
        )
    }

    private fun initializeEnvironment() {
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            dataStore.updateConfigFields(operatorName = LOCKED_OPERATOR)
            runAutoBootstrap(forceReinstall = false)

            if (dataStore is GuestHostDataStore) {
                val seeded = withContext(Dispatchers.IO) {
                    dataStore.seedDefaultPayloadIfEmpty(
                        fileName = DEFAULT_RUNTIME_FILE_NAME,
                        mimeType = "text/x-shellscript",
                        plainBytes = DEFAULT_RUNTIME_SCRIPT.toByteArray(Charsets.UTF_8)
                    )
                }
                if (seeded) {
                    appendLocalConsole(
                        LogLevel.SUCCESS,
                        LogSource.VAULT,
                        "Sealed internal runtime '$DEFAULT_RUNTIME_FILE_NAME' (AES-256-GCM)."
                    )
                }
            }
        }
    }

    /**
     * AI Auto-Recovery Supervisor: automatically restarts and re-mounts the host daemon
     * if it ever stops unexpectedly — ONLY stops permanently when user explicitly taps STOP or LOCK.
     */
    private fun startAutoRecoveryWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = viewModelScope.launch {
            while (isActive) {
                delay(4000L)
                val cfg = (configState.value as? UiState.Success)?.data ?: continue
                if (userStoppedManually || cfg.vaultLocked) continue
                if (cfg.hostRunning && cfg.onlineConnected && !localServer.isRunning) {
                    appendLocalConsole(
                        LogLevel.WARN,
                        LogSource.HOST,
                        "[AI-GUARD] Unexpected stop detected — auto-restarting 24/7 host..."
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

                val activeFile = files.firstOrNull { it.id == cfg.activeFileId }
                    ?: files.firstOrNull { it.active }
                    ?: files.firstOrNull()

                if (activeFile == null && hadMountedPayload) {
                    hadMountedPayload = false
                    lastNotifiedFileId = null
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
                    triggerInteractiveRunner(activeFile)
                }

                if (cfg.vaultLocked || !cfg.onlineConnected || !cfg.hostRunning) {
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

    private suspend fun mountAndStartServer(cfg: HostConfig, file: HostedFile) {
        try {
            val plainBytes = withContext(Dispatchers.Default) {
                vault.openInMemory(
                    uid = currentUserId,
                    fileId = file.id,
                    cloudCipherBase64 = file.encryptedPayload,
                    cloudIvBase64 = file.encryptionIv
                )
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
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            appendLocalConsole(LogLevel.ERROR, LogSource.VAULT, "Failed to decrypt payload: ${e.message}")
        }
    }

    private suspend fun triggerInteractiveRunner(file: HostedFile) {
        val bytes = try {
            withContext(Dispatchers.Default) {
                vault.openInMemory(
                    uid = currentUserId,
                    fileId = file.id,
                    cloudCipherBase64 = file.encryptedPayload,
                    cloudIvBase64 = file.encryptionIv
                )
            }
        } catch (e: Exception) {
            appendLocalConsole(LogLevel.ERROR, LogSource.VAULT, "Cannot read encrypted file: ${e.message}")
            return
        }

        val plan = TermuxScriptRunner.analyzeFileForRunner(file.fileName, bytes)
        vault.wipeSensitiveMemory(bytes)
        _pendingRunnerPlan.value = plan
        TermuxScriptRunner.runPreMenuPhase(plan) { level, source, msg ->
            appendLocalConsole(level, source, msg)
        }
    }

    fun runAutoBootstrap(forceReinstall: Boolean = false) {
        if (_bootstrapping.value) return
        viewModelScope.launch {
            _bootstrapping.value = true
            val result = bootstrapper.runAutoInstall(LOCKED_OPERATOR, forceReinstall) { level, source, msg ->
                appendLocalConsole(level, source, msg)
            }
            _packages.value = result
            _bootstrapping.value = false
            dataStore.updateConfigFields(autoInstalled = true)
            dataStore.appendLog(LogLevel.SUCCESS, LogSource.PKG, "Sandbox modules verified for SR")
        }
    }

    fun runActiveFile() {
        val cfg = currentConfig()
        if (cfg.vaultLocked) {
            _actionBanner.value = "Vault is locked. Unlock first."
            return
        }
        val target = currentFiles().firstOrNull { it.id == cfg.activeFileId }
            ?: currentFiles().firstOrNull { it.active }
            ?: currentFiles().firstOrNull()

        if (target == null) {
            appendLocalConsole(
                LogLevel.WARN,
                LogSource.CLOUD,
                "Waiting for Admin Panel to push a file via Firebase online sync..."
            )
            _actionBanner.value = "Waiting for online Firebase payload."
            return
        }

        userStoppedManually = false
        viewModelScope.launch {
            if (cfg.activeFileId != target.id) {
                dataStore.updateConfigFields(activeFileId = target.id)
            }
            triggerInteractiveRunner(target)
        }
    }

    fun selectRunnerMenuOption(optionNumber: String) {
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

        _pendingRunnerPlan.value = null
        _selectedRouteLabel.value = chosen.label
        userStoppedManually = false

        viewModelScope.launch {
            TermuxScriptRunner.completeWithChoice(plan, chosen) { level, source, msg ->
                appendLocalConsole(level, source, msg)
            }
            dataStore.updateConfigFields(
                onlineConnected = true,
                hostRunning = true,
                autoInstalled = true
            )
            _actionBanner.value = "Running '${plan.fileName}' on ${chosen.label} as SR (AI 24/7)."
        }
    }

    fun toggleKeepAlive24x7(enabled: Boolean) {
        _keepAlive24x7.value = enabled
        val msg = if (enabled) {
            "24/7 AI Auto-Guard & WakeLock ENABLED."
        } else {
            "24/7 Background Keeper disabled (foreground-only)."
        }
        appendLocalConsole(LogLevel.INFO, LogSource.HOST, msg)
    }

    fun startHost() {
        val cfg = currentConfig()
        if (cfg.vaultLocked) {
            _actionBanner.value = "Vault is locked. Unlock before starting host."
            appendLocalConsole(LogLevel.SEC, LogSource.VAULT, "Start blocked: vault is locked.")
            return
        }
        userStoppedManually = false
        viewModelScope.launch {
            if (!_packages.value.all { it.installed }) {
                runAutoBootstrap(forceReinstall = false)
            }
            val activeFile = currentFiles().firstOrNull { it.id == cfg.activeFileId }
                ?: currentFiles().firstOrNull { it.active }
                ?: currentFiles().firstOrNull()

            if (_pendingRunnerPlan.value == null && activeFile != null && !cfg.hostRunning) {
                triggerInteractiveRunner(activeFile)
            }

            val res = dataStore.updateConfigFields(
                onlineConnected = true,
                hostRunning = true,
                autoInstalled = true
            )
            if (res.isSuccess) {
                appendLocalConsole(LogLevel.SUCCESS, LogSource.HOST, "Host daemon started (AI 24/7 Guard ON) by SR.")
                dataStore.appendLog(LogLevel.SUCCESS, LogSource.HOST, "Host daemon started.")
            }
        }
    }

    fun stopHost() {
        userStoppedManually = true
        viewModelScope.launch {
            _pendingRunnerPlan.value = null
            localServer.stop()
            localServer.wipeMountedPayload()
            lastMountedSignature = null
            _boundPort.value = 0
            _serverActive.value = false
            val res = dataStore.updateConfigFields(hostRunning = false)
            if (res.isSuccess) {
                appendLocalConsole(LogLevel.WARN, LogSource.HOST, "Host stopped manually by user. Auto-restart paused.")
                dataStore.appendLog(LogLevel.WARN, LogSource.HOST, "Host daemon stopped.")
            }
        }
    }

    fun restartHost() {
        val cfg = currentConfig()
        if (cfg.vaultLocked) {
            _actionBanner.value = "Unlock vault first to restart host."
            return
        }
        userStoppedManually = false
        viewModelScope.launch {
            appendLocalConsole(LogLevel.INFO, LogSource.HOST, "Restarting SR TermHost 24/7 daemon...")
            localServer.stop()
            localServer.wipeMountedPayload()
            lastMountedSignature = null
            _boundPort.value = 0
            _serverActive.value = false

            val pkgs = bootstrapper.runAutoInstall(LOCKED_OPERATOR, forceReinstall = false) { level, source, msg ->
                appendLocalConsole(level, source, msg)
            }
            _packages.value = pkgs

            val activeFile = currentFiles().firstOrNull { it.id == cfg.activeFileId }
                ?: currentFiles().firstOrNull { it.active }
                ?: currentFiles().firstOrNull()

            val res = dataStore.updateConfigFields(
                onlineConnected = true,
                hostRunning = true
            )
            if (res.isSuccess && activeFile != null) {
                mountAndStartServer(cfg.copy(onlineConnected = true, hostRunning = true), activeFile)
                lastMountedSignature = "${activeFile.id}:${activeFile.sha256Hash}:${cfg.hostPort}"
                triggerInteractiveRunner(activeFile)
            }
            dataStore.appendLog(LogLevel.SUCCESS, LogSource.HOST, "Host daemon restarted cleanly.")
            _actionBanner.value = "Host restarted 24/7."
        }
    }

    fun lockVault() {
        userStoppedManually = true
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
        if (autoResumeHost) {
            userStoppedManually = false
        }
        viewModelScope.launch {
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
        vault.clearCustomPin()
        _hasCustomPin.value = false
        appendLocalConsole(LogLevel.SEC, LogSource.VAULT, "Vault Lock PIN reset to quick-unlock mode.")
        _actionBanner.value = "Vault quick-unlock restored."
    }

    fun toggleMaintenanceMode(enabled: Boolean) {
        viewModelScope.launch {
            localServer.maintenanceMode = enabled
            val res = dataStore.updateConfigFields(maintenanceMode = enabled)
            if (res.isSuccess) {
                val label = if (enabled) "ENABLED (HTTP 503)" else "DISABLED (Live)"
                appendLocalConsole(LogLevel.WARN, LogSource.MAINT, "Maintenance mode $label")
                dataStore.appendLog(LogLevel.WARN, LogSource.MAINT, "Maintenance mode $label")
                _actionBanner.value = if (enabled) "Maintenance Mode enabled." else "Maintenance Mode disabled."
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

    fun executeTerminalCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return
        val cfg = currentConfig()

        val pending = _pendingRunnerPlan.value
        if (pending != null && cmd.all { it.isDigit() }) {
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)
            selectRunnerMenuOption(cmd)
            return
        }

        appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)

        val lower = cmd.lowercase(Locale.US)
        when {
            lower == "help" -> {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.TERM,
                    "Commands: run | whoami | status | ls | env | pkg update | start | stop | restart | lock | unlock | maintenance on | maintenance off | probe | clear"
                )
            }
            lower == "whoami" -> {
                appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "SR (Locked Auto-Identity)")
            }
            lower == "run" -> {
                runActiveFile()
            }
            lower == "clear" -> {
                _consoleLines.value = emptyList()
                appendBanner()
            }
            lower == "env" -> {
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "USER=SR (LOCKED) | NODE=${cfg.nodeName} | 24x7=${_keepAlive24x7.value}")
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "ROUTE=${_selectedRouteLabel.value} | CLOUD_SYNC=$isCloudSynced")
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "VAULT_DIR=${vault.getPrivateVaultPathDisplay()}")
            }
            lower == "ls" -> {
                val active = currentFiles().firstOrNull { it.id == cfg.activeFileId }
                    ?: currentFiles().firstOrNull { it.active }
                    ?: currentFiles().firstOrNull()
                if (active == null) {
                    appendLocalConsole(LogLevel.WARN, LogSource.CLOUD, "(waiting for Firebase Admin online payload)")
                } else {
                    appendLocalConsole(
                        LogLevel.SUCCESS,
                        LogSource.VAULT,
                        "-rw------- 1 SR SR ${active.sizeBytes} ${active.fileName}.enc [SEALED]"
                    )
                }
            }
            lower == "status" -> {
                val portText = if (_serverActive.value) "127.0.0.1:${_boundPort.value}" else "stopped"
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.HOST,
                    "AI_GUARD=${!userStoppedManually} running=${_serverActive.value} ($portText) route=${_selectedRouteLabel.value} locked=${cfg.vaultLocked} maint=${cfg.maintenanceMode}"
                )
            }
            lower == "pkg update" || lower == "pkg upgrade" || lower == "auto-setup" -> {
                runAutoBootstrap(forceReinstall = true)
            }
            lower == "host start" || lower == "start" || lower == "connect" -> {
                startHost()
            }
            lower == "host stop" || lower == "stop" -> {
                stopHost()
            }
            lower == "host restart" || lower == "restart" -> {
                restartHost()
            }
            lower == "lock" -> {
                lockVault()
            }
            lower.startsWith("unlock") -> {
                val pin = cmd.substringAfter("unlock", "").trim()
                unlockVault(pin)
            }
            lower == "maintenance on" -> {
                toggleMaintenanceMode(true)
            }
            lower == "maintenance off" -> {
                toggleMaintenanceMode(false)
            }
            lower == "probe" || lower == "curl" -> {
                probeLiveHost()
            }
            else -> {
                appendLocalConsole(LogLevel.WARN, LogSource.TERM, "sh: $cmd: unknown command (type 'help')")
            }
        }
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
        private const val DEFAULT_RUNTIME_FILE_NAME = "sr_node_entry.sh"
        private val DEFAULT_RUNTIME_SCRIPT = """
            #!/data/data/com.termux/files/usr/bin/bash
            # SR TermHost Private Encrypted Entrypoint
            [1] India (IN-MUM) — Primary Route
            [2] Singapore (SG-01) — Fast Relay
            [3] Global Auto — Anycast 24/7
            Enter your name:
            echo "SR TermHost 24/7 active for ${'$'}NAME"
        """.trimIndent()
    }
}
