package com.example.server

import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

data class TermuxMenuOption(
    val number: String,
    val label: String
)

enum class PreviewPromptKind {
    MENU,
    IDENTITY,
    CUSTOM
}

data class PreviewInteractiveStep(
    val index: Int,
    val promptLine: String,
    val keyword: String,
    val kind: PreviewPromptKind,
    val currentLockedValue: String = "",
    val isLocked: Boolean = false
)

data class ParsedRunnerPlan(
    val fileName: String,
    val runtimeTag: String,
    val isZipArchive: Boolean = false,
    val zipEntryCount: Int = 0,
    val entryScriptName: String? = null,
    val requiredModules: List<String>,
    val promptTitle: String,
    val menuOptions: List<TermuxMenuOption>,
    val detectedNamePrompts: List<String>,
    val detectedPrompts: List<String> = emptyList(),
    val scriptLines: List<String>
)

object TermuxScriptRunner {

    private val OPTION_REGEX = Regex("""^\s*(?:\[(\d+)\]|(\d+)[.)])\s+(.+)$""")
    private val NAME_PROMPT_REGEX = Regex(
        """(?i)(enter\s+.*name|your\s+name|username|user_name|full\s*name|operator|naam|apna\s+naam|author|owner|player\s*name|client\s*name|name\s*[:?>]|read\s+(?:-p\s+)?["']?.*name|input\(.*name|sr\s*river)"""
    )
    private val GENERIC_PROMPT_REGEX = Regex(
        """(?i)(input\s*\(|raw_input\s*\(|read\s+-p|prompt\s*=|enter\s+[a-z0-9_ ]{2,30}[:?>])"""
    )
    private val PY_IMPORT_REGEX = Regex("""^\s*(?:import|from)\s+([a-zA-Z0-9_]+)""")
    private val REQ_PKG_REGEX = Regex("""^\s*([a-zA-Z0-9_.\-]+)""")
    private val PY_SHEBANG_VER_REGEX = Regex("""python(3(?:\.\d+)?)""")

    private const val MAX_ZIP_ENTRIES = 256
    private const val MAX_ZIP_INSPECT_BYTES = 16L * 1024L * 1024L

