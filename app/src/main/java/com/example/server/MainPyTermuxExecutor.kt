package com.example.server

import com.example.data.model.AdminPayloadPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class LoadedBotAccount(
    val uid: String,
    val password: String,
    val accountId: String,
    val name: String,
    val region: String,
    val server: String,
    val level: Int,
    val clanId: String,
    val dateCreated: String
)

data class LiveVersionResult(
    val releaseVersion: String,
    val remoteVersion: String,
    val serverUrl: String,
    val gopUrl: String,
    val liveReachable: Boolean,
    val statusDetail: String
)

data class LiveRegisterAttempt(
    val httpStatus: Int,
    val apiCode: Int?,
    val createdUid: String?,
    val password: String,
    val message: String
)

/**
 * Renders main.py's Termux neon UI boxes/banners and drives real JSON loading +
 * real HTTPS endpoint checks from inside the device's isolated project folder.
 */
object MainPyTermuxExecutor {

    object NEO {
        const val R = "\u001B[0m"
        const val B = "\u001B[1m"
        const val CYAN = "\u001B[38;5;45m"
        const val SKY = "\u001B[38;5;39m"
        const val VIOLET = "\u001B[38;5;208m"
        const val EMERALD = "\u001B[38;5;49m"
        const val MINT = "\u001B[38;5;121m"
        const val GOLD = "\u001B[38;5;220m"
        const val AMBER = "\u001B[38;5;214m"
        const val CRIMSON = "\u001B[38;5;196m"
        const val ICE = "\u001B[38;5;255m"
        const val SLATE = "\u001B[38;5;242m"
        const val TEAL = "\u001B[38;5;43m"
    }

    private const val BOX_WIDTH = 42
    private const val VAULT_XOR_MASK = 0x55
    private val ENC_HEX_KEY = intArrayOf(
        0x67, 0x30, 0x30, 0x61, 0x61, 0x6D, 0x64, 0x6C,
        0x30, 0x6C, 0x37, 0x61, 0x60, 0x6C, 0x6D, 0x6D,
        0x61, 0x60, 0x64, 0x61, 0x64, 0x65, 0x63, 0x62,
        0x37, 0x67, 0x6D, 0x64, 0x63, 0x67, 0x64, 0x6D,
        0x62, 0x61, 0x31, 0x65, 0x31, 0x60, 0x31, 0x62,
        0x34, 0x33, 0x6C, 0x31, 0x6D, 0x33, 0x62, 0x30,
        0x65, 0x65, 0x36, 0x64, 0x30, 0x60, 0x61, 0x62,
        0x64, 0x60, 0x37, 0x62, 0x31, 0x64, 0x30, 0x66
    )
    private val ENC_API_BASE = intArrayOf(
        0x3D, 0x21, 0x21, 0x25, 0x26, 0x6F, 0x7A, 0x7A,
        0x64, 0x65, 0x65, 0x65, 0x63, 0x62, 0x7B,
        0x36, 0x3A, 0x3B, 0x3B, 0x30, 0x36, 0x21, 0x7B,
        0x32, 0x34, 0x27, 0x30, 0x3B, 0x34, 0x7B,
        0x36, 0x3A, 0x38
    )
    private val ENC_MAJOR_BASE = intArrayOf(
        0x3D, 0x21, 0x21, 0x25, 0x26, 0x6F, 0x7A, 0x7A,
        0x39, 0x3A, 0x32, 0x3C, 0x3B, 0x37, 0x25, 0x7B,
        0x25, 0x25, 0x38, 0x34, 0x3C, 0x3B, 0x30, 0x36, 0x3A, 0x3A, 0x3B, 0x32, 0x3D, 0x3F, 0x7B,
        0x36, 0x3A, 0x38
    )
    private val ENC_VER_BASE = intArrayOf(
        0x3D, 0x21, 0x21, 0x25, 0x26, 0x6F, 0x7A, 0x7A,
        0x23, 0x30, 0x27, 0x26, 0x3C, 0x3A, 0x3B, 0x7B,
        0x32, 0x32, 0x22, 0x3D, 0x3C, 0x21, 0x30, 0x3D, 0x34, 0x22, 0x3E, 0x7B,
        0x36, 0x3A, 0x38, 0x7A, 0x39, 0x3C, 0x23, 0x30, 0x7A, 0x23, 0x30, 0x27, 0x7B, 0x25, 0x3D, 0x25
    )

