package com.example.data.repository

import android.content.Context
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.security.CryptoVaultManager
import com.example.security.EncryptedEnvelope
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

interface HostDataStore {
    val isGuestMode: Boolean
    fun observeConfig(): Flow<HostConfig?>
    fun observeHostedFiles(): Flow<List<HostedFile>>
    suspend fun ensureDefaultConfig(): Result<Unit>
    suspend fun updateConfigFields(
        operatorName: String? = null,
        nodeName: String? = null,
        onlineConnected: Boolean? = null,
        hostRunning: Boolean? = null,
        vaultLocked: Boolean? = null,
        maintenanceMode: Boolean? = null,
        maintenanceMessage: String? = null,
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

    suspend fun appendLog(level: LogLevel, source: LogSource, message: String): Result<Unit>
}

class FirestoreHostDataStore(
    private val repo: FirestoreHostRepository,
    private val uid: String
) : HostDataStore {
    override val isGuestMode: Boolean = false

    override fun observeConfig(): Flow<HostConfig?> = repo.observeConfig(uid)

    override fun observeHostedFiles(): Flow<List<HostedFile>> = repo.observeHostedFiles(uid)

    override suspend fun ensureDefaultConfig(): Result<Unit> = repo.ensureDefaultConfig(uid)

    override suspend fun updateConfigFields(
        operatorName: String?,
        nodeName: String?,
        onlineConnected: Boolean?,
        hostRunning: Boolean?,
        vaultLocked: Boolean?,
        maintenanceMode: Boolean?,
        maintenanceMessage: String?,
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

    override fun observeConfig(): Flow<HostConfig?> = _config.asStateFlow()

    override fun observeHostedFiles(): Flow<List<HostedFile>> = _files.asStateFlow()

    override suspend fun ensureDefaultConfig(): Result<Unit> {
        val current = _config.value
        saveConfig(current)
        return Result.success(Unit)
    }

    fun seedDefaultPayloadIfEmpty(
        fileName: String,
        mimeType: String,
        plainBytes: ByteArray
    ): Boolean {
        if (_files.value.isNotEmpty()) return false
        val fileId = "sr_runtime_default"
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
            active = true,
            createdAt = now,
            updatedAt = now
        )
        val list = listOf(seeded)
        saveFiles(list)
        _files.value = list
        val updatedCfg = _config.value.copy(activeFileId = fileId, updatedAt = now)
        saveConfig(updatedCfg)
        _config.value = updatedCfg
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
            val updatedCfg = _config.value.copy(
                activeFileId = "",
                hostRunning = false,
                updatedAt = Timestamp.now()
            )
            saveConfig(updatedCfg)
            _config.value = updatedCfg
        }
        return Result.success(Unit)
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

    companion object {
        const val GUEST_UID = "guest_sr"
    }
}
