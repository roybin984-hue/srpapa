package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.CouponCode
import com.example.data.model.HostConfig
import com.example.data.model.LockedPromptRule
import com.example.data.model.SandboxInventory
import com.example.server.ParsedRunnerPlan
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
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceHigh
import com.example.ui.theme.TerminalBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.UUID

@Composable
internal fun AdminPreviewAndLocksSection(
    adminPolicy: AdminPayloadPolicy,
    sandboxInventory: SandboxInventory?,
    activeRunnerPlan: ParsedRunnerPlan?,
    selectedPreviewFile: String?,
    onSelectPreviewFile: (String) -> Unit,
    onReadSandboxFile: (String) -> String,
    onUpsertSandboxFile: (relPath: String, content: String) -> Unit,
    onAdminTestRun: () -> Unit,
    onUpdatePolicy: ((AdminPayloadPolicy) -> AdminPayloadPolicy) -> Unit
) {
    var showUpsertDialog by remember { mutableStateOf(false) }
    var upsertInitialPath by remember { mutableStateOf("sr_config.env") }
    var upsertInitialContent by remember { mutableStateOf("") }

    var identityDraft by remember(adminPolicy.lockedIdentityValue) {
        mutableStateOf(adminPolicy.lockedIdentityValue.ifBlank { "SR" })
    }
    var rulePatternDraft by remember { mutableStateOf("") }
    var ruleValueDraft by remember { mutableStateOf("") }

    // Extracted ZIP / Script Preview Card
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
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderOpen,
                        contentDescription = null,
                        tint = CyanSecondary,
                        modifier = Modifier.size(18.dp)
                    )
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
                        sandboxInventory.files.filter { !it.isDirectory }.take(16).forEach { entry ->
                            val isSel = selectedPreviewFile == entry.relativePath
                            AssistChip(
                                onClick = { onSelectPreviewFile(entry.relativePath) },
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
                val codeBody = remember(selectedPreviewFile, sandboxInventory.fileId, sandboxInventory.extractedCount) {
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val currentRel = selectedPreviewFile ?: sandboxInventory.entryPoint ?: "sr_config.env"
                            upsertInitialPath = currentRel
                            upsertInitialContent = if (selectedPreviewFile != null) {
                                onReadSandboxFile(currentRel)
                            } else {
                                sandboxInventory.previewSnippet
                            }
                            showUpsertDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("admin_add_sandbox_file_button"),
                        border = BorderStroke(1.dp, CyanSecondary)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.EditNote,
                            contentDescription = null,
                            tint = CyanSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add / Edit File", color = CyanSecondary, maxLines = 1)
                    }

                    Button(
                        onClick = onAdminTestRun,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("admin_test_run_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = TerminalBg
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Test Run", maxLines = 1)
                    }
                }
            }
        }
    }

    // Prompt & Input Value Locks Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = TerminalBg,
        border = BorderStroke(1.dp, AmberMaint.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Prompt & Auto-Value Locks",
                    style = MaterialTheme.typography.titleSmall,
                    color = AmberMaint
                )
                StatusPill(
                    label = "${adminPolicy.promptRules.count { it.isLocked }} rules",
                    containerColor = AmberContainer,
                    contentColor = AmberOnContainer
                )
            }

            // Detected prompts inside ZIP / script (tap to prefill a lock rule)
            val detectedPrompts = activeRunnerPlan?.detectedPrompts.orEmpty()
            if (detectedPrompts.isNotEmpty()) {
                Text(
                    text = "Detected Prompts in File (tap to prefill rule):",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    detectedPrompts.take(8).forEach { promptLine ->
                        AssistChip(
                            onClick = {
                                rulePatternDraft = promptLine.take(36)
                            },
                            label = {
                                Text(
                                    text = promptLine.take(28),
                                    maxLines = 1,
                                    color = CyanSecondary
                                )
                            }
                        )
                    }
                }
            }

            // Identity / Name Prompt Lock
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lock Identity / Name Prompt", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "Auto-fills name prompts whenever user taps START",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = adminPolicy.lockIdentityPrompt,
                    onCheckedChange = { checked ->
                        onUpdatePolicy { it.copy(lockIdentityPrompt = checked) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = TerminalBg,
                        checkedTrackColor = EmeraldPrimary
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = identityDraft,
                    onValueChange = { identityDraft = it.take(32) },
                    label = { Text("Locked Name Value") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_locked_identity_input")
                )
                Button(
                    onClick = {
                        val clean = identityDraft.trim().ifEmpty { "SR" }
                        identityDraft = clean
                        onUpdatePolicy { it.copy(lockedIdentityValue = clean, lockIdentityPrompt = true) }
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("admin_save_identity_lock_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberMaint,
                        contentColor = TerminalBg
                    )
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Lock")
                }
            }

            // Locked Menu Step Option (if menu options detected)
            val menuOptions = activeRunnerPlan?.menuOptions.orEmpty()
            if (menuOptions.isNotEmpty()) {
                Text(
                    text = "Locked Menu Step Option:",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val autoSelected = adminPolicy.lockedMenuOption.isBlank()
                    OutlinedButton(
                        onClick = { onUpdatePolicy { it.copy(lockedMenuOption = "") } },
                        modifier = Modifier.height(48.dp),
                        border = BorderStroke(1.dp, if (autoSelected) EmeraldPrimary else SlateBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (autoSelected) EmeraldContainer else SlateSurface,
                            contentColor = if (autoSelected) EmeraldOnContainer else TextPrimary
                        )
                    ) {
                        Text("Auto (First)", style = MaterialTheme.typography.labelSmall)
                    }
                    menuOptions.take(8).forEach { opt ->
                        val isSel = adminPolicy.lockedMenuOption == opt.number
                        OutlinedButton(
                            onClick = { onUpdatePolicy { it.copy(lockedMenuOption = opt.number) } },
                            modifier = Modifier.height(48.dp),
                            border = BorderStroke(1.dp, if (isSel) AmberMaint else SlateBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isSel) AmberContainer else SlateSurface,
                                contentColor = if (isSel) AmberOnContainer else TextPrimary
                            )
                        ) {
                            Text("[${opt.number}] ${opt.label.take(14)}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            HorizontalDivider(color = SlateBorder)

            Text(
                text = "Custom Prompt-to-Value Lock Rules",
                style = MaterialTheme.typography.labelLarge,
                color = CyanSecondary
            )

            adminPolicy.promptRules.forEach { rule ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = SlateSurface,
                    border = BorderStroke(1.dp, if (rule.isLocked) EmeraldPrimary.copy(alpha = 0.65f) else SlateBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Prompt: \"${rule.promptPattern}\"",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Auto-Value -> ${rule.lockedValue}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = EmeraldPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = rule.isLocked,
                            onCheckedChange = { checked ->
                                onUpdatePolicy { cur ->
                                    cur.copy(
                                        promptRules = cur.promptRules.map {
                                            if (it.id == rule.id) it.copy(isLocked = checked) else it
                                        }
                                    )
                                }
                            }
                        )
                        IconButton(
                            onClick = {
                                onUpdatePolicy { cur ->
                                    cur.copy(promptRules = cur.promptRules.filterNot { it.id == rule.id })
                                }
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Remove Prompt Rule", tint = CrimsonLock)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = rulePatternDraft,
                    onValueChange = { rulePatternDraft = it.take(48) },
                    label = { Text("Prompt keyword") },
                    placeholder = { Text("token / port") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_prompt_rule_pattern_input")
                )
                OutlinedTextField(
                    value = ruleValueDraft,
                    onValueChange = { ruleValueDraft = it.take(64) },
                    label = { Text("Locked value") },
                    placeholder = { Text("auto answer") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_prompt_rule_value_input")
                )
            }

            OutlinedButton(
                onClick = {
                    val pat = rulePatternDraft.trim()
                    val valTxt = ruleValueDraft.trim()
                    if (pat.isNotEmpty() && valTxt.isNotEmpty()) {
                        val newRule = LockedPromptRule(
                            id = UUID.randomUUID().toString().take(8),
                            promptPattern = pat,
                            lockedValue = valTxt,
                            isLocked = true
                        )
                        onUpdatePolicy { cur ->
                            cur.copy(promptRules = cur.promptRules + newRule)
                        }
                        rulePatternDraft = ""
                        ruleValueDraft = ""
                    }
                },
                enabled = rulePatternDraft.isNotBlank() && ruleValueDraft.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_add_prompt_rule_button"),
                border = BorderStroke(1.dp, EmeraldPrimary)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = EmeraldPrimary, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add & Lock Prompt Rule", color = EmeraldPrimary)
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

    if (showUpsertDialog) {
        AdminUpsertFileDialog(
            initialRelPath = upsertInitialPath,
            initialContent = upsertInitialContent,
            onDismiss = { showUpsertDialog = false },
            onSave = { relPath, content ->
                showUpsertDialog = false
                onUpsertSandboxFile(relPath, content)
                onSelectPreviewFile(relPath)
            }
        )
    }
}

@Composable
internal fun AdminCouponsSection(
    config: HostConfig,
    adminPolicy: AdminPayloadPolicy,
    coupons: List<CouponCode>,
    onAdjustCredits: (Long) -> Unit,
    onAutoGenerateCoupons: (count: Int, creditsReward: Long, maxUses: Long) -> Unit,
    onGenerateCoupon: (customCodeOrBlank: String, creditsReward: Long, maxUses: Long) -> Unit,
    onDeleteCoupon: (String) -> Unit,
    onUpdatePolicy: ((AdminPayloadPolicy) -> AdminPayloadPolicy) -> Unit
) {
    val context = LocalContext.current
    var batchCount by remember { mutableIntStateOf(1) }
    var autoCredits by remember { mutableStateOf("5") }
    var autoMaxUsers by remember { mutableStateOf("10") }
    var customCouponInput by remember { mutableStateOf("") }

    val activeCoupons = remember(coupons) { coupons.filter { it.usedCount < it.maxUses } }
    val totalRemainingUses = remember(activeCoupons) {
        activeCoupons.sumOf { (it.maxUses - it.usedCount).coerceAtLeast(0L) }
    }

    // Hero Balance & Pool Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = SlateSurfaceHigh,
        border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Credits & Coupon Pool", style = MaterialTheme.typography.titleSmall, color = CyanSecondary)
                    Text(
                        text = "${activeCoupons.size} active codes • $totalRemainingUses uses left",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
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

    // Automatic Coupon Generator Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = TerminalBg,
        border = BorderStroke(1.dp, AmberMaint.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = AmberMaint, modifier = Modifier.size(18.dp))
                    Text("Automatic Coupon Generator", style = MaterialTheme.typography.titleSmall, color = AmberMaint)
                }
                StatusPill("AUTO", AmberContainer, AmberOnContainer)
            }

            Text("Quick Credit Packs:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    Triple("+5 CR / 10u", "5", "10"),
                    Triple("+10 CR / 25u", "10", "25"),
                    Triple("+50 CR / 100u", "50", "100"),
                    Triple("VIP +100 CR", "100", "20")
                ).forEach { (label, cr, users) ->
                    val selected = autoCredits == cr && autoMaxUsers == users
                    OutlinedButton(
                        onClick = {
                            autoCredits = cr
                            autoMaxUsers = users
                        },
                        modifier = Modifier.height(48.dp),
                        border = BorderStroke(1.dp, if (selected) EmeraldPrimary else SlateBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) EmeraldContainer else SlateSurface,
                            contentColor = if (selected) EmeraldOnContainer else TextPrimary
                        )
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Batch:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                listOf(1, 3, 5).forEach { count ->
                    val sel = batchCount == count
                    OutlinedButton(
                        onClick = { batchCount = count },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        border = BorderStroke(1.dp, if (sel) AmberMaint else SlateBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (sel) AmberContainer else SlateSurface,
                            contentColor = if (sel) AmberOnContainer else TextPrimary
                        )
                    ) {
                        Text("${count}x", fontWeight = FontWeight.Bold)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = autoCredits,
                    onValueChange = { autoCredits = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Credits / User") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = autoMaxUsers,
                    onValueChange = { autoMaxUsers = it.filter { ch -> ch.isDigit() }.take(4) },
                    label = { Text("Max Users") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Button(
                onClick = {
                    val reward = autoCredits.toLongOrNull()?.coerceIn(1L, 100000L) ?: 5L
                    val maxUsers = autoMaxUsers.toLongOrNull()?.coerceIn(1L, 10000L) ?: 10L
                    onAutoGenerateCoupons(batchCount, reward, maxUsers)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_auto_generate_coupons_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberMaint,
                    contentColor = TerminalBg
                )
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Auto-Generate ${batchCount}x Coupon(s)", fontWeight = FontWeight.Bold)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-Refill Pool when Empty", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "Automatically generates a fresh +5 CR code when pool runs dry",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = adminPolicy.autoRefillCoupons,
                    onCheckedChange = { checked ->
                        onUpdatePolicy { it.copy(autoRefillCoupons = checked) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = TerminalBg,
                        checkedTrackColor = EmeraldPrimary
                    )
                )
            }
        }
    }

    // Custom Manual Code Generator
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
            Text("Custom Coupon Code", style = MaterialTheme.typography.labelLarge, color = CyanSecondary)
            OutlinedTextField(
                value = customCouponInput,
                onValueChange = { customCouponInput = it.uppercase().take(40) },
                label = { Text("Custom Code (e.g. SR-VIP-2026)") },
                placeholder = { Text("Blank = random SR-GAMER-...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_custom_coupon_input")
            )
            OutlinedButton(
                onClick = {
                    val reward = autoCredits.toLongOrNull()?.coerceIn(1L, 100000L) ?: 5L
                    val maxUsers = autoMaxUsers.toLongOrNull()?.coerceIn(1L, 10000L) ?: 10L
                    onGenerateCoupon(customCouponInput.trim(), reward, maxUsers)
                    customCouponInput = ""
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_generate_coupon_button"),
                border = BorderStroke(1.dp, CyanSecondary)
            ) {
                Icon(Icons.Filled.ConfirmationNumber, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create Custom Code", color = CyanSecondary)
            }
        }
    }

    // Active Coupons List
    if (coupons.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Coupons (${coupons.size})", style = MaterialTheme.typography.labelLarge)
            if (activeCoupons.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val payload = activeCoupons.joinToString("\n") { it.code }
                        cb?.setPrimaryClip(ClipData.newPlainText("Active Coupons", payload))
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("admin_copy_all_coupons_button"),
                    border = BorderStroke(1.dp, EmeraldPrimary)
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy All Active", color = EmeraldPrimary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        coupons.forEach { coupon ->
            val maxU = coupon.maxUses.coerceAtLeast(1L)
            val remaining = (maxU - coupon.usedCount).coerceAtLeast(0L)
            val ratio = (coupon.usedCount.toFloat() / maxU.toFloat()).coerceIn(0f, 1f)
            val exhausted = remaining <= 0L

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = TerminalBg,
                border = BorderStroke(1.dp, if (exhausted) CrimsonLock.copy(alpha = 0.5f) else SlateBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = coupon.code,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (exhausted) TextSecondary else CyanSecondary
                            )
                            Text(
                                text = "$remaining / $maxU uses left",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (exhausted) CrimsonLock else TextSecondary
                            )
                        }
                        StatusPill(
                            label = "+${coupon.creditsReward} CR",
                            containerColor = EmeraldContainer,
                            contentColor = EmeraldOnContainer
                        )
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

                    LinearProgressIndicator(
                        progress = { ratio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp),
                        color = if (exhausted) CrimsonLock else EmeraldPrimary,
                        trackColor = SlateSurface
                    )
                }
            }
        }
    }
}

@Composable
internal fun AdminSystemSection(
    config: HostConfig,
    adminPolicy: AdminPayloadPolicy,
    onToggleMaintenance: (Boolean) -> Unit,
    onSaveNodeSettings: (nodeName: String, maintMessage: String, portText: String) -> Unit,
    onUpdatePolicy: ((AdminPayloadPolicy) -> AdminPayloadPolicy) -> Unit,
    onClearConsole: () -> Unit,
    onProbeHost: () -> Unit,
    onLockVault: () -> Unit,
    onReinstallPackages: () -> Unit,
    onDismiss: () -> Unit
) {
    var nodeNameDraft by remember(config.nodeName) { mutableStateOf(config.nodeName) }
    var portDraft by remember(config.hostPort) { mutableStateOf(config.hostPort.toString()) }
    var maintMsgDraft by remember(config.maintenanceMessage) { mutableStateOf(config.maintenanceMessage) }
    var startupNoteDraft by remember(adminPolicy.customStartupNote) { mutableStateOf(adminPolicy.customStartupNote) }

    LaunchedEffect(config.nodeName, config.hostPort, config.maintenanceMessage) {
        nodeNameDraft = config.nodeName
        portDraft = config.hostPort.toString()
        maintMsgDraft = config.maintenanceMessage
    }

    // Strict Admin-Only Maintenance Switch
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = TerminalBg,
        border = BorderStroke(1.dp, if (config.maintenanceMode) AmberMaint else SlateBorder)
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

    // Node & Startup Config Editor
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
            Text("Node, Port & Startup Note", style = MaterialTheme.typography.labelLarge, color = CyanSecondary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = nodeNameDraft,
                    onValueChange = { nodeNameDraft = it.take(40) },
                    label = { Text("Node Name") },
                    singleLine = true,
                    modifier = Modifier.weight(1.3f)
                )
                OutlinedTextField(
                    value = portDraft,
                    onValueChange = { portDraft = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.7f)
                )
            }
            OutlinedTextField(
                value = maintMsgDraft,
                onValueChange = { maintMsgDraft = it.take(180) },
                label = { Text("Maintenance Banner Message") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = startupNoteDraft,
                onValueChange = { startupNoteDraft = it.take(160) },
                label = { Text("Custom Startup Note (shown on START)") },
                placeholder = { Text("Optional greeting/note after host starts") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSaveNodeSettings(nodeNameDraft, maintMsgDraft, portDraft)
                    onUpdatePolicy { it.copy(customStartupNote = startupNoteDraft.trim()) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_save_system_settings_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldPrimary,
                    contentColor = TerminalBg
                )
            ) {
                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save System Config", fontWeight = FontWeight.Bold)
            }
        }
    }

    // Utility Row: Clear Console + Probe Host
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = onClearConsole,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("admin_clear_console_button"),
            border = BorderStroke(1.dp, AmberMaint)
        ) {
            Icon(Icons.Filled.CleaningServices, contentDescription = null, tint = AmberMaint, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Clear Logs", color = AmberMaint, maxLines = 1)
        }
        OutlinedButton(
            onClick = onProbeHost,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("admin_probe_host_button"),
            border = BorderStroke(1.dp, CyanSecondary)
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Probe Server", color = CyanSecondary, maxLines = 1)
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

@Composable
private fun AdminUpsertFileDialog(
    initialRelPath: String,
    initialContent: String,
    onDismiss: () -> Unit,
    onSave: (relPath: String, content: String) -> Unit
) {
    var relPath by remember(initialRelPath) { mutableStateOf(initialRelPath) }
    var content by remember(initialContent) { mutableStateOf(initialContent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Add / Edit File in Sandbox") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = relPath,
                    onValueChange = { relPath = it.take(120) },
                    label = { Text("Relative File Path (e.g. bot_pack/config.py)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("File Content") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (relPath.isNotBlank()) {
                        onSave(relPath.trim(), content)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = TerminalBg)
            ) {
                Text("Save to ZIP Sandbox")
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
internal fun PolicyToggleRow(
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
