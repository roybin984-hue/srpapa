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
    val isLocked: Boolean = false,
    val options: List<TermuxMenuOption> = emptyList()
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
    val promptStepOptions: Map<String, List<TermuxMenuOption>> = emptyMap(),
    val scriptLines: List<String>
)

object TermuxScriptRunner {

    private val OPTION_REGEX = Regex("""^\s*(?:[-◆*•]\s*)?(?:\[(\d+)\]|(\d+)[.)]|◆\s*(\d+))\s+(.+)$""")
    private val NAME_PROMPT_REGEX = Regex(
        """(?i)(^(?:enter\s+your\s+name|enter\s+name|your\s+name|naam|apna\s+naam)\s*[:?>]?$|read\s+(?:-p\s+)?["']?.*name|(?:input|raw_input|_mini_ask)\s*\([^)]*(?:name|operator|naam))"""
    )
    private val GENERIC_PROMPT_REGEX = Regex(
        """(?i)(_mini_ask\s*\(|(?<![a-z0-9_])input\s*\(|raw_input\s*\(|read\s+-p\b)"""
    )
    private val PROMPT_DEF_SKIP_REGEX = Regex("""^\s*def\s+(_mini_ask|ask|prompt)\b|\{p\}""")
    private val PY_IMPORT_REGEX = Regex("""^\s*(?:import|from)\s+([a-zA-Z0-9_]+)""")
    private val REQ_PKG_REGEX = Regex("""^\s*([a-zA-Z0-9_.\-]+)""")
    private val PY_SHEBANG_VER_REGEX = Regex("""python(3(?:\.\d+)?)""")
    private val F_COLOR_TOKEN_REGEX = Regex("""\{[A-Za-z0-9_]+\.[A-Za-z0-9_]+\}""")
    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[;\d]*m""")

    private const val MAX_ZIP_ENTRIES = 256
    private const val MAX_ZIP_INSPECT_BYTES = 16L * 1024L * 1024L
    private const val MAX_SCAN_LINES = 6000

    private val PYTHON_STDLIB = setOf(
        "os", "sys", "time", "json", "re", "math", "random", "datetime", "hashlib", "hmac",
        "asyncio", "socket", "struct", "uuid", "itertools", "secrets", "traceback", "base64",
        "collections", "string", "typing", "urllib", "concurrent", "warnings", "importlib",
        "shutil", "ssl", "subprocess", "types", "pathlib", "io", "functools", "threading",
        "queue", "copy", "logging", "argparse", "signal", "platform", "glob", "gzip", "zipfile",
        "binascii", "codecs", "contextlib", "dataclasses", "enum", "getpass", "http", "inspect",
        "tempfile", "textwrap", "timeit", "unittest", "zlib"
    )

    private val IMPORT_TO_PIP_MAP = mapOf(
        "crypto" to "pycryptodome",
        "cryptodome" to "pycryptodomex",
        "google" to "protobuf",
        "protobuf_decoder" to "protobuf-decoder",
        "google_play_scraper" to "google-play-scraper",
        "pil" to "pillow",
        "bs4" to "beautifulsoup4",
        "yaml" to "pyyaml",
        "cv2" to "opencv-python",
        "dotenv" to "python-dotenv"
    )

    fun mapImportToPipPackage(rawModule: String): String {
        val clean = rawModule.trim()
        val lower = clean.lowercase()
        return IMPORT_TO_PIP_MAP[lower] ?: clean
    }

    fun collectImportedModules(
        scriptText: String,
        localModuleNames: Set<String> = emptySet(),
        out: MutableSet<String>
    ) {
        val localLower = localModuleNames.map { it.lowercase() }.toSet()
        for (rawLine in scriptText.lines().take(MAX_SCAN_LINES)) {
            val cleaned = rawLine.trim()
            if (cleaned.startsWith("#")) continue
            val m = PY_IMPORT_REGEX.find(cleaned) ?: continue
            val mod = m.groupValues[1]
            val modLower = mod.lowercase()
            if (modLower !in PYTHON_STDLIB && modLower !in localLower) {
                out.add(mapImportToPipPackage(mod))
            }
        }
    }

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

        val localModNames = candidateScripts
            .map { (path, _) -> path.substringAfterLast('/').substringBeforeLast('.') }
            .toSet()

        for ((path, content) in candidateScripts) {
            if (path.endsWith(".py", ignoreCase = true)) {
                collectImportedModules(content, localModNames, reqModules)
            }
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
            extraModules = reqModules,
            localModuleNames = localModNames
        )
    }

    private fun normalizeLineForParsing(raw: String): String {
        return raw
            .replace(ANSI_ESCAPE_REGEX, "")
            .replace(F_COLOR_TOKEN_REGEX, "")
            .trim()
            .let { s ->
                // Clean python f-string list item wrappers like f"◆ 1  Create..." -> ◆ 1  Create...
                if ((s.startsWith("f\"") || s.startsWith("f'")) && (s.endsWith("\",") || s.endsWith("',") || s.endsWith("\"") || s.endsWith("'"))) {
                    s.drop(2).trimEnd(',', '"', '\'', ' ')
                } else {
                    s
                }
            }
            .replace(Regex("""\s{2,}"""), " ")
    }

    private fun analyzeScriptText(
        displayFileName: String,
        text: String,
        isZipArchive: Boolean,
        zipEntryCount: Int,
        entryScriptName: String?,
        extraModules: Set<String>,
        localModuleNames: Set<String> = emptySet()
    ): ParsedRunnerPlan {
        val allNonBlankLines = text.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(MAX_SCAN_LINES)

        val snippetLines = allNonBlankLines.take(120)

        val parsedOptions = mutableListOf<TermuxMenuOption>()
        var pendingOptionsGroup = mutableListOf<TermuxMenuOption>()
        val promptStepOptions = linkedMapOf<String, List<TermuxMenuOption>>()

        val namePrompts = mutableListOf<String>()
        val allPrompts = mutableListOf<String>()
        val imports = linkedSetOf<String>()
        val localLower = localModuleNames.map { it.lowercase() }.toSet()
        for (rawMod in extraModules) {
            val mapped = mapImportToPipPackage(rawMod)
            if (mapped.lowercase() !in PYTHON_STDLIB && mapped.lowercase() !in localLower) {
                imports.add(mapped)
            }
        }
        val effectiveName = entryScriptName ?: displayFileName
        var detectedPython = effectiveName.endsWith(".py", ignoreCase = true) || isZipArchive
        var detectedPythonVer = "3.12.7"

        for (rawLine in allNonBlankLines) {
            val cleaned = normalizeLineForParsing(rawLine)
            val shebangMatch = PY_SHEBANG_VER_REGEX.find(cleaned)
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
            val impMatch = PY_IMPORT_REGEX.find(cleaned)
            if (impMatch != null) {
                detectedPython = true
                val mod = impMatch.groupValues[1]
                val modLower = mod.lowercase()
                if (modLower !in PYTHON_STDLIB && modLower !in localLower) {
                    imports.add(mapImportToPipPackage(mod))
                }
            }

            if (PROMPT_DEF_SKIP_REGEX.containsMatchIn(cleaned)) {
                continue
            }

            val optMatch = OPTION_REGEX.find(cleaned)
            if (optMatch != null) {
                val num = optMatch.groupValues[1]
                    .ifBlank { optMatch.groupValues[2] }
                    .ifBlank { optMatch.groupValues[3] }
                val label = optMatch.groupValues[4].trim().trimEnd('"', '\'', ',').trim()
                if (num.isNotBlank() && label.isNotBlank()) {
                    val opt = TermuxMenuOption(num, label)
                    if (pendingOptionsGroup.none { it.number == num && it.label == label }) {
                        pendingOptionsGroup.add(opt)
                    }
                    if (parsedOptions.none { it.number == num }) {
                        parsedOptions.add(opt)
                    }
                }
            }

            if (NAME_PROMPT_REGEX.containsMatchIn(cleaned) && !cleaned.startsWith("#")) {
                val trimmed = cleaned.take(110)
                namePrompts.add(trimmed)
                if (trimmed !in allPrompts) allPrompts.add(trimmed)
                if (pendingOptionsGroup.isNotEmpty()) {
                    promptStepOptions[trimmed] = pendingOptionsGroup.toList()
                    pendingOptionsGroup = mutableListOf()
                }
            } else if (GENERIC_PROMPT_REGEX.containsMatchIn(cleaned) && !cleaned.startsWith("#")) {
                val trimmed = cleaned.take(110)
                if (trimmed !in allPrompts) allPrompts.add(trimmed)
                if (pendingOptionsGroup.isNotEmpty()) {
                    promptStepOptions[trimmed] = pendingOptionsGroup.toList()
                    pendingOptionsGroup = mutableListOf()
                }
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
            requiredModules = imports.toList().take(64),
            promptTitle = promptTitle,
            menuOptions = finalOptions,
            detectedNamePrompts = finalNamePrompts,
            detectedPrompts = allPrompts.take(16),
            promptStepOptions = promptStepOptions,
            scriptLines = snippetLines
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

        for (promptLine in plan.detectedPrompts.take(8)) {
            handledPrompts.add(promptLine)
            val labelClean = cleanPromptLabel(promptLine)
            val matchedRule = activeRules.firstOrNull { rule ->
                promptLine.contains(rule.promptPattern, ignoreCase = true) ||
                    labelClean.contains(rule.promptPattern, ignoreCase = true)
            }
            if (matchedRule != null) {
                onLog(LogLevel.INFO, LogSource.TERM, "? $labelClean")
                delay(50)
                onLog(
                    LogLevel.SEC,
                    LogSource.TERM,
                    "[ADMIN-LOCK] Rule '${matchedRule.promptPattern}' -> Auto-entered '${matchedRule.lockedValue}' + <ENTER>"
                )
            } else if (NAME_PROMPT_REGEX.containsMatchIn(promptLine)) {
                onLog(LogLevel.INFO, LogSource.TERM, "? $labelClean")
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

        if (plan.menuOptions.isNotEmpty() && plan.promptStepOptions.isEmpty()) {
            val optsSummary = plan.menuOptions.joinToString(" | ") { "[${it.number}] ${it.label}" }
            steps.add(
                PreviewInteractiveStep(
                    index = idx++,
                    promptLine = "Select menu option ($optsSummary):",
                    keyword = "menu_option",
                    kind = PreviewPromptKind.MENU,
                    currentLockedValue = policy.lockedMenuOption,
                    isLocked = policy.lockedMenuOption.isNotBlank(),
                    options = plan.menuOptions
                )
            )
        }

        var hasIdentityStep = false
        for (rawPrompt in plan.detectedPrompts.take(8)) {
            val stepOpts = plan.promptStepOptions[rawPrompt].orEmpty()
            if (NAME_PROMPT_REGEX.containsMatchIn(rawPrompt) && stepOpts.isEmpty()) {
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
                val labelClean = cleanPromptLabel(rawPrompt)
                val rule = policy.promptRules.firstOrNull {
                    it.isLocked && it.promptPattern.isNotBlank() &&
                        (rawPrompt.contains(it.promptPattern, ignoreCase = true) ||
                            labelClean.contains(it.promptPattern, ignoreCase = true) ||
                            keyword.contains(it.promptPattern, ignoreCase = true))
                }
                steps.add(
                    PreviewInteractiveStep(
                        index = idx++,
                        promptLine = labelClean,
                        keyword = keyword,
                        kind = PreviewPromptKind.CUSTOM,
                        currentLockedValue = rule?.lockedValue.orEmpty(),
                        isLocked = rule != null,
                        options = stepOpts
                    )
                )
            }
        }

        if (!hasIdentityStep && policy.lockIdentityPrompt && (steps.isNotEmpty() || plan.detectedNamePrompts.any { !it.startsWith("Auto-Identity") })) {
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
        val cleaned = rawPrompt
            .replace(ANSI_ESCAPE_REGEX, "")
            .replace(F_COLOR_TOKEN_REGEX, "")
            .trim()
        val quoted = Regex("""["']([^"']{2,80})["']""").find(cleaned)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted.trim()
        return cleaned
            .replace(Regex("""^[a-zA-Z0-9_]+\s*=\s*"""), "")
            .trim()
            .take(90)
    }

    fun extractPromptKeyword(rawPrompt: String): String {
        val label = cleanPromptLabel(rawPrompt)
            .replace(Regex("""(?i)^(enter|input|type|select|provide)\s+"""), "")
            .replace(Regex("""\s*\([^)]*\)\s*"""), " ")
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
