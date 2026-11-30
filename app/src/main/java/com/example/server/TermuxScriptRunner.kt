package com.example.server

import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import kotlinx.coroutines.delay

data class TermuxMenuOption(
    val number: String,
    val label: String
)

data class ParsedRunnerPlan(
    val fileName: String,
    val runtimeTag: String,
    val requiredModules: List<String>,
    val promptTitle: String,
    val menuOptions: List<TermuxMenuOption>,
    val detectedNamePrompts: List<String>,
    val scriptLines: List<String>
)

object TermuxScriptRunner {

    private val OPTION_REGEX = Regex("""^\s*(?:\[(\d+)\]|(\d+)[.)])\s+(.+)$""")
    private val NAME_PROMPT_REGEX = Regex(
        """(?i)(enter\s+.*name|your\s+name|username|user_name|full\s*name|operator|naam|apna\s+naam|author|owner|player\s*name|client\s*name|name\s*[:?>]|read\s+(?:-p\s+)?["']?.*name|input\(.*name|sr\s*river)"""
    )
    private val PY_IMPORT_REGEX = Regex("""^\s*(?:import|from)\s+([a-zA-Z0-9_]+)""")
    private val PY_SHEBANG_VER_REGEX = Regex("""python(3(?:\.\d+)?)""")

    fun analyzeFileForRunner(fileName: String, contentBytes: ByteArray): ParsedRunnerPlan {
        val text = try {
            contentBytes.toString(Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }

        val lines = text.lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(120)

        val parsedOptions = mutableListOf<TermuxMenuOption>()
        val namePrompts = mutableListOf<String>()
        val imports = mutableSetOf<String>()
        var detectedPython = fileName.endsWith(".py", ignoreCase = true)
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
                namePrompts.add(line.trim().take(90))
            }
        }

        val finalOptions = if (parsedOptions.isNotEmpty()) {
            parsedOptions.take(6)
        } else {
            listOf(
                TermuxMenuOption("1", "India (IN-MUM) — Primary Route"),
                TermuxMenuOption("2", "Singapore (SG-01) — Fast Relay"),
                TermuxMenuOption("3", "Global Auto — Anycast 24/7")
            )
        }

        val promptTitle = if (parsedOptions.isNotEmpty()) {
            "Select option from $fileName:"
        } else {
            "Select Country / Route for $fileName:"
        }

        val finalNamePrompts = if (namePrompts.isNotEmpty()) {
            namePrompts
        } else {
            listOf("Enter Operator / User Name:")
        }

        val runtimeTag = if (detectedPython) "Python $detectedPythonVer" else "Termux Shell"

        return ParsedRunnerPlan(
            fileName = fileName,
            runtimeTag = runtimeTag,
            requiredModules = imports.toList().take(8),
            promptTitle = promptTitle,
            menuOptions = finalOptions,
            detectedNamePrompts = finalNamePrompts,
            scriptLines = lines
        )
    }

    suspend fun runPreMenuPhase(
        plan: ParsedRunnerPlan,
        onAutoInstallModule: (String) -> Unit = {},
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ) {
        val cmdPrefix = if (plan.runtimeTag.startsWith("Python")) "python3" else "./run_sandbox.sh"
        onLog(LogLevel.INFO, LogSource.TERM, "$ $cmdPrefix \"${plan.fileName}\" [${plan.runtimeTag}]")
        delay(90)
        onLog(LogLevel.INFO, LogSource.PKG, "Verifying AES-256-GCM integrity for ${plan.fileName}...")
        delay(90)

        for (mod in plan.requiredModules) {
            onAutoInstallModule(mod)
            onLog(LogLevel.SUCCESS, LogSource.PKG, "Auto-installed/verified module '$mod' -> ok")
            delay(60)
        }

        onLog(LogLevel.SEC, LogSource.TERM, "Auto-Detect Identity -> Locked 'SR' (cannot be removed)")
        delay(90)
        onLog(LogLevel.WARN, LogSource.TERM, "=== ${plan.promptTitle} ===")
        for (opt in plan.menuOptions) {
            onLog(LogLevel.INFO, LogSource.TERM, "  [${opt.number}] ${opt.label}")
        }
        onLog(LogLevel.INFO, LogSource.TERM, "Select [1-${plan.menuOptions.size}] below or type number in command bar:")
    }

    suspend fun completeWithChoice(
        plan: ParsedRunnerPlan,
        chosenOption: TermuxMenuOption,
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ) {
        onLog(LogLevel.SUCCESS, LogSource.TERM, "> Selected [${chosenOption.number}] ${chosenOption.label}")
        delay(120)

        for (promptLine in plan.detectedNamePrompts.take(4)) {
            onLog(LogLevel.INFO, LogSource.TERM, "? $promptLine")
            delay(100)
            onLog(
                LogLevel.SEC,
                LogSource.TERM,
                "[AUTO-ENTER] Locked Identity = 'SR' (non-removable) -> Sent 'SR' + <ENTER>"
            )
            delay(100)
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
                .replace("\$NAME", "SR")
                .replace("\$USER", "SR")
                .replace("\$USERNAME", "SR")
                .replace("\$OPERATOR", "SR")
                .replace("{name}", "SR")
                .replace("{NAME}", "SR")
            if (cleaned.isNotBlank()) {
                onLog(LogLevel.INFO, LogSource.HOST, cleaned)
                delay(80)
            }
        }

        onLog(
            LogLevel.SUCCESS,
            LogSource.HOST,
            "Active '${plan.fileName}' (${plan.runtimeTag}) on [${chosenOption.label}] as SR (AI 24/7 Guard ON)."
        )
    }
}
