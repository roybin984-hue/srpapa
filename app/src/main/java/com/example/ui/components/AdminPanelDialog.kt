package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AdminChatMessage
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.CouponCode
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.SandboxInventory
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanOnContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.TerminalBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Hidden Admin Panel unlocked exclusively via secret Terminal command `1298`.
 * Allows admin to upload/create/activate/delete hosted files, inspect extracted ZIP/script previews,
 * lock/unlock specific user options, chat with Gemini AI + Auto-Configure, generate SR-GAMER-... coupons,
 * and toggle strict Maintenance Mode.
 */
@Composable
fun AdminPanelDialog(
    config: HostConfig,
    adminPolicy: AdminPayloadPolicy,
    sandboxInventory: SandboxInventory?,
    adminChatMessages: List<AdminChatMessage>,
    adminAiBusy: Boolean,
    adminAiError: String?,
    hostedFiles: List<HostedFile>,
    coupons: List<CouponCode>,
    isCloudSynced: Boolean,
    onUploadFileBytes: (fileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onActivateFile: (HostedFile) -> Unit,
    onDeleteFile: (HostedFile) -> Unit,
    onUpdatePolicy: ((AdminPayloadPolicy) -> AdminPayloadPolicy) -> Unit,
    onReadSandboxFile: (String) -> String,
    onSendAiChat: (String) -> Unit,
    onAiAutoConfigure: (String) -> Unit,
    onGenerateCoupon: (customCodeOrBlank: String, creditsReward: Long, maxUses: Long) -> Unit,
    onDeleteCoupon: (String) -> Unit,
    onAdjustCredits: (Long) -> Unit,
    onToggleMaintenance: (Boolean) -> Unit,
    onLockVault: () -> Unit,
    onReinstallPackages: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeSection by remember { mutableIntStateOf(0) } // 0 = Files, 1 = Preview & Locks, 2 = AI, 3 = Coupons, 4 = System
    var showCreateScriptDialog by remember { mutableStateOf(false) }

    var selectedPreviewFile by remember(sandboxInventory?.fileId) {
        mutableStateOf(sandboxInventory?.entryPoint ?: sandboxInventory?.files?.firstOrNull { !it.isDirectory }?.relativePath)
    }
    var aiPromptInput by remember { mutableStateOf("") }

    var customCouponInput by remember { mutableStateOf("") }
    var couponCreditsInput by remember { mutableStateOf("5") }
    var couponMaxUsersInput by remember { mutableStateOf("10") }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            readPickedAdminFile(context, uri)?.let { (name, mime, bytes) ->
                onUploadFileBytes(name, mime, bytes)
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
                                text = if (isCloudSynced) "Firebase Online Mode • ${config.credits} CR" else "Private Sandbox • ${config.credits} CR",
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
                        "Coupons (${coupons.size})",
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
                            // Hosted Files Management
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

                                Text(
                                    text = "Supports .zip, .py, .sh (5 MB+ up to 10 MB encrypted vault).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyanSecondary
                                )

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

                        1 -> {
                            // Preview Extracted ZIP / Script & User Option Locks
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = TerminalBg,
                                border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.6f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = sandboxInventory?.sourceFileName ?: "No Active Payload",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = CyanSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        StatusPill(
                                            label = if (sandboxInventory?.isZip == true) "${sandboxInventory.extractedCount} files" else "Script",
                                            containerColor = EmeraldContainer,
                                            contentColor = EmeraldOnContainer
                                        )
                                    }

                                    if (sandboxInventory == null) {
                                        Text(
                                            text = "Activate or upload a .zip/.py/.sh file to inspect its extracted Termux workspace and code preview.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    } else {
                                        Text(
                                            text = "Sandbox: ${sandboxInventory.workspacePath} | Entry: ${sandboxInventory.entryPoint ?: "auto"}",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.sp,
                                            color = EmeraldPrimary
                                        )
                                        if (sandboxInventory.files.isNotEmpty()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                sandboxInventory.files.filter { !it.isDirectory }.take(12).forEach { entry ->
                                                    val isSel = selectedPreviewFile == entry.relativePath
                                                    AssistChip(
                                                        onClick = { selectedPreviewFile = entry.relativePath },
                                                        label = {
                                                            Text(
                                                                text = entry.relativePath.substringAfterLast('/'),
                                                                maxLines = 1,
                                                                color = if (isSel) AmberMaint else TextPrimary
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                        val codeBody = remember(selectedPreviewFile, sandboxInventory.fileId) {
                                            val sel = selectedPreviewFile
                                            if (sel != null) onReadSandboxFile(sel) else sandboxInventory.previewSnippet
                                        }
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = MaterialTheme.shapes.small,
                                            color = SlateSurface,
                                            border = BorderStroke(1.dp, SlateBorder)
                                        ) {
                                            Text(
                                                text = codeBody.ifBlank { "(binary or empty file)" }.take(900),
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 11.sp,
                                                color = TextPrimary,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Text("User Option Locks & Automation", style = MaterialTheme.typography.titleMedium)

                            PolicyToggleRow(
                                title = "Allow User START",
                                subtitle = "Enable/Lock the START action pill",
                                checked = adminPolicy.allowUserStart,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(allowUserStart = v) } }
                            )
                            PolicyToggleRow(
                                title = "Allow User STOP",
                                subtitle = "Lock to prevent user from stopping 24/7 host",
                                checked = adminPolicy.allowUserStop,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(allowUserStop = v) } }
                            )
                            PolicyToggleRow(
                                title = "Allow User RESTART",
                                subtitle = "Enable/Lock RESTART action pill",
                                checked = adminPolicy.allowUserRestart,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(allowUserRestart = v) } }
                            )
                            PolicyToggleRow(
                                title = "Allow Termux Shell Commands",
                                subtitle = "Enable/Lock ls, cd, cat, python3, bash commands",
                                checked = adminPolicy.allowUserShell,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(allowUserShell = v) } }
                            )
                            PolicyToggleRow(
                                title = "Allow Floating HUD Overlay",
                                subtitle = "Enable/Lock zero-permission mini overlay",
                                checked = adminPolicy.allowUserOverlay,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(allowUserOverlay = v) } }
                            )
                            PolicyToggleRow(
                                title = "Allow Coupon Redeem",
                                subtitle = "Enable/Lock credit coupon redemption",
                                checked = adminPolicy.allowUserRedeem,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(allowUserRedeem = v) } }
                            )
                            PolicyToggleRow(
                                title = "Auto-Extract ZIP Sandbox",
                                subtitle = "Automatically extract .zip safely in ~/sr-sandbox",
                                checked = adminPolicy.autoExtractZip,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(autoExtractZip = v) } }
                            )
                            PolicyToggleRow(
                                title = "Auto-Install Python Modules",
                                subtitle = "Auto-install requirements & pip imports on start",
                                checked = adminPolicy.autoInstallPackages,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(autoInstallPackages = v) } }
                            )
                            PolicyToggleRow(
                                title = "Auto-Start 24/7 Cycle",
                                subtitle = "Run detected script & auto-identity SR on START",
                                checked = adminPolicy.autoStartCycle,
                                onCheckedChange = { v -> onUpdatePolicy { it.copy(autoStartCycle = v) } }
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = EmeraldContainer.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.65f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Delete Protection: PERMANENT LOCK", style = MaterialTheme.typography.labelLarge, color = EmeraldPrimary)
                                        Text(
                                            text = "Encrypted payloads & extracted files cannot be wiped by user rm commands.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    Icon(Icons.Filled.Lock, contentDescription = "Delete Protected", tint = EmeraldPrimary)
                                }
                            }
                        }

                        2 -> {
                            // Gemini AI Chat + Auto-Configure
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
                                                text = if (msg.isUser) "ADMIN (1298)" else "GEMINI AI",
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

                        3 -> {
                            // Credits Quick Controls
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = TerminalBg,
                                border = BorderStroke(1.dp, SlateBorder)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Session Credits (1 CR = 1 Run)", style = MaterialTheme.typography.labelLarge)
                                        StatusPill("${config.credits} CR", EmeraldContainer, EmeraldOnContainer)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf(1L, 5L, 10L).forEach { add ->
                                            OutlinedButton(
                                                onClick = { onAdjustCredits((config.credits + add).coerceAtMost(100000L)) },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                            ) {
                                                Text("+$add", color = EmeraldPrimary)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { onAdjustCredits(0L) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Text("Zero", color = CrimsonLock)
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = SlateBorder)

                            // Coupon Generator (SR-GAMER-... or Custom)
                            Text("Generate Redeem Coupon", style = MaterialTheme.typography.titleMedium)

                            OutlinedTextField(
                                value = customCouponInput,
                                onValueChange = { customCouponInput = it.uppercase().take(40) },
                                label = { Text("Custom Code (leave blank for random SR-GAMER-...)") },
                                placeholder = { Text("Auto: SR-GAMER-XXXXXX") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_custom_coupon_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = couponCreditsInput,
                                    onValueChange = { couponCreditsInput = it.filter { ch -> ch.isDigit() }.take(5) },
                                    label = { Text("Credits / User") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = couponMaxUsersInput,
                                    onValueChange = { couponMaxUsersInput = it.filter { ch -> ch.isDigit() }.take(4) },
                                    label = { Text("Max Users") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Button(
                                onClick = {
                                    val reward = couponCreditsInput.toLongOrNull()?.coerceIn(1L, 100000L) ?: 1L
                                    val maxUsers = couponMaxUsersInput.toLongOrNull()?.coerceIn(1L, 10000L) ?: 1L
                                    onGenerateCoupon(customCouponInput.trim(), reward, maxUsers)
                                    customCouponInput = ""
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("admin_generate_coupon_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AmberMaint,
                                    contentColor = TerminalBg
                                )
                            ) {
                                Icon(Icons.Filled.ConfirmationNumber, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Generate Coupon Code")
                            }

                            if (coupons.isNotEmpty()) {
                                Text("Active Coupons (${coupons.size})", style = MaterialTheme.typography.labelLarge)
                                coupons.forEach { coupon ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.medium,
                                        color = TerminalBg,
                                        border = BorderStroke(1.dp, SlateBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = coupon.code,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = CyanSecondary
                                                )
                                                Text(
                                                    text = "+${coupon.creditsReward} CR  •  ${coupon.usedCount}/${coupon.maxUses} users used",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                    cb?.setPrimaryClip(ClipData.newPlainText("Coupon", coupon.code))
                                                },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Code", tint = EmeraldPrimary)
                                            }
                                            IconButton(
                                                onClick = { onDeleteCoupon(coupon.code) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(Icons.Filled.Delete, contentDescription = "Delete Coupon", tint = CrimsonLock)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            // Admin System Controls
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = TerminalBg,
                                border = BorderStroke(1.dp, SlateBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Maintenance Mode Lock (Admin 1298 Only)", style = MaterialTheme.typography.labelLarge)
                                        Text(
                                            text = "Disables ALL user buttons & commands; only Admin (1298) works.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = config.maintenanceMode,
                                        onCheckedChange = onToggleMaintenance,
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = TerminalBg,
                                            checkedTrackColor = AmberMaint
                                        )
                                    )
                                }
                            }

                            Button(
                                onClick = {
                                    onDismiss()
                                    onLockVault()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CrimsonLock)
                            ) {
                                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Lock Vault & Wipe Memory")
                            }

                            OutlinedButton(
                                onClick = onReinstallPackages,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                border = BorderStroke(1.dp, CyanSecondary)
                            ) {
                                Text("Re-Install All Python (3.8–3.13) & Packages", color = CyanSecondary)
                            }
                        }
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

@Composable
private fun PolicyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        shape = MaterialTheme.shapes.medium,
        color = TerminalBg,
        border = BorderStroke(1.dp, if (checked) EmeraldPrimary.copy(alpha = 0.55f) else SlateBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = TerminalBg,
                    checkedTrackColor = EmeraldPrimary
                )
            )
        }
    }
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
