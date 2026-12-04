package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AdminAiAssistant
import com.example.data.model.AccessKey
import com.example.data.model.AccessKeySession
import com.example.data.model.AdminChatMessage
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.BootstrapPackage
import com.example.data.model.ConsoleLine
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LockedPromptRule
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.data.model.ProbeResult
import com.example.data.model.SandboxInventory
import com.example.data.model.TerminalWizardChoice
import com.example.data.model.TerminalWizardPrompt
import com.example.data.model.UiState
import com.example.data.model.WizardStepId
import com.example.data.repository.AdminPolicyStore
import com.example.data.repository.DeviceIdentityAndSessionStore
import com.example.data.repository.HostDataStore
import com.example.security.AccessKeyValidator
import com.example.security.AdminAuthVerifier
import com.example.security.CryptoVaultManager
import com.example.server.LocalHostServer
import com.example.server.MainPyTermuxExecutor
import com.example.server.MountedPayload
import com.example.server.ParsedRunnerPlan
import com.example.server.PreviewInteractiveStep
import com.example.server.PreviewPromptKind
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
    private val appContext: Context,
    private val dataStore: HostDataStore,
    private val vault: CryptoVaultManager,
    private val bootstrapper: TermuxAutoBootstrapper,
    private val sandboxManager: TermuxSandboxManager,
    private val policyStore: AdminPolicyStore,
    private val currentUserId: String,
    private val sessionStore: DeviceIdentityAndSessionStore = DeviceIdentityAndSessionStore(appContext),
    private val aiAssistant: AdminAiAssistant = AdminAiAssistant()
) : ViewModel() {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val secureRandom = SecureRandom()

    val isCloudSynced: Boolean = !dataStore.isGuestMode
    val deviceId: String = sessionStore.getOrCreateDeviceId()

    val adminPolicy: StateFlow<AdminPayloadPolicy> = policyStore.policy

    private val _sandboxInventory = MutableStateFlow<SandboxInventory?>(null)
    val sandboxInventory: StateFlow<SandboxInventory?> = _sandboxInventory.asStateFlow()

    private val _activeRunnerPlan = MutableStateFlow<ParsedRunnerPlan?>(null)
    val activeRunnerPlan: StateFlow<ParsedRunnerPlan?> = _activeRunnerPlan.asStateFlow()

    private val _accessSession = MutableStateFlow(sessionStore.loadSession())
    val accessSession: StateFlow<AccessKeySession?> = _accessSession.asStateFlow()

    private val _remainingSeconds = MutableStateFlow(
        computeRemainingSeconds(sessionStore.loadSession())
    )
    val remainingSeconds: StateFlow<Long> = _remainingSeconds.asStateFlow()

    private val _accessKeyFeedback = MutableStateFlow<Pair<Boolean, String>?>(null)
    val accessKeyFeedback: StateFlow<Pair<Boolean, String>?> = _accessKeyFeedback.asStateFlow()

    private val _showAccessKeyDialog = MutableStateFlow(false)
    val showAccessKeyDialog: StateFlow<Boolean> = _showAccessKeyDialog.asStateFlow()

    private val _showTelegramPrompt = MutableStateFlow(false)
    val showTelegramPrompt: StateFlow<Boolean> = _showTelegramPrompt.asStateFlow()

    private val _adminChatMessages = MutableStateFlow(
        listOf(
            AdminChatMessage(
                id = "ai_welcome",
                isUser = false,
                text = "SR Admin AI ready. Ask me to inspect the bundled/uploaded ZIP preview or tap 'AI Auto-Apply' to configure locks & auto-cycle."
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

    private val _terminalWizardPrompt = MutableStateFlow<TerminalWizardPrompt?>(null)
    val terminalWizardPrompt: StateFlow<TerminalWizardPrompt?> = _terminalWizardPrompt.asStateFlow()

    private val _selectedRouteLabel = MutableStateFlow("Direct 24/7")
    val selectedRouteLabel: StateFlow<String> = _selectedRouteLabel.asStateFlow()

    private val _showAdminPanel = MutableStateFlow(false)
    val showAdminPanel: StateFlow<Boolean> = _showAdminPanel.asStateFlow()

    private var wizardPendingAccountTotal: Int = 4
    private var wizardPendingRegion: String = "BD"
    private var genericPendingPlan: ParsedRunnerPlan? = null
    private var genericPendingSteps: List<PreviewInteractiveStep> = emptyList()
    private var genericPendingStepIdx: Int = 0
    private var genericPendingAnswers: MutableMap<String, String> = mutableMapOf()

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

    val accessKeysState: StateFlow<UiState<List<AccessKey>>> = dataStore.observeAccessKeys()
        .map<List<AccessKey>, UiState<List<AccessKey>>> { list ->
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
    private var sessionTickerJob: Job? = null
    private var activeRunJob: Job? = null
    private var lastMountedSignature: String? = null
    private var lastNotifiedFileId: String? = null
    private var hadMountedPayload: Boolean = false
    private var lastSharedPayloadId: String? = null

    @Volatile
    private var userStoppedManually: Boolean = false

    init {
        sandboxManager.setDeviceId(deviceId)
        initializeEnvironment()
        observeRuntimeSync()
        startAutoRecoveryWatchdog()
        startSessionExpiryTicker()
    }

    private fun computeRemainingSeconds(session: AccessKeySession?): Long {
        if (session == null || session.expiresAtMillis <= 0L) return 0L
        return ((session.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)) / 1000L
    }

    private fun initializeEnvironment() {
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            dataStore.updateConfigFields(operatorName = LOCKED_OPERATOR)
            runAutoBootstrap(forceReinstall = false, silent = true)

            if (currentFiles().isEmpty()) {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.CLOUD,
                    "[CLOUD] Zero bot files bundled in APK — synced payloads load via Firebase Cloud Vault."
                )
            }

            // Re-validate persisted AccessKey session cleanly across app restarts
            val existingSession = _accessSession.value
            if (existingSession != null) {
                val res = dataStore.validateSession(existingSession.code, deviceId)
                res.onSuccess { fresh ->
                    sessionStore.saveSession(fresh)
                    _accessSession.value = fresh
                    _remainingSeconds.value = computeRemainingSeconds(fresh)
                }.onFailure { err ->
                    val msg = err.localizedMessage.orEmpty()
                    if (msg.contains("expired", ignoreCase = true) ||
                        msg.contains("revoked", ignoreCase = true) ||
                        msg.contains("deleted", ignoreCase = true) ||
                        msg.contains("no longer", ignoreCase = true)
                    ) {
                        handleSessionExpiredOrRevoked(msg)
                    }
                }
            }
        }
    }

    private fun startSessionExpiryTicker() {
        sessionTickerJob?.cancel()
        sessionTickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                val session = _accessSession.value ?: continue
                val now = System.currentTimeMillis()
                if (session.expiresAtMillis > 0L && now >= session.expiresAtMillis) {
                    handleSessionExpiredOrRevoked("Access key '${session.code}' expired.")
                    continue
                }
                _remainingSeconds.value = ((session.expiresAtMillis - now).coerceAtLeast(0L)) / 1000L

                val loadedKeys = (accessKeysState.value as? UiState.Success)?.data
                val matchingKey = loadedKeys?.firstOrNull { it.code == session.code }
                if (matchingKey != null) {
                    when {
                        matchingKey.revoked -> {
                            handleSessionExpiredOrRevoked("Access key '${session.code}' revoked by Admin.")
                        }
                        matchingKey.expiresAtMillis > 0L && now >= matchingKey.expiresAtMillis -> {
                            handleSessionExpiredOrRevoked("Access key '${session.code}' expired.")
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleSessionExpiredOrRevoked(reason: String) {
        sessionStore.clearSession()
        _accessSession.value = null
        _remainingSeconds.value = 0L
        userStoppedManually = true
        activeRunJob?.cancel()
        activeRunJob = null
        _pendingRunnerPlan.value = null
        _terminalWizardPrompt.value = null
        localServer.stop()
        localServer.wipeMountedPayload()
        localServer.setWorkspaceDir(null)
        lastMountedSignature = null
        _boundPort.value = 0
        _serverActive.value = false
        dataStore.updateConfigFields(hostRunning = false)
        appendLocalConsole(LogLevel.WARN, LogSource.VAULT, "[ACCESS] $reason All running files stopped & logged out.")
        _actionBanner.value = reason
        _accessKeyFeedback.value = false to reason
        _showAccessKeyDialog.value = true
    }

    private fun hasActiveAccessKeySession(): Boolean {
        val s = _accessSession.value ?: return false
        return s.expiresAtMillis <= 0L || System.currentTimeMillis() < s.expiresAtMillis
    }

    private fun startAutoRecoveryWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = viewModelScope.launch {
            var cycleTicks = 0
            while (isActive) {
                delay(4000L)
                val cfg = (configState.value as? UiState.Success)?.data ?: continue
                if (userStoppedManually || cfg.vaultLocked || cfg.maintenanceMode || !hasActiveAccessKeySession()) {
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
                                "[AI-CYCLE] Isolated sandbox active on 127.0.0.1:${_boundPort.value} (SR Guard OK)"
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
            combine(configState, filesState, _accessSession) { cfgState, filesSt, session ->
                Triple(cfgState, filesSt, session)
            }.collect { (cfgState, filesSt, session) ->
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
                if (latestShared != null) {
                    val currentCfgFileInvalid = cfg.activeFileId.isBlank() ||
                        files.none { it.id == cfg.activeFileId && it.active }
                    val newerSharedArrived = lastSharedPayloadId != null && latestShared.id != lastSharedPayloadId
                    if ((currentCfgFileInvalid || newerSharedArrived) && cfg.activeFileId != latestShared.id) {
                        lastSharedPayloadId = latestShared.id
                        dataStore.updateConfigFields(activeFileId = latestShared.id)
                    } else if (lastSharedPayloadId == null) {
                        lastSharedPayloadId = latestShared.id
                    }
                }

                val activeFile = files.firstOrNull { it.id == cfg.activeFileId }
                    ?: latestShared
                    ?: files.firstOrNull { it.active }
                    ?: files.firstOrNull()

                if (activeFile == null && hadMountedPayload) {
                    hadMountedPayload = false
                    lastNotifiedFileId = null
                    activeRunJob?.cancel()
                    _pendingRunnerPlan.value = null
                    localServer.stop()
                    localServer.wipeMountedPayload()
                    localServer.setWorkspaceDir(null)
                    lastMountedSignature = null
                    _boundPort.value = 0
                    _serverActive.value = false
                    appendLocalConsole(
                        LogLevel.WARN,
                        LogSource.CLOUD,
                        "Active payload removed — host stopped & RAM wiped."
                    )
                    return@collect
                }

                if (activeFile != null && activeFile.id != lastNotifiedFileId && !cfg.vaultLocked) {
                    lastNotifiedFileId = activeFile.id
                    _pendingRunnerPlan.value = null
                    _terminalWizardPrompt.value = null
                    syncFileIntoSandbox(activeFile)
                    if (cfg.hostRunning && !cfg.maintenanceMode && session != null) {
                        launchAutoCycle(activeFile)
                    }
                }

                val sessionValid = session != null && (session.expiresAtMillis <= 0L || System.currentTimeMillis() < session.expiresAtMillis)
                if (cfg.vaultLocked || cfg.maintenanceMode || !cfg.onlineConnected || !cfg.hostRunning || !sessionValid) {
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
                localServer.setWorkspaceDir(sandboxManager.currentWorkspaceDir)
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
            localServer.setWorkspaceDir(sandboxManager.currentWorkspaceDir)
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

    private fun launchAutoCycle(file: HostedFile, flags: List<String> = emptyList()) {
        activeRunJob?.cancel()
        activeRunJob = viewModelScope.launch {
            triggerAutoCycle(file, flags)
        }
    }

    private suspend fun triggerAutoCycle(file: HostedFile, flags: List<String> = emptyList()) {
        val policy = adminPolicy.value
        val existingInv = _sandboxInventory.value
        val inventory = if (existingInv != null && existingInv.fileId == file.id &&
            existingInv.entryPoint?.let { sandboxManager.resolveFileInActiveOrProject(it, existingInv.projectFolder) != null } == true
        ) {
            existingInv
        } else {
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

            try {
                val synced = withContext(Dispatchers.IO) {
                    sandboxManager.syncPayloadToSandbox(
                        fileId = file.id,
                        fileName = file.fileName,
                        plainBytes = bytes,
                        autoExtractZip = policy.autoExtractZip,
                        adminAddedFiles = policy.adminAddedFiles
                    )
                }
                _sandboxInventory.value = synced
                localServer.setWorkspaceDir(sandboxManager.currentWorkspaceDir)
                _activeRunnerPlan.value = withContext(Dispatchers.Default) {
                    TermuxScriptRunner.analyzeFileForRunner(file.fileName, bytes)
                }
                synced
            } finally {
                vault.wipeSensitiveMemory(bytes)
            }
        }

        val entryRel = inventory.entryPoint ?: file.fileName
        executeTermuxScriptInFolder(
            targetScriptRel = entryRel,
            projectFolder = inventory.projectFolder,
            flags = flags,
            announceFolder = true
        )
    }

    private suspend fun executeTermuxScriptInFolder(
        targetScriptRel: String,
        projectFolder: String,
        flags: List<String> = emptyList(),
        announceFolder: Boolean = true
    ) {
        val policy = adminPolicy.value
        val resolvedFolder = projectFolder.ifBlank {
            targetScriptRel.substringBeforeLast('/', "")
        }
        if (resolvedFolder.isNotBlank()) {
            sandboxManager.enterProjectDirectory(resolvedFolder)
        }
        val promptDir = sandboxManager.getCurrentPromptDir()
        val scriptFileName = targetScriptRel.substringAfterLast('/')
        val flagSuffix = if (flags.isEmpty()) "" else " " + flags.joinToString(" ")

        _pendingRunnerPlan.value = null
        _terminalWizardPrompt.value = null

        if (announceFolder && resolvedFolder.isNotBlank()) {
            appendRawTermux("${MainPyTermuxExecutor.NEO.SLATE}$promptDir \$ cd ${resolvedFolder.substringAfterLast('/')} # ${sandboxManager.currentWorkspaceDir.name}${MainPyTermuxExecutor.NEO.R}")
        }

        // Install/verify requirements.txt + imported modules from ALL Python files in the folder
        val reqText = withContext(Dispatchers.IO) {
            sandboxManager.readFullTextFile("requirements.txt", resolvedFolder)
        }
        val scannedWorkspaceModules = withContext(Dispatchers.IO) {
            sandboxManager.scanWorkspacePythonModules(resolvedFolder)
        }
        if (policy.autoInstallPackages) {
            if (!reqText.isNullOrBlank()) {
                val reqPathLabel = if (resolvedFolder.isNotBlank()) "$resolvedFolder/requirements.txt" else "requirements.txt"
                appendRawTermux("${MainPyTermuxExecutor.NEO.EMERALD}$promptDir \$ pip install -r requirements.txt${MainPyTermuxExecutor.NEO.R}")
                val installedMods = bootstrapper.installFromRequirementsText(reqText, reqPathLabel) { line ->
                    appendRawTermux(line)
                }
                installedMods.forEach { bootstrapper.installExtraModule(it) }
            }
            if (scannedWorkspaceModules.isNotEmpty()) {
                scannedWorkspaceModules.forEach { bootstrapper.installExtraModule(it) }
                if (reqText.isNullOrBlank()) {
                    appendRawTermux("${MainPyTermuxExecutor.NEO.CYAN}$promptDir [PIP] Auto-verified workspace imports: ${scannedWorkspaceModules.joinToString(", ")}${MainPyTermuxExecutor.NEO.R}")
                }
            }
        }

        val scriptContent = withContext(Dispatchers.IO) {
            sandboxManager.readFullTextFile(targetScriptRel, resolvedFolder)
        }
        if (scriptContent == null) {
            appendLocalConsole(LogLevel.ERROR, LogSource.TERM, "python3: can't open file '$scriptFileName': [Errno 2] No such file in $promptDir")
            return
        }

        val isPython = scriptFileName.endsWith(".py", ignoreCase = true)
        val cmdBin = if (isPython) "python3" else "bash"
        appendRawTermux("${MainPyTermuxExecutor.NEO.EMERALD}$promptDir \$ $cmdBin $scriptFileName$flagSuffix${MainPyTermuxExecutor.NEO.R}")
        delay(60)

        if (MainPyTermuxExecutor.isMainPyRankGloryScript(scriptContent)) {
            startMainPyInteractiveSession(
                projectFolder = resolvedFolder,
                flags = flags,
                policy = policy
            )
            return
        }

        if (MainPyTermuxExecutor.isAutoDepsScript(scriptFileName, scriptContent)) {
            val allModules = (bootstrapper.parseRequirementsLines(reqText.orEmpty()) + scannedWorkspaceModules).distinct()
            allModules.forEach { bootstrapper.installExtraModule(it) }
            appendRawTermux(MainPyTermuxExecutor.okLine("SR24 Auto-Setup verified ${allModules.size} module(s) & Python ${bootstrapper.listInstalledPythonVersions().joinToString(", ")}"))
            appendRawTermux(MainPyTermuxExecutor.buildPrintRule("AUTO-DEPS READY", MainPyTermuxExecutor.NEO.EMERALD))
            return
        }

        if (MainPyTermuxExecutor.isBrEngineScript(scriptFileName, scriptContent)) {
            val (_, pingStatus) = MainPyTermuxExecutor.probeLoginServerPing()
            val (acctCount, boxLines) = withContext(Dispatchers.IO) {
                MainPyTermuxExecutor.inspectBrEngineLines(sandboxManager, resolvedFolder, pingStatus)
            }
            boxLines.forEach { appendRawTermux(it) }
            appendRawTermux(MainPyTermuxExecutor.okLine("br_engine.py initialized ($acctCount accounts | UDP/TEA-CBC ready)"))
            appendRawTermux(MainPyTermuxExecutor.buildPrintRule("BR_ENGINE LIVE", MainPyTermuxExecutor.NEO.EMERALD))
            markServerRunningLive()
            return
        }

        if (MainPyTermuxExecutor.isGuestGeneratorScript(scriptFileName, scriptContent)) {
            wizardPendingAccountTotal = 4
            presentMainPyStep2ServerRegion(resolvedFolder, policy)
            return
        }

        if (MainPyTermuxExecutor.isHomorRudpScript(scriptFileName, scriptContent)) {
            val boxLines = withContext(Dispatchers.IO) {
                MainPyTermuxExecutor.inspectHomorRudpLines(scriptContent, sandboxManager, resolvedFolder)
            }
            boxLines.forEach { appendRawTermux(it) }
            appendRawTermux(MainPyTermuxExecutor.okLine("homor_rudp.py TEA-CBC cipher & OICQ packet framing verified."))
            return
        }

        if (MainPyTermuxExecutor.isMessageIdsScript(scriptFileName, scriptContent)) {
            MainPyTermuxExecutor.inspectMessageIdsLines(scriptContent).forEach { appendRawTermux(it) }
            return
        }

        if (MainPyTermuxExecutor.isProtobufPb2Script(scriptFileName, scriptContent)) {
            MainPyTermuxExecutor.inspectProtobufSchemaLines(scriptFileName, scriptContent).forEach { appendRawTermux(it) }
            return
        }

        // Generic uploaded script interactive execution
        val plan = withContext(Dispatchers.Default) {
            TermuxScriptRunner.analyzeFileForRunner(targetScriptRel, scriptContent.toByteArray(Charsets.UTF_8))
        }
        _activeRunnerPlan.value = plan
        for (mod in plan.requiredModules) {
            if (policy.autoInstallPackages) {
                bootstrapper.installExtraModule(mod)
            }
        }

        val steps = TermuxScriptRunner.buildInteractiveSteps(plan, policy)
        genericPendingPlan = plan
        genericPendingSteps = steps
        genericPendingStepIdx = 0
        genericPendingAnswers.clear()
        advanceGenericInteractiveSteps(policy)
    }

    private suspend fun startMainPyInteractiveSession(
        projectFolder: String,
        flags: List<String>,
        policy: AdminPayloadPolicy
    ) {
        val gloryVal = withContext(Dispatchers.IO) {
            MainPyTermuxExecutor.readGloryCount(sandboxManager, projectFolder)
        }
        MainPyTermuxExecutor.buildMiniBannerLines(gloryVal, "OB55").forEach {
            appendRawTermux(it)
        }

        if (flags.any { it.equals("--autoload", ignoreCase = true) }) {
            appendRawTermux(MainPyTermuxExecutor.okLine("Autoload mode (--autoload) reading accounts.json..."))
            bootMainPyExistingAccounts(projectFolder)
            return
        }

        presentMainPyStep1LaunchMode(projectFolder, policy)
    }

    private suspend fun presentMainPyStep1LaunchMode(
        projectFolder: String,
        policy: AdminPayloadPolicy
    ) {
        val n = MainPyTermuxExecutor.NEO
        val boxLines = MainPyTermuxExecutor.buildMiniBoxLines(
            title = "01 · LAUNCH MODE",
            rows = listOf(
                "${n.EMERALD}${n.B}◆ 1${n.R}  Create ${n.EMERALD}${n.B}4${n.R} Verified Accounts  ${n.SLATE}(1 BR Squad)${n.R}",
                "${n.CYAN}${n.B}◆ 2${n.R}  Create ${n.CYAN}${n.B}8${n.R} Verified Accounts  ${n.SLATE}(2 BR Squads)${n.R}",
                "${n.GOLD}${n.B}◆ 3${n.R}  ${n.GOLD}Skip${n.R} & Load ${n.AMBER}accounts.json${n.R}"
            ),
            color = n.CYAN
        )
        boxLines.forEach { appendRawTermux(it) }

        val lockedOpt = MainPyTermuxExecutor.resolveLockedLaunchMode(policy)
        if (lockedOpt != null) {
            appendRawTermux(
                MainPyTermuxExecutor.askPromptLine("Select option (1 / 2 / 3) :", lockedOpt, isAdminLocked = true)
            )
            delay(80)
            handleMainPyStep1Input(lockedOpt, projectFolder, policy, fromAutoLock = true)
        } else {
            appendRawTermux(MainPyTermuxExecutor.askPromptLine("Select option (1 / 2 / 3) :"))
            _terminalWizardPrompt.value = TerminalWizardPrompt(
                stepId = WizardStepId.LAUNCH_MODE,
                boxTitle = "01 · LAUNCH MODE",
                askPrompt = "Select option (1 / 2 / 3) :",
                defaultValue = "3",
                choices = listOf(
                    TerminalWizardChoice("1", "1 · 4 Accounts"),
                    TerminalWizardChoice("2", "2 · 8 Accounts"),
                    TerminalWizardChoice("3", "3 · Load accounts.json")
                )
            )
        }
    }

    private suspend fun handleMainPyStep1Input(
        choice: String,
        projectFolder: String,
        policy: AdminPayloadPolicy,
        fromAutoLock: Boolean = false
    ) {
        when (choice.trim()) {
            "1" -> {
                wizardPendingAccountTotal = 4
                presentMainPyStep2ServerRegion(projectFolder, policy)
            }
            "2" -> {
                wizardPendingAccountTotal = 8
                presentMainPyStep2ServerRegion(projectFolder, policy)
            }
            "3" -> {
                val ok = bootMainPyExistingAccounts(projectFolder)
                if (!ok) {
                    if (fromAutoLock) {
                        appendRawTermux(MainPyTermuxExecutor.warnLine("Falling back to manual selection."))
                    }
                    _terminalWizardPrompt.value = TerminalWizardPrompt(
                        stepId = WizardStepId.LAUNCH_MODE,
                        boxTitle = "01 · LAUNCH MODE",
                        askPrompt = "Select option (1 / 2 / 3) :",
                        choices = listOf(
                            TerminalWizardChoice("1", "1 · 4 Accounts"),
                            TerminalWizardChoice("2", "2 · 8 Accounts"),
                            TerminalWizardChoice("3", "3 · Load accounts.json")
                        )
                    )
                }
            }
            else -> {
                appendRawTermux(MainPyTermuxExecutor.warnLine("Invalid choice! Enter 1, 2, or 3."))
            }
        }
    }

    private suspend fun presentMainPyStep2ServerRegion(
        projectFolder: String,
        policy: AdminPayloadPolicy
    ) {
        val n = MainPyTermuxExecutor.NEO
        MainPyTermuxExecutor.buildMiniBoxLines(
            title = "02 · SERVER REGION",
            rows = listOf(
                "${n.EMERALD}${n.B}◆ 1${n.R}  ${n.ICE}${n.B}Bangladesh${n.R}   ${n.SLATE}▸ BD Server${n.R}",
                "${n.CYAN}${n.B}◆ 2${n.R}  ${n.ICE}${n.B}India${n.R}        ${n.SLATE}▸ IND Server${n.R}"
            ),
            color = n.VIOLET
        ).forEach { appendRawTermux(it) }

        val lockedRegion = MainPyTermuxExecutor.resolveLockedServerRegion(policy)
        if (lockedRegion != null) {
            appendRawTermux(
                MainPyTermuxExecutor.askPromptLine("Choose Server (1 / 2) :", lockedRegion, isAdminLocked = true)
            )
            delay(80)
            wizardPendingRegion = if (lockedRegion == "2") "IND" else "BD"
            presentMainPyStep3GuildId(projectFolder, policy)
        } else {
            appendRawTermux(MainPyTermuxExecutor.askPromptLine("Choose Server (1 / 2) :"))
            _terminalWizardPrompt.value = TerminalWizardPrompt(
                stepId = WizardStepId.SERVER_REGION,
                boxTitle = "02 · SERVER REGION",
                askPrompt = "Choose Server (1 / 2) :",
                defaultValue = "1",
                choices = listOf(
                    TerminalWizardChoice("1", "1 · Bangladesh (BD)"),
                    TerminalWizardChoice("2", "2 · India (IND)")
                )
            )
        }
    }

    private suspend fun presentMainPyStep3GuildId(
        projectFolder: String,
        policy: AdminPayloadPolicy
    ) {
        val n = MainPyTermuxExecutor.NEO
        MainPyTermuxExecutor.buildMiniBoxLines(
            title = "03 · GUILD AUTO-JOIN",
            rows = listOf(
                "${n.SLATE}Enter numeric Guild ID or 0 to skip.${n.R}"
            ),
            color = n.TEAL
        ).forEach { appendRawTermux(it) }

        val lockedGuild = MainPyTermuxExecutor.resolveLockedGuildId(policy)
        if (lockedGuild != null) {
            appendRawTermux(
                MainPyTermuxExecutor.askPromptLine("Guild ID (0 to skip) :", lockedGuild, isAdminLocked = true)
            )
            delay(80)
            executeMainPyAccountCreationFlow(
                total = wizardPendingAccountTotal,
                region = wizardPendingRegion,
                clanId = lockedGuild.takeIf { it != "0" && it.isNotBlank() },
                projectFolder = projectFolder
            )
        } else {
            appendRawTermux(MainPyTermuxExecutor.askPromptLine("Guild ID (0 to skip) :"))
            _terminalWizardPrompt.value = TerminalWizardPrompt(
                stepId = WizardStepId.GUILD_ID,
                boxTitle = "03 · GUILD AUTO-JOIN",
                askPrompt = "Guild ID (0 to skip) :",
                defaultValue = "0",
                choices = listOf(
                    TerminalWizardChoice("0", "0 · Skip Guild")
                )
            )
        }
    }

    private suspend fun bootMainPyExistingAccounts(projectFolder: String): Boolean {
        val rawAccounts = withContext(Dispatchers.IO) {
            sandboxManager.readFullTextFile("accounts.json", projectFolder)
        }
        val accounts = MainPyTermuxExecutor.loadAccountsFromJson(rawAccounts.orEmpty())
        if (accounts.isEmpty()) {
            appendRawTermux(MainPyTermuxExecutor.warnLine("No valid accounts found in accounts.json!"))
            appendRawTermux(MainPyTermuxExecutor.warnLine("Please choose [1] for 4 or [2] for 8 new accounts."))
            return false
        }

        _terminalWizardPrompt.value = null
        val n = MainPyTermuxExecutor.NEO
        appendRawTermux(
            MainPyTermuxExecutor.okLine(
                "Loaded ${n.EMERALD}${accounts.size}${n.ICE} account(s) from ${n.AMBER}accounts.json${n.ICE}! Launching squads..."
            )
        )
        delay(80)

        val squads = ((accounts.size + 3) / 4).coerceAtLeast(1)
        val ts = timeFormat.format(Date())
        MainPyTermuxExecutor.buildMiniStatusBox(
            tag = "SQUAD BOOT",
            msg = "Launching ${accounts.size} bot(s) -> $squads BR Squad(s)",
            timeStr = ts,
            color = n.CYAN
        ).forEach { appendRawTermux(it) }

        val previewRows = accounts.take(8).mapIndexed { idx, acc ->
            val sq = (idx / 4) + 1
            val clanTag = if (acc.clanId.isNotBlank()) "G:${acc.clanId}" else acc.region
            "${n.EMERALD}[S$sq]${n.R} ${n.ICE}${acc.name.take(12).padEnd(12)}${n.R} ${n.CYAN}${acc.uid}${n.R} ${n.SLATE}$clanTag${n.R}"
        }.toMutableList()
        if (accounts.size > 8) {
            previewRows.add("${n.SLATE}+${accounts.size - 8} more bot worker(s) active in accounts.json${n.R}")
        }
        MainPyTermuxExecutor.buildMiniBoxLines(
            title = "LOADED ACCOUNTS (${accounts.size})",
            rows = previewRows,
            color = n.EMERALD
        ).forEach { appendRawTermux(it) }

        appendRawTermux(MainPyTermuxExecutor.buildPrintRule("SR24 LIVE FEED · ALL SYSTEMS ONLINE", n.EMERALD))
        markServerRunningLive()
        _selectedRouteLabel.value = "${accounts.size} Bots ($squads Squads)"
        return true
    }

    private suspend fun executeMainPyAccountCreationFlow(
        total: Int,
        region: String,
        clanId: String?,
        projectFolder: String
    ) {
        _terminalWizardPrompt.value = null
        val n = MainPyTermuxExecutor.NEO
        appendRawTermux(MainPyTermuxExecutor.okLine("Checking live game version for ${n.CYAN}$region${n.ICE}..."))
        val vc = MainPyTermuxExecutor.checkLiveGameVersion(region)
        appendRawTermux(
            MainPyTermuxExecutor.okLine(
                "Version: ${n.EMERALD}${vc.releaseVersion}${n.ICE} | Client: ${n.CYAN}${vc.remoteVersion}${n.ICE} (${vc.statusDetail})"
            )
        )

        MainPyTermuxExecutor.buildMiniBoxLines(
            title = "CREATING $total VERIFIED $region ACCOUNTS",
            rows = listOf(
                "${n.CYAN}Server${n.R}   : ${n.EMERALD}$region (${vc.releaseVersion}/${vc.remoteVersion})${n.R}",
                "${n.CYAN}Verify${n.R}   : ${n.ICE}ChooseRegion + GetLoginData${n.R}",
                "${n.CYAN}Auto${n.R}     : ${n.GOLD}Bio · Banner · Homer${n.R}",
                "${n.CYAN}Guild ID${n.R} : ${n.GOLD}${clanId ?: "Skipped"}${n.R}"
            ),
            color = n.VIOLET
        ).forEach { appendRawTermux(it) }

        val attempt = MainPyTermuxExecutor.probeGuestRegisterApi(region, vc)
        if (attempt.createdUid != null) {
            appendRawTermux(
                MainPyTermuxExecutor.okLine(
                    "Garena OAuth accepted UID ${n.EMERALD}${attempt.createdUid}${n.R} (${attempt.message})"
                )
            )
            // Update local isolated accounts.json if a live registration succeeded
            val existingRaw = withContext(Dispatchers.IO) {
                sandboxManager.readFullTextFile("accounts.json", projectFolder)
            }.orEmpty()
            val updatedArr = runCatching { org.json.JSONArray(existingRaw) }.getOrElse { org.json.JSONArray() }
            val entry = org.json.JSONObject().apply {
                put("uid", attempt.createdUid)
                put("password", attempt.password)
                put("account_id", attempt.createdUid)
                put("name", "SR24_${attempt.createdUid.takeLast(4)}")
                put("region", region)
                put("server", if (region == "IND") "INDIA" else "BANGLADESH")
                put("level", 1)
                if (!clanId.isNullOrBlank()) put("clan_id", clanId)
                put("date_created", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            }
            updatedArr.put(entry)
            withContext(Dispatchers.IO) {
                sandboxManager.writeFileInProject("accounts.json", updatedArr.toString(2), projectFolder)
            }
            appendRawTermux(MainPyTermuxExecutor.okLine("Saved UID ${attempt.createdUid} to $projectFolder/accounts.json"))
            appendRawTermux(MainPyTermuxExecutor.buildPrintRule("SR24 LIVE FEED · ALL SYSTEMS ONLINE", n.EMERALD))
            markServerRunningLive()
        } else {
            appendRawTermux(
                MainPyTermuxExecutor.errLine(
                    "Registration blocked/failed: ${attempt.message}"
                )
            )
            appendRawTermux(
                MainPyTermuxExecutor.warnLine(
                    "No fake accounts generated. Choose [3] to boot verified accounts in accounts.json."
                )
            )
            _terminalWizardPrompt.value = TerminalWizardPrompt(
                stepId = WizardStepId.LAUNCH_MODE,
                boxTitle = "01 · LAUNCH MODE",
                askPrompt = "Select option (1 / 2 / 3) :",
                defaultValue = "3",
                choices = listOf(
                    TerminalWizardChoice("3", "3 · Boot accounts.json"),
                    TerminalWizardChoice("1", "1 · Retry 4 Accounts")
                )
            )
        }
    }

    private suspend fun advanceGenericInteractiveSteps(policy: AdminPayloadPolicy) {
        val plan = genericPendingPlan ?: return
        while (genericPendingStepIdx < genericPendingSteps.size) {
            val step = genericPendingSteps[genericPendingStepIdx]
            if (step.isLocked) {
                val valToUse = step.currentLockedValue.ifBlank {
                    step.options.firstOrNull()?.number ?: policy.lockedIdentityValue.ifBlank { "SR" }
                }
                genericPendingAnswers[step.keyword] = valToUse
                appendRawTermux(
                    MainPyTermuxExecutor.askPromptLine(step.promptLine, valToUse, isAdminLocked = true)
                )
                genericPendingStepIdx++
                delay(45)
            } else {
                appendRawTermux(MainPyTermuxExecutor.askPromptLine(step.promptLine))
                _terminalWizardPrompt.value = TerminalWizardPrompt(
                    stepId = WizardStepId.GENERIC_STEP,
                    boxTitle = plan.fileName.substringAfterLast('/'),
                    askPrompt = step.promptLine,
                    defaultValue = step.options.firstOrNull()?.number.orEmpty(),
                    choices = step.options.map { TerminalWizardChoice(it.number, "[${it.number}] ${it.label}") }
                )
                return
            }
        }
        _terminalWizardPrompt.value = null
        val identityVal = genericPendingAnswers["identity"] ?: policy.lockedIdentityValue.ifBlank { "SR" }
        TermuxScriptRunner.renderEchoOutputs(plan, identityVal).forEach { echoLine ->
            appendRawTermux(MainPyTermuxExecutor.okLine(echoLine))
        }
        appendRawTermux(
            MainPyTermuxExecutor.buildPrintRule("${plan.fileName.substringAfterLast('/')} LIVE ($identityVal)", MainPyTermuxExecutor.NEO.EMERALD)
        )
        markServerRunningLive()
    }

    private suspend fun markServerRunningLive() {
        dataStore.updateConfigFields(
            onlineConnected = true,
            hostRunning = true,
            autoInstalled = true
        )
    }

    fun submitTerminalWizardAnswer(rawInput: String) {
        val prompt = _terminalWizardPrompt.value ?: return
        val ans = rawInput.trim().ifBlank { prompt.defaultValue }
        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            blockForMaintenance("Input")
            return
        }
        if (!ensureAccessKeyOrPrompt("EXEC")) return

        val folder = _sandboxInventory.value?.projectFolder.orEmpty()
        val policy = adminPolicy.value

        activeRunJob?.cancel()
        activeRunJob = viewModelScope.launch {
            val shown = ans.ifBlank { "<ENTER>" }
            appendRawTermux("  ${MainPyTermuxExecutor.NEO.SLATE}> $shown${MainPyTermuxExecutor.NEO.R}")
            when (prompt.stepId) {
                WizardStepId.LAUNCH_MODE -> {
                    when (ans) {
                        "1", "2", "3" -> {
                            _terminalWizardPrompt.value = null
                            handleMainPyStep1Input(ans, folder, policy)
                        }
                        else -> {
                            appendRawTermux(MainPyTermuxExecutor.warnLine("Invalid choice '$ans'! Enter 1, 2, or 3."))
                        }
                    }
                }
                WizardStepId.SERVER_REGION -> {
                    val norm = when (ans.uppercase(Locale.US)) {
                        "1", "BD", "BANGLADESH" -> "1"
                        "2", "IND", "IN", "INDIA" -> "2"
                        else -> ""
                    }
                    if (norm.isEmpty()) {
                        appendRawTermux(MainPyTermuxExecutor.warnLine("Please enter 1 (BD) or 2 (IND)."))
                    } else {
                        _terminalWizardPrompt.value = null
                        wizardPendingRegion = if (norm == "2") "IND" else "BD"
                        presentMainPyStep3GuildId(folder, policy)
                    }
                }
                WizardStepId.GUILD_ID -> {
                    val clean = ans.trim()
                    if (clean.isEmpty() || clean == "0") {
                        _terminalWizardPrompt.value = null
                        executeMainPyAccountCreationFlow(wizardPendingAccountTotal, wizardPendingRegion, null, folder)
                    } else if (clean.all { it.isDigit() }) {
                        _terminalWizardPrompt.value = null
                        executeMainPyAccountCreationFlow(wizardPendingAccountTotal, wizardPendingRegion, clean, folder)
                    } else {
                        appendRawTermux(MainPyTermuxExecutor.warnLine("Guild ID must contain numbers only (or 0 to skip)!"))
                    }
                }
                WizardStepId.GENERIC_STEP -> {
                    val curStep = genericPendingSteps.getOrNull(genericPendingStepIdx)
                    if (curStep != null) {
                        genericPendingAnswers[curStep.keyword] = ans
                        genericPendingStepIdx++
                    }
                    _terminalWizardPrompt.value = null
                    advanceGenericInteractiveSteps(policy)
                }
            }
        }
    }

    private fun ensureAccessKeyOrPrompt(actionLabel: String): Boolean {
        if (hasActiveAccessKeySession()) return true
        appendLocalConsole(
            LogLevel.SEC,
            LogSource.VAULT,
            "[$actionLabel] Access Key required. Enter an active Access Key to run."
        )
        _accessKeyFeedback.value = null
        _showAccessKeyDialog.value = true
        return false
    }

    fun openAccessKeyDialog() {
        _accessKeyFeedback.value = null
        _showAccessKeyDialog.value = true
    }

    fun dismissAccessKeyDialog() {
        _accessKeyFeedback.value = null
        _showAccessKeyDialog.value = false
    }

    fun dismissTelegramPrompt() {
        _showTelegramPrompt.value = false
    }

    fun submitAccessKey(rawInput: String) {
        val cleaned = AccessKeyValidator.normalize(rawInput)
        if (cleaned.isEmpty()) return

        // Secret hidden Admin trigger: verified via PBKDF2-HMAC-SHA256 digest, never logged
        if (AdminAuthVerifier.isAdminAccessKey(cleaned)) {
            _accessKeyFeedback.value = null
            _showAccessKeyDialog.value = false
            openAdminPanel()
            return
        }

        AccessKeyValidator.validationErrorOrNull(cleaned)?.let { errMsg ->
            _accessKeyFeedback.value = false to errMsg
            _actionBanner.value = errMsg
            return
        }

        _accessKeyFeedback.value = null
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            val res = dataStore.activateAccessKey(cleaned, deviceId)
            res.onSuccess { session ->
                sessionStore.saveSession(session)
                _accessSession.value = session
                _remainingSeconds.value = computeRemainingSeconds(session)
                _showAccessKeyDialog.value = false
                _accessKeyFeedback.value = null
                val limitStr = if (session.maxDevices == 0L) "∞" else session.maxDevices.toString()
                appendLocalConsole(
                    LogLevel.SUCCESS,
                    LogSource.VAULT,
                    "[ACCESS] Key '${session.code}' authenticated on device (${session.boundDevicesCount}/$limitStr)."
                )
                _actionBanner.value = "Access key active (${formatDurationShort(session.durationMinutes)})."

                val cfg = currentConfig()
                if (cfg.maintenanceMode) {
                    maybeTriggerTelegramPrompt()
                }
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Invalid or expired access key"
                _accessKeyFeedback.value = false to msg
                _actionBanner.value = msg
            }
        }
    }

    fun logoutAccessKey() {
        viewModelScope.launch {
            handleSessionExpiredOrRevoked("Logged out from Access Key session.")
        }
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
        if (!ensureAccessKeyOrPrompt("Option")) return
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
        if (!ensureAccessKeyOrPrompt("START")) return

        userStoppedManually = false
        viewModelScope.launch {
            dataStore.ensureDefaultConfig()
            val refreshedCfg = currentConfig()

            appendLocalConsole(LogLevel.INFO, LogSource.HOST, "Starting isolated device runtime on port ${refreshedCfg.hostPort}...")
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
                    launchAutoCycle(activeFile)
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
                "[STARTED] ● LIVE on 127.0.0.1:$livePort — Isolated Device Workspace Active."
            )
            adminPolicy.value.customStartupNote.takeIf { it.isNotBlank() }?.let { note ->
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "[SR-NOTE] $note")
            }
            _actionBanner.value = "Started & LIVE on port $livePort"
            dataStore.appendLog(LogLevel.SUCCESS, LogSource.HOST, "Daemon started on port $livePort.")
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
        activeRunJob?.cancel()
        activeRunJob = null
        viewModelScope.launch {
            _pendingRunnerPlan.value = null
            _terminalWizardPrompt.value = null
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
        if (!ensureAccessKeyOrPrompt("RESTART")) return

        userStoppedManually = false
        activeRunJob?.cancel()
        viewModelScope.launch {
            appendLocalConsole(LogLevel.INFO, LogSource.HOST, "Restarting SR TermHost isolated 24/7 cycle...")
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
                    launchAutoCycle(activeFile)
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
        activeRunJob?.cancel()
        viewModelScope.launch {
            _pendingRunnerPlan.value = null
            _terminalWizardPrompt.value = null
            localServer.vaultLocked = true
            localServer.stop()
            localServer.wipeMountedPayload()
            localServer.setWorkspaceDir(null)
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
            val canResume = autoResumeHost && hasActiveAccessKeySession()
            if (canResume) {
                userStoppedManually = false
            }
            localServer.vaultLocked = false
            val res = dataStore.updateConfigFields(
                vaultLocked = false,
                hostRunning = if (canResume) true else null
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
                activeRunJob?.cancel()
                localServer.stop()
                localServer.wipeMountedPayload()
                localServer.setWorkspaceDir(null)
                lastMountedSignature = null
                _boundPort.value = 0
                _serverActive.value = false
            }
            val res = dataStore.updateConfigFields(
                maintenanceMode = enabled,
                hostRunning = if (enabled) false else null
            )
            if (res.isSuccess) {
                val label = if (enabled) "LOCKED (Admin Only)" else "DISABLED (Users Active)"
                appendLocalConsole(LogLevel.WARN, LogSource.MAINT, "Admin Maintenance Mode -> $label")
                dataStore.appendLog(LogLevel.WARN, LogSource.MAINT, "Admin Maintenance mode $label")
                _actionBanner.value = if (enabled) {
                    "Maintenance Mode ON — Admin control only."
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

    fun updateTelegramMaintenanceConfig(
        telegramUrl: String,
        telegramPromptEnabled: Boolean
    ) {
        val cleanUrl = telegramUrl.trim().take(200)
        policyStore.update { cur ->
            cur.copy(
                telegramChannelUrl = cleanUrl,
                telegramPromptEnabled = telegramPromptEnabled
            )
        }
        viewModelScope.launch {
            val res = dataStore.updateConfigFields(
                telegramChannelUrl = cleanUrl,
                telegramPromptEnabled = telegramPromptEnabled
            )
            if (res.isSuccess) {
                _actionBanner.value = if (telegramPromptEnabled && cleanUrl.isNotBlank()) {
                    "Telegram maintenance prompt ENABLED."
                } else {
                    "Telegram maintenance prompt updated."
                }
            } else {
                _actionBanner.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to update Telegram settings"
            }
        }
    }

    fun probeLiveHost() {
        probeHostPath("/")
    }

    fun probeHostPath(rawPath: String = "/") {
        val targetPath = rawPath.trim().ifBlank { "/" }
        viewModelScope.launch {
            val result = localServer.probePath(targetPath)
            _probeResult.value = result
            val level = when (result.httpStatus) {
                in 200..299 -> LogLevel.SUCCESS
                423 -> LogLevel.SEC
                503 -> LogLevel.WARN
                else -> LogLevel.ERROR
            }
            appendLocalConsole(
                level,
                LogSource.HOST,
                "HTTP $targetPath -> ${result.statusLine} (${result.latencyMs}ms)"
            )
            if (targetPath != "/" && result.bodyPreview.isNotBlank()) {
                appendRawTermux(result.bodyPreview)
            }
        }
    }

    fun readSandboxFileFull(relPath: String): String {
        val proj = _sandboxInventory.value?.projectFolder.orEmpty()
        return sandboxManager.readFullTextFile(relPath, proj, maxBytes = 256 * 1024)
            ?: sandboxManager.readFileInWorkspace(relPath)
            ?: "(unable to read hosted file)"
    }

    // --- Admin Panel, Preview Lock Controls, Gemini AI & Access Key Operations ---

    private fun openAdminPanel() {
        _showAdminPanel.value = true
        viewModelScope.launch {
            val active = currentFiles().firstOrNull { it.id == currentConfig().activeFileId }
                ?: currentFiles().firstOrNull { it.active }
                ?: currentFiles().firstOrNull()
            if (active != null && (_sandboxInventory.value?.fileId != active.id || _activeRunnerPlan.value == null)) {
                syncFileIntoSandbox(active)
            }
        }
    }

    fun dismissAdminPanel() {
        _showAdminPanel.value = false
    }

    fun clearConsoleLogs() {
        _consoleLines.value = emptyList()
    }

    fun updateAdminPolicy(transform: (AdminPayloadPolicy) -> AdminPayloadPolicy) {
        policyStore.update(transform)
    }

    fun lockPreviewStep(step: PreviewInteractiveStep, value: String, locked: Boolean) {
        val cleanVal = value.trim()
        policyStore.update { cur ->
            when (step.kind) {
                PreviewPromptKind.IDENTITY -> {
                    val safeName = cleanVal.ifBlank { "SR" }.take(32)
                    cur.copy(
                        lockIdentityPrompt = locked,
                        lockedIdentityValue = safeName
                    )
                }
                PreviewPromptKind.MENU -> {
                    cur.copy(
                        lockedMenuOption = if (locked) cleanVal else ""
                    )
                }
                PreviewPromptKind.CUSTOM -> {
                    val pattern = step.keyword.ifBlank { step.promptLine.take(36) }
                    val existing = cur.promptRules.firstOrNull {
                        it.promptPattern.equals(pattern, ignoreCase = true)
                    }
                    val updatedRules = if (!locked && cleanVal.isBlank()) {
                        cur.promptRules.filterNot { it.promptPattern.equals(pattern, ignoreCase = true) }
                    } else if (existing != null) {
                        cur.promptRules.map {
                            if (it.id == existing.id) {
                                it.copy(lockedValue = cleanVal, isLocked = locked)
                            } else {
                                it
                            }
                        }
                    } else {
                        cur.promptRules + LockedPromptRule(
                            id = UUID.randomUUID().toString().take(8),
                            promptPattern = pattern,
                            lockedValue = cleanVal,
                            isLocked = locked
                        )
                    }
                    val isLaunchModeStep = step.promptLine.contains("Select option", ignoreCase = true) ||
                        step.keyword.equals("menu_option", ignoreCase = true)
                    val updatedMenuOpt = if (isLaunchModeStep && locked && cleanVal.isNotBlank()) {
                        cleanVal
                    } else if (isLaunchModeStep && !locked) {
                        ""
                    } else {
                        cur.lockedMenuOption
                    }
                    cur.copy(
                        promptRules = updatedRules,
                        lockedMenuOption = updatedMenuOpt
                    )
                }
            }
        }
        val stateWord = if (locked) "Locked" else "Unlocked"
        _actionBanner.value = "$stateWord '${step.keyword}': ${cleanVal.ifBlank { "auto" }}"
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
            _actionBanner.value = "Saved '$cleanPath' into isolated workspace."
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
                appendLocalConsole(LogLevel.WARN, LogSource.VAULT, "Deleted payload '${file.fileName}'.")
                _actionBanner.value = "Deleted '${file.fileName}'."
            }
        }
    }

    fun createAccessKey(
        customCodeOrBlank: String,
        label: String,
        durationMinutes: Long,
        maxDevices: Long
    ) {
        val code = if (customCodeOrBlank.isBlank()) {
            buildRandomAccessKeyCode()
        } else {
            AccessKeyValidator.normalize(customCodeOrBlank)
        }
        AccessKeyValidator.validationErrorOrNull(code)?.let { errMsg ->
            _actionBanner.value = errMsg
            return
        }
        val safeDuration = durationMinutes.coerceIn(1L, 525600L)
        val safeDevices = maxDevices.coerceIn(0L, 1000L)
        viewModelScope.launch {
            val res = dataStore.createAccessKey(code, label, safeDuration, safeDevices)
            res.onSuccess { created ->
                _actionBanner.value = "Access key created & saved: ${created.code} (${formatDurationShort(safeDuration)})"
            }.onFailure { err ->
                _actionBanner.value = err.localizedMessage ?: "Failed to create access key"
            }
        }
    }

    fun autoGenerateAccessKeys(
        count: Int,
        label: String,
        durationMinutes: Long,
        maxDevices: Long
    ) {
        val safeCount = count.coerceIn(1, 10)
        val safeDuration = durationMinutes.coerceIn(1L, 525600L)
        val safeDevices = maxDevices.coerceIn(0L, 1000L)
        viewModelScope.launch {
            val createdList = mutableListOf<String>()
            var lastError: String? = null
            repeat(safeCount) {
                val code = buildRandomAccessKeyCode()
                val res = dataStore.createAccessKey(code, label, safeDuration, safeDevices)
                res.onSuccess { createdList.add(it.code) }
                    .onFailure { lastError = it.localizedMessage }
            }
            if (createdList.isNotEmpty()) {
                _actionBanner.value = if (createdList.size == 1) {
                    "Generated key: ${createdList.first()}"
                } else {
                    "Generated ${createdList.size} access keys (${formatDurationShort(safeDuration)})"
                }
            } else if (lastError != null) {
                _actionBanner.value = lastError
            }
        }
    }

    fun revokeAccessKey(code: String, revoked: Boolean) {
        viewModelScope.launch {
            val res = dataStore.revokeAccessKey(code, revoked)
            if (res.isSuccess) {
                _actionBanner.value = if (revoked) "Key '$code' revoked." else "Key '$code' re-enabled."
                if (revoked && _accessSession.value?.code == code) {
                    handleSessionExpiredOrRevoked("Access key '$code' revoked by Admin.")
                }
            }
        }
    }

    fun resetAccessKeyDevices(code: String) {
        viewModelScope.launch {
            val res = dataStore.resetAccessKeyDevices(code)
            if (res.isSuccess) {
                // Resetting device slots lets new phones log in WITHOUT logging out already-logged-in phones.
                _actionBanner.value = "Device slots cleared for '$code' (logged-in devices stay active)."
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.VAULT,
                    "[ACCESS] Device slots reset for '$code' — existing active sessions preserved."
                )
            }
        }
    }

    fun deleteAccessKey(code: String) {
        viewModelScope.launch {
            val res = dataStore.deleteAccessKey(code)
            if (res.isSuccess) {
                _actionBanner.value = "Access key '$code' deleted."
                if (_accessSession.value?.code == code) {
                    handleSessionExpiredOrRevoked("Access key '$code' deleted.")
                }
            }
        }
    }

    private fun buildRandomAccessKeyCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val suffix = buildString(6) {
            repeat(6) {
                append(chars[secureRandom.nextInt(chars.length)])
            }
        }
        return "${AccessKeyValidator.REQUIRED_PREFIX}$suffix"
    }

    fun executeTerminalCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return

        // Secret hidden Admin trigger verified via PBKDF2-HMAC-SHA256: ALWAYS allowed silently
        if (AdminAuthVerifier.isAdminTerminalTrigger(cmd)) {
            openAdminPanel()
            return
        }

        val cfg = currentConfig()
        if (cfg.maintenanceMode) {
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)
            blockForMaintenance("Command")
            return
        }

        val chained = sandboxManager.splitCommandChain(cmd)
        if (chained.size > 1) {
            val promptDir = sandboxManager.getCurrentPromptDir()
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$promptDir $ $cmd", isPrompt = true)
            if (!adminPolicy.value.allowUserShell) {
                blockForPolicy("Termux shell commands locked by Admin policy.")
                return
            }
            for (segment in chained) {
                executeTerminalSegment(segment, echoPrompt = false)
            }
            return
        }

        executeTerminalSegment(cmd, echoPrompt = true)
    }

    private fun executeTerminalSegment(cmd: String, echoPrompt: Boolean) {
        val activeWizardPrompt = _terminalWizardPrompt.value
        val lowerTrim = cmd.lowercase(Locale.US)
        val isTerminalControlCmd = lowerTrim in setOf(
            "help", "status", "clear", "stop", "host stop", "restart", "host restart",
            "lock", "key", "access", "logout", "pwd", "ls", "ll", "la", "tree", "env", "probe", "curl"
        ) || lowerTrim.startsWith("cd ") || lowerTrim.startsWith("cat ") || lowerTrim.startsWith("curl ")

        if (activeWizardPrompt != null && !isTerminalControlCmd) {
            if (echoPrompt) {
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "┌─[SR24]─▸ $cmd", isPrompt = true)
            }
            submitTerminalWizardAnswer(cmd)
            return
        }

        val pending = _pendingRunnerPlan.value
        if (pending != null && cmd.all { it.isDigit() }) {
            if (echoPrompt) {
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$ $cmd", isPrompt = true)
            }
            selectRunnerMenuOption(cmd)
            return
        }

        if (echoPrompt) {
            val promptDir = sandboxManager.getCurrentPromptDir()
            appendLocalConsole(LogLevel.INFO, LogSource.TERM, "$promptDir $ $cmd", isPrompt = true)
        }

        val lower = lowerTrim
        when {
            lower == "maintenance on" || lower == "maintenance off" || lower.startsWith("maintenance ") -> {
                appendLocalConsole(LogLevel.SEC, LogSource.MAINT, "[SEC] Maintenance mode can only be controlled by Admin.")
                return
            }
            lower == "help" -> {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.TERM,
                    "Termux Commands: pwd | ls | ls -la | cd <dir> | tree | cat <file> | head <file> | curl /api/files | curl <file.json> | mkdir <dir> | touch <file> | echo | id | uname -a | which python3 | df | free | python3 <file> | bash <file> | pip list | pip install <pkg> | start | stop | restart | status | key | logout | overlay | probe | clear"
                )
                return
            }
            lower == "whoami" -> {
                appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "SR (Locked Auto-Identity)")
                return
            }
            lower == "key" || lower == "access" -> {
                val s = _accessSession.value
                if (s == null || !hasActiveAccessKeySession()) {
                    openAccessKeyDialog()
                } else {
                    appendLocalConsole(
                        LogLevel.INFO,
                        LogSource.VAULT,
                        "Active Key=${s.code} | Remaining=${formatCountdown(_remainingSeconds.value)} | Device=$deviceId"
                    )
                }
                return
            }
            lower == "logout" -> {
                logoutAccessKey()
                return
            }
            lower == "status" -> {
                val portText = if (_serverActive.value) "127.0.0.1:${_boundPort.value}" else "stopped"
                val cwd = sandboxManager.getCurrentPromptDir()
                val keyStatus = _accessSession.value?.takeIf { hasActiveAccessKeySession() }
                    ?.let { "${it.code} (${formatCountdown(_remainingSeconds.value)})" }
                    ?: "LOCKED"
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.HOST,
                    "STATUS=${if (_serverActive.value) "RUNNING" else "IDLE"} ($portText) | CWD=$cwd | KEY=$keyStatus | DEVICE=$deviceId | FILES=${_sandboxInventory.value?.extractedCount ?: 0}"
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
            lower.startsWith("curl ") -> {
                val arg = cmd.substringAfter("curl").trim()
                    .split(Regex("\\s+"))
                    .lastOrNull { !it.startsWith("-") && it.isNotBlank() }
                    ?: "/"
                probeHostPath(arg)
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
                appendLocalConsole(LogLevel.SUCCESS, LogSource.PKG, "Python $exact (Isolated Device Sandbox)")
            }
            lower == "pip list" || lower == "pip3 list" || lower == "pip freeze" || lower == "pkg list-installed" -> {
                appendLocalConsole(
                    LogLevel.INFO,
                    LogSource.PKG,
                    "Pip wheels: ${bootstrapper.listInstalledPipPackages().joinToString(", ")}"
                )
            }
            lower.startsWith("pip install ") || lower.startsWith("pip3 install ") ||
                lower.startsWith("pkg install ") ||
                lower.startsWith("python3 -m pip install ") || lower.startsWith("python -m pip install ") -> {
                val installKeywordIdx = cmd.split(Regex("\\s+")).indexOfFirst { it.equals("install", ignoreCase = true) }
                val tokens = cmd.split(Regex("\\s+")).drop((installKeywordIdx + 1).coerceAtLeast(2)).filter { it.isNotBlank() }
                val rFlagIndex = tokens.indexOfFirst { it == "-r" || it == "--requirement" }
                if (rFlagIndex >= 0 && rFlagIndex + 1 < tokens.size) {
                    val reqFile = tokens[rFlagIndex + 1]
                    val projFolder = _sandboxInventory.value?.projectFolder.orEmpty()
                    val reqContent = sandboxManager.readFullTextFile(reqFile, projFolder)
                    if (reqContent == null) {
                        appendLocalConsole(LogLevel.ERROR, LogSource.PKG, "ERROR: Could not open requirements file: [Errno 2] No such file or directory: '$reqFile'")
                    } else {
                        viewModelScope.launch {
                            val mods = bootstrapper.installFromRequirementsText(reqContent, reqFile) { line ->
                                appendRawTermux(line)
                            }
                            mods.forEach { bootstrapper.installExtraModule(it) }
                        }
                    }
                } else {
                    val rawPkgs = tokens.filter { !it.startsWith("-") }
                    if (rawPkgs.isEmpty()) {
                        appendLocalConsole(LogLevel.WARN, LogSource.PKG, "Usage: pip install -r requirements.txt | pip install <package>")
                    } else {
                        rawPkgs.forEach { pkg ->
                            val installed = bootstrapper.installExtraModule(pkg)
                            appendLocalConsole(LogLevel.SUCCESS, LogSource.PKG, "Installed '$installed' in device sandbox.")
                        }
                    }
                }
            }
            lower == "pkg update" || lower == "pkg upgrade" || lower == "pkg upgrade -y" || lower == "auto-setup" -> {
                runAutoBootstrap(forceReinstall = true)
            }
            lower == "env" -> {
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "USER=SR (LOCKED) | HOME=${sandboxManager.getCurrentPromptDir()} | DEVICE=$deviceId")
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "PYTHON=${bootstrapper.listInstalledPythonVersions().joinToString(",")} | KEY=${_accessSession.value?.code ?: "NONE"}")
                appendLocalConsole(LogLevel.INFO, LogSource.TERM, "DELETE_PROTECTION=LOCKED | CLOUD_SYNC=$isCloudSynced")
            }
            lower.startsWith("python3 -c ") || lower.startsWith("python -c ") -> {
                val inlineExpr = cmd.substringAfter("-c").trim().trim('"', '\'')
                val printMatch = Regex("""print\((.+)\)""").find(inlineExpr)
                if (printMatch != null) {
                    appendRawTermux(printMatch.groupValues[1].trim('"', '\'', ' '))
                } else {
                    appendLocalConsole(LogLevel.SUCCESS, LogSource.TERM, "python3 -c executed inside isolated device sandbox.")
                }
            }
            lower.startsWith("python3 ") || lower.startsWith("python ") ||
                lower.startsWith("bash ") || lower.startsWith("sh ") || lower.startsWith("./") -> {
                if (!ensureAccessKeyOrPrompt("EXEC")) return
                val tokens = if (lower.startsWith("./")) {
                    cmd.removePrefix("./").split(Regex("\\s+")).filter { it.isNotBlank() }
                } else {
                    cmd.split(Regex("\\s+")).drop(1).filter { it.isNotBlank() }
                }
                val targetFileToken = tokens.firstOrNull { !it.startsWith("-") }
                val execFlags = tokens.filter { it.startsWith("-") }
                if (targetFileToken.isNullOrBlank()) {
                    appendLocalConsole(LogLevel.WARN, LogSource.TERM, "Usage: python3 <script.py> [--autoload]")
                    return
                }
                val projFolder = _sandboxInventory.value?.projectFolder.orEmpty()
                val resolvedFile = sandboxManager.resolveFileInActiveOrProject(targetFileToken, projFolder)
                if (resolvedFile == null) {
                    appendLocalConsole(LogLevel.ERROR, LogSource.TERM, "python3: can't open file '$targetFileToken': [Errno 2] No such file in ${sandboxManager.getCurrentPromptDir()}")
                } else {
                    val relInWorkspace = resolvedFile.relativeTo(sandboxManager.currentWorkspaceDir).path.replace('\\', '/')
                    activeRunJob?.cancel()
                    activeRunJob = viewModelScope.launch {
                        executeTermuxScriptInFolder(
                            targetScriptRel = relInWorkspace,
                            projectFolder = relInWorkspace.substringBeforeLast('/', projFolder),
                            flags = execFlags,
                            announceFolder = false
                        )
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

    private fun effectiveTelegramUrl(): String {
        val cfg = currentConfig()
        return cfg.telegramChannelUrl.ifBlank { adminPolicy.value.telegramChannelUrl }
    }

    private fun effectiveTelegramEnabled(): Boolean {
        val cfg = currentConfig()
        return cfg.telegramPromptEnabled || adminPolicy.value.telegramPromptEnabled
    }

    private fun maybeTriggerTelegramPrompt() {
        val cfg = currentConfig()
        val tgUrl = effectiveTelegramUrl()
        if (cfg.maintenanceMode && effectiveTelegramEnabled() && tgUrl.isNotBlank()) {
            _showTelegramPrompt.value = true
        }
    }

    private fun blockForMaintenance(actionLabel: String) {
        val cfg = currentConfig()
        val msg = cfg.maintenanceMessage.ifBlank { "System under scheduled maintenance by SR" }
        appendLocalConsole(
            LogLevel.WARN,
            LogSource.MAINT,
            "[MAINT-LOCK] $actionLabel disabled — $msg"
        )
        _actionBanner.value = "Maintenance Mode active."
        maybeTriggerTelegramPrompt()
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
        sessionTickerJob?.cancel()
        activeRunJob?.cancel()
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
            isCommandPrompt = isPrompt,
            isRawTerminal = false
        )
        _consoleLines.value = (_consoleLines.value + entry).takeLast(240)
    }

    private fun appendRawTermux(
        message: String,
        level: LogLevel = LogLevel.INFO
    ) {
        val ts = timeFormat.format(Date())
        val entry = ConsoleLine(
            id = UUID.randomUUID().toString(),
            timestampText = ts,
            level = level,
            source = LogSource.TERM,
            message = message,
            isCommandPrompt = false,
            isRawTerminal = true
        )
        _consoleLines.value = (_consoleLines.value + entry).takeLast(240)
    }

    companion object {
        const val LOCKED_OPERATOR = "SR"
        const val MAX_UPLOAD_BYTES = 10 * 1024 * 1024
        private val PYTHON_VERSION_CMD_REGEX = Regex("""^python3\.(8|9|10|11|12|13)(?:\s+--version)?$""")

        fun formatDurationShort(minutes: Long): String {
            return when {
                minutes < 60L -> "${minutes}m"
                minutes % 1440L == 0L -> "${minutes / 1440L}d"
                minutes % 60L == 0L -> "${minutes / 60L}h"
                else -> "${minutes / 60L}h ${minutes % 60L}m"
            }
        }

        fun formatCountdown(totalSeconds: Long): String {
            if (totalSeconds <= 0L) return "00:00"
            val days = totalSeconds / 86400L
            val hrs = (totalSeconds % 86400L) / 3600L
            val mins = (totalSeconds % 3600L) / 60L
            val secs = totalSeconds % 60L
            return when {
                days > 0L -> "${days}d ${hrs}h"
                hrs > 0L -> String.format(Locale.US, "%dh %02dm %02ds", hrs, mins, secs)
                else -> String.format(Locale.US, "%02dm %02ds", mins, secs)
            }
        }
    }
}
