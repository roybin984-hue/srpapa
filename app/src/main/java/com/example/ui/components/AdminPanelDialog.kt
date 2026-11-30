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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.CouponCode
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanOnContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.TerminalBg

/**
 * Hidden Admin Panel unlocked exclusively via secret Terminal command `1298`.
 * Allows admin to upload/create/activate/delete hosted files, generate SR-GAMER-... or custom
 * coupons with credit rewards & max user limits, adjust credits, and control maintenance/lock.
 */
@Composable
fun AdminPanelDialog(
    config: HostConfig,
    hostedFiles: List<HostedFile>,
    coupons: List<CouponCode>,
    isCloudSynced: Boolean,
    onUploadFileBytes: (fileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onActivateFile: (HostedFile) -> Unit,
    onDeleteFile: (HostedFile) -> Unit,
    onGenerateCoupon: (customCodeOrBlank: String, creditsReward: Long, maxUses: Long) -> Unit,
    onDeleteCoupon: (String) -> Unit,
    onAdjustCredits: (Long) -> Unit,
    onToggleMaintenance: (Boolean) -> Unit,
    onLockVault: () -> Unit,
    onReinstallPackages: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var activeSection by remember { mutableIntStateOf(0) } // 0 = Files, 1 = Coupons & Credits, 2 = System
    var showCreateScriptDialog by remember { mutableStateOf(false) }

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

                // Section selector tabs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Files (${hostedFiles.size})", "Coupons (${coupons.size})", "System").forEachIndexed { idx, label ->
                        val selected = activeSection == idx
                        OutlinedButton(
                            onClick = { activeSection = idx },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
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
                                    text = "Supports large payloads (5 MB+ up to 10 MB encrypted vault).",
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
                                        Text("Maintenance Mode (HTTP 503)", style = MaterialTheme.typography.labelLarge)
                                        Text(
                                            text = "Temporarily pauses client payload delivery",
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
            # [1] India (IN-MUM)
            # [2] Singapore (SG-01)
            # [3] Global Auto (24/7)
            name = input("Enter your name: ")
            print(f"Python 3.12 hosted cleanly for {name}")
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
                                [1] India (IN-MUM)
                                [2] Singapore (SG-01)
                                [3] Global Auto (24/7)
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
                                [1] India (IN-MUM)
                                [2] Global Auto
                                Enter your name:
                                echo "Running for ${'$'}NAME"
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
