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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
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
import androidx.compose.runtime.mutableLongStateOf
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
import com.example.data.model.AccessKey
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.HostConfig
import com.example.data.model.LockedPromptRule
import com.example.data.model.SandboxInventory
import com.example.server.ParsedRunnerPlan
import com.example.server.PreviewInteractiveStep
import com.example.server.TermuxScriptRunner
import com.example.ui.HostViewModel
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CrimsonOnContainer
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
    onLockPreviewStep: (PreviewInteractiveStep, String, Boolean) -> Unit,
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
                        sandboxInventory.files.filter { !it.isDirectory }.take(32).forEach { entry ->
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

    // User-Panel Style Interactive Preview & Direct Lock Deck
    val interactiveSteps = remember(activeRunnerPlan, adminPolicy) {
        activeRunnerPlan?.let { TermuxScriptRunner.buildInteractiveSteps(it, adminPolicy) }.orEmpty()
    }
    if (interactiveSteps.isNotEmpty()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = SlateSurfaceHigh,
            border = BorderStroke(1.2.dp, EmeraldPrimary.copy(alpha = 0.7f))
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "User Panel Live Preview",
                            style = MaterialTheme.typography.titleSmall,
                            color = EmeraldPrimary
                        )
                        Text(
                            text = "Type/select answer and tap Lock to auto-fill & lock for all users.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                    StatusPill(
                        label = "${interactiveSteps.count { it.isLocked }}/${interactiveSteps.size} LOCKED",
                        containerColor = EmeraldContainer,
                        contentColor = EmeraldOnContainer
                    )
                }

                interactiveSteps.forEach { step ->
                    var stepDraft by remember(step.index, step.keyword, step.currentLockedValue) {
                        mutableStateOf(
                            step.currentLockedValue.ifBlank {
                                step.options.firstOrNull()?.number.orEmpty()
                            }
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        color = TerminalBg,
                        border = BorderStroke(
                            1.dp,
                            if (step.isLocked) EmeraldPrimary.copy(alpha = 0.8f) else SlateBorder
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "? ${step.promptLine}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.sp,
                                    color = CyanSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill(
                                    label = if (step.isLocked) "LOCKED: ${step.currentLockedValue}" else "OPEN",
                                    containerColor = if (step.isLocked) EmeraldContainer else AmberContainer,
                                    contentColor = if (step.isLocked) EmeraldOnContainer else AmberOnContainer
                                )
                            }

                            if (step.options.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    step.options.forEach { opt ->
                                        val isChosen = stepDraft == opt.number
                                        OutlinedButton(
                                            onClick = {
                                                stepDraft = opt.number
                                                onLockPreviewStep(step, opt.number, true)
                                            },
                                            modifier = Modifier.height(48.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (isChosen && step.isLocked) EmeraldPrimary else SlateBorder
                                            ),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = if (isChosen && step.isLocked) EmeraldContainer else SlateSurface,
                                                contentColor = if (isChosen && step.isLocked) EmeraldOnContainer else TextPrimary
                                            )
                                        ) {
                                            Text("[${opt.number}] ${opt.label.take(18)}", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = stepDraft,
                                    onValueChange = { stepDraft = it.take(64) },
                                    label = { Text(step.keyword.ifBlank { "Value" }) },
                                    placeholder = { Text("Enter value to lock...") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("preview_step_input_${step.index}")
                                )
                                Button(
                                    onClick = {
                                        val sendVal = stepDraft.trim().ifBlank {
                                            step.options.firstOrNull()?.number ?: "SR"
                                        }
                                        stepDraft = sendVal
                                        onLockPreviewStep(step, sendVal, true)
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("preview_step_lock_button_${step.index}"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AmberMaint,
                                        contentColor = TerminalBg
                                    )
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(Icons.Filled.Lock, contentDescription = "Send & Lock", modifier = Modifier.size(16.dp))
                                }
                                if (step.isLocked) {
                                    IconButton(
                                        onClick = {
                                            onLockPreviewStep(step, "", false)
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("preview_step_unlock_button_${step.index}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.LockOpen,
                                            contentDescription = "Unlock Step",
                                            tint = CrimsonLock
                                        )
                                    }
                                }
                            }
                        }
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
internal fun AdminAccessKeysSection(
    accessKeys: List<AccessKey>,
    onAutoGenerateKeys: (count: Int, label: String, durationMinutes: Long, maxDevices: Long) -> Unit,
    onCreateCustomKey: (customCodeOrBlank: String, label: String, durationMinutes: Long, maxDevices: Long) -> Unit,
    onRevokeKey: (code: String, revoked: Boolean) -> Unit,
    onResetDevices: (code: String) -> Unit,
    onDeleteKey: (code: String) -> Unit
) {
    val context = LocalContext.current
    var batchCount by remember { mutableIntStateOf(1) }
    var durationMinutesText by remember { mutableStateOf("10") }
    var maxDevicesText by remember { mutableStateOf("1") }
    var labelInput by remember { mutableStateOf("") }
    var customKeyInput by remember { mutableStateOf("") }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    val activeKeys = remember(accessKeys, nowMillis) {
        accessKeys.filter { k ->
            !k.revoked && (k.expiresAtMillis <= 0L || k.expiresAtMillis > nowMillis)
        }
    }

    // Pool Summary Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = SlateSurfaceHigh,
        border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Access Key Generator & Devices", style = MaterialTheme.typography.titleSmall, color = CyanSecondary)
                Text(
                    text = "${activeKeys.size} active / ${accessKeys.size} total • App generates SR-GAMER- keys • Firebase saves",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            StatusPill("${activeKeys.size} ACTIVE", EmeraldContainer, EmeraldOnContainer)
        }
    }

    // Timed & Device-Limited Key Generator Card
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
                    Text("Generate Key", style = MaterialTheme.typography.titleSmall, color = AmberMaint)
                }
                StatusPill("MIN PRESET 10m", AmberContainer, AmberOnContainer)
            }

            Text("Duration Presets (Custom min 1m):", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "10m" to "10",
                    "30m" to "30",
                    "1h" to "60",
                    "24h" to "1440",
                    "7d" to "10080"
                ).forEach { (label, mins) ->
                    val selected = durationMinutesText == mins
                    OutlinedButton(
                        onClick = { durationMinutesText = mins },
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

            Text("Device Limit Presets:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "1 Dev" to "1",
                    "2 Dev" to "2",
                    "10 Dev" to "10",
                    "100 Dev" to "100",
                    "Unlimited" to "0"
                ).forEach { (label, devs) ->
                    val selected = maxDevicesText == devs
                    OutlinedButton(
                        onClick = { maxDevicesText = devs },
                        modifier = Modifier.height(48.dp),
                        border = BorderStroke(1.dp, if (selected) CyanSecondary else SlateBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) CyanContainer else SlateSurface,
                            contentColor = if (selected) CyanOnContainer else TextPrimary
                        )
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = durationMinutesText,
                    onValueChange = { durationMinutesText = it.filter { ch -> ch.isDigit() }.take(6) },
                    label = { Text("Custom Mins (min 1)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_key_duration_input")
                )
                OutlinedTextField(
                    value = maxDevicesText,
                    onValueChange = { maxDevicesText = it.filter { ch -> ch.isDigit() }.take(4) },
                    label = { Text("Devices (0 = Unlim)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_key_devices_input")
                )
            }

            OutlinedTextField(
                value = labelInput,
                onValueChange = { labelInput = it.take(40) },
                label = { Text("Customer / Note Label (Optional)") },
                placeholder = { Text("e.g. VIP User #1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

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

            Button(
                onClick = {
                    val mins = (durationMinutesText.toLongOrNull() ?: 10L).coerceIn(1L, 525600L)
                    val devs = (maxDevicesText.toLongOrNull() ?: 1L).coerceIn(0L, 1000L)
                    onAutoGenerateKeys(batchCount, labelInput.trim(), mins, devs)
                    labelInput = ""
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_auto_generate_keys_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberMaint,
                    contentColor = TerminalBg
                )
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Generate ${batchCount}x Access Key(s)", fontWeight = FontWeight.Bold)
            }
        }
    }

    // Custom Key Code Card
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
            Text("Custom Access Key (Prefix: SR-GAMER-)", style = MaterialTheme.typography.labelLarge, color = CyanSecondary)
            val customInvalid = customKeyInput.isNotBlank() &&
                com.example.security.AccessKeyValidator.validationErrorOrNull(customKeyInput) != null
            OutlinedTextField(
                value = customKeyInput,
                onValueChange = { customKeyInput = it.uppercase().take(40) },
                label = { Text("Key Code (Starts with SR-GAMER-)") },
                placeholder = { Text("Blank = random SR-GAMER-...") },
                isError = customInvalid,
                supportingText = if (customInvalid) {
                    { Text("Must start with SR-GAMER- followed by 4+ A-Z/0-9 chars") }
                } else null,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_custom_key_input")
            )
            OutlinedButton(
                onClick = {
                    val mins = (durationMinutesText.toLongOrNull() ?: 10L).coerceIn(1L, 525600L)
                    val devs = (maxDevicesText.toLongOrNull() ?: 1L).coerceIn(0L, 1000L)
                    onCreateCustomKey(customKeyInput.trim(), labelInput.trim(), mins, devs)
                    customKeyInput = ""
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_create_custom_key_button"),
                border = BorderStroke(1.dp, CyanSecondary)
            ) {
                Icon(Icons.Filled.Key, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create Custom Access Key", color = CyanSecondary)
            }
        }
    }

    // Access Keys List
    if (accessKeys.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Issued Keys (${accessKeys.size})", style = MaterialTheme.typography.labelLarge)
            if (activeKeys.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val payload = activeKeys.joinToString("\n") { it.code }
                        cb?.setPrimaryClip(ClipData.newPlainText("Active Access Keys", payload))
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("admin_copy_all_keys_button"),
                    border = BorderStroke(1.dp, EmeraldPrimary)
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = EmeraldPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy Active", color = EmeraldPrimary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        accessKeys.forEach { key ->
            val expired = key.expiresAtMillis > 0L && nowMillis >= key.expiresAtMillis
            val remSecs = if (key.expiresAtMillis > 0L) {
                ((key.expiresAtMillis - nowMillis).coerceAtLeast(0L)) / 1000L
            } else {
                key.durationMinutes.coerceAtLeast(1L) * 60L
            }
            val limitLabel = if (key.maxDevices <= 0L) "∞" else key.maxDevices.toString()
            val ratio = if (key.maxDevices > 0L) {
                (key.boundDevices.size.toFloat() / key.maxDevices.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val inactive = key.revoked || expired

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = TerminalBg,
                border = BorderStroke(
                    1.dp,
                    when {
                        key.revoked || expired -> CrimsonLock.copy(alpha = 0.55f)
                        key.expiresAtMillis > 0L -> EmeraldPrimary.copy(alpha = 0.7f)
                        else -> CyanSecondary.copy(alpha = 0.55f)
                    }
                )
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
                                text = key.code,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (inactive) TextSecondary else CyanSecondary
                            )
                            Text(
                                text = buildString {
                                    if (key.label.isNotBlank()) append("${key.label} • ")
                                    append("${HostViewModel.formatDurationShort(key.durationMinutes)} • ")
                                    append("${key.boundDevices.size}/$limitLabel devices")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (inactive) CrimsonLock else TextSecondary
                            )
                        }

                        StatusPill(
                            label = when {
                                key.revoked -> "REVOKED"
                                expired -> "EXPIRED"
                                key.expiresAtMillis > 0L -> HostViewModel.formatCountdown(remSecs)
                                else -> "UNUSED"
                            },
                            containerColor = when {
                                inactive -> CrimsonContainer
                                key.expiresAtMillis > 0L -> EmeraldContainer
                                else -> CyanContainer
                            },
                            contentColor = when {
                                inactive -> CrimsonOnContainer
                                key.expiresAtMillis > 0L -> EmeraldOnContainer
                                else -> CyanOnContainer
                            }
                        )
                    }

                    if (key.maxDevices > 0L) {
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = if (inactive) CrimsonLock else EmeraldPrimary,
                            trackColor = SlateSurface
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cb?.setPrimaryClip(ClipData.newPlainText("Access Key", key.code))
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Access Key", tint = EmeraldPrimary)
                        }
                        IconButton(
                            onClick = { onResetDevices(key.code) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Reset Device Slots (Keep Active Logins)", tint = CyanSecondary)
                        }
                        IconButton(
                            onClick = { onRevokeKey(key.code, !key.revoked) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (key.revoked) Icons.Filled.CheckCircle else Icons.Filled.Block,
                                contentDescription = if (key.revoked) "Enable Key" else "Revoke Key",
                                tint = if (key.revoked) EmeraldPrimary else AmberMaint
                            )
                        }
                        IconButton(
                            onClick = { onDeleteKey(key.code) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete Access Key", tint = CrimsonLock)
                        }
                    }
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
    onSaveTelegramConfig: (telegramUrl: String, telegramEnabled: Boolean) -> Unit,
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
    var tgUrlDraft by remember(config.telegramChannelUrl, adminPolicy.telegramChannelUrl) {
        mutableStateOf(config.telegramChannelUrl.ifBlank { adminPolicy.telegramChannelUrl })
    }
    var tgEnabledDraft by remember(config.telegramPromptEnabled, adminPolicy.telegramPromptEnabled) {
        mutableStateOf(config.telegramPromptEnabled || adminPolicy.telegramPromptEnabled)
    }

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
                Text("Maintenance Mode Lock", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "Locks user controls & commands; Admin panel & optional Telegram prompt stay active.",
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

    // Telegram Channel Maintenance Prompt Card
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Telegram Maintenance Prompt", style = MaterialTheme.typography.labelLarge, color = CyanSecondary)
                    Text(
                        text = "Shows Join Telegram dialog during Maintenance Mode when enabled",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = tgEnabledDraft,
                    onCheckedChange = { checked ->
                        tgEnabledDraft = checked
                        onSaveTelegramConfig(tgUrlDraft, checked)
                    },
                    modifier = Modifier.testTag("admin_telegram_prompt_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = TerminalBg,
                        checkedTrackColor = CyanSecondary
                    )
                )
            }
            OutlinedTextField(
                value = tgUrlDraft,
                onValueChange = { tgUrlDraft = it.take(200) },
                label = { Text("Telegram Channel URL / @username") },
                placeholder = { Text("https://t.me/your_channel") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_telegram_url_input")
            )
            OutlinedButton(
                onClick = { onSaveTelegramConfig(tgUrlDraft, tgEnabledDraft) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_save_telegram_button"),
                border = BorderStroke(1.dp, CyanSecondary)
            ) {
                Icon(Icons.Filled.Save, contentDescription = null, tint = CyanSecondary, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save Telegram Prompt Settings", color = CyanSecondary)
            }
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
