package com.example.data.repository

import android.content.Context
import com.example.data.model.AccessKey
import com.example.data.model.AccessKeySession
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.security.AccessKeyValidator
import com.example.security.CryptoVaultManager
import com.example.security.EncryptedEnvelope
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

interface HostDataStore {
    val isGuestMode: Boolean
    fun observeConfig(): Flow<HostConfig?>
    fun observeHostedFiles(): Flow<List<HostedFile>>
    fun observeAccessKeys(): Flow<List<AccessKey>>
    suspend fun ensureDefaultConfig(): Result<Unit>
    suspend fun updateConfigFields(
        operatorName: String? = null,
        nodeName: String? = null,
        onlineConnected: Boolean? = null,
        hostRunning: Boolean? = null,
        vaultLocked: Boolean? = null,
        maintenanceMode: Boolean? = null,
        maintenanceMessage: String? = null,
        telegramChannelUrl: String? = null,
        telegramPromptEnabled: Boolean? = null,
        activeFileId: String? = null,
        hostPort: Long? = null,
        autoInstalled: Boolean? = null
    ): Result<Unit>

    suspend fun uploadAndActivateFile(
        fileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        envelope: EncryptedEnvelope,
        existingFileIdsToDeactivate: List<String>
    ): Result<Unit>

    suspend fun deleteHostedFile(fileId: String, wasActive: Boolean): Result<Unit>

    suspend fun resolveCloudCiphertext(file: HostedFile): String

    suspend fun createAccessKey(
        code: String,
        label: String,
        durationMinutes: Long,
        maxDevices: Long
    ): Result<AccessKey>

    suspend fun deleteAccessKey(code: String): Result<Unit>

    suspend fun revokeAccessKey(code: String, revoked: Boolean): Result<Unit>

    suspend fun resetAccessKeyDevices(code: String): Result<Unit>

    suspend fun activateAccessKey(rawCode: String, deviceId: String): Result<AccessKeySession>

    suspend fun validateSession(code: String, deviceId: String): Result<AccessKeySession>

    suspend fun appendLog(level: LogLevel, source: LogSource, message: String): Result<Unit>
}

class DeviceIdentityAndSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("sr_access_session", Context.MODE_PRIVATE)

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString("device_id", null)?.trim()
        if (!existing.isNullOrBlank()) return existing
        val created = "dev_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        prefs.edit().putString("device_id", created).apply()
        return created
    }

    fun loadSession(): AccessKeySession? {
        val code = prefs.getString("active_key_code", null)?.trim() ?: return null
        if (code.isBlank()) return null
        val expiresAt = prefs.getLong("active_key_expires_at", 0L)
        if (expiresAt > 0L && System.currentTimeMillis() >= expiresAt) {
            clearSession()
            return null
        }
        return AccessKeySession(
            code = code,
            label = prefs.getString("active_key_label", "") ?: "",
            deviceId = getOrCreateDeviceId(),
            durationMinutes = prefs.getLong("active_key_duration_min", 10L),
            maxDevices = prefs.getLong("active_key_max_devices", 1L),
            boundDevicesCount = prefs.getInt("active_key_bound_count", 1),
            activatedAtMillis = prefs.getLong("active_key_activated_at", 0L),
            expiresAtMillis = expiresAt
        )
    }

    fun saveSession(session: AccessKeySession) {
        prefs.edit()
            .putString("active_key_code", session.code)
            .putString("active_key_label", session.label)
            .putLong("active_key_duration_min", session.durationMinutes)
            .putLong("active_key_max_devices", session.maxDevices)
            .putInt("active_key_bound_count", session.boundDevicesCount)
            .putLong("active_key_activated_at", session.activatedAtMillis)
            .putLong("active_key_expires_at", session.expiresAtMillis)
            .apply()
    }

    fun clearSession() {
        prefs.edit()
            .remove("active_key_code")
            .remove("active_key_label")
            .remove("active_key_duration_min")
            .remove("active_key_max_devices")
            .remove("active_key_bound_count")
            .remove("active_key_activated_at")
            .remove("active_key_expires_at")
            .apply()
    }
}