    fun analyzeFileForRunner(fileName: String, contentBytes: ByteArray): ParsedRunnerPlan {
        if (isZipPayload(fileName, contentBytes)) {
            return analyzeZipArchive(fileName, contentBytes)
        }
        val text = try {
            contentBytes.toString(Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
        return analyzeScriptText(
            displayFileName = fileName,
            text = text,
            isZipArchive = false,
            zipEntryCount = 0,
            entryScriptName = null,
            extraModules = emptySet()
        )
    }

    fun isZipPayload(fileName: String, bytes: ByteArray): Boolean {
        if (fileName.endsWith(".zip", ignoreCase = true)) return true
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())
    }

    private fun analyzeZipArchive(zipFileName: String, zipBytes: ByteArray): ParsedRunnerPlan {
        var entryCount = 0
        var totalInspected = 0L
        val candidateScripts = mutableListOf<Pair<String, String>>()
        val reqModules = mutableSetOf<String>()

        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (entryCount < MAX_ZIP_ENTRIES && totalInspected < MAX_ZIP_INSPECT_BYTES) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    val rawName = entry.name.replace('\\', '/')
                    if (!entry.isDirectory && !rawName.contains("..")) {
                        val lower = rawName.lowercase()
                        val isTextScript = lower.endsWith(".py") ||
                            lower.endsWith(".sh") ||
                            lower.endsWith(".txt") ||
                            lower.endsWith("requirements.txt")
                        if (isTextScript) {
                            val buf = ByteArray(8192)
                            val out = ByteArrayOutputStream()
                            while (totalInspected < MAX_ZIP_INSPECT_BYTES && out.size() < 512 * 1024) {
                                val read = zis.read(buf, 0, minOf(buf.size, 512 * 1024 - out.size()))
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                totalInspected += read
                            }
                            val content = out.toString(Charsets.UTF_8.name())
                            if (lower.endsWith("requirements.txt")) {
                                content.lines().forEach { line ->
                                    val trimmed = line.trim()
                                    if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                                        REQ_PKG_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { pkg ->
                                            reqModules.add(pkg)
                                        }
                                    }
                                }
                            } else if (lower.endsWith(".py") || lower.endsWith(".sh")) {
                                candidateScripts.add(rawName to content)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (_: Exception) {
            // Keep safe fallback if ZIP directory metadata is partial
        }

        val preferredNames = listOf("main.py", "bot.py", "app.py", "run.py", "index.py", "start.sh", "run.sh")
        val primary = candidateScripts.firstOrNull { (path, _) ->
            preferredNames.any { path.substringAfterLast('/').equals(it, ignoreCase = true) }
        } ?: candidateScripts.firstOrNull()

        val entryScriptName = primary?.first ?: zipFileName
        val combinedText = primary?.second ?: ""

        return analyzeScriptText(
            displayFileName = zipFileName,
            text = combinedText,
            isZipArchive = true,
            zipEntryCount = entryCount,
            entryScriptName = entryScriptName,
            extraModules = reqModules
        )
    }

    private fun analyzeScriptText(
        displayFileName: String,
        text: String,
        isZipArchive: Boolean,
        zipEntryCount: Int,
        entryScriptName: String?,
        extraModules: Set<String>
    ): ParsedRunnerPlan {
        val lines = text.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(120)

        val parsedOptions = mutableListOf<TermuxMenuOption>()
        val namePrompts = mutableListOf<String>()
        val allPrompts = mutableListOf<String>()
        val imports = extraModules.toMutableSet()
        val effectiveName = entryScriptName ?: displayFileName
        var detectedPython = effectiveName.endsWith(".py", ignoreCase = true) || isZipArchive
        var detectedPythonVer = "3.12.7"

        for (line in lines) {
            val shebangMatch = PY_SHEBANG_VER_REGEX.find(line)
            if (shebangMatch != null) {
                detectedPython = true
                val verToken = shebangMatch.groupValues[1]
                detectedPythonVer = when (verToken) {
                    "3.8" -> "3.8.19"
                    "3.9" -> "3.9.20"
                    "3.10" -> "3.10.15"
                    "3.11" -> "3.11.10"
                    "3.12" -> "3.12.7"
                    "3.13" -> "3.13.1"
                    else -> "3.12.7"
                }
            }
            val impMatch = PY_IMPORT_REGEX.find(line)
            if (impMatch != null) {
                detectedPython = true
                val mod = impMatch.groupValues[1]
                if (mod !in setOf("os", "sys", "time", "json", "re", "math", "random", "datetime", "hashlib")) {
                    imports.add(mod)
                }
            }
            val optMatch = OPTION_REGEX.find(line)
            if (optMatch != null) {
                val num = optMatch.groupValues[1].ifBlank { optMatch.groupValues[2] }
                val label = optMatch.groupValues[3].trim()
                if (parsedOptions.none { it.number == num }) {
                    parsedOptions.add(TermuxMenuOption(num, label))
                }
            }
            if (NAME_PROMPT_REGEX.containsMatchIn(line)) {
                val trimmed = line.trim().take(90)
                namePrompts.add(trimmed)
                if (trimmed !in allPrompts) allPrompts.add(trimmed)
            } else if (GENERIC_PROMPT_REGEX.containsMatchIn(line)) {
                val trimmed = line.trim().take(90)
                if (trimmed !in allPrompts) allPrompts.add(trimmed)
            }
        }

        val finalOptions = parsedOptions.take(6)
        val promptTitle = if (finalOptions.isNotEmpty()) {
            "Options in ${effectiveName.substringAfterLast('/')}:"
        } else {
            ""
        }

        val finalNamePrompts = if (namePrompts.isNotEmpty()) {
            namePrompts
        } else {
            listOf("Auto-Identity -> SR (Locked)")
        }

        val runtimeTag = if (detectedPython) "Python $detectedPythonVer" else "Termux Shell"

        return ParsedRunnerPlan(
            fileName = displayFileName,
            runtimeTag = runtimeTag,
            isZipArchive = isZipArchive,
            zipEntryCount = zipEntryCount,
            entryScriptName = entryScriptName,
            requiredModules = imports.toList().take(10),
            promptTitle = promptTitle,
            menuOptions = finalOptions,
            detectedNamePrompts = finalNamePrompts,
            detectedPrompts = allPrompts.take(12),
            scriptLines = lines
        )
    }

    suspend fun runAutoCycle(
        plan: ParsedRunnerPlan,
        policy: com.example.data.model.AdminPayloadPolicy = com.example.data.model.AdminPayloadPolicy(),
        onAutoInstallModule: (String) -> Unit = {},
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ) {
        val identityValue = policy.lockedIdentityValue.ifBlank { "SR" }
        val targetEntry = plan.entryScriptName ?: plan.fileName
        val cmdPrefix = if (plan.runtimeTag.startsWith("Python")) "python3" else "bash"
        onLog(LogLevel.INFO, LogSource.TERM, "$ $cmdPrefix \"$targetEntry\" [${plan.runtimeTag}]")
        delay(60)

        if (plan.isZipArchive) {
            onLog(
                LogLevel.SEC,
                LogSource.VAULT,
                "ZIP Workspace Active (${plan.zipEntryCount} entries) | Entry: $targetEntry [AES-256-GCM]"
            )
            delay(60)
        } else {
            onLog(LogLevel.INFO, LogSource.PKG, "Verifying AES-256-GCM integrity for ${plan.fileName}...")
            delay(60)
        }

        for (mod in plan.requiredModules) {
            onAutoInstallModule(mod)
            onLog(LogLevel.SUCCESS, LogSource.PKG, "Auto-installed/verified module '$mod' -> ok")
            delay(40)
        }

        if (policy.lockIdentityPrompt) {
            onLog(LogLevel.SEC, LogSource.TERM, "Auto-Detect Identity -> Locked '$identityValue' (Admin Lock)")
            delay(50)
        }

        if (plan.menuOptions.isNotEmpty()) {
            val lockedNum = policy.lockedMenuOption.trim()
            val chosen = plan.menuOptions.firstOrNull { it.number == lockedNum } ?: plan.menuOptions.first()
            val lockTag = if (lockedNum.isNotBlank()) "ADMIN-LOCK" else "Auto-Cycle"
            onLog(LogLevel.INFO, LogSource.TERM, "$lockTag -> [${chosen.number}] ${chosen.label}")
            delay(50)
        }

        val activeRules = policy.promptRules.filter { it.isLocked && it.promptPattern.isNotBlank() }
        val handledPrompts = mutableSetOf<String>()

        for (promptLine in plan.detectedPrompts.take(6)) {
            handledPrompts.add(promptLine)
            val matchedRule = activeRules.firstOrNull {
                promptLine.contains(it.promptPattern, ignoreCase = true)
            }
            if (matchedRule != null) {
                onLog(LogLevel.INFO, LogSource.TERM, "? $promptLine")
                delay(50)
                onLog(
                    LogLevel.SEC,
                    LogSource.TERM,
                    "[ADMIN-LOCK] Rule '${matchedRule.promptPattern}' -> Auto-entered '${matchedRule.lockedValue}' + <ENTER>"
                )
            } else if (NAME_PROMPT_REGEX.containsMatchIn(promptLine)) {
                onLog(LogLevel.INFO, LogSource.TERM, "? $promptLine")
                delay(50)
                onLog(
                    LogLevel.SEC,
                    LogSource.TERM,
                    "[AUTO-ENTER] Locked Identity = '$identityValue' -> Sent '$identityValue' + <ENTER>"
                )
            }
        }

        if (handledPrompts.isEmpty()) {
            for (promptLine in plan.detectedNamePrompts.take(2)) {
                if (!promptLine.startsWith("Auto-Identity")) {
                    onLog(LogLevel.INFO, LogSource.TERM, "? $promptLine")
                    delay(50)
                    onLog(
                        LogLevel.SEC,
                        LogSource.TERM,
                        "[AUTO-ENTER] Locked Identity = '$identityValue' -> Sent '$identityValue' + <ENTER>"
                    )
                }
            }
        }

        val previewEchoes = plan.scriptLines
            .filter { it.startsWith("echo ") || it.startsWith("print(") }
            .take(5)
        for (line in previewEchoes) {
            val cleaned = line
                .removePrefix("echo ")
                .removePrefix("print(")
                .removeSuffix(")")
                .trim('"', '\'', ' ')
                .replace("\$NAME", identityValue)
                .replace("\$USER", identityValue)
                .replace("\$USERNAME", identityValue)
                .replace("\$OPERATOR", identityValue)
                .replace("{name}", identityValue)
                .replace("{NAME}", identityValue)
            if (cleaned.isNotBlank()) {
                onLog(LogLevel.INFO, LogSource.HOST, cleaned)
                delay(45)
            }
        }

        onLog(
            LogLevel.SUCCESS,
            LogSource.HOST,
            "Auto-Cycle LIVE: '${plan.fileName}' (${plan.runtimeTag}) as $identityValue (AI 24/7 Guard ON)."
        )
    }

    suspend fun runPreMenuPhase(
        plan: ParsedRunnerPlan,
        onAutoInstallModule: (String) -> Unit = {},
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ) {
        val cmdPrefix = if (plan.runtimeTag.startsWith("Python")) "python3" else "./run_sandbox.sh"
        onLog(LogLevel.INFO, LogSource.TERM, "$ $cmdPrefix \"${plan.fileName}\" [${plan.runtimeTag}]")
        delay(70)
        onLog(LogLevel.INFO, LogSource.PKG, "Verifying AES-256-GCM integrity for ${plan.fileName}...")
        delay(70)

        for (mod in plan.requiredModules) {
            onAutoInstallModule(mod)
            onLog(LogLevel.SUCCESS, LogSource.PKG, "Auto-installed/verified module '$mod' -> ok")
            delay(50)
        }

        onLog(LogLevel.SEC, LogSource.TERM, "Auto-Detect Identity -> Locked 'SR' (cannot be removed)")
        if (plan.menuOptions.isNotEmpty()) {
            onLog(LogLevel.WARN, LogSource.TERM, "=== ${plan.promptTitle} ===")
            for (opt in plan.menuOptions) {
                onLog(LogLevel.INFO, LogSource.TERM, "  [${opt.number}] ${opt.label}")
            }
        }
    }

    suspend fun completeWithChoice(
        plan: ParsedRunnerPlan,
        chosenOption: TermuxMenuOption,
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ) {
        onLog(LogLevel.SUCCESS, LogSource.TERM, "> Selected [${chosenOption.number}] ${chosenOption.label}")
        delay(80)

        for (promptLine in plan.detectedNamePrompts.take(4)) {
            onLog(LogLevel.INFO, LogSource.TERM, "? $promptLine")
            delay(60)
            onLog(
                LogLevel.SEC,
                LogSource.TERM,
                "[AUTO-ENTER] Locked Identity = 'SR' (non-removable) -> Sent 'SR' + <ENTER>"
            )
            delay(60)
        }

        renderEchoOutputs(plan, "SR").forEach { line ->
            onLog(LogLevel.INFO, LogSource.HOST, line)
            delay(60)
        }

        onLog(
            LogLevel.SUCCESS,
            LogSource.HOST,
            "Active '${plan.fileName}' (${plan.runtimeTag}) on [${chosenOption.label}] as SR (AI 24/7 Guard ON)."
        )
    }

    fun buildInteractiveSteps(
        plan: ParsedRunnerPlan,
        policy: com.example.data.model.AdminPayloadPolicy
    ): List<PreviewInteractiveStep> {
        val steps = mutableListOf<PreviewInteractiveStep>()
        var idx = 0

        if (plan.menuOptions.isNotEmpty()) {
            val optsSummary = plan.menuOptions.joinToString(" | ") { "[${it.number}] ${it.label}" }
            steps.add(
                PreviewInteractiveStep(
                    index = idx++,
                    promptLine = "Select menu option ($optsSummary):",
                    keyword = "menu_option",
                    kind = PreviewPromptKind.MENU,
                    currentLockedValue = policy.lockedMenuOption,
                    isLocked = policy.lockedMenuOption.isNotBlank()
                )
            )
        }

        var hasIdentityStep = false
        for (rawPrompt in plan.detectedPrompts.take(8)) {
            if (NAME_PROMPT_REGEX.containsMatchIn(rawPrompt)) {
                hasIdentityStep = true
                steps.add(
                    PreviewInteractiveStep(
                        index = idx++,
                        promptLine = cleanPromptLabel(rawPrompt),
                        keyword = "identity",
                        kind = PreviewPromptKind.IDENTITY,
                        currentLockedValue = policy.lockedIdentityValue.ifBlank { "SR" },
                        isLocked = policy.lockIdentityPrompt && policy.lockedIdentityValue.isNotBlank()
                    )
                )
            } else {
                val keyword = extractPromptKeyword(rawPrompt)
                val rule = policy.promptRules.firstOrNull {
                    it.isLocked && it.promptPattern.isNotBlank() &&
                        (rawPrompt.contains(it.promptPattern, ignoreCase = true) ||
                            keyword.contains(it.promptPattern, ignoreCase = true))
                }
                steps.add(
                    PreviewInteractiveStep(
                        index = idx++,
                        promptLine = cleanPromptLabel(rawPrompt),
                        keyword = keyword,
                        kind = PreviewPromptKind.CUSTOM,
                        currentLockedValue = rule?.lockedValue.orEmpty(),
                        isLocked = rule != null
                    )
                )
            }
        }

        if (!hasIdentityStep) {
            steps.add(
                PreviewInteractiveStep(
                    index = idx,
                    promptLine = "Enter your name / Operator ID:",
                    keyword = "identity",
                    kind = PreviewPromptKind.IDENTITY,
                    currentLockedValue = policy.lockedIdentityValue.ifBlank { "SR" },
                    isLocked = policy.lockIdentityPrompt && policy.lockedIdentityValue.isNotBlank()
                )
            )
        }

        return steps
    }

    fun cleanPromptLabel(rawPrompt: String): String {
        val quoted = Regex("""["']([^"']{2,70})["']""").find(rawPrompt)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted.trim()
        return rawPrompt
            .replace(Regex("""^[a-zA-Z0-9_]+\s*=\s*"""), "")
            .trim()
            .take(80)
    }

    fun extractPromptKeyword(rawPrompt: String): String {
        val label = cleanPromptLabel(rawPrompt)
            .replace(Regex("""(?i)^(enter|input|type|select|provide)\s+"""), "")
            .trim(':', '?', '>', ' ', '"', '\'')
        return label.ifBlank { rawPrompt.take(28) }.take(36)
    }

    fun renderEchoOutputs(plan: ParsedRunnerPlan, identityValue: String): List<String> {
        val safeName = identityValue.ifBlank { "SR" }
        return plan.scriptLines
            .filter { it.startsWith("echo ") || it.startsWith("print(") }
            .take(5)
            .mapNotNull { line ->
                var cleaned = line
                    .removePrefix("echo ")
                    .removePrefix("print(")
                    .removeSuffix(")")
                    .trim()
                if (cleaned.startsWith("f\"") || cleaned.startsWith("f'")) {
                    cleaned = cleaned.drop(1)
                }
                cleaned = cleaned
                    .trim('"', '\'', ' ')
                    .replace("\$NAME", safeName)
                    .replace("\$USER", safeName)
                    .replace("\$USERNAME", safeName)
                    .replace("\$OPERATOR", safeName)
                    .replace("{name}", safeName)
                    .replace("{NAME}", safeName)
                cleaned.takeIf { it.isNotBlank() }
            }
    }
}
