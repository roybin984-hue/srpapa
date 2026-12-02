package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class HostConfig(
    @DocumentId val id: String = "",
    val userId: String = "",
    val operatorName: String = "SR",
    val nodeName: String = "SR-NODE-01",
    val onlineConnected: Boolean = true,
    val hostRunning: Boolean = false,
    val vaultLocked: Boolean = false,
    val maintenanceMode: Boolean = false,
    val maintenanceMessage: String = "System under scheduled maintenance by SR",
    val telegramChannelUrl: String = "",
    val telegramPromptEnabled: Boolean = false,
    val activeFileId: String = "",
    val hostPort: Long = 8090L,
    val autoInstalled: Boolean = false,
    val credits: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class HostedFile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val fileName: String = "",
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val sha256Hash: String = "",
    val encryptedPayload: String = "",
    val encryptionIv: String = "",
    val active: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TerminalLogEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val level: String = "INFO",
    val source: String = "TERM",
    val message: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AccessKey(
    @DocumentId val id: String = "",
    val code: String = "",
    val createdBy: String = "",
    val label: String = "",
    val durationMinutes: Long = 10L,
    val maxDevices: Long = 1L,
    val boundDevices: List<String> = emptyList(),
    val activatedAtMillis: Long = 0L,
    val expiresAtMillis: Long = 0L,
    val revoked: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class AccessKeySession(
    val code: String = "",
    val label: String = "",
    val deviceId: String = "",
    val durationMinutes: Long = 0L,
    val maxDevices: Long = 1L,
    val boundDevicesCount: Int = 0,
    val activatedAtMillis: Long = 0L,
    val expiresAtMillis: Long = 0L
)

enum class LogLevel {
    INFO, SUCCESS, WARN, ERROR, SEC;

    companion object {
        fun fromRaw(raw: String): LogLevel =
            entries.firstOrNull { it.name == raw } ?: INFO
    }
}

enum class LogSource {
    PKG, HOST, CLOUD, VAULT, MAINT, TERM;

    companion object {
        fun fromRaw(raw: String): LogSource =
            entries.firstOrNull { it.name == raw } ?: TERM
    }
}

data class ConsoleLine(
    val id: String,
    val timestampText: String,
    val level: LogLevel,
    val source: LogSource,
    val message: String,
    val isCommandPrompt: Boolean = false,
    val isRawTerminal: Boolean = false
)

data class TerminalWizardChoice(
    val value: String,
    val label: String
)

enum class WizardStepId {
    LAUNCH_MODE,
    SERVER_REGION,
    GUILD_ID,
    GENERIC_STEP
}

data class TerminalWizardPrompt(
    val stepId: WizardStepId,
    val boxTitle: String,
    val askPrompt: String,
    val defaultValue: String = "",
    val choices: List<TerminalWizardChoice> = emptyList()
)

data class BootstrapPackage(
    val name: String,
    val version: String,
    val description: String,
    val installed: Boolean,
    val integrityHex: String
)

data class ProbeResult(
    val httpStatus: Int,
    val statusLine: String,
    val bodyPreview: String,
    val latencyMs: Long,
    val verifiedSha256: String
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
data class LockedPromptRule(
    val id: String = "",
    val promptPattern: String = "",
    val lockedValue: String = "",
    val isLocked: Boolean = true
)

@Keep
data class AdminPayloadPolicy(
    val allowUserStart: Boolean = true,
    val allowUserStop: Boolean = true,
    val allowUserRestart: Boolean = true,
    val allowUserShell: Boolean = true,
    val allowUserOverlay: Boolean = true,
    val autoExtractZip: Boolean = true,
    val autoInstallPackages: Boolean = true,
    val autoStartCycle: Boolean = true,
    val lockDeleteProtection: Boolean = true,
    val customStartupNote: String = "",
    val lockIdentityPrompt: Boolean = true,
    val lockedIdentityValue: String = "SR",
    val lockedMenuOption: String = "",
    val promptRules: List<LockedPromptRule> = emptyList(),
    val adminAddedFiles: Map<String, String> = emptyMap(),
    val telegramChannelUrl: String = "",
    val telegramPromptEnabled: Boolean = false
)

data class SandboxFileEntry(
    val relativePath: String,
    val sizeBytes: Long,
    val isDirectory: Boolean
)

data class SandboxInventory(
    val fileId: String,
    val sourceFileName: String,
    val isZip: Boolean,
    val workspacePath: String,
    val projectFolder: String = "",
    val entryPoint: String?,
    val extractedCount: Int,
    val files: List<SandboxFileEntry>,
    val previewSnippet: String
)

data class AdminChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val isError: Boolean = false
)