class FirestoreHostDataStore(
    private val repo: FirestoreHostRepository,
    private val uid: String
) : HostDataStore {
    override val isGuestMode: Boolean = false

    override fun observeConfig(): Flow<HostConfig?> = repo.observeConfig(uid)

    override fun observeHostedFiles(): Flow<List<HostedFile>> = repo.observeHostedFiles(uid)

    override fun observeAccessKeys(): Flow<List<AccessKey>> = repo.observeAccessKeys(uid)

    override suspend fun ensureDefaultConfig(): Result<Unit> = repo.ensureDefaultConfig(uid)

    override suspend fun updateConfigFields(
        operatorName: String?,
        nodeName: String?,
        onlineConnected: Boolean?,
        hostRunning: Boolean?,
        vaultLocked: Boolean?,
        maintenanceMode: Boolean?,
        maintenanceMessage: String?,
        telegramChannelUrl: String?,
        telegramPromptEnabled: Boolean?,
        activeFileId: String?,
        hostPort: Long?,
        autoInstalled: Boolean?
    ): Result<Unit> = repo.updateConfigFields(
        userId = uid,
        operatorName = operatorName,
        nodeName = nodeName,
        onlineConnected = onlineConnected,
        hostRunning = hostRunning,
        vaultLocked = vaultLocked,
        maintenanceMode = maintenanceMode,
        maintenanceMessage = maintenanceMessage,
        telegramChannelUrl = telegramChannelUrl,
        telegramPromptEnabled = telegramPromptEnabled,
        activeFileId = activeFileId,
        hostPort = hostPort,
        autoInstalled = autoInstalled
    )

    override suspend fun uploadAndActivateFile(
        fileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        envelope: EncryptedEnvelope,
        existingFileIdsToDeactivate: List<String>
    ): Result<Unit> = repo.uploadAndActivateFile(
        userId = uid,
        fileId = fileId,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        envelope = envelope,
        existingFileIdsToDeactivate = existingFileIdsToDeactivate
    )

    override suspend fun deleteHostedFile(fileId: String, wasActive: Boolean): Result<Unit> =
        repo.deleteHostedFile(uid, fileId, wasActive)

    override suspend fun resolveCloudCiphertext(file: HostedFile): String =
        repo.resolveCloudCiphertext(uid, file)

    override suspend fun createAccessKey(
        code: String,
        label: String,
        durationMinutes: Long,
        maxDevices: Long
    ): Result<AccessKey> = repo.createAccessKey(uid, code, label, durationMinutes, maxDevices)

    override suspend fun deleteAccessKey(code: String): Result<Unit> =
        repo.deleteAccessKey(uid, code)

    override suspend fun revokeAccessKey(code: String, revoked: Boolean): Result<Unit> =
        repo.revokeAccessKey(uid, code, revoked)

    override suspend fun resetAccessKeyDevices(code: String): Result<Unit> =
        repo.resetAccessKeyDevices(uid, code)

    override suspend fun activateAccessKey(rawCode: String, deviceId: String): Result<AccessKeySession> =
        repo.activateAccessKey(uid, rawCode, deviceId)

    override suspend fun validateSession(code: String, deviceId: String): Result<AccessKeySession> =
        repo.validateSession(uid, code, deviceId)

    override suspend fun appendLog(level: LogLevel, source: LogSource, message: String): Result<Unit> =
        repo.appendLog(uid, level, source, message)
}

