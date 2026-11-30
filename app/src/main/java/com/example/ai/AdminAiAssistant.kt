package com.example.ai

import android.util.Log
import com.example.data.model.AdminChatMessage
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.SandboxInventory
import com.example.data.model.UiState
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class AdminAiConfigDecision(
    val summary: String,
    val policy: AdminPayloadPolicy,
    val maintenanceMode: Boolean,
    val maintenanceMessage: String
)

/**
 * Gemini AI assistant & auto-configurator powered by Firebase AI Logic (`Firebase.ai`).
 * Lets the Admin inspect uploaded ZIP/script previews, chat in real time, and
 * automatically configure user locks, maintenance mode, and safe auto-run rules.
 */
class AdminAiAssistant {

    private val chatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            systemInstruction = content {
                text(
                    "You are the embedded Admin DevOps AI inside SR TermHost, an Android Termux-style " +
                        "sandbox & encrypted host app (operator identity: SR). Help the admin inspect uploaded " +
                        "ZIP archives or Python/Shell scripts, troubleshoot errors, explain Termux commands, " +
                        "and recommend which user options should be enabled or locked. Reply concisely in " +
                        "clear Hinglish or English matching the admin's language."
                )
            }
        )
    }

    private val policySchema = Schema.obj(
        properties = mapOf(
            "summary" to Schema.string(description = "Short Hinglish/English summary of what was checked and configured"),
            "allowUserStart" to Schema.boolean(description = "Whether regular users can tap START"),
            "allowUserStop" to Schema.boolean(description = "Whether regular users can tap STOP"),
            "allowUserRestart" to Schema.boolean(description = "Whether regular users can tap RESTART"),
            "allowUserShell" to Schema.boolean(description = "Whether regular users can execute Termux shell commands"),
            "allowUserOverlay" to Schema.boolean(description = "Whether regular users can open Floating Mini-Overlay"),
            "allowUserRedeem" to Schema.boolean(description = "Whether regular users can redeem coupons"),
            "autoExtractZip" to Schema.boolean(description = "Whether uploaded ZIP files extract automatically into private sandbox"),
            "autoInstallPackages" to Schema.boolean(description = "Whether Python 3.8-3.13 & pip modules install automatically"),
            "autoStartCycle" to Schema.boolean(description = "Whether 24/7 execution cycle starts automatically"),
            "maintenanceMode" to Schema.boolean(description = "Whether Admin-only Maintenance Mode lock should be active"),
            "maintenanceMessage" to Schema.string(description = "Message shown to users when maintenance mode is active"),
            "customStartupNote" to Schema.string(description = "Optional startup note logged when user starts the payload")
        )
    )

    private val structuredConfigModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = policySchema
            }
        )
    }

    fun streamAdminChat(
        userPrompt: String,
        history: List<AdminChatMessage>,
        inventory: SandboxInventory?,
        currentPolicy: AdminPayloadPolicy,
        maintenanceMode: Boolean
    ): Flow<UiState<String>> = flow {
        emit(UiState.Loading)
        val contextSummary = buildContextBlock(inventory, currentPolicy, maintenanceMode)
        val chatHistory = history.takeLast(8).map { msg ->
            content(if (msg.isUser) "user" else "model") {
                text(msg.text)
            }
        }
        val chat = chatModel.startChat(history = chatHistory)
        val fullPrompt = "$contextSummary\n\nAdmin Request: $userPrompt"
        val accumulated = StringBuilder()

        try {
            withTimeout(60_000L) {
                chat.sendMessageStream(fullPrompt).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        accumulated.append(piece)
                        emit(UiState.Success(accumulated.toString()))
                    }
                }
            }
            if (accumulated.isBlank()) {
                emit(UiState.Error("Gemini returned an empty response."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Admin AI chat timed out", e)
            emit(UiState.Error("AI response timed out after 60 seconds. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Admin AI chat failed", e)
            emit(UiState.Error(e.localizedMessage ?: "Firebase AI request failed."))
        }
    }

    suspend fun autoConfigureFromInstruction(
        instruction: String,
        inventory: SandboxInventory?,
        currentPolicy: AdminPayloadPolicy,
        currentMaintenance: Boolean,
        currentMaintenanceMsg: String
    ): Result<AdminAiConfigDecision> {
        val contextSummary = buildContextBlock(inventory, currentPolicy, currentMaintenance)
        val prompt = """
            Analyze the current SR TermHost payload preview and the Admin's instruction, then return the optimal safe configuration JSON.
            Never turn off delete protection (files must stay protected).
            Current Maintenance Message: "$currentMaintenanceMsg"
            $contextSummary

            Admin Instruction:
            "$instruction"
        """.trimIndent()

        return try {
            val response = withTimeout(60_000L) {
                structuredConfigModel.generateContent(prompt)
            }
            val rawJson = response.text ?: return Result.failure(IllegalStateException("AI returned empty configuration."))
            val json = JSONObject(rawJson)
            val updatedPolicy = AdminPayloadPolicy(
                allowUserStart = json.optBoolean("allowUserStart", currentPolicy.allowUserStart),
                allowUserStop = json.optBoolean("allowUserStop", currentPolicy.allowUserStop),
                allowUserRestart = json.optBoolean("allowUserRestart", currentPolicy.allowUserRestart),
                allowUserShell = json.optBoolean("allowUserShell", currentPolicy.allowUserShell),
                allowUserOverlay = json.optBoolean("allowUserOverlay", currentPolicy.allowUserOverlay),
                allowUserRedeem = json.optBoolean("allowUserRedeem", currentPolicy.allowUserRedeem),
                autoExtractZip = json.optBoolean("autoExtractZip", currentPolicy.autoExtractZip),
                autoInstallPackages = json.optBoolean("autoInstallPackages", currentPolicy.autoInstallPackages),
                autoStartCycle = json.optBoolean("autoStartCycle", currentPolicy.autoStartCycle),
                lockDeleteProtection = true,
                customStartupNote = json.optString("customStartupNote", currentPolicy.customStartupNote).take(140)
            )
            Result.success(
                AdminAiConfigDecision(
                    summary = json.optString("summary", "AI configuration applied safely."),
                    policy = updatedPolicy,
                    maintenanceMode = json.optBoolean("maintenanceMode", currentMaintenance),
                    maintenanceMessage = json.optString("maintenanceMessage", currentMaintenanceMsg)
                        .ifBlank { currentMaintenanceMsg }
                        .take(200)
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI auto-configure timed out", e)
            Result.failure(IllegalStateException("AI auto-configure timed out after 60 seconds."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI auto-configure failed", e)
            Result.failure(e)
        }
    }

    private fun buildContextBlock(
        inventory: SandboxInventory?,
        policy: AdminPayloadPolicy,
        maintenanceMode: Boolean
    ): String {
        val fileTree = inventory?.files?.take(20)?.joinToString("\n") {
            " - ${it.relativePath} (${it.sizeBytes} B)"
        } ?: " (none)"
        return """
            [PAYLOAD PREVIEW]
            Source File: ${inventory?.sourceFileName ?: "none"} (ZIP=${inventory?.isZip ?: false}, Files=${inventory?.extractedCount ?: 0})
            Entrypoint: ${inventory?.entryPoint ?: "none"}
            Workspace: ${inventory?.workspacePath ?: "~/sr-sandbox"}
            Extracted Tree:
            $fileTree
            Code Preview:
            ${inventory?.previewSnippet?.take(800) ?: "(empty)"}

            [CURRENT USER POLICY]
            maintenanceMode=$maintenanceMode, allowUserStart=${policy.allowUserStart}, allowUserStop=${policy.allowUserStop}, allowUserRestart=${policy.allowUserRestart}, allowUserShell=${policy.allowUserShell}, allowUserOverlay=${policy.allowUserOverlay}, allowUserRedeem=${policy.allowUserRedeem}, autoExtractZip=${policy.autoExtractZip}, autoInstallPackages=${policy.autoInstallPackages}, autoStartCycle=${policy.autoStartCycle}
        """.trimIndent()
    }

    companion object {
        private const val TAG = "AdminAiAssistant"
    }
}
