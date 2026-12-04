package com.example.ui.components

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccessKey
import com.example.data.model.AdminChatMessage
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.SandboxInventory
import com.example.server.BundledPayloadPackager
import com.example.server.ParsedRunnerPlan
import com.example.server.PreviewInteractiveStep
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.TerminalBg
import com.example.ui.theme.TextPrimary

/**
 * Admin Control Center allowing Admin to upload/create/activate/delete hosted files,
 * inspect extracted ZIP/script previews, lock user-panel prompt steps and options,
 * chat with Gemini AI + Auto-Configure, issue timed device-limited Access Keys,
 * and control Maintenance Mode & Telegram channel prompts.
 */
@Composable
fun AdminPanelDialog(
    config: HostConfig,
    adminPolicy: AdminPayloadPolicy,
    sandboxInventory: SandboxInventory?,
    activeRunnerPlan: ParsedRunnerPlan?,
    adminChatMessages: List<AdminChatMessage>,
    adminAiBusy: Boolean,
    adminAiError: String?,
    hostedFiles: List<HostedFile>,
    accessKeys: List<AccessKey>,
    isCloudSynced: Boolean,
    onUploadFileBytes: (fileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onActivateFile: (HostedFile) -> Unit,
    onDeleteFile: (HostedFile) -> Unit,
    onUpdatePolicy: ((AdminPayloadPolicy) -> AdminPayloadPolicy) -> Unit,
    onLockPreviewStep: (PreviewInteractiveStep, String, Boolean) -> Unit,
    onReadSandboxFile: (String) -> String,
    onUpsertSandboxFile: (relPath: String, content: String) -> Unit,
    onAdminTestRun: () -> Unit,
    onSendAiChat: (String) -> Unit,
    onAiAutoConfigure: (String) -> Unit,
    onCreateAccessKey: (customCodeOrBlank: String, label: String, durationMinutes: Long, maxDevices: Long) -> Unit,
    onAutoGenerateAccessKeys: (count: Int, label: String, durationMinutes: Long, maxDevices: Long) -> Unit,
    onRevokeAccessKey: (code: String, revoked: Boolean) -> Unit,
    onResetAccessKeyDevices: (code: String) -> Unit,
    onDeleteAccessKey: (code: String) -> Unit,
    onToggleMaintenance: (Boolean) -> Unit,
    onSaveTelegramConfig: (telegramUrl: String, telegramEnabled: Boolean) -> Unit,
    onSaveNodeSettings: (nodeName: String, maintMessage: String, portText: String) -> Unit,
    onClearConsole: () -> Unit,
    onProbeHost: () -> Unit,
    onLockVault: () -> Unit,
    onReinstallPackages: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeSection by remember { mutableIntStateOf(0) } // 0 = Files, 1 = Preview & Locks, 2 = AI, 3 = Keys, 4 = System
    var showCreateScriptDialog by remember { mutableStateOf(false) }

    var selectedPreviewFile by remember(sandboxInventory?.fileId) {
        mutableStateOf(sandboxInventory?.entryPoint ?: sandboxInventory?.files?.firstOrNull { !it.isDirectory }?.relativePath)
    }
    var aiPromptInput by remember { mutableStateOf("") }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (uris.size == 1) {
            readPickedAdminFile(context, uris.first())?.let { (name, mime, bytes) ->
                onUploadFileBytes(BundledPayloadPackager.sanitizePickedFileName(name), mime, bytes)
            }
        } else {
            val entries = uris.mapNotNull { uri ->
                readPickedAdminFile(context, uri)?.let { (name, _, bytes) -> name to bytes }
            }
            if (entries.isNotEmpty()) {
                val zipBytes = BundledPayloadPackager.packageFilesIntoZip(entries)
                onUploadFileBytes(BundledPayloadPackager.BUNDLE_ZIP_NAME, "application/zip", zipBytes)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 720.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = SlateSurface,
            border = BorderStroke(1.5.dp, AmberMaint.copy(alpha = 0.8f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.AdminPanelSettings, contentDescription = null, tint = AmberMaint)
                        Column {
                            Text("Admin Control Center", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (isCloudSynced) "Firebase Online Mode • Admin" else "Private Sandbox • Admin",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanSecondary
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_admin_panel_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Admin Panel")
                    }
                }

                // Section selector tabs (Scrollable so all 5 sections stay roomy with 48dp height)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Files (${hostedFiles.size})",
                        "Preview & Locks",
                        "AI Chat",
                        "Keys (${accessKeys.size})",
                        "System"
                    ).forEachIndexed { idx, label ->
                        val selected = activeSection == idx
                        OutlinedButton(
                            onClick = { activeSection = idx },
                            modifier = Modifier.height(48.dp),
                            border = BorderStroke(1.dp, if (selected) AmberMaint else SlateBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) AmberContainer else TerminalBg,
                                contentColor = if (selected) AmberOnContainer else MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (activeSection) {
                        0 -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("admin_upload_file_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                ) {
                                    Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Upload File", maxLines = 1)
                                }

                                OutlinedButton(
                                    onClick = { showCreateScriptDialog = true },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("admin_create_script_button"),
                                    border = BorderStroke(1.dp, CyanSecondary)
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("New Script", color = CyanSecondary, maxLines = 1)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Pick .zip or multiple .py/.json/.txt files (encrypted in Cloud Vault, zero files stored in APK).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyanSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (sandboxInventory != null) {
                                    TextButton(
                                        onClick = { activeSection = 1 },
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = AmberMaint, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Preview", color = AmberMaint)
                                    }
                                }
                            }

                            if (hostedFiles.isEmpty()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = TerminalBg,
                                    border = BorderStroke(1.dp, SlateBorder)
                                ) {
                                    Text(
                                        text = "No files in private vault. Upload or create a Python/Shell script above.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            } else {
                                hostedFiles.forEach { file ->
                                    val isCurrent = if (config.activeFileId.isNotBlank()) {
                                        file.id == config.activeFileId
                                    } else {
                                        file.active
                                    }
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.medium,
                                        color = TerminalBg,
                                        border = BorderStroke(1.dp, if (isCurrent) EmeraldPrimary else SlateBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = file.fileName,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (isCurrent) EmeraldPrimary else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${file.sizeBytes} B • ${file.sha256Hash.take(12)}...",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (!isCurrent) {
                                                IconButton(
                                                    onClick = { onActivateFile(file) },
                                                    modifier = Modifier.size(48.dp)
                                                ) {
                                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Set Active", tint = CyanSecondary)
                                                }
                                            } else {
                                                Icon(Icons.Filled.CheckCircle, contentDescription = "Active", tint = EmeraldPrimary)
                                            }
                                            IconButton(
                                                onClick = { onDeleteFile(file) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(Icons.Filled.Delete, contentDescription = "Delete File", tint = CrimsonLock)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> AdminPreviewAndLocksSection(
                            adminPolicy = adminPolicy,
                            sandboxInventory = sandboxInventory,
                            activeRunnerPlan = activeRunnerPlan,
                            selectedPreviewFile = selectedPreviewFile,
                            onSelectPreviewFile = { selectedPreviewFile = it },
                            onReadSandboxFile = onReadSandboxFile,
                            onUpsertSandboxFile = onUpsertSandboxFile,
                            onAdminTestRun = onAdminTestRun,
                            onLockPreviewStep = onLockPreviewStep,
                            onUpdatePolicy = onUpdatePolicy
                        )

                        2 -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = CyanSecondary)
                                Text(
                                    text = "Gemini Admin AI (Preview & Auto-Lock)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = CyanSecondary
                                )
                            }

                            if (!adminAiError.isNullOrBlank()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.small,
                                    color = CrimsonContainer,
                                    border = BorderStroke(1.dp, CrimsonLock)
                                ) {
                                    Text(
                                        text = adminAiError,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CrimsonLock,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                adminChatMessages.takeLast(8).forEach { msg ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.medium,
                                        color = when {
                                            msg.isError -> CrimsonContainer.copy(alpha = 0.6f)
                                            msg.isUser -> CyanContainer.copy(alpha = 0.45f)
                                            else -> TerminalBg
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            when {
                                                msg.isError -> CrimsonLock
                                                msg.isUser -> CyanSecondary
                                                else -> SlateBorder
                                            }
                                        )
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text(
                                                text = if (msg.isUser) "ADMIN" else "GEMINI AI",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (msg.isUser) CyanSecondary else AmberMaint
                                            )
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = msg.text,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextPrimary
                                            )
                                        }
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = aiPromptInput,
                                onValueChange = { aiPromptInput = it },
                                label = { Text("Chat with AI or describe auto-locks...") },
                                placeholder = { Text("e.g. Lock STOP button, auto extract zip & keep safe") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_ai_prompt_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (aiPromptInput.isNotBlank()) {
                                            val q = aiPromptInput
                                            aiPromptInput = ""
                                            onSendAiChat(q)
                                        }
                                    },
                                    enabled = !adminAiBusy && aiPromptInput.isNotBlank(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("admin_ai_chat_send_button"),
                                    border = BorderStroke(1.dp, CyanSecondary)
                                ) {
                                    if (adminAiBusy) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Ask AI", color = CyanSecondary)
                                    }
                                }

                                Button(
                                    onClick = {
                                        val instr = aiPromptInput
                                        aiPromptInput = ""
                                        onAiAutoConfigure(instr)
                                    },
                                    enabled = !adminAiBusy,
                                    modifier = Modifier
                                        .weight(1.2f)
                                        .height(48.dp)
                                        .testTag("admin_ai_auto_apply_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = TerminalBg
                                    )
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("AI Auto-Apply", maxLines = 1)
                                }
                            }
                        }

                        3 -> AdminAccessKeysSection(
                            accessKeys = accessKeys,
                            onAutoGenerateKeys = onAutoGenerateAccessKeys,
                            onCreateCustomKey = onCreateAccessKey,
                            onRevokeKey = onRevokeAccessKey,
                            onResetDevices = onResetAccessKeyDevices,
                            onDeleteKey = onDeleteAccessKey
                        )

                        else -> AdminSystemSection(
                            config = config,
                            adminPolicy = adminPolicy,
                            onToggleMaintenance = onToggleMaintenance,
                            onSaveTelegramConfig = onSaveTelegramConfig,
                            onSaveNodeSettings = onSaveNodeSettings,
                            onUpdatePolicy = onUpdatePolicy,
                            onClearConsole = onClearConsole,
                            onProbeHost = onProbeHost,
                            onLockVault = onLockVault,
                            onReinstallPackages = onReinstallPackages,
                            onDismiss = onDismiss
                        )
                    }
                }
            }
        }
    }

    if (showCreateScriptDialog) {
        AdminCreateScriptDialog(
            onDismiss = { showCreateScriptDialog = false },
            onCreate = { name, mime, content ->
                showCreateScriptDialog = false
                onUploadFileBytes(name, mime, content.toByteArray(Charsets.UTF_8))
            }
        )
    }
}

@Composable
private fun AdminCreateScriptDialog(
    onDismiss: () -> Unit,
    onCreate: (fileName: String, mimeType: String, content: String) -> Unit
) {
    var fileName by remember { mutableStateOf("bot_runner.py") }
    var mimeType by remember { mutableStateOf("text/x-python") }
    var bodyText by remember {
        mutableStateOf(
            """
            #!/usr/bin/env python3.12
            import requests
            import colorama
            name = input("Enter your name: ")
            print(f"Python 3.12 24/7 cycle active for {name}")
            """.trimIndent()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Create Admin Payload") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = {
                            fileName = "bot_runner.py"
                            mimeType = "text/x-python"
                            bodyText = """
                                #!/usr/bin/env python3.12
                                import requests
                                name = input("Enter your name: ")
                                print("Active Python 3.12 for {NAME}")
                            """.trimIndent()
                        },
                        label = { Text("Python 3.12") }
                    )
                    AssistChip(
                        onClick = {
                            fileName = "server.sh"
                            mimeType = "text/x-shellscript"
                            bodyText = """
                                #!/data/data/com.termux/files/usr/bin/bash
                                Enter your name:
                                echo "Running 24/7 cycle for ${'$'}NAME"
                            """.trimIndent()
                        },
                        label = { Text("Shell") }
                    )
                }
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("File Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bodyText,
                    onValueChange = { bodyText = it },
                    label = { Text("Script Content") },
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (fileName.isNotBlank() && bodyText.isNotBlank()) {
                        onCreate(fileName.trim(), mimeType.trim(), bodyText)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
            ) {
                Text("Encrypt & Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun readPickedAdminFile(context: Context, uri: Uri): Triple<String, String, ByteArray>? {
    return try {
        val cr = context.contentResolver
        var displayName = "admin_payload.py"
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    displayName = cursor.getString(idx) ?: displayName
                }
            }
        }
        val mime = cr.getType(uri) ?: "application/octet-stream"
        val maxRead = 10 * 1024 * 1024 + 1
        val out = java.io.ByteArrayOutputStream()
        cr.openInputStream(uri)?.use { input ->
            val buf = ByteArray(16 * 1024)
            while (out.size() < maxRead) {
                val read = input.read(buf, 0, minOf(buf.size, maxRead - out.size()))
                if (read <= 0) break
                out.write(buf, 0, read)
            }
        } ?: return null
        Triple(displayName, mime, out.toByteArray())
    } catch (_: Exception) {
        null
    }
}