    private fun decodeVaultString(encoded: IntArray): String = buildString(encoded.size) {
        for (v in encoded) {
            append((v xor VAULT_XOR_MASK).toChar())
        }
    }

    internal fun defaultApiBase(): String = decodeVaultString(ENC_API_BASE)
    internal fun defaultMajorBase(): String = decodeVaultString(ENC_MAJOR_BASE)
    internal fun liveVersionBaseUrl(): String = decodeVaultString(ENC_VER_BASE)
    internal fun hexSigningKey(): String = decodeVaultString(ENC_HEX_KEY)

    private val ANSI_REGEX = Regex("""\u001B\[[0-9;]*m""")
    private val secureRandom = SecureRandom()

    fun isMainPyRankGloryScript(scriptText: String): Boolean {
        return scriptText.contains("01 · LAUNCH MODE") ||
            scriptText.contains("_mini_terminal_wizard") ||
            scriptText.contains("BR RANK GLORY") ||
            scriptText.contains("ZX24")
    }

    fun visibleLength(text: String): Int {
        val clean = ANSI_REGEX.replace(text, "")
        var w = 0
        for (ch in clean) {
            val code = ch.code
            w += if (code >= 0x1F000) 2 else 1
        }
        return w
    }

    private fun clipVisible(text: String, maxW: Int): String {
        if (visibleLength(text) <= maxW) return text
        val clean = ANSI_REGEX.replace(text, "")
        return if (clean.length > maxW - 3 && maxW > 3) {
            clean.take(maxW - 3) + "..."
        } else {
            clean.take(maxW.coerceAtLeast(1))
        }
    }

    fun buildMiniBannerLines(gloryVal: Int, releaseVersion: String = "OB55"): List<String> {
        val inner = BOX_WIDTH - 2
        fun center(txt: String): String {
            val clipped = clipVisible(txt, inner)
            val vl = visibleLength(clipped)
            val padTot = (inner - vl).coerceAtLeast(0)
            val pl = padTot / 2
            val pr = padTot - pl
            return "${NEO.EMERALD}┃${NEO.R}${" ".repeat(pl)}$clipped${" ".repeat(pr)}${NEO.EMERALD}┃${NEO.R}"
        }

        val topBar = "${NEO.EMERALD}${NEO.B}[SRx]${NEO.R} ${NEO.ICE}${NEO.B}BR RANK GLORY${NEO.R} ${NEO.SLATE}│${NEO.R} ${NEO.GOLD}★ $gloryVal${NEO.R} ${NEO.SLATE}│${NEO.R} ${NEO.CYAN}$releaseVersion${NEO.R}"
        val art1 = "${NEO.CYAN}${NEO.B}S R x   T E R M H O S T${NEO.R}"
        val sub = "${NEO.AMBER}◆${NEO.R} ${NEO.ICE}ZX24 CORE${NEO.R} ${NEO.SLATE}·${NEO.R} ${NEO.MINT}srgamerpro${NEO.R} ${NEO.AMBER}◆${NEO.R}"
        val foot = "${NEO.SLATE}BD / IND${NEO.R}  ${NEO.EMERALD}•${NEO.R}  ${NEO.SLATE}Bio · Banner · Homer${NEO.R}"

        return listOf(
            "${NEO.EMERALD}┏${"━".repeat(inner)}┓${NEO.R}",
            center(topBar),
            "${NEO.EMERALD}┣${"━".repeat(inner)}┫${NEO.R}",
            center(art1),
            center(sub),
            "${NEO.EMERALD}┠${"─".repeat(inner)}┨${NEO.R}",
            center(foot),
            "${NEO.EMERALD}┗${"━".repeat(inner)}┛${NEO.R}"
        )
    }

