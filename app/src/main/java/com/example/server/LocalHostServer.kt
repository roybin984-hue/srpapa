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
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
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

    private val mountedPayloadRef = AtomicReference<MountedPayload?>(null)

    fun mountPayload(payload: MountedPayload?) {
        val old = mountedPayloadRef.getAndSet(payload)
        old?.bytes?.fill(0)
        if (payload != null) {
            onServerLog(
                LogLevel.SUCCESS,
                LogSource.HOST,
                "Mounted sole hosted payload '${payload.fileName}' (${payload.bytes.size} B, sha256:${payload.sha256Hex.take(12)}...)"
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
            "HTTP host daemon listening on http://127.0.0.1:$boundPort/ (single-file isolation)"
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
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val rawPath = parts.getOrNull(1) ?: "/"
            val path = rawPath.substringBefore("?")

            val out = socket.getOutputStream()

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

            if (path != "/" && path != "/payload") {
                val body = """{"error":"Not Found — only active hosted payload is exposed"}""".toByteArray()
                writeResponse(out, 404, "Not Found", "application/json; charset=utf-8", body)
                onServerLog(LogLevel.WARN, LogSource.HOST, "$method $path -> 404 BLOCKED")
                return
            }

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

    suspend fun probeEndpoint(): ProbeResult = withContext(Dispatchers.IO) {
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
        val startMs = System.currentTimeMillis()
        val conn = (URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection).apply {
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
                if (text.length > 260) text.take(260) + "..." else text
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
