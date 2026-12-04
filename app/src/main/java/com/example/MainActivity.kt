package com.example

import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.attemptAutoSignIn
import com.example.auth.configureAppCheck
import com.example.auth.signOutGoogleAccount
import com.example.data.model.HostConfig
import com.example.data.model.UiState
import com.example.data.repository.AdminPolicyStore
import com.example.data.repository.FirestoreHostDataStore
import com.example.data.repository.FirestoreHostRepository
import com.example.security.CryptoVaultManager
import com.example.server.TermuxAutoBootstrapper
import com.example.server.TermuxSandboxManager
import com.example.service.HostForegroundService
import com.example.ui.HostViewModel
import com.example.ui.components.AccessKeyDialog
import com.example.ui.components.AdminPanelDialog
import com.example.ui.components.HostedFilesDialog
import com.example.ui.components.NodeSettingsDialog
import com.example.ui.components.TelegramPromptDialog
import com.example.ui.components.VaultLockOverlay
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.PipMiniConsoleScreen
import com.example.ui.screens.TerminalScreen
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SRTermHostTheme
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {

    private var isInPipMode by mutableStateOf(false)
    private var allowAutoPip: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        isInPipMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            isInPictureInPictureMode
        } else {
            false
        }
        setContent {
            SRTermHostTheme {
                HostRoot(
                    isInPipMode = isInPipMode,
                    onSyncAutoPip = { autoEnter ->
                        allowAutoPip = autoEnter
                        syncAutoPipParams(autoEnter)
                    },
                    onLaunchMiniOverlay = { enterMiniOverlaySafely() }
                )
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (allowAutoPip && !isInPipMode && Build.VERSION.SDK_INT in Build.VERSION_CODES.O..Build.VERSION_CODES.R) {
            enterMiniOverlaySafely()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }

    private fun syncAutoPipParams(autoEnter: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 10))
                    .setSeamlessResizeEnabled(true)
                    .setAutoEnterEnabled(autoEnter)
                    .build()
                setPictureInPictureParams(params)
            } catch (_: Exception) {
            }
        }
    }

    private fun enterMiniOverlaySafely(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return try {
            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 10))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setSeamlessResizeEnabled(true)
                builder.setAutoEnterEnabled(allowAutoPip)
            }
            enterPictureInPictureMode(builder.build())
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
fun HostRoot(
    isInPipMode: Boolean,
    onSyncAutoPip: (Boolean) -> Unit,
    onLaunchMiniOverlay: () -> Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val hasFirebase = remember(context) { FirebaseApp.getApps(context).isNotEmpty() }
    var firebaseUser by remember {
        mutableStateOf(if (hasFirebase) Firebase.auth.currentUser else null)
    }
    var isCheckingAutoAuth by remember {
        mutableStateOf(hasFirebase && Firebase.auth.currentUser == null)
    }

    DisposableEffect(hasFirebase) {
        if (!hasFirebase) {
            onDispose { }
        } else {
            val listener = FirebaseAuth.AuthStateListener { auth ->
                firebaseUser = auth.currentUser
                if (auth.currentUser != null) {
                    isCheckingAutoAuth = false
                }
            }
            Firebase.auth.addAuthStateListener(listener)
            onDispose { Firebase.auth.removeAuthStateListener(listener) }
        }
    }

    LaunchedEffect(hasFirebase) {
        if (!hasFirebase) {
            isCheckingAutoAuth = false
            return@LaunchedEffect
        }
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                firebaseUser = Firebase.auth.currentUser
                isCheckingAutoAuth = false
            },
            onUnauthenticated = {
                isCheckingAutoAuth = false
            },
            scope = scope
        )
    }

    val activeUser = firebaseUser
    if (activeUser == null) {
        AuthScreen(
            isCheckingAutoAuth = isCheckingAutoAuth,
            hasFirebase = hasFirebase,
            onAuthSuccess = {
                firebaseUser = Firebase.auth.currentUser
                isCheckingAutoAuth = false
            }
        )
    } else {
        val activeUid = activeUser.uid
        key(activeUid) {
            HostAppShell(
                authenticatedUid = activeUid,
                googleAccountEmail = activeUser.email.orEmpty(),
                isInPipMode = isInPipMode,
                onSyncAutoPip = onSyncAutoPip,
                onLaunchMiniOverlay = onLaunchMiniOverlay,
                onSignOutGoogle = {
                    signOutGoogleAccount(credentialManager, scope) {
                        firebaseUser = null
                    }
                }
            )
        }
    }
}