    fun buildMiniBoxLines(title: String, rows: List<String>, color: String = NEO.CYAN): List<String> {
        val inner = BOX_WIDTH - 2
        val tStr = " $title "
        val dashes = (inner - visibleLength(tStr) - 3).coerceAtLeast(1)
        val out = mutableListOf<String>()
        out.add("${color}┏━[${NEO.B}${NEO.ICE}$tStr${NEO.R}${color}]${"━".repeat(dashes)}┓${NEO.R}")
        for (raw in rows) {
            val clipped = clipVisible(raw, inner - 2)
            val vl = visibleLength(clipped)
            val pad = (inner - 2 - vl).coerceAtLeast(0)
            out.add("${color}┃${NEO.R} $clipped${" ".repeat(pad)} ${color}┃${NEO.R}")
        }
        out.add("${color}┗${"━".repeat(inner)}┛${NEO.R}")
        return out
    }

    fun buildPrintRule(title: String, color: String = NEO.EMERALD): String {
        val tClean = " ◆ ${title.trim()} ◆ "
        val padLen = (BOX_WIDTH - visibleLength(tClean)).coerceAtLeast(2)
        val left = padLen / 2
        val right = padLen - left
        return "${color}${"═".repeat(left)}${NEO.B}${NEO.ICE}$tClean${NEO.R}${color}${"═".repeat(right)}${NEO.R}"
    }

    fun buildMiniStatusBox(tag: String, msg: String, timeStr: String, color: String = NEO.CYAN): List<String> {
        val lineRule = "─".repeat((BOX_WIDTH - visibleLength(tag) - timeStr.length - 8).coerceAtLeast(3))
        val bodyTxt = clipVisible(msg, BOX_WIDTH - 6)
        return listOf(
            "${color}┃${NEO.R} ${color}${NEO.B}◆ $tag${NEO.R} ${NEO.SLATE}$lineRule [$timeStr]${NEO.R}",
            "${color}┗━▸${NEO.R} ${NEO.ICE}$bodyTxt${NEO.R}"
        )
    }

    fun okLine(msg: String): String =
        "  ${NEO.EMERALD}${NEO.B}✔${NEO.R} ${NEO.ICE}$msg${NEO.R}"

    fun warnLine(msg: String): String =
        "  ${NEO.AMBER}${NEO.B}▲${NEO.R} ${NEO.AMBER}$msg${NEO.R}"

    fun errLine(msg: String): String =
        "  ${NEO.CRIMSON}${NEO.B}✖${NEO.R} ${NEO.CRIMSON}$msg${NEO.R}"

    fun askPromptLine(prompt: String, answeredValue: String? = null, isAdminLocked: Boolean = false): String {
        val base = "  ${NEO.EMERALD}┌─[${NEO.GOLD}SR24${NEO.EMERALD}]─▸${NEO.R} ${NEO.ICE}$prompt${NEO.R}"
        return if (answeredValue != null) {
            val tag = if (isAdminLocked) " ${NEO.CRIMSON}[ADMIN-LOCK]${NEO.R}" else ""
            "$base ${NEO.EMERALD}${NEO.B}$answeredValue${NEO.R}$tag"
        } else {
            base
        }
    }

