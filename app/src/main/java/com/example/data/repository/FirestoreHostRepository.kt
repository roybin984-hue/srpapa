package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.AccessKey
import com.example.data.model.AccessKeySession
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.data.model.TerminalLogEntry
import com.example.security.AccessKeyValidator
import com.example.security.EncryptedEnvelope
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException

class FirestoreHostRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun observeConfig(userId: String): Flow<HostConfig?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val docPath = "users/$uid/config/$CONFIG_DOC_ID"
        emitAll(
            db.collection("users").document(uid)
                .collection("config").document(CONFIG_DOC_ID)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        HostConfig::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, docPath)
                    }
                    throw error
                }
        )
    }

    fun observeHostedFiles(userId: String): Flow<List<HostedFile>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val userPath = "users/$uid/hostedFiles"
        val userFilesFlow = db.collection("users").document(uid)
            .collection("hostedFiles")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    HostedFile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, userPath)
                }
                throw error
            }

        val sharedFilesFlow = db.collection("sharedPayloads")
            .snapshots()
            .map { snapshot ->
                snapshot.documents.mapNotNull { doc ->
                    val uploadedBy = doc.getString("uploadedBy") ?: return@mapNotNull null
                    HostedFile(
                        id = doc.id,
                        userId = uploadedBy,
                        fileName = doc.getString("fileName") ?: "payload.zip",
                        mimeType = doc.getString("mimeType") ?: "application/octet-stream",
                        sizeBytes = (doc.get("sizeBytes") as? Number)?.toLong() ?: 0L,
                        sha256Hash = doc.getString("sha256Hash") ?: "",
                        encryptedPayload = doc.getString("encryptedPayload") ?: "",
                        encryptionIv = doc.getString("encryptionIv") ?: "",
                        active = doc.getBoolean("active") ?: true,
                        createdAt = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
                        updatedAt = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    )
                }
            }
            .catch { error ->
                if (error is CancellationException) throw error
                emit(emptyList())
            }

        emitAll(
            combine(sharedFilesFlow, userFilesFlow) { shared, personal ->
                (shared + personal)
                    .distinctBy { it.id }
                    .sortedByDescending { it.updatedAt?.seconds ?: 0L }
            }
        )
    }

    fun observeAccessKeys(userId: String): Flow<List<AccessKey>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val path = "accessKeys"
        emitAll(
            db.collection("accessKeys")
                .whereEqualTo("createdBy", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AccessKey::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeLogs(userId: String): Flow<List<TerminalLogEntry>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val path = "users/$uid/logs"
        emitAll(
            db.collection("users").document(uid)
                .collection("logs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(60)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TerminalLogEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).reversed()
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureDefaultConfig(userId: String): Result<Unit> {
        val docPath = "users/$userId/config/$CONFIG_DOC_ID"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val ref = db.collection("users").document(uid)
                .collection("config").document(CONFIG_DOC_ID)
            val snap = ref.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "operatorName" to "SR",
                    "nodeName" to "SR-NODE-01",
                    "onlineConnected" to true,
                    "hostRunning" to false,
                    "vaultLocked" to false,
                    "maintenanceMode" to false,
                    "maintenanceMessage" to "System under scheduled maintenance by SR",
                    "telegramChannelUrl" to "",
                    "telegramPromptEnabled" to false,
                    "activeFileId" to "",
                    "hostPort" to 8090L,
                    "autoInstalled" to false,
                    "credits" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConfigFields(
        userId: String,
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
    ): Result<Unit> {
        val docPath = "users/$userId/config/$CONFIG_DOC_ID"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            operatorName?.let { updates["operatorName"] = it.trim().ifEmpty { "SR" }.take(50) }
            nodeName?.let { updates["nodeName"] = it.trim().ifEmpty { "SR-NODE-01" }.take(64) }
            onlineConnected?.let { updates["onlineConnected"] = it }
            hostRunning?.let { updates["hostRunning"] = it }
            vaultLocked?.let { updates["vaultLocked"] = it }
            maintenanceMode?.let { updates["maintenanceMode"] = it }
            maintenanceMessage?.let { updates["maintenanceMessage"] = it.trim().take(200) }
            telegramChannelUrl?.let { updates["telegramChannelUrl"] = it.trim().take(200) }
            telegramPromptEnabled?.let { updates["telegramPromptEnabled"] = it }
            activeFileId?.let { updates["activeFileId"] = it.take(128) }
            hostPort?.let {
                require(it in 1024L..65535L) { "Port must be between 1024 and 65535" }
                updates["hostPort"] = it
            }
            autoInstalled?.let { updates["autoInstalled"] = it }

            val ref = db.collection("users").document(uid)
                .collection("config").document(CONFIG_DOC_ID)
            try {
                ref.update(updates).await()
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                    ensureDefaultConfig(uid).getOrThrow()
                    ref.update(updates).await()
                } else {
                    throw e
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun uploadAndActivateFile(
        userId: String,
        fileId: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        envelope: EncryptedEnvelope,
        existingFileIdsToDeactivate: List<String>
    ): Result<Unit> {
        val isShared = fileId.startsWith(SHARED_PREFIX)
        val docPath = if (isShared) "sharedPayloads/$fileId" else "users/$userId/hostedFiles/$fileId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(fileId.matches(ID_REGEX)) { "Invalid file ID format" }
            require(fileName.isNotBlank() && fileName.length <= 128) { "Invalid filename length" }
            require(sizeBytes in 0L..MAX_UPLOAD_BYTES) { "File exceeds 10 MB encrypted vault limit" }
            require(envelope.ciphertextBase64.isNotEmpty()) { "Encrypted payload is empty" }
            require(envelope.sha256Hex.length == 64) { "Invalid SHA-256 digest" }

            ensureDefaultConfig(uid).getOrThrow()

            val targetCol = if (isShared) {
                db.collection("sharedPayloads")
            } else {
                db.collection("users").document(uid).collection("hostedFiles")
            }
            val fileDocRef = targetCol.document(fileId)
            val isChunked = envelope.ciphertextBase64.length > INLINE_CIPHER_MAX_CHARS
            val ownerFieldName = if (isShared) "uploadedBy" else "userId"

            if (isChunked) {
                val chunks = envelope.ciphertextBase64.chunked(CHUNK_SIZE_CHARS)
                chunks.chunked(20).forEachIndexed { batchIdx, group ->
                    val chunkBatch = db.batch()
                    group.forEachIndexed { offset, chunkData ->
                        val index = batchIdx * 20 + offset
                        val chunkId = "chunk_${index.toString().padStart(4, '0')}"
                        chunkBatch.set(
                            fileDocRef.collection("chunks").document(chunkId),
                            mapOf(
                                ownerFieldName to uid,
                                "fileId" to fileId,
                                "chunkIndex" to index.toLong(),
                                "data" to chunkData
                            )
                        )
                    }
                    chunkBatch.commit().await()
                }
            }

            val prevSharedDocs = if (isShared) {
                runCatching {
                    db.collection("sharedPayloads")
                        .whereEqualTo("uploadedBy", uid)
                        .get()
                        .await()
                        .documents
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            val batch = db.batch()

            if (isShared) {
                for (oldDoc in prevSharedDocs) {
                    if (oldDoc.id != fileId && oldDoc.getBoolean("active") == true) {
                        batch.update(
                            oldDoc.reference,
                            mapOf("active" to false, "updatedAt" to FieldValue.serverTimestamp())
                        )
                    }
                }
            } else {
                val personalCol = db.collection("users").document(uid).collection("hostedFiles")
                for (oldId in existingFileIdsToDeactivate) {
                    if (oldId != fileId && oldId.matches(ID_REGEX) && !oldId.startsWith(SHARED_PREFIX)) {
                        batch.update(
                            personalCol.document(oldId),
                            mapOf("active" to false, "updatedAt" to FieldValue.serverTimestamp())
                        )
                    }
                }
            }

            val payload = mapOf(
                ownerFieldName to uid,
                "fileName" to fileName.trim().take(128),
                "mimeType" to mimeType.ifBlank { "application/octet-stream" }.take(128),
                "sizeBytes" to sizeBytes,
                "sha256Hash" to envelope.sha256Hex,
                "encryptedPayload" to if (isChunked) CHUNKED_MARKER else envelope.ciphertextBase64,
                "encryptionIv" to envelope.ivBase64,
                "active" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            batch.set(fileDocRef, payload)

            val configRef = db.collection("users").document(uid)
                .collection("config").document(CONFIG_DOC_ID)
            batch.update(
                configRef,
                mapOf(
                    "activeFileId" to fileId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun resolveCloudCiphertext(userId: String, file: HostedFile): String {
        if (file.encryptedPayload != CHUNKED_MARKER) return file.encryptedPayload
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val docRef = if (file.id.startsWith(SHARED_PREFIX)) {
            db.collection("sharedPayloads").document(file.id)
        } else {
            db.collection("users").document(uid).collection("hostedFiles").document(file.id)
        }
        val snap = docRef.collection("chunks")
            .orderBy("chunkIndex", Query.Direction.ASCENDING)
            .get()
            .await()
        return snap.documents.joinToString(separator = "") { it.getString("data") ?: "" }
    }

    suspend fun deleteHostedFile(userId: String, fileId: String, wasActive: Boolean): Result<Unit> {
        val isShared = fileId.startsWith(SHARED_PREFIX)
        val docPath = if (isShared) "sharedPayloads/$fileId" else "users/$userId/hostedFiles/$fileId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(fileId.matches(ID_REGEX)) { "Invalid file ID" }

            val fileRef = if (isShared) {
                db.collection("sharedPayloads").document(fileId)
            } else {
                db.collection("users").document(uid).collection("hostedFiles").document(fileId)
            }
            val chunkDocs = fileRef.collection("chunks").get().await().documents
            if (chunkDocs.isNotEmpty()) {
                chunkDocs.chunked(25).forEach { group ->
                    val chunkBatch = db.batch()
                    group.forEach { chunkBatch.delete(it.reference) }
                    chunkBatch.commit().await()
                }
            }

            val batch = db.batch()
            batch.delete(fileRef)

            if (wasActive) {
                val configRef = db.collection("users").document(uid)
                    .collection("config").document(CONFIG_DOC_ID)
                batch.update(
                    configRef,
                    mapOf(
                        "activeFileId" to "",
                        "hostRunning" to false,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createAccessKey(
        userId: String,
        code: String,
        label: String,
        durationMinutes: Long,
        maxDevices: Long
    ): Result<AccessKey> {
        val cleanCode = AccessKeyValidator.normalize(code)
        val docPath = "accessKeys/$cleanCode"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            AccessKeyValidator.validationErrorOrNull(cleanCode)?.let { msg ->
                return Result.failure(IllegalArgumentException(msg))
            }
            require(durationMinutes in 1L..525600L) { "Duration must be 1..525600 minutes" }
            require(maxDevices in 0L..1000L) { "Device limit must be 0..1000 (0 = unlimited)" }

            val cleanLabel = label.trim().take(80)
            val payload = mapOf(
                "code" to cleanCode,
                "createdBy" to uid,
                "label" to cleanLabel,
                "durationMinutes" to durationMinutes,
                "maxDevices" to maxDevices,
                "boundDevices" to emptyList<String>(),
                "activatedAtMillis" to 0L,
                "expiresAtMillis" to 0L,
                "revoked" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("accessKeys").document(cleanCode).set(payload).await()
            Result.success(
                AccessKey(
                    id = cleanCode,
                    code = cleanCode,
                    createdBy = uid,
                    label = cleanLabel,
                    durationMinutes = durationMinutes,
                    maxDevices = maxDevices,
                    boundDevices = emptyList(),
                    activatedAtMillis = 0L,
                    expiresAtMillis = 0L,
                    revoked = false
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteAccessKey(userId: String, code: String): Result<Unit> {
        val cleanCode = code.trim().uppercase()
        val docPath = "accessKeys/$cleanCode"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            db.collection("accessKeys").document(cleanCode).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun revokeAccessKey(userId: String, code: String, revoked: Boolean): Result<Unit> {
        val cleanCode = code.trim().uppercase()
        val docPath = "accessKeys/$cleanCode"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            db.collection("accessKeys").document(cleanCode)
                .update(
                    mapOf(
                        "revoked" to revoked,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun resetAccessKeyDevices(userId: String, code: String): Result<Unit> {
        val cleanCode = code.trim().uppercase()
        val docPath = "accessKeys/$cleanCode"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            db.collection("accessKeys").document(cleanCode)
                .update(
                    mapOf(
                        "boundDevices" to emptyList<String>(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun activateAccessKey(userId: String, rawCode: String, deviceId: String): Result<AccessKeySession> {
        val cleanCode = AccessKeyValidator.normalize(rawCode)
        val docPath = "accessKeys/$cleanCode"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            AccessKeyValidator.validationErrorOrNull(cleanCode)?.let { msg ->
                return Result.failure(IllegalArgumentException(msg))
            }

            val keyRef = db.collection("accessKeys").document(cleanCode)
            val session = db.runTransaction { tx ->
                val snap = tx.get(keyRef)
                if (!snap.exists()) {
                    throw IllegalArgumentException("Access key '$cleanCode' not found")
                }
                val key = snap.toObject(AccessKey::class.java)
                    ?: throw IllegalStateException("Invalid access key record")

                if (key.revoked) {
                    throw IllegalStateException("Access key '$cleanCode' has been revoked by Admin")
                }
                val now = System.currentTimeMillis()
                if (key.expiresAtMillis > 0L && now >= key.expiresAtMillis) {
                    throw IllegalStateException("Access key '$cleanCode' has expired")
                }

                val alreadyBound = deviceId in key.boundDevices
                if (!alreadyBound && key.maxDevices > 0L && key.boundDevices.size >= key.maxDevices) {
                    throw IllegalStateException(
                        "Device already full! Limit reached (${key.boundDevices.size}/${key.maxDevices} devices). Ask Admin to reset or increase limit."
                    )
                }

                val activatedAt = if (key.activatedAtMillis > 0L) key.activatedAtMillis else now
                val expiresAt = if (key.expiresAtMillis > 0L) {
                    key.expiresAtMillis
                } else {
                    now + key.durationMinutes * 60_000L
                }
                val newDevices = if (alreadyBound) key.boundDevices else key.boundDevices + deviceId

                tx.update(
                    keyRef,
                    mapOf(
                        "boundDevices" to newDevices,
                        "activatedAtMillis" to activatedAt,
                        "expiresAtMillis" to expiresAt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )

                AccessKeySession(
                    code = key.code,
                    label = key.label,
                    deviceId = deviceId,
                    durationMinutes = key.durationMinutes,
                    maxDevices = key.maxDevices,
                    boundDevicesCount = newDevices.size,
                    activatedAtMillis = activatedAt,
                    expiresAtMillis = expiresAt
                )
            }.await()

            Result.success(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.WRITE, docPath)
            }
            Result.failure(e)
        }
    }

    suspend fun validateSession(userId: String, code: String, deviceId: String): Result<AccessKeySession> {
        val cleanCode = AccessKeyValidator.normalize(code)
        val docPath = "accessKeys/$cleanCode"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            AccessKeyValidator.validationErrorOrNull(cleanCode)?.let { msg ->
                return Result.failure(IllegalArgumentException(msg))
            }
            val snap = db.collection("accessKeys").document(cleanCode).get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("Access key deleted"))
            }
            val key = snap.toObject(AccessKey::class.java)
                ?: return Result.failure(IllegalStateException("Invalid key record"))
            if (key.revoked) {
                return Result.failure(IllegalStateException("Access key revoked by Admin"))
            }
            val now = System.currentTimeMillis()
            if (key.expiresAtMillis > 0L && now >= key.expiresAtMillis) {
                return Result.failure(IllegalStateException("Access key expired"))
            }
            // Note: Do NOT log out already-authenticated devices if Admin cleared boundDevices via Reset.
            Result.success(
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    suspend fun appendLog(
        userId: String,
        level: LogLevel,
        source: LogSource,
        message: String
    ): Result<Unit> {
        val logsPath = "users/$userId/logs"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val cleanMessage = message.trim().ifEmpty { "(empty)" }.take(500)
            val docRef = db.collection("users").document(uid).collection("logs").document()
            val payload = mapOf(
                "userId" to uid,
                "level" to level.name,
                "source" to source.name,
                "message" to cleanMessage,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, logsPath)
            Result.failure(e)
        }
    }

    companion object {
        const val CONFIG_DOC_ID = "main"
        const val MAX_UPLOAD_BYTES = 10L * 1024L * 1024L
        private const val INLINE_CIPHER_MAX_CHARS = 700_000
        private const val CHUNK_SIZE_CHARS = 500_000
        private const val CHUNKED_MARKER = "CHUNKED"
        private const val SHARED_PREFIX = "shared_"
        private val ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
    }
}
