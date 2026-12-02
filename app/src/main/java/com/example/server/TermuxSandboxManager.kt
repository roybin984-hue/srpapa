package com.example.server

import android.content.Context
import com.example.data.model.SandboxFileEntry
import com.example.data.model.SandboxInventory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Private Termux-compatible filesystem sandbox inside appContext.filesDir/termux_home.
 * Automatically and safely extracts uploaded ZIP archives with Zip Slip protection,
 * never writes to external/shared storage, and never loads native/DEX executable binaries.
 */
class TermuxSandboxManager internal constructor(
    private val sandboxRoot: File
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "termux_home"))

    init {
        sandboxRoot.mkdirs()
        File(sandboxRoot, ".nomedia").apply { if (!exists()) createNewFile() }
    }

    @Volatile
    private var deviceIsolationId: String = "default_device"

    @Volatile
    var currentWorkspaceDir: File = sandboxRoot
        private set

    @Volatile
    var currentRelDir: String = ""
        private set

    fun setDeviceId(deviceId: String) {
        val clean = deviceId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(48).ifBlank { "default_device" }
        deviceIsolationId = clean
    }

    fun getDeviceIsolationId(): String = deviceIsolationId

    fun syncPayloadToSandbox(
        fileId: String,
        fileName: String,
        plainBytes: ByteArray,
        autoExtractZip: Boolean = true,
        adminAddedFiles: Map<String, String> = emptyMap()
    ): SandboxInventory {
        val safeId = fileId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "default_ws" }
        val deviceRoot = File(sandboxRoot, deviceIsolationId)
        val workspace = File(deviceRoot, safeId)
        val isZip = TermuxScriptRunner.isZipPayload(fileName, plainBytes)

        if (isZip && autoExtractZip) {
            if (workspace.exists()) {
                workspace.deleteRecursively()
            }
            workspace.mkdirs()
            val forceFolderPrefix = if (fileName.equals(BundledPayloadPackager.BUNDLE_ZIP_NAME, ignoreCase = true) &&
                !zipHasSingleRootFolder(plainBytes)
            ) {
                BundledPayloadPackager.BUNDLE_FOLDER_NAME
            } else {
                ""
            }
            extractZipSafely(workspace, plainBytes, forceFolderPrefix)
        } else {
            workspace.mkdirs()
            val cleanName = sanitizeRelPath(fileName).ifBlank { "payload.sh" }
            val outFile = resolveInside(workspace, cleanName)
            outFile?.let { target ->
                target.parentFile?.mkdirs()
                target.writeBytes(plainBytes)
            }
        }

        val detectedProjectFolder = detectSingleTopFolder(workspace)

        // Inject/apply Admin-configured extra files & patches into the extracted workspace
        for ((relPath, content) in adminAddedFiles) {
            val cleanRel = sanitizeRelPath(relPath)
            if (cleanRel.isNotBlank() && !isProhibitedExecutable(cleanRel)) {
                val targetPath = if (detectedProjectFolder.isNotBlank() && !cleanRel.contains('/')) {
                    "$detectedProjectFolder/$cleanRel"
                } else {
                    cleanRel
                }
                val target = resolveInside(workspace, targetPath)
                target?.let {
                    it.parentFile?.mkdirs()
                    it.writeText(content, Charsets.UTF_8)
                }
            }
        }

        val extracted = mutableListOf<SandboxFileEntry>()
        var previewText = ""
        var entryPoint: String? = null

        val allFiles = workspace.walkTopDown()
            .filter { it != workspace && it.name != ".nomedia" }
            .sortedBy { it.relativeTo(workspace).path }
            .take(MAX_LIST_FILES)
            .toList()

        for (f in allFiles) {
            val rel = f.relativeTo(workspace).path.replace('\\', '/')
            extracted.add(
                SandboxFileEntry(
                    relativePath = rel,
                    sizeBytes = if (f.isDirectory) 0L else f.length(),
                    isDirectory = f.isDirectory
                )
            )
        }

        val preferred = listOf("main.py", "bot.py", "app.py", "run.py", "index.py", "start.sh", "run.sh")
        val scriptFiles = allFiles.filter { !it.isDirectory && (it.name.endsWith(".py", true) || it.name.endsWith(".sh", true)) }
        val chosenEntry = scriptFiles.firstOrNull { f -> preferred.any { f.name.equals(it, true) } }
            ?: scriptFiles.firstOrNull()
            ?: allFiles.firstOrNull { !it.isDirectory }

        if (chosenEntry != null) {
            entryPoint = chosenEntry.relativeTo(workspace).path.replace('\\', '/')
            previewText = readTextPreview(chosenEntry, 2400)
        } else if (!isZip) {
            previewText = try {
                plainBytes.toString(Charsets.UTF_8).take(2400)
            } catch (_: Exception) {
                ""
            }
        }

        val finalProjectFolder = entryPoint
            ?.substringBeforeLast('/', "")
            ?.takeIf { it.isNotBlank() }
            ?: detectedProjectFolder

        currentWorkspaceDir = workspace
        currentRelDir = ""

        return SandboxInventory(
            fileId = fileId,
            sourceFileName = fileName,
            isZip = isZip,
            workspacePath = "~/sr-sandbox/$deviceIsolationId/$safeId",
            projectFolder = finalProjectFolder,
            entryPoint = entryPoint,
            extractedCount = extracted.count { !it.isDirectory },
            files = extracted,
            previewSnippet = previewText
        )
    }

    fun enterProjectDirectory(folderRel: String): String {
        val clean = sanitizeRelPath(folderRel)
        if (clean.isNotBlank()) {
            val target = resolveInside(currentWorkspaceDir, clean)
            if (target != null && target.exists() && target.isDirectory) {
                currentRelDir = target.relativeTo(currentWorkspaceDir).path.replace('\\', '/')
            }
        }
        return getCurrentPromptDir()
    }

    fun upsertFileInWorkspace(relPath: String, content: String): Boolean {
        val cleanRel = sanitizeRelPath(relPath)
        if (cleanRel.isBlank() || isProhibitedExecutable(cleanRel)) return false
        val target = resolveInside(currentWorkspaceDir, cleanRel) ?: return false
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return true
    }

    private fun zipHasSingleRootFolder(zipBytes: ByteArray): Boolean {
        return try {
            val topDirs = mutableSetOf<String>()
            var hasRootFile = false
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val clean = sanitizeRelPath(entry.name)
                    if (clean.isNotBlank()) {
                        if ('/' in clean) {
                            topDirs.add(clean.substringBefore('/'))
                        } else if (!entry.isDirectory) {
                            hasRootFile = true
                        }
                    }
                    zis.closeEntry()
                }
            }
            !hasRootFile && topDirs.size == 1
        } catch (_: Exception) {
            false
        }
    }

    private fun detectSingleTopFolder(workspace: File): String {
        val children = workspace.listFiles { f -> f.name != ".nomedia" }.orEmpty()
        return if (children.size == 1 && children[0].isDirectory) {
            children[0].name
        } else {
            ""
        }
    }

    private fun extractZipSafely(workspace: File, zipBytes: ByteArray, folderPrefix: String = "") {
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(8192)

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (entryCount < MAX_ZIP_ENTRIES && totalBytes < MAX_EXTRACT_TOTAL_BYTES) {
                val entry = zis.nextEntry ?: break
                val rawName = entry.name.replace('\\', '/')
                val safeRelRaw = sanitizeRelPath(rawName)
                val safeRel = if (folderPrefix.isNotBlank() && safeRelRaw.isNotBlank()) {
                    "$folderPrefix/$safeRelRaw"
                } else {
                    safeRelRaw
                }
                if (safeRel.isNotBlank() && !isProhibitedExecutable(safeRel)) {
                    val dest = resolveInside(workspace, safeRel)
                    if (dest != null) {
                        if (entry.isDirectory) {
                            dest.mkdirs()
                        } else {
                            dest.parentFile?.mkdirs()
                            FileOutputStream(dest).use { fos ->
                                while (totalBytes < MAX_EXTRACT_TOTAL_BYTES) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    totalBytes += read
                                    fos.write(buffer, 0, read)
                                }
                            }
                        }
                        entryCount++
                    }
                }
                zis.closeEntry()
            }
        }
    }

    fun getCurrentPromptDir(): String {
        val base = "~/sr-sandbox"
        return if (currentRelDir.isBlank()) base else "$base/$currentRelDir"
    }

    fun executeShellCommand(rawCommand: String): List<String>? {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return emptyList()
        val parts = tokenizeCommand(cmd)
        if (parts.isEmpty()) return emptyList()
        val bin = parts[0]
        val args = parts.drop(1)
        val cwd = currentActiveDir()

        return when (bin) {
            "pwd" -> listOf(getCurrentPromptDir())
            "id" -> listOf("uid=10298(SR) gid=10298(SR) groups=10298(SR),3003(inet) context=sr_private_sandbox")
            "uname" -> listOf(
                if (args.contains("-a")) {
                    "Linux localhost 6.1.75-sr-termhost #1 SMP PREEMPT aarch64 Android"
                } else {
                    "Linux"
                }
            )
            "which" -> {
                val target = args.firstOrNull().orEmpty()
                when (target) {
                    "python", "python3" -> listOf("/data/data/com.termux/files/usr/bin/python3")
                    "pip", "pip3" -> listOf("/data/data/com.termux/files/usr/bin/pip3")
                    "bash", "sh" -> listOf("/data/data/com.termux/files/usr/bin/bash")
                    else -> listOf("$target: not found in sandbox PATH")
                }
            }
            "df" -> {
                val freeMb = (sandboxRoot.usableSpace / (1024L * 1024L)).coerceAtLeast(1L)
                listOf("Filesystem      Size  Avail Use% Mounted on", "/dev/sr_vault   Private ${freeMb}M  12% ~/sr-sandbox")
            }
            "free" -> {
                val rt = Runtime.getRuntime()
                val freeMb = rt.freeMemory() / (1024 * 1024)
                val maxMb = rt.maxMemory() / (1024 * 1024)
                listOf("              total        used        free", "Mem:          ${maxMb}M        ${(maxMb - freeMb).coerceAtLeast(1)}M        ${freeMb}M")
            }
            "ls", "ll" -> {
                val detailed = bin == "ll" || args.any { it.contains("l") }
                val targetArg = args.firstOrNull { !it.startsWith("-") }
                val dir = if (targetArg != null) resolveInside(cwd, targetArg) ?: cwd else cwd
                val items = dir.listFiles { f -> f.name != ".nomedia" }
                    ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                    .orEmpty()
                if (items.isEmpty()) {
                    listOf("(empty directory)")
                } else if (detailed) {
                    items.take(40).map { f ->
                        val perm = if (f.isDirectory) "drwxr-xr-x" else "-rw-------"
                        val size = if (f.isDirectory) 4096L else f.length()
                        "$perm 1 SR SR ${size.toString().padStart(7)} ${f.name}${if (f.isDirectory) "/" else ""}"
                    }
                } else {
                    listOf(items.take(40).joinToString("   ") { if (it.isDirectory) "${it.name}/" else it.name })
                }
            }
            "tree" -> {
                val entries = cwd.walkTopDown()
                    .filter { it != cwd && it.name != ".nomedia" }
                    .sortedBy { it.relativeTo(cwd).path }
                    .take(45)
                    .toList()
                if (entries.isEmpty()) {
                    listOf("(empty workspace)")
                } else {
                    entries.map { f ->
                        val rel = f.relativeTo(cwd).path.replace('\\', '/')
                        val depth = rel.count { it == '/' }
                        val indent = "  ".repeat(depth) + if (f.isDirectory) "+-- " else "|-- "
                        "$indent${f.name}${if (f.isDirectory) "/" else " (${f.length()} B)"}"
                    }
                }
            }
            "cd" -> {
                val destArg = args.firstOrNull() ?: "~"
                when (destArg) {
                    "~", "/" -> {
                        currentRelDir = ""
                        listOf("cwd -> ${getCurrentPromptDir()}")
                    }
                    ".." -> {
                        currentRelDir = if ('/' in currentRelDir) currentRelDir.substringBeforeLast('/') else ""
                        listOf("cwd -> ${getCurrentPromptDir()}")
                    }
                    else -> {
                        val candidate = resolveInside(cwd, destArg)
                        if (candidate != null && candidate.exists() && candidate.isDirectory) {
                            currentRelDir = candidate.relativeTo(currentWorkspaceDir).path.replace('\\', '/')
                            listOf("cwd -> ${getCurrentPromptDir()}")
                        } else {
                            listOf("bash: cd: $destArg: No such directory")
                        }
                    }
                }
            }
            "mkdir" -> {
                val name = args.firstOrNull { !it.startsWith("-") }
                    ?: return listOf("mkdir: missing operand")
                val target = resolveInside(cwd, name) ?: return listOf("mkdir: invalid path")
                target.mkdirs()
                listOf("Created directory '${target.name}'")
            }
            "touch" -> {
                val name = args.firstOrNull() ?: return listOf("touch: missing file operand")
                val target = resolveInside(cwd, name) ?: return listOf("touch: invalid path")
                target.parentFile?.mkdirs()
                if (!target.exists()) target.createNewFile()
                listOf("Updated '${target.name}'")
            }
            "cat", "head", "tail" -> {
                val name = args.firstOrNull { !it.startsWith("-") }
                    ?: return listOf("$bin: missing file operand")
                val target = resolveInside(cwd, name)
                if (target == null || !target.exists() || target.isDirectory) {
                    listOf("$bin: $name: No such file")
                } else {
                    val allLines = readTextPreview(target, 6000).lines()
                    when (bin) {
                        "head" -> allLines.take(20)
                        "tail" -> allLines.takeLast(20)
                        else -> allLines.take(80)
                    }
                }
            }
            "grep" -> {
                if (args.size < 2) {
                    listOf("Usage: grep <pattern> <file>")
                } else {
                    val pat = args[0]
                    val target = resolveInside(cwd, args[1])
                    if (target == null || !target.exists() || target.isDirectory) {
                        listOf("grep: ${args[1]}: No such file")
                    } else {
                        val matches = readTextPreview(target, 12000).lines()
                            .mapIndexedNotNull { idx, line ->
                                if (line.contains(pat, ignoreCase = true)) "${idx + 1}:$line" else null
                            }
                            .take(40)
                        if (matches.isEmpty()) listOf("(no matches)") else matches
                    }
                }
            }
            "find" -> {
                val filter = args.firstOrNull { !it.startsWith("-") }.orEmpty()
                val found = cwd.walkTopDown()
                    .filter { it != cwd && it.name != ".nomedia" }
                    .map { "./" + it.relativeTo(cwd).path.replace('\\', '/') }
                    .filter { filter.isBlank() || it.contains(filter, ignoreCase = true) }
                    .take(50)
                    .toList()
                if (found.isEmpty()) listOf("(no files found)") else found
            }
            "wc" -> {
                val name = args.firstOrNull { !it.startsWith("-") }
                    ?: return listOf("wc: missing file operand")
                val target = resolveInside(cwd, name)
                if (target == null || !target.exists() || target.isDirectory) {
                    listOf("wc: $name: No such file")
                } else {
                    val text = readTextPreview(target, 16000)
                    val linesCount = text.lines().size
                    val wordsCount = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                    listOf("  $linesCount  $wordsCount ${target.length()} ${target.name}")
                }
            }
            "chmod" -> {
                val targetArg = args.lastOrNull() ?: return listOf("chmod: missing operand")
                val target = resolveInside(cwd, targetArg)
                if (target != null && target.exists()) {
                    listOf("mode of '${target.name}' updated inside SR sandbox")
                } else {
                    listOf("chmod: cannot access '$targetArg': No such file")
                }
            }
            "cp" -> {
                if (args.size < 2) {
                    listOf("Usage: cp <source> <dest>")
                } else {
                    val src = resolveInside(cwd, args[0])
                    val dst = resolveInside(cwd, args[1])
                    if (src == null || !src.exists() || src.isDirectory || dst == null) {
                        listOf("cp: cannot copy '${args[0]}'")
                    } else {
                        dst.parentFile?.mkdirs()
                        src.copyTo(dst, overwrite = true)
                        listOf("'${src.name}' -> '${dst.name}'")
                    }
                }
            }
            "echo" -> {
                val text = cmd.removePrefix("echo").trim()
                    .replace("\$USER", "SR")
                    .replace("\$NAME", "SR")
                    .replace("\$HOME", "~/sr-sandbox")
                listOf(text.trim('"', '\''))
            }
            "date" -> listOf(java.util.Date().toString())
            "rm" -> listOf("[PROTECTED] Vault files are delete-protected. Manage files via Admin Panel.")
            else -> null
        }
    }

    fun readFileInWorkspace(relPath: String): String? {
        val target = resolveInside(currentActiveDir(), relPath)
            ?.takeIf { it.exists() && !it.isDirectory }
            ?: resolveInside(currentWorkspaceDir, relPath)?.takeIf { it.exists() && !it.isDirectory }
            ?: return null
        return readTextPreview(target, 6000)
    }

    fun resolveFileInActiveOrProject(relPath: String, projectFolder: String = ""): File? {
        val cleanRel = sanitizeRelPath(relPath)
        if (cleanRel.isBlank()) return null
        resolveInside(currentActiveDir(), cleanRel)
            ?.takeIf { it.exists() && !it.isDirectory }
            ?.let { return it }
        resolveInside(currentWorkspaceDir, cleanRel)
            ?.takeIf { it.exists() && !it.isDirectory }
            ?.let { return it }
        val proj = projectFolder.ifBlank { detectSingleTopFolder(currentWorkspaceDir) }
        if (proj.isNotBlank() && !cleanRel.contains('/')) {
            resolveInside(currentWorkspaceDir, "$proj/$cleanRel")
                ?.takeIf { it.exists() && !it.isDirectory }
                ?.let { return it }
        }
        return null
    }

    fun readFullTextFile(
        relPath: String,
        projectFolder: String = "",
        maxBytes: Int = 2 * 1024 * 1024
    ): String? {
        val target = resolveFileInActiveOrProject(relPath, projectFolder) ?: return null
        return try {
            val size = target.length().coerceAtMost(maxBytes.toLong()).toInt()
            val bytes = ByteArray(size)
            target.inputStream().use { input ->
                var offset = 0
                while (offset < size) {
                    val n = input.read(bytes, offset, size - offset)
                    if (n <= 0) break
                    offset += n
                }
                String(bytes, 0, offset, Charsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun writeFileInProject(relPath: String, content: String, projectFolder: String = ""): Boolean {
        val cleanRel = sanitizeRelPath(relPath)
        if (cleanRel.isBlank() || isProhibitedExecutable(cleanRel)) return false
        val proj = projectFolder.ifBlank { detectSingleTopFolder(currentWorkspaceDir) }
        val targetPath = if (proj.isNotBlank() && !cleanRel.contains('/')) {
            "$proj/$cleanRel"
        } else {
            cleanRel
        }
        val target = resolveInside(currentWorkspaceDir, targetPath) ?: return false
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return true
    }

    private fun currentActiveDir(): File {
        if (currentRelDir.isBlank()) return currentWorkspaceDir
        return resolveInside(currentWorkspaceDir, currentRelDir)
            ?.takeIf { it.exists() && it.isDirectory }
            ?: currentWorkspaceDir
    }

    private fun readTextPreview(file: File, maxChars: Int): String {
        return try {
            val raw = file.inputStream().use { input ->
                val buf = ByteArray(minOf(maxChars * 2, 16384))
                val read = input.read(buf)
                if (read <= 0) return ""
                String(buf, 0, read, Charsets.UTF_8)
            }
            raw.take(maxChars)
        } catch (_: Exception) {
            "(binary or unreadable content)"
        }
    }

    private fun resolveInside(base: File, relPath: String): File? {
        val clean = sanitizeRelPath(relPath)
        if (clean.isBlank()) return base
        val candidate = File(base, clean).canonicalFile
        val baseCanonical = base.canonicalFile
        return if (candidate == baseCanonical || candidate.path.startsWith(baseCanonical.path + File.separator)) {
            candidate
        } else {
            null
        }
    }

    private fun sanitizeRelPath(path: String): String {
        return path.replace('\\', '/')
            .trim()
            .trimStart('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
    }

    private fun isProhibitedExecutable(path: String): Boolean {
        val lower = path.lowercase()
        return lower.endsWith(".dex") || lower.endsWith(".jar") || lower.endsWith(".so") || lower.endsWith(".apk")
    }

    private fun tokenizeCommand(cmd: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        for (ch in cmd) {
            when {
                quote != null -> {
                    if (ch == quote) quote = null else cur.append(ch)
                }
                ch == '\'' || ch == '"' -> quote = ch
                ch.isWhitespace() -> {
                    if (cur.isNotEmpty()) {
                        result.add(cur.toString())
                        cur.clear()
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) result.add(cur.toString())
        return result
    }

    companion object {
        private const val MAX_ZIP_ENTRIES = 512
        private const val MAX_LIST_FILES = 120
        private const val MAX_EXTRACT_TOTAL_BYTES = 25L * 1024L * 1024L
    }
}