    fun readGloryCount(sandboxManager: TermuxSandboxManager, projectFolder: String): Int {
        val raw = sandboxManager.readFullTextFile("glory.json", projectFolder) ?: return 0
        val match = Regex(""""(?:glory|total_glory)"\s*:\s*(\d+)""").find(raw)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    fun loadAccountsFromJson(rawJson: String): List<LoadedBotAccount> {
        if (rawJson.isBlank()) return emptyList()
        val objects = splitTopLevelJsonObjects(rawJson)
        val result = mutableListOf<LoadedBotAccount>()
        for (objText in objects) {
            val fields = parseFlatJsonFields(objText)
            val uid = fields["uid"]?.trim().orEmpty()
            val pwd = fields["password"]?.trim().orEmpty()
            if (uid.isBlank() || pwd.isBlank()) continue
            val tail = uid.takeLast(4).ifBlank { "0001" }
            result.add(
                LoadedBotAccount(
                    uid = uid,
                    password = pwd,
                    accountId = fields["account_id"]?.trim()?.ifBlank { uid } ?: uid,
                    name = fields["name"]?.trim()?.ifBlank { "SR24_$tail" } ?: "SR24_$tail",
                    region = (fields["region"]?.trim()?.ifBlank { "BD" } ?: "BD").uppercase(Locale.US),
                    server = fields["server"]?.trim()?.ifBlank { "BANGLADESH" } ?: "BANGLADESH",
                    level = fields["level"]?.toIntOrNull() ?: 2,
                    clanId = fields["clan_id"]?.trim().orEmpty(),
                    dateCreated = fields["date_created"]?.trim().orEmpty()
                )
            )
        }
        return result
    }

    private fun splitTopLevelJsonObjects(jsonArrayText: String): List<String> {
        val list = mutableListOf<String>()
        var depth = 0
        var objStart = -1
        var inString = false
        var escaped = false
        for (i in jsonArrayText.indices) {
            val ch = jsonArrayText[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (inString) continue
            if (ch == '{') {
                if (depth == 0) objStart = i
                depth++
            } else if (ch == '}') {
                depth--
                if (depth == 0 && objStart >= 0) {
                    list.add(jsonArrayText.substring(objStart, i + 1))
                    objStart = -1
                }
            }
        }
        return list
    }

    private fun parseFlatJsonFields(objText: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val pairRegex = Regex(""""([a-zA-Z0-9_]+)"\s*:\s*(?:"((?:\\.|[^"\\])*)"|(-?\d+(?:\.\d+)?)|true|false|null)""")
        for (m in pairRegex.findAll(objText)) {
            val key = m.groupValues[1]
            val strVal = m.groupValues[2]
            val numVal = m.groupValues[3]
            val value = if (strVal.isNotEmpty() || objText.contains("\"$key\": \"\"") || objText.contains("\"$key\":\"\"")) {
                strVal.replace("\\\"", "\"").replace("\\\\", "\\")
            } else {
                numVal
            }
            map[key] = value
        }
        return map
    }

    fun resolveLockedLaunchMode(policy: AdminPayloadPolicy): String? {
        val rule = policy.promptRules.firstOrNull { r ->
            r.isLocked && r.lockedValue.isNotBlank() && (
                r.promptPattern.contains("select option", ignoreCase = true) ||
                    r.promptPattern.contains("launch", ignoreCase = true) ||
                    r.promptPattern.equals("menu_option", ignoreCase = true)
                )
        }
        val raw = (rule?.lockedValue ?: policy.lockedMenuOption).trim()
        return raw.takeIf { it == "1" || it == "2" || it == "3" }
    }

    fun resolveLockedServerRegion(policy: AdminPayloadPolicy): String? {
        val rule = policy.promptRules.firstOrNull { r ->
            r.isLocked && r.lockedValue.isNotBlank() && (
                r.promptPattern.contains("server", ignoreCase = true) ||
                    r.promptPattern.contains("region", ignoreCase = true)
                )
        } ?: return null
        val v = rule.lockedValue.trim().uppercase(Locale.US)
        return when {
            v == "1" || v.contains("BD") || v.contains("BANGLADESH") -> "1"
            v == "2" || v.contains("IND") || v.contains("INDIA") -> "2"
            else -> null
        }
    }

    fun resolveLockedGuildId(policy: AdminPayloadPolicy): String? {
        val rule = policy.promptRules.firstOrNull { r ->
            r.isLocked && (
                r.promptPattern.contains("guild", ignoreCase = true) ||
                    r.promptPattern.contains("clan", ignoreCase = true)
                )
        } ?: return null
        val raw = rule.lockedValue.trim()
        return if (raw.isEmpty() || raw == "0") "0" else raw.filter { it.isDigit() }.ifBlank { "0" }
    }

    suspend fun checkLiveGameVersion(region: String): LiveVersionResult = withContext(Dispatchers.IO) {
        val reg = region.uppercase(Locale.US)
        val lang = if (reg == "IND") "hi" else "bn"
        val appv = "1.134.14"
        val urlStr = "${liveVersionBaseUrl()}?version=$appv&lang=$lang" +
            "&device=android&channel=android&appstore=googleplay&region=$reg" +
            "&whitelist_version=1.3.0&whitelist_sp_version=1.0.0"
        val majorFallback = defaultMajorBase()
        val apiFallback = defaultApiBase()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
            }
            val code = conn.responseCode
            val body = runCatching {
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
            }.getOrDefault("")
            if (code == 200 && body.isNotBlank()) {
                val json = JSONObject(body)
                val serverUrl = json.optString("server_url", "").trim().trimEnd('/')
                    .ifBlank { majorFallback }
                val rel = json.optString("latest_release_version", "OB55").ifBlank { "OB55" }
                val rv = json.optString("remote_version", appv).ifBlank { appv }
                val gops = json.optString("gop_url", "")
                    .split(";")
                    .map { it.trim().trimEnd('/') }
                    .firstOrNull { it.isNotBlank() }
                    ?: apiFallback
                return@withContext LiveVersionResult(
                    releaseVersion = rel,
                    remoteVersion = rv,
                    serverUrl = serverUrl,
                    gopUrl = gops,
                    liveReachable = true,
                    statusDetail = "HTTP 200 Live"
                )
            }
            LiveVersionResult(
                releaseVersion = "OB55",
                remoteVersion = appv,
                serverUrl = majorFallback,
                gopUrl = apiFallback,
                liveReachable = false,
                statusDetail = "HTTP $code (cached OB55)"
            )
        } catch (e: Exception) {
            LiveVersionResult(
                releaseVersion = "OB55",
                remoteVersion = appv,
                serverUrl = majorFallback,
                gopUrl = apiFallback,
                liveReachable = false,
                statusDetail = e.javaClass.simpleName + ": " + (e.localizedMessage ?: "offline")
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun probeGuestRegisterApi(
        region: String,
        version: LiveVersionResult
    ): LiveRegisterAttempt = withContext(Dispatchers.IO) {
        val charset = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val passSuffix = buildString(8) {
            repeat(8) { append(charset[secureRandom.nextInt(charset.length)]) }
        }
        val password = "SR24_$passSuffix"
        val payload = """{"app_id":100067,"client_type":2,"password":"$password","source":2}"""
        val sig = hmacSha256Hex(hexSigningKey(), payload)
        val apiBase = version.gopUrl.ifBlank { defaultApiBase() }.trimEnd('/')
        val hostHeader = apiBase.removePrefix("https://").removePrefix("http://").substringBefore('/')
        val ua = if (region.equals("IND", ignoreCase = true)) {
            "GarenaMSDK/4.0.44(SM-A155F ;Android 14;hi;IND;app ${version.remoteVersion} 2019118525;)"
        } else {
            "GarenaMSDK/4.0.44(HONOR LGN-LX2 ;Android 15;bn;BD;app ${version.remoteVersion} 2019118525;)"
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$apiBase/api/v2/oauth/guest:register").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("Connection", "Keep-Alive")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Host", hostHeader)
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Authorization", "Signature $sig")
            }
            conn.outputStream.use { os ->
                os.write(payload.toByteArray(Charsets.UTF_8))
            }
            val status = conn.responseCode
            val body = runCatching {
                (if (status in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
            }.getOrDefault("")
            if (status == 200 && body.isNotBlank()) {
                val json = JSONObject(body)
                val code = json.optInt("code", -1)
                val uid = json.optJSONObject("data")?.opt("uid")?.toString()
                return@withContext LiveRegisterAttempt(
                    httpStatus = status,
                    apiCode = code,
                    createdUid = if (code == 0 && !uid.isNullOrBlank()) uid else null,
                    password = password,
                    message = if (code == 0) "Guest UID registered: $uid" else "API code=$code"
                )
            }
            val msg = when (status) {
                429, 503 -> "Rate-limited by Garena (HTTP $status)"
                403 -> "DataDome WAF verification required (HTTP 403)"
                else -> "Remote endpoint returned HTTP $status"
            }
            LiveRegisterAttempt(
                httpStatus = status,
                apiCode = null,
                createdUid = null,
                password = password,
                message = msg
            )
        } catch (e: Exception) {
            LiveRegisterAttempt(
                httpStatus = -1,
                apiCode = null,
                createdUid = null,
                password = password,
                message = "Network unreachable (${e.localizedMessage ?: e.javaClass.simpleName})"
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun probeLoginServerPing(): Pair<Int, String> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        val start = System.currentTimeMillis()
        try {
            conn = (URL("${defaultMajorBase()}/Ping").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
            }
            val code = conn.responseCode
            val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            code to "HTTP $code (${ms}ms)"
        } catch (e: Exception) {
            val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            -1 to "${e.javaClass.simpleName} (${ms}ms)"
        } finally {
            conn?.disconnect()
        }
    }

    fun isGuestGeneratorScript(fileName: String, scriptText: String): Boolean =
        fileName.equals("guest_generator.py", ignoreCase = true) ||
            scriptText.contains("Non-Active & Fast Guest Account Generator")

    fun isBrEngineScript(fileName: String, scriptText: String): Boolean =
        fileName.equals("br_engine.py", ignoreCase = true) ||
            scriptText.contains("SR BR RANK GLORY BOT")

    fun isAutoDepsScript(fileName: String, scriptText: String): Boolean =
        fileName.equals("auto_deps.py", ignoreCase = true) ||
            scriptText.contains("SR24 Auto-Dependency Installer")

    fun isHomorRudpScript(fileName: String, scriptText: String): Boolean =
        fileName.equals("homor_rudp.py", ignoreCase = true) ||
            scriptText.contains("homor_rudp.py") ||
            scriptText.contains("_oicq_pad")

    fun isMessageIdsScript(fileName: String, scriptText: String): Boolean =
        fileName.equals("message_ids.py", ignoreCase = true) ||
            scriptText.contains("MESSAGE_ID_TO_NAME")

    fun isProtobufPb2Script(fileName: String, scriptText: String): Boolean =
        fileName.endsWith("_pb2.py", ignoreCase = true) ||
            scriptText.contains("GeneratedProtocolMessageType")

    fun inspectMessageIdsLines(scriptText: String): List<String> {
        val entries = Regex("""(\d+)\s*:\s*["']([^"']+)["']""")
            .findAll(scriptText)
            .map { it.groupValues[1] to it.groupValues[2] }
            .toList()
        val rows = mutableListOf(
            "${NEO.CYAN}Parsed Entries${NEO.R} : ${NEO.EMERALD}${entries.size}${NEO.R} Garena RUDP message IDs"
        )
        entries.take(8).forEach { (id, name) ->
            rows.add("${NEO.SLATE}  ${id.padStart(5)}${NEO.R} -> ${NEO.ICE}$name${NEO.R}")
        }
        if (entries.size > 8) {
            rows.add("${NEO.SLATE}  ...+${entries.size - 8} more message definitions${NEO.R}")
        }
        return buildMiniBoxLines("MESSAGE_IDS REGISTRY", rows, NEO.CYAN)
    }

    fun inspectProtobufSchemaLines(fileName: String, scriptText: String): List<String> {
        val msgNames = linkedSetOf<String>()
        Regex("""([A-Za-z0-9_]+)\s*=\s*_reflection\.GeneratedProtocolMessageType\(""").findAll(scriptText)
            .forEach { msgNames.add(it.groupValues[1]) }
        Regex("""_sym_db\.RegisterMessage\(([A-Za-z0-9_]+)\)""").findAll(scriptText)
            .forEach { msgNames.add(it.groupValues[1]) }
        Regex("""DESCRIPTOR\.message_types_by_name\[['"]([A-Za-z0-9_]+)['"]\]""").findAll(scriptText)
            .forEach { msgNames.add(it.groupValues[1]) }
        val rows = mutableListOf(
            "${NEO.CYAN}Schema File${NEO.R} : ${NEO.ICE}${fileName.substringAfterLast('/')}${NEO.R}",
            "${NEO.CYAN}Messages${NEO.R}    : ${NEO.EMERALD}${msgNames.size}${NEO.R} compiled protobuf types"
        )
        if (msgNames.isNotEmpty()) {
            rows.add("${NEO.SLATE}  ${msgNames.take(8).joinToString(", ")}${if (msgNames.size > 8) " ..." else ""}${NEO.R}")
        }
        return buildMiniBoxLines("PROTOBUF PB2 SCHEMA", rows, NEO.VIOLET)
    }

    fun inspectHomorRudpLines(
        scriptText: String,
        sandboxManager: TermuxSandboxManager,
        projectFolder: String
    ): List<String> {
        val rounds = Regex("""_ROUNDS\s*=\s*(\d+)""").find(scriptText)?.groupValues?.getOrNull(1) ?: "16"
        val devCount = countJsonObjectKeys(sandboxManager.readFullTextFile("devices.json", projectFolder).orEmpty())
        val tokCount = countJsonObjectKeys(sandboxManager.readFullTextFile("token_cache.json", projectFolder).orEmpty())
        val rows = listOf(
            "${NEO.CYAN}Cipher${NEO.R}     : ${NEO.EMERALD}TEA-CBC ($rounds rounds) + OICQ padding${NEO.R}",
            "${NEO.CYAN}Commands${NEO.R}   : ${NEO.ICE}RUDP Varint + Active Skill (cmd 248)${NEO.R}",
            "${NEO.CYAN}State Files${NEO.R}: ${NEO.GOLD}devices=$devCount | token_cache=$tokCount${NEO.R}"
        )
        return buildMiniBoxLines("HOMOR RUDP ENGINE", rows, NEO.TEAL)
    }

    fun inspectBrEngineLines(
        sandboxManager: TermuxSandboxManager,
        projectFolder: String,
        pingStatus: String
    ): Pair<Int, List<String>> {
        val rawAccounts = sandboxManager.readFullTextFile("accounts.json", projectFolder).orEmpty()
        val accounts = loadAccountsFromJson(rawAccounts)
        val devCount = countJsonObjectKeys(sandboxManager.readFullTextFile("devices.json", projectFolder).orEmpty())
        val tokCount = countJsonObjectKeys(sandboxManager.readFullTextFile("token_cache.json", projectFolder).orEmpty())
        val clanRaw = sandboxManager.readFullTextFile("clan_state.json", projectFolder).orEmpty()
        val clanId = Regex(""""clan_id"\s*:\s*"?([0-9]+)"?""").find(clanRaw)?.groupValues?.getOrNull(1) ?: "unlinked"
        val gloryVal = readGloryCount(sandboxManager, projectFolder)
        val squads = ((accounts.size + 3) / 4).coerceAtLeast(if (accounts.isEmpty()) 0 else 1)

        val rows = listOf(
            "${NEO.CYAN}Accounts${NEO.R}    : ${NEO.EMERALD}${accounts.size}${NEO.ICE} bot(s) -> $squads BR Squad(s)${NEO.R}",
            "${NEO.CYAN}Device/Tok${NEO.R}  : ${NEO.ICE}devices.json ($devCount) | token_cache ($tokCount)${NEO.R}",
            "${NEO.CYAN}Clan/Glory${NEO.R}  : ${NEO.GOLD}Clan=$clanId | Glory=★ $gloryVal${NEO.R}",
            "${NEO.CYAN}Ping Probe${NEO.R}  : ${NEO.MINT}$pingStatus${NEO.R}"
        )
        return accounts.size to buildMiniBoxLines("BR ENGINE RUNTIME", rows, NEO.EMERALD)
    }

    private fun countJsonObjectKeys(rawJson: String): Int {
        if (rawJson.isBlank()) return 0
        return runCatching {
            val trimmed = rawJson.trim()
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed).length()
                trimmed.startsWith("[") -> JSONArray(trimmed).length()
                else -> 0
            }
        }.getOrDefault(0)
    }

    private fun hmacSha256Hex(key: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