class GuestHostDataStore(
    context: Context,
    private val vault: CryptoVaultManager
) : HostDataStore {
    override val isGuestMode: Boolean = true

    private val prefs = context.applicationContext.getSharedPreferences("sr_guest_store", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(loadConfig())
    private val _files = MutableStateFlow(loadFiles())
    private val _accessKeys = MutableStateFlow(loadAccessKeys())

    override fun observeConfig(): Flow<HostConfig?> = _config.asStateFlow()

    override fun observeHostedFiles(): Flow<List<HostedFile>> = _files.asStateFlow()

    override fun observeAccessKeys(): Flow<List<AccessKey>> = _accessKeys.asStateFlow()

    override suspend fun ensureDefaultConfig(): Result<Unit> {
        saveConfig(_config.value)
        return Result.success(Unit)
    }

    fun seedBundledPackIfNeeded(
        fileId: String,
        fileName: String,
        mimeType: String,
        plainBytes: ByteArray
    ): Boolean {
        val currentFiles = _files.value
        val onlyLegacyPlaceholder = currentFiles.size == 1 && currentFiles.first().id == "sr_runtime_default"
        val existingBundled = currentFiles.firstOrNull { it.id == fileId }
        val newSha = java.security.MessageDigest.getInstance("SHA-256")
            .digest(plainBytes)
            .joinToString("") { "%02x".format(it) }
        val upgradeExistingBundled = existingBundled != null && existingBundled.sha256Hash != newSha
        if (currentFiles.isNotEmpty() && !onlyLegacyPlaceholder && !upgradeExistingBundled) {
            return false
        }
        if (onlyLegacyPlaceholder) {
            vault.deleteLocalSealedFile("sr_runtime_default")
        }
        val envelope = vault.sealAndEncrypt(GUEST_UID, fileId, plainBytes)
        val now = Timestamp.now()
        val seeded = HostedFile(
            id = fileId,
            userId = GUEST_UID,
            fileName = fileName,
            mimeType = mimeType,
            sizeBytes = plainBytes.size.toLong(),
            sha256Hash = envelope.sha256Hex,
            encryptedPayload = "",
            encryptionIv = "",
            active = existingBundled?.active ?: true,
            createdAt = existingBundled?.createdAt ?: now,
            updatedAt = now
        )
        val list = if (upgradeExistingBundled) {
            currentFiles.map { if (it.id == fileId) seeded else it }
        } else {
            listOf(seeded)
        }
        saveFiles(list)
        _files.value = list
        if (!upgradeExistingBundled) {
            val updatedCfg = _config.value.copy(activeFileId = fileId, updatedAt = now)
            saveConfig(updatedCfg)
            _config.value = updatedCfg
        }
        return true
    }

    override suspend fun updateConfigFields(
        operatorName: String?,
        nodeName: String?,
        onlineConnected: Boolean?,
        hostRunning: Boolean?,
        vaultLocked: Boolean?,
        maintenanceMode: Boolean?,
        maintenanceMessage: String?,
        telegramChannelUrl: String?,
        telegramPromptEnabled: Boolean?,
        activeFileId: String?,
        hostPort: Long?,
        autoInstalled: Boolean?
    ): Result<Unit> {
        val cur = _config.value
        val updated = cur.copy(
            operatorName = operatorName?.trim()?.ifEmpty { "SR" }?.take(50) ?: cur.operatorName,
            nodeName = nodeName?.trim()?.ifEmpty { "SR-NODE-01" }?.take(64) ?: cur.nodeName,
            onlineConnected = onlineConnected ?: cur.onlineConnected,
            hostRunning = hostRunning ?: cur.hostRunning,
            vaultLocked = vaultLocked ?: cur.vaultLocked,
            maintenanceMode = maintenanceMode ?: cur.maintenanceMode,
            maintenanceMessage = maintenanceMessage?.trim()?.take(200) ?: cur.maintenanceMessage,
            telegramChannelUrl = telegramChannelUrl?.trim()?.take(200) ?: cur.telegramChannelUrl,
            telegramPromptEnabled = telegramPromptEnabled ?: cur.telegramPromptEnabled,
            activeFileId = activeFileId?.take(128) ?: cur.activeFileId,
            hostPort = hostPort?.takeIf { it in 1024L..65535L } ?: cur.hostPort,
            autoInstalled = autoInstalled ?: cur.autoInstalled,
            updatedAt = Timestamp.now()
        )
        saveConfig(updated)
        _config.value = updated
        return Result.success(Unit)
    }

    override suspend fun uploadAndActivateFile(
        fileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        envelope: EncryptedEnvelope,
        existingFileIdsToDeactivate: List<String>
    ): Result<Unit> {
        val now = Timestamp.now()
        val updatedList = _files.value.map { it.copy(active = false) } + HostedFile(
            id = fileId,
            userId = GUEST_UID,
            fileName = fileName.trim().take(128),
            mimeType = mimeType.ifBlank { "application/octet-stream" }.take(128),
            sizeBytes = sizeBytes,
            sha256Hash = envelope.sha256Hex,
            encryptedPayload = "",
            encryptionIv = "",
            active = true,
            createdAt = now,
            updatedAt = now
        )
        saveFiles(updatedList)
        _files.value = updatedList

        val updatedCfg = _config.value.copy(activeFileId = fileId, updatedAt = now)
        saveConfig(updatedCfg)
        _config.value = updatedCfg
        return Result.success(Unit)
    }

    override suspend fun deleteHostedFile(fileId: String, wasActive: Boolean): Result<Unit> {
        vault.deleteLocalSealedFile(fileId)
        val updatedList = _files.value.filterNot { it.id == fileId }
        saveFiles(updatedList)
        _files.value = updatedList

        if (wasActive) {
            val nextFile = updatedList.firstOrNull()
            val updatedCfg = _config.value.copy(
                activeFileId = nextFile?.id ?: "",
                hostRunning = if (nextFile == null) false else _config.value.hostRunning,
                updatedAt = Timestamp.now()
            )
            saveConfig(updatedCfg)
            _config.value = updatedCfg
        }
        return Result.success(Unit)
    }

    override suspend fun resolveCloudCiphertext(file: HostedFile): String = file.encryptedPayload

    override suspend fun createAccessKey(
        code: String,
        label: String,
        durationMinutes: Long,
        maxDevices: Long
    ): Result<AccessKey> {
        val clean = AccessKeyValidator.normalize(code)
        AccessKeyValidator.validationErrorOrNull(clean)?.let { msg ->
            return Result.failure(IllegalArgumentException(msg))
        }
        if (_accessKeys.value.any { it.code == clean }) {
            return Result.failure(IllegalStateException("Access key '$clean' already exists"))
        }
        val safeDuration = durationMinutes.coerceIn(1L, 525600L)
        val safeDevices = maxDevices.coerceIn(0L, 1000L)
        val created = AccessKey(
            id = clean,
            code = clean,
            createdBy = GUEST_UID,
            label = label.trim().take(80),
            durationMinutes = safeDuration,
            maxDevices = safeDevices,
            boundDevices = emptyList(),
            activatedAtMillis = 0L,
            expiresAtMillis = 0L,
            revoked = false,
            createdAt = Timestamp.now(),
            updatedAt = Timestamp.now()
        )
        val updated = listOf(created) + _accessKeys.value
        saveAccessKeys(updated)
        _accessKeys.value = updated
        return Result.success(created)
    }

    override suspend fun deleteAccessKey(code: String): Result<Unit> {
        val clean = code.trim().uppercase()
        val updated = _accessKeys.value.filterNot { it.code == clean }
        saveAccessKeys(updated)
        _accessKeys.value = updated
        return Result.success(Unit)
    }

    override suspend fun revokeAccessKey(code: String, revoked: Boolean): Result<Unit> {
        val clean = code.trim().uppercase()
        val updated = _accessKeys.value.map {
            if (it.code == clean) it.copy(revoked = revoked, updatedAt = Timestamp.now()) else it
        }
        saveAccessKeys(updated)
        _accessKeys.value = updated
        return Result.success(Unit)
    }

    override suspend fun resetAccessKeyDevices(code: String): Result<Unit> {
        val clean = code.trim().uppercase()
        val updated = _accessKeys.value.map {
            if (it.code == clean) it.copy(boundDevices = emptyList(), updatedAt = Timestamp.now()) else it
        }
        saveAccessKeys(updated)
        _accessKeys.value = updated
        return Result.success(Unit)
    }

    override suspend fun activateAccessKey(rawCode: String, deviceId: String): Result<AccessKeySession> {
        val clean = AccessKeyValidator.normalize(rawCode)
        AccessKeyValidator.validationErrorOrNull(clean)?.let { msg ->
            return Result.failure(IllegalArgumentException(msg))
        }
        val key = _accessKeys.value.firstOrNull { it.code == clean }
            ?: return Result.failure(IllegalArgumentException("Access key '$clean' not found"))
        if (key.revoked) {
            return Result.failure(IllegalStateException("Access key '$clean' has been revoked by Admin"))
        }
        val now = System.currentTimeMillis()
        if (key.expiresAtMillis > 0L && now >= key.expiresAtMillis) {
            return Result.failure(IllegalStateException("Access key '$clean' has expired"))
        }
        val alreadyBound = deviceId in key.boundDevices
        if (!alreadyBound && key.maxDevices > 0L && key.boundDevices.size >= key.maxDevices) {
            return Result.failure(
                IllegalStateException(
                    "Device already full! Limit reached (${key.boundDevices.size}/${key.maxDevices} devices). Ask Admin to reset or increase limit."
                )
            )
        }
        val newActivated = if (key.activatedAtMillis > 0L) key.activatedAtMillis else now
        val newExpires = if (key.expiresAtMillis > 0L) key.expiresAtMillis else now + key.durationMinutes * 60_000L
        val newDevices = if (alreadyBound) key.boundDevices else (key.boundDevices + deviceId)

        val updatedList = _accessKeys.value.map {
            if (it.code == clean) {
                it.copy(
                    boundDevices = newDevices,
                    activatedAtMillis = newActivated,
                    expiresAtMillis = newExpires,
                    updatedAt = Timestamp.now()
                )
            } else {
                it
            }
        }
        saveAccessKeys(updatedList)
        _accessKeys.value = updatedList

        return Result.success(
            AccessKeySession(
                code = key.code,
                label = key.label,
                deviceId = deviceId,
                durationMinutes = key.durationMinutes,
                maxDevices = key.maxDevices,
                boundDevicesCount = newDevices.size,
                activatedAtMillis = newActivated,
                expiresAtMillis = newExpires
            )
        )
    }

    override suspend fun validateSession(code: String, deviceId: String): Result<AccessKeySession> {
        val clean = AccessKeyValidator.normalize(code)
        AccessKeyValidator.validationErrorOrNull(clean)?.let { msg ->
            return Result.failure(IllegalArgumentException(msg))
        }
        val key = _accessKeys.value.firstOrNull { it.code == clean }
            ?: return Result.failure(IllegalStateException("Access key no longer exists"))
        if (key.revoked) {
            return Result.failure(IllegalStateException("Access key revoked"))
        }
        val now = System.currentTimeMillis()
        if (key.expiresAtMillis > 0L && now >= key.expiresAtMillis) {
            return Result.failure(IllegalStateException("Access key expired"))
        }
        // Note: Preserve already-authenticated devices even when Admin resets boundDevices.
        return Result.success(
            AccessKeySession(
                code = key.code,
                label = key.label,
                deviceId = deviceId,
                durationMinutes = key.durationMinutes,
                maxDevices = key.maxDevices,
                boundDevicesCount = key.boundDevices.size,
                activatedAtMillis = key.activatedAtMillis,
                expiresAtMillis = key.expiresAtMillis
            )
        )
    }

    override suspend fun appendLog(level: LogLevel, source: LogSource, message: String): Result<Unit> =
        Result.success(Unit)

    private fun loadConfig(): HostConfig {
        return HostConfig(
            id = "main",
            userId = GUEST_UID,
            operatorName = prefs.getString("operatorName", "SR") ?: "SR",
            nodeName = prefs.getString("nodeName", "SR-NODE-01") ?: "SR-NODE-01",
            onlineConnected = prefs.getBoolean("onlineConnected", true),
            hostRunning = prefs.getBoolean("hostRunning", false),
            vaultLocked = prefs.getBoolean("vaultLocked", false),
            maintenanceMode = prefs.getBoolean("maintenanceMode", false),
            maintenanceMessage = prefs.getString(
                "maintenanceMessage",
                "System under scheduled maintenance by SR"
            ) ?: "System under scheduled maintenance by SR",
            telegramChannelUrl = prefs.getString("telegramChannelUrl", "") ?: "",
            telegramPromptEnabled = prefs.getBoolean("telegramPromptEnabled", false),
            activeFileId = prefs.getString("activeFileId", "") ?: "",
            hostPort = prefs.getLong("hostPort", 8090L),
            autoInstalled = prefs.getBoolean("autoInstalled", false)
        )
    }

    private fun saveConfig(cfg: HostConfig) {
        prefs.edit()
            .putString("operatorName", cfg.operatorName)
            .putString("nodeName", cfg.nodeName)
            .putBoolean("onlineConnected", cfg.onlineConnected)
            .putBoolean("hostRunning", cfg.hostRunning)
            .putBoolean("vaultLocked", cfg.vaultLocked)
            .putBoolean("maintenanceMode", cfg.maintenanceMode)
            .putString("maintenanceMessage", cfg.maintenanceMessage)
            .putString("telegramChannelUrl", cfg.telegramChannelUrl)
            .putBoolean("telegramPromptEnabled", cfg.telegramPromptEnabled)
            .putString("activeFileId", cfg.activeFileId)
            .putLong("hostPort", cfg.hostPort)
            .putBoolean("autoInstalled", cfg.autoInstalled)
            .apply()
    }

    private fun loadFiles(): List<HostedFile> {
        val raw = prefs.getString("hosted_files_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val sec = obj.optLong("updatedAtSec", 0L)
                    add(
                        HostedFile(
                            id = obj.getString("id"),
                            userId = GUEST_UID,
                            fileName = obj.getString("fileName"),
                            mimeType = obj.optString("mimeType", "application/octet-stream"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            sha256Hash = obj.optString("sha256Hash", ""),
                            active = obj.optBoolean("active", false),
                            updatedAt = if (sec > 0L) Timestamp(sec, 0) else null
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveFiles(files: List<HostedFile>) {
        val arr = JSONArray()
        for (f in files) {
            arr.put(
                JSONObject().apply {
                    put("id", f.id)
                    put("fileName", f.fileName)
                    put("mimeType", f.mimeType)
                    put("sizeBytes", f.sizeBytes)
                    put("sha256Hash", f.sha256Hash)
                    put("active", f.active)
                    put("updatedAtSec", f.updatedAt?.seconds ?: (System.currentTimeMillis() / 1000L))
                }
            )
        }
        prefs.edit().putString("hosted_files_json", arr.toString()).apply()
    }

    private fun loadAccessKeys(): List<AccessKey> {
        val raw = prefs.getString("access_keys_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val devArr = obj.optJSONArray("boundDevices")
                    val devices = buildList {
                        if (devArr != null) {
                            for (j in 0 until devArr.length()) {
                                val d = devArr.optString(j)
                                if (d.isNotBlank()) add(d)
                            }
                        }
                    }
                    val createdSec = obj.optLong("createdAtSec", 0L)
                    add(
                        AccessKey(
                            id = obj.getString("code"),
                            code = obj.getString("code"),
                            createdBy = obj.optString("createdBy", GUEST_UID),
                            label = obj.optString("label", ""),
                            durationMinutes = obj.optLong("durationMinutes", 10L),
                            maxDevices = obj.optLong("maxDevices", 1L),
                            boundDevices = devices,
                            activatedAtMillis = obj.optLong("activatedAtMillis", 0L),
                            expiresAtMillis = obj.optLong("expiresAtMillis", 0L),
                            revoked = obj.optBoolean("revoked", false),
                            createdAt = if (createdSec > 0L) Timestamp(createdSec, 0) else null
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveAccessKeys(keys: List<AccessKey>) {
        val arr = JSONArray()
        for (k in keys) {
            arr.put(
                JSONObject().apply {
                    put("code", k.code)
                    put("createdBy", k.createdBy)
                    put("label", k.label)
                    put("durationMinutes", k.durationMinutes)
                    put("maxDevices", k.maxDevices)
                    put("boundDevices", JSONArray(k.boundDevices))
                    put("activatedAtMillis", k.activatedAtMillis)
                    put("expiresAtMillis", k.expiresAtMillis)
                    put("revoked", k.revoked)
                    put("createdAtSec", k.createdAt?.seconds ?: (System.currentTimeMillis() / 1000L))
                }
            )
        }
        prefs.edit().putString("access_keys_json", arr.toString()).apply()
    }

    companion object {
        const val GUEST_UID = "guest_sr"
    }
}
