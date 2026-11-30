package com.example.data.repository

import android.content.Context
import com.example.data.model.AdminPayloadPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists Admin Preview & Lock rules (which user controls/commands are enabled vs locked,
 * auto ZIP extraction, auto-start cycle, and permanent delete protection).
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
        allowUserRedeem = prefs.getBoolean("allowUserRedeem", true),
        autoExtractZip = prefs.getBoolean("autoExtractZip", true),
        autoInstallPackages = prefs.getBoolean("autoInstallPackages", true),
        autoStartCycle = prefs.getBoolean("autoStartCycle", true),
        lockDeleteProtection = true,
        customStartupNote = prefs.getString("customStartupNote", "") ?: ""
    )

    private fun save(p: AdminPayloadPolicy) {
        prefs.edit()
            .putBoolean("allowUserStart", p.allowUserStart)
            .putBoolean("allowUserStop", p.allowUserStop)
            .putBoolean("allowUserRestart", p.allowUserRestart)
            .putBoolean("allowUserShell", p.allowUserShell)
            .putBoolean("allowUserOverlay", p.allowUserOverlay)
            .putBoolean("allowUserRedeem", p.allowUserRedeem)
            .putBoolean("autoExtractZip", p.autoExtractZip)
            .putBoolean("autoInstallPackages", p.autoInstallPackages)
            .putBoolean("autoStartCycle", p.autoStartCycle)
            .putBoolean("lockDeleteProtection", true)
            .putString("customStartupNote", p.customStartupNote)
            .apply()
    }
}
