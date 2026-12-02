package com.example.data.repository

import android.content.Context
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.LockedPromptRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists Admin Preview & Lock rules (user controls/commands, locked prompt/name values,
 * locked menu step, admin-injected workspace files, Telegram maintenance prompt settings,
 * and permanent delete protection).
 */
class AdminPolicyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("sr_admin_policy", Context.MODE_PRIVATE)
    private val _policy = MutableStateFlow(load())
    val policy: StateFlow<AdminPayloadPolicy> = _policy.asStateFlow()

    fun update(transform: (AdminPayloadPolicy) -> AdminPayloadPolicy) {
        val updated = transform(_policy.value).copy(lockDeleteProtection = true)
        save(updated)
        _policy.value = updated
    }

    fun setPolicy(newPolicy: AdminPayloadPolicy) {
        val safe = newPolicy.copy(lockDeleteProtection = true)
        save(safe)
        _policy.value = safe
    }

    private fun load(): AdminPayloadPolicy = AdminPayloadPolicy(
        allowUserStart = prefs.getBoolean("allowUserStart", true),
        allowUserStop = prefs.getBoolean("allowUserStop", true),
        allowUserRestart = prefs.getBoolean("allowUserRestart", true),
        allowUserShell = prefs.getBoolean("allowUserShell", true),
        allowUserOverlay = prefs.getBoolean("allowUserOverlay", true),
        autoExtractZip = prefs.getBoolean("autoExtractZip", true),
        autoInstallPackages = prefs.getBoolean("autoInstallPackages", true),
        autoStartCycle = prefs.getBoolean("autoStartCycle", true),
        lockDeleteProtection = true,
        customStartupNote = prefs.getString("customStartupNote", "") ?: "",
        lockIdentityPrompt = prefs.getBoolean("lockIdentityPrompt", true),
        lockedIdentityValue = (prefs.getString("lockedIdentityValue", "SR") ?: "SR").ifBlank { "SR" },
        lockedMenuOption = prefs.getString("lockedMenuOption", "") ?: "",
        promptRules = parsePromptRules(prefs.getString("promptRulesJson", null)),
        adminAddedFiles = parseAddedFiles(prefs.getString("adminAddedFilesJson", null)),
        telegramChannelUrl = prefs.getString("telegramChannelUrl", "") ?: "",
        telegramPromptEnabled = prefs.getBoolean("telegramPromptEnabled", false)
    )

    private fun save(p: AdminPayloadPolicy) {
        prefs.edit()
            .putBoolean("allowUserStart", p.allowUserStart)
            .putBoolean("allowUserStop", p.allowUserStop)
            .putBoolean("allowUserRestart", p.allowUserRestart)
            .putBoolean("allowUserShell", p.allowUserShell)
            .putBoolean("allowUserOverlay", p.allowUserOverlay)
            .putBoolean("autoExtractZip", p.autoExtractZip)
            .putBoolean("autoInstallPackages", p.autoInstallPackages)
            .putBoolean("autoStartCycle", p.autoStartCycle)
            .putBoolean("lockDeleteProtection", true)
            .putString("customStartupNote", p.customStartupNote)
            .putBoolean("lockIdentityPrompt", p.lockIdentityPrompt)
            .putString("lockedIdentityValue", p.lockedIdentityValue.ifBlank { "SR" })
            .putString("lockedMenuOption", p.lockedMenuOption)
            .putString("promptRulesJson", serializePromptRules(p.promptRules))
            .putString("adminAddedFilesJson", serializeAddedFiles(p.adminAddedFiles))
            .putString("telegramChannelUrl", p.telegramChannelUrl.trim().take(200))
            .putBoolean("telegramPromptEnabled", p.telegramPromptEnabled)
            .apply()
    }

    private fun parsePromptRules(raw: String?): List<LockedPromptRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pat = o.optString("promptPattern", "").trim()
                    val valStr = o.optString("lockedValue", "")
                    if (pat.isNotEmpty()) {
                        add(
                            LockedPromptRule(
                                id = o.optString("id", "rule_$i"),
                                promptPattern = pat,
                                lockedValue = valStr,
                                isLocked = o.optBoolean("isLocked", true)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializePromptRules(rules: List<LockedPromptRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("promptPattern", r.promptPattern)
                    put("lockedValue", r.lockedValue)
                    put("isLocked", r.isLocked)
                }
            )
        }
        return arr.toString()
    }

    private fun parseAddedFiles(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, obj.optString(k, ""))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun serializeAddedFiles(files: Map<String, String>): String {
        val obj = JSONObject()
        for ((k, v) in files) {
            obj.put(k, v)
        }
        return obj.toString()
    }
}