@Composable
fun HostAppShell(
    authenticatedUid: String,
    googleAccountEmail: String,
    isInPipMode: Boolean,
    onSyncAutoPip: (Boolean) -> Unit,
    onLaunchMiniOverlay: () -> Boolean,
    onSignOutGoogle: () -> Unit
) {
    val context = LocalContext.current
    val vaultManager = remember(context) { CryptoVaultManager(context) }

    val viewModel: HostViewModel = viewModel(
        key = authenticatedUid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val vault = CryptoVaultManager(app)
                val dataStore = FirestoreHostDataStore(FirestoreHostRepository(app), authenticatedUid)
                HostViewModel(
                    appContext = app,
                    dataStore = dataStore,
                    vault = vault,
                    bootstrapper = TermuxAutoBootstrapper(app),
                    sandboxManager = TermuxSandboxManager(app),
                    policyStore = AdminPolicyStore(app),
                    currentUserId = authenticatedUid
                )
            }
        }
    )

    val configState by viewModel.configState.collectAsStateWithLifecycle()
    val filesState by viewModel.filesState.collectAsStateWithLifecycle()
    val adminPolicy by viewModel.adminPolicy.collectAsStateWithLifecycle()
    val sandboxInventory by viewModel.sandboxInventory.collectAsStateWithLifecycle()
    val activeRunnerPlan by viewModel.activeRunnerPlan.collectAsStateWithLifecycle()
    val adminChatMessages by viewModel.adminChatMessages.collectAsStateWithLifecycle()
    val adminAiBusy by viewModel.adminAiBusy.collectAsStateWithLifecycle()
    val adminAiError by viewModel.adminAiError.collectAsStateWithLifecycle()
    val consoleLines by viewModel.consoleLines.collectAsStateWithLifecycle()
    val packages by viewModel.packages.collectAsStateWithLifecycle()
    val bootstrapping by viewModel.bootstrapping.collectAsStateWithLifecycle()
    val boundPort by viewModel.boundPort.collectAsStateWithLifecycle()
    val serverActive by viewModel.serverActive.collectAsStateWithLifecycle()
    val probeResult by viewModel.probeResult.collectAsStateWithLifecycle()
    val actionBanner by viewModel.actionBanner.collectAsStateWithLifecycle()
    val hasCustomPin by viewModel.hasCustomPin.collectAsStateWithLifecycle()
    val keepAlive24x7 by viewModel.keepAlive24x7.collectAsStateWithLifecycle()
    val overlayEnabled by viewModel.overlayEnabled.collectAsStateWithLifecycle()
    val pipTriggerCount by viewModel.pipTriggerCount.collectAsStateWithLifecycle()
    val pendingRunnerPlan by viewModel.pendingRunnerPlan.collectAsStateWithLifecycle()
    val terminalWizardPrompt by viewModel.terminalWizardPrompt.collectAsStateWithLifecycle()
    val accessKeysState by viewModel.accessKeysState.collectAsStateWithLifecycle()
    val accessSession by viewModel.accessSession.collectAsStateWithLifecycle()
    val remainingSeconds by viewModel.remainingSeconds.collectAsStateWithLifecycle()
    val showAdminPanel by viewModel.showAdminPanel.collectAsStateWithLifecycle()
    val showAccessKeyDialog by viewModel.showAccessKeyDialog.collectAsStateWithLifecycle()
    val accessKeyFeedback by viewModel.accessKeyFeedback.collectAsStateWithLifecycle()
    val showTelegramPrompt by viewModel.showTelegramPrompt.collectAsStateWithLifecycle()

    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showHostedFilesDialog by rememberSaveable { mutableStateOf(false) }

    val triggerMiniOverlay: () -> Unit = {
        if (!onLaunchMiniOverlay()) {
            viewModel.notifyOverlayFallback(
                "24/7 background host active cleanly without overlay permission."
            )
        }
    }

    LaunchedEffect(pipTriggerCount) {
        if (pipTriggerCount > 0) {
            triggerMiniOverlay()
        }
    }

    // Optional notification permission on API 33+; if denied, 24/7 ForegroundService still runs cleanly
    var notificationAsked by rememberSaveable { mutableStateOf(false) }
    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(actionBanner) {
        actionBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    val config = when (val st = configState) {
        is UiState.Success -> st.data
        is UiState.Error -> HostConfig(userId = authenticatedUid, operatorName = "SR")
        UiState.Loading -> null
    }

    val hostedFiles = (filesState as? UiState.Success)?.data ?: emptyList()
    val activeFile = config?.let { cfg ->
        hostedFiles.firstOrNull { it.id == cfg.activeFileId }
            ?: hostedFiles.firstOrNull { it.active }
            ?: hostedFiles.firstOrNull()
    }

    LaunchedEffect(serverActive, keepAlive24x7, boundPort, activeFile?.fileName, config?.maintenanceMode, config?.vaultLocked) {
        val unlocked = config?.vaultLocked != true
        if (serverActive && keepAlive24x7 && unlocked) {
            if (!notificationAsked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationAsked = true
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            HostForegroundService.start24x7(
                context = context,
                port = boundPort.takeIf { it > 0 } ?: 8090,
                fileName = activeFile?.fileName ?: "Encrypted Sandbox",
                maintenance = config?.maintenanceMode == true
            )
        } else {
            HostForegroundService.stop24x7(context)
        }
    }

    LaunchedEffect(overlayEnabled, serverActive, config?.vaultLocked) {
        onSyncAutoPip(overlayEnabled && serverActive && config?.vaultLocked != true)
    }

    if (config == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    if (config.vaultLocked) {
        VaultLockOverlay(
            operatorName = "SR",
            maintenanceMode = config.maintenanceMode,
            hasCustomPin = hasCustomPin,
            onUnlock = { pin, resumeHost ->
                viewModel.unlockVault(pin, autoResumeHost = resumeHost)
            }
        )
        return
    }

    if (isInPipMode) {
        PipMiniConsoleScreen(
            config = config,
            activeFile = activeFile,
            serverActive = serverActive,
            boundPort = boundPort,
            recentLines = consoleLines,
            remainingSeconds = remainingSeconds
        )
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            TerminalScreen(
                config = config,
                adminPolicy = adminPolicy,
                activeFile = activeFile,
                sandboxInventory = sandboxInventory,
                consoleLines = consoleLines,
                packages = packages,
                bootstrapping = bootstrapping,
                serverActive = serverActive,
                boundPort = boundPort,
                keepAlive24x7 = keepAlive24x7,
                overlayEnabled = overlayEnabled,
                isCloudSynced = viewModel.isCloudSynced,
                accessSession = accessSession,
                remainingSeconds = remainingSeconds,
                pendingRunnerPlan = pendingRunnerPlan,
                terminalWizardPrompt = terminalWizardPrompt,
                onSubmitWizardAnswer = viewModel::submitTerminalWizardAnswer,
                onSelectRunnerOption = viewModel::selectRunnerMenuOption,
                onRunActiveFile = viewModel::runActiveFile,
                onExecuteCommand = viewModel::executeTerminalCommand,
                onStartHost = viewModel::startHost,
                onStopHost = viewModel::stopHost,
                onRestartHost = viewModel::restartHost,
                onLockVault = { viewModel.lockVault(fromAdmin = false) },
                onOpenSettings = {
                    if (!config.maintenanceMode) {
                        showSettingsDialog = true
                    }
                },
                onOpenAccessKey = viewModel::openAccessKeyDialog,
                onOpenMiniOverlay = triggerMiniOverlay,
                onOpenHostedFiles = {
                    if (!config.maintenanceMode) {
                        showHostedFilesDialog = true
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
            )
        }
    }

    if (showSettingsDialog && !config.maintenanceMode) {
        NodeSettingsDialog(
            config = config,
            packages = packages,
            hasCustomPin = hasCustomPin,
            keepAlive24x7 = keepAlive24x7,
            overlayEnabled = overlayEnabled,
            isCloudSynced = viewModel.isCloudSynced,
            googleAccountEmail = googleAccountEmail,
            privateVaultPath = vaultManager.getPrivateVaultPathDisplay(),
            sealedCount = vaultManager.listSealedFileCount(),
            accessSession = accessSession,
            remainingSeconds = remainingSeconds,
            deviceId = viewModel.deviceId,
            onOpenAccessKey = viewModel::openAccessKeyDialog,
            onLogoutAccessKey = viewModel::logoutAccessKey,
            onSignOutGoogle = onSignOutGoogle,
            onToggle24x7 = viewModel::toggleKeepAlive24x7,
            onToggleOverlay = viewModel::toggleOverlayEnabled,
            onEnterMiniOverlay = triggerMiniOverlay,
            onSaveSettings = viewModel::updateOperatorAndNodeSettings,
            onSetPin = viewModel::setVaultPin,
            onResetPin = viewModel::resetVaultPinToDefault,
            onReinstallPackages = { viewModel.runAutoBootstrap(forceReinstall = true) },
            onDismiss = { showSettingsDialog = false }
        )
    }

    if (showHostedFilesDialog && !config.maintenanceMode) {
        HostedFilesDialog(
            inventory = sandboxInventory,
            serverActive = serverActive,
            boundPort = boundPort,
            probeResult = probeResult,
            onReadFileFull = viewModel::readSandboxFileFull,
            onProbePath = viewModel::probeHostPath,
            onRunCurlCommand = viewModel::executeTerminalCommand,
            onDismiss = { showHostedFilesDialog = false }
        )
    }

    if (showAccessKeyDialog) {
        AccessKeyDialog(
            activeSession = accessSession,
            remainingSeconds = remainingSeconds,
            deviceId = viewModel.deviceId,
            feedback = accessKeyFeedback,
            onSubmitKey = viewModel::submitAccessKey,
            onLogout = viewModel::logoutAccessKey,
            onDismiss = viewModel::dismissAccessKeyDialog
        )
    }

    if (showTelegramPrompt && config.maintenanceMode) {
        TelegramPromptDialog(
            maintenanceMessage = config.maintenanceMessage,
            telegramChannelUrl = config.telegramChannelUrl.ifBlank { adminPolicy.telegramChannelUrl },
            onDismiss = viewModel::dismissTelegramPrompt
        )
    }

    if (showAdminPanel) {
        val accessKeys = (accessKeysState as? UiState.Success)?.data ?: emptyList()
        AdminPanelDialog(
            config = config,
            adminPolicy = adminPolicy,
            sandboxInventory = sandboxInventory,
            activeRunnerPlan = activeRunnerPlan,
            adminChatMessages = adminChatMessages,
            adminAiBusy = adminAiBusy,
            adminAiError = adminAiError,
            hostedFiles = hostedFiles,
            accessKeys = accessKeys,
            isCloudSynced = viewModel.isCloudSynced,
            onUploadFileBytes = viewModel::uploadHostedFile,
            onActivateFile = viewModel::activateExistingFile,
            onDeleteFile = viewModel::deleteHostedFile,
            onUpdatePolicy = viewModel::updateAdminPolicy,
            onLockPreviewStep = viewModel::lockPreviewStep,
            onReadSandboxFile = viewModel::readSandboxFilePreview,
            onUpsertSandboxFile = viewModel::upsertSandboxFile,
            onAdminTestRun = viewModel::adminTestRunPreview,
            onSendAiChat = viewModel::sendAdminAiChat,
            onAiAutoConfigure = viewModel::applyAiAutoConfig,
            onCreateAccessKey = viewModel::createAccessKey,
            onAutoGenerateAccessKeys = viewModel::autoGenerateAccessKeys,
            onRevokeAccessKey = viewModel::revokeAccessKey,
            onResetAccessKeyDevices = viewModel::resetAccessKeyDevices,
            onDeleteAccessKey = viewModel::deleteAccessKey,
            onToggleMaintenance = viewModel::adminToggleMaintenanceMode,
            onSaveTelegramConfig = viewModel::updateTelegramMaintenanceConfig,
            onSaveNodeSettings = viewModel::updateOperatorAndNodeSettings,
            onClearConsole = viewModel::clearConsoleLogs,
            onProbeHost = viewModel::probeLiveHost,
            onLockVault = { viewModel.lockVault(fromAdmin = true) },
            onReinstallPackages = { viewModel.runAutoBootstrap(forceReinstall = true) },
            onDismiss = viewModel::dismissAdminPanel
        )
    }
}
