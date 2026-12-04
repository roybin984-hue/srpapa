package com.example.server

import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.data.model.ProbeResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

data class MountedPayload(
    val fileId: String,
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val sha256Hex: String
)

class LocalHostServer(
    private val scope: CoroutineScope,
    private val onServerLog: (LogLevel, LogSource, String) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var boundPort: Int = 0
        private set

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var vaultLocked: Boolean = false

    @Volatile
    var maintenanceMode: Boolean = false

    @Volatile
    var maintenanceMessage: String = "System under scheduled maintenance by SR"

    @Volatile
    private var workspaceDir: File? = null

    private val mountedPayloadRef = AtomicReference<MountedPayload?>(null)

    fun setWorkspaceDir(dir: File?) {
        workspaceDir = dir
    }

    fun mountPayload(payload: MountedPayload?) {
        val old = mountedPayloadRef.getAndSet(payload)
        old?.bytes?.fill(0)
        if (payload != null) {
            onServerLog(
                LogLevel.SUCCESS,
                LogSource.HOST,
                "Mounted hosted payload '${payload.fileName}' (${payload.bytes.size} B, sha256:${payload.sha256Hex.take(12)}...)"
            )
        }
    }

    fun wipeMountedPayload() {
        val old = mountedPayloadRef.getAndSet(null)
        old?.bytes?.fill(0)
    }

    fun getMountedFileSummary(): Pair<String, Int>? {
        val current = mountedPayloadRef.get() ?: return null
        return current.fileName to current.bytes.size
    }

    suspend fun start(preferredPort: Int): Int = withContext(Dispatchers.IO) {
        stopInternal(silent = true)

        val loopBack = InetAddress.getByName("127.0.0.1")
        val socket = try {
            ServerSocket(preferredPort, 16, loopBack)
        } catch (_: Exception) {
            ServerSocket(0, 16, loopBack)
        }

        serverSocket = socket
        boundPort = socket.localPort
        isRunning = true

        onServerLog(
            LogLevel.SUCCESS,
            LogSource.HOST,
            "HTTP host daemon listening on http://127.0.0.1:$boundPort/ (workspace & JSON active)"
        )

        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && isRunning && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch(Dispatchers.IO) { handleClient(client) }
                } catch (_: Exception) {
                    if (!isRunning || socket.isClosed) break
                }
            }
        }
        boundPort
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        stopInternal(silent = false)
    }

    private fun stopInternal(silent: Boolean) {
        isRunning = false
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        if (!silent) {
            onServerLog(LogLevel.WARN, LogSource.HOST, "HTTP host daemon stopped on port $boundPort.")
        }
        boundPort = 0
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 4000
            val out = socket.getOutputStream()
            try {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0) ?: "GET"
                val rawPath = parts.getOrNull(1) ?: "/"
                val path = decodeRequestPath(rawPath.substringBefore("?"))

                if (vaultLocked) {
                    val body = """{"status":"locked","operator":"SR","message":"Vault is locked"}""".toByteArray()
                    writeResponse(out, 423, "Locked", "application/json; charset=utf-8", body)
                    onServerLog(LogLevel.SEC, LogSource.VAULT, "$method $path -> 423 LOCKED")
                    return
                }

                if (maintenanceMode) {
                    val safeMsg = maintenanceMessage.replace("\"", "'")
                    val body = """{"status":"maintenance","operator":"SR","message":"$safeMsg"}""".toByteArray()
                    writeResponse(out, 503, "Service Unavailable", "application/json; charset=utf-8", body)
                    onServerLog(LogLevel.WARN, LogSource.MAINT, "$method $path -> 503 MAINTENANCE")
                    return
                }

                if (method != "GET" && method != "HEAD") {
                    val body = """{"error":"Method Not Allowed"}""".toByteArray()
                    writeResponse(out, 405, "Method Not Allowed", "application/json; charset=utf-8", body)
                    return
                }

            // 1. Primary payload route (/ or /payload)
            if (path == "/" || path == "/payload") {
                val payload = mountedPayloadRef.get()
                if (payload == null) {
                    val body = """{"error":"No hosted file mounted"}""".toByteArray()
                    writeResponse(out, 404, "Not Found", "application/json; charset=utf-8", body)
                    onServerLog(LogLevel.WARN, LogSource.HOST, "$method $path -> 404 NO_PAYLOAD")
                    return
                }
                val responseBody = if (method == "HEAD") ByteArray(0) else payload.bytes
                writeResponse(out, 200, "OK", payload.mimeType, responseBody, payload.fileName)
                onServerLog(
                    LogLevel.SUCCESS,
                    LogSource.HOST,
                    "$method $path -> 200 OK (${payload.fileName}, ${payload.bytes.size} B)"
                )
                return
            }

            // 2. Hosted workspace files & JSON manifest (/api/files or /files or /files/)
            if (path == "/api/files" || path == "/files" || path == "/files/") {
                val manifestBytes = buildFilesManifestJson().toByteArray(Charsets.UTF_8)
                val body = if (method == "HEAD") ByteArray(0) else manifestBytes
                writeResponse(out, 200, "OK", "application/json; charset=utf-8", body, "files.json")
                onServerLog(LogLevel.SUCCESS, LogSource.HOST, "$method $path -> 200 OK (manifest ${manifestBytes.size} B)")
                return
            }

            // 3. Individual hosted workspace file (/files/<relPath> or /<filename>.json or /<relPath>)
            val requestedRel = if (path.startsWith("/files/")) {
                path.removePrefix("/files/")
            } else {
                path.removePrefix("/")
            }
            val workspaceTarget = resolveWorkspaceFileSafe(requestedRel)
            if (workspaceTarget != null) {
                val fileBytes = runCatching { workspaceTarget.readBytes() }.getOrNull()
                if (fileBytes != null) {
                    val mime = mimeTypeForFileName(workspaceTarget.name)
                    val responseBody = if (method == "HEAD") ByteArray(0) else fileBytes
                    writeResponse(out, 200, "OK", mime, responseBody, workspaceTarget.name)
                    onServerLog(
                        LogLevel.SUCCESS,
                        LogSource.HOST,
                        "$method $path -> 200 OK (${workspaceTarget.name}, ${fileBytes.size} B)"
                    )
                    return
                }
            }

            val body = """{"error":"Not Found — requested hosted path unavailable"}""".toByteArray()
            writeResponse(out, 404, "Not Found", "application/json; charset=utf-8", body)
            onServerLog(LogLevel.WARN, LogSource.HOST, "$method $path -> 404 NOT_FOUND")
            } catch (e: Exception) {
                runCatching {
                    val err = """{"error":"${escapeJson(e.javaClass.simpleName)}"}""".toByteArray(Charsets.UTF_8)
                    writeResponse(out, 500, "Internal Server Error", "application/json; charset=utf-8", err)
                }
            }
        }
    }

    private fun decodeRequestPath(rawPath: String): String {
        return try {
            URLDecoder.decode(rawPath, "UTF-8")
        } catch (_: Exception) {
            rawPath
        }
    }

    private fun buildFilesManifestJson(): String {
        val root = workspaceDir
        val fileEntries = mutableListOf<String>()
        if (root != null && root.exists() && root.isDirectory) {
            val baseCanonical = runCatching { root.canonicalFile }.getOrNull()
            if (baseCanonical != null) {
                root.walkTopDown()
                    .filter { f -> f.isFile && !isHiddenWorkspaceFile(f.name) }
                    .sortedBy { it.relativeTo(root).path }
                    .take(150)
                    .forEach { file ->
                        val rel = file.relativeTo(root).path.replace('\\', '/')
                        val isJson = file.name.endsWith(".json", ignoreCase = true)
                        fileEntries.add(
                            """    {"name":"${escapeJson(file.name)}","relativePath":"${escapeJson(rel)}","url":"/files/${escapeJson(rel)}","sizeBytes":${file.length()},"mimeType":"${escapeJson(mimeTypeForFileName(file.name))}","isJson":$isJson}"""
                        )
                    }
            }
        }
        val baseUrl = if (boundPort > 0) "http://127.0.0.1:$boundPort" else ""
        return buildString {
            append("{\n")
            append("  \"status\": \"ok\",\n")
            append("  \"operator\": \"SR\",\n")
            append("  \"baseUrl\": \"${escapeJson(baseUrl)}\",\n")
            append("  \"fileCount\": ${fileEntries.size},\n")
            append("  \"files\": [\n")
            append(fileEntries.joinToString(",\n"))
            if (fileEntries.isNotEmpty()) append("\n")
            append("  ]\n")
            append("}")
        }
    }

    private fun escapeJson(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun resolveWorkspaceFileSafe(rawRelPath: String): File? {
        val root = workspaceDir ?: return null
        if (!root.exists() || !root.isDirectory) return null

        val normalized = rawRelPath.replace('\\', '/').trim().trimStart('/')
        if (normalized.isBlank()) return null
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == "." || it == ".." || it.contains('\u0000') }) {
            return null
        }
        val cleanRel = segments.joinToString("/")
        if (isHiddenWorkspaceFile(segments.last())) return null

        val baseCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val direct = runCatching { File(baseCanonical, cleanRel).canonicalFile }.getOrNull()
        if (direct != null &&
            direct.path.startsWith(baseCanonical.path + File.separator) &&
            direct.isFile &&
            !isHiddenWorkspaceFile(direct.name)
        ) {
            return direct
        }

        // Allow top-level JSON/script lookup (e.g. /accounts.json or /files/accounts.json)
        // inside a single project directory such as SR-BR-GLORY/
        if (!cleanRel.contains('/')) {
            val topDirs = baseCanonical.listFiles { f -> f.isDirectory && !isHiddenWorkspaceFile(f.name) }.orEmpty()
            for (dir in topDirs) {
                val nested = runCatching { File(dir, cleanRel).canonicalFile }.getOrNull()
                if (nested != null &&
                    nested.path.startsWith(baseCanonical.path + File.separator) &&
                    nested.isFile &&
                    !isHiddenWorkspaceFile(nested.name)
                ) {
                    return nested
                }
            }
        }
        return null
    }

    private fun isHiddenWorkspaceFile(name: String): Boolean {
        return name == ".nomedia" || name == ".sr_payload_sha" || name.startsWith(".")
    }

    private fun mimeTypeForFileName(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "json" -> "application/json; charset=utf-8"
            "py" -> "text/x-python; charset=utf-8"
            "sh" -> "text/x-shellscript; charset=utf-8"
            "txt", "md", "env", "log", "cfg" -> "text/plain; charset=utf-8"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    private fun writeResponse(
        out: java.io.OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        fileName: String? = null
    ) {
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("X-SR-Host: TermHost-Encrypted\r\n")
            if (fileName != null) {
                append("X-Hosted-File: $fileName\r\n")
            }
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)

        out.write(headers)
        if (body.isNotEmpty()) {
            out.write(body)
        }
        out.flush()
    }

    suspend fun probeEndpoint(): ProbeResult = probePath("/")

    suspend fun probePath(rawPath: String = "/"): ProbeResult = withContext(Dispatchers.IO) {
        val port = boundPort
        if (!isRunning || port <= 0) {
            return@withContext ProbeResult(
                httpStatus = 0,
                statusLine = "OFFLINE (Daemon stopped)",
                bodyPreview = "Start the host daemon to probe http://127.0.0.1/",
                latencyMs = 0L,
                verifiedSha256 = ""
            )
        }
        val normalizedPath = rawPath.trim().let { p ->
            when {
                p.isBlank() -> "/"
                p.startsWith("http://") || p.startsWith("https://") -> {
                    runCatching { URL(p).file.ifBlank { "/" } }.getOrDefault("/")
                }
                p.startsWith("/") -> p
                else -> "/$p"
            }
        }
        val startMs = System.currentTimeMillis()
        val conn = (URL("http://127.0.0.1:$port$normalizedPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 2500
            readTimeout = 2500
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.readBytes() ?: ByteArray(0)
            val latency = System.currentTimeMillis() - startMs
            val sha = MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val previewText = try {
                val text = bytes.toString(Charsets.UTF_8)
                if (text.length > 600) text.take(600) + "..." else text
            } catch (_: Exception) {
                "<binary payload: ${bytes.size} bytes>"
            }
            ProbeResult(
                httpStatus = code,
                statusLine = "HTTP $code ${conn.responseMessage ?: ""}".trim(),
                bodyPreview = previewText,
                latencyMs = latency,
                verifiedSha256 = sha
            )
        } finally {
            conn.disconnect()
        }
    }
}
