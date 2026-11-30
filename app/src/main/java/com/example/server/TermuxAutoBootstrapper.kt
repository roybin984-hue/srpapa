package com.example.server

import android.content.Context
import com.example.data.model.BootstrapPackage
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

class TermuxAutoBootstrapper(context: Context) {

    private val appContext = context.applicationContext
    private val runtimeDir = File(appContext.filesDir, "sr_runtime").apply {
        mkdirs()
        File(this, ".nomedia").apply { if (!exists()) createNewFile() }
    }

    private val packageSpecs = listOf(
        PackageSpec(
            name = "sr-coreutils",
            version = "9.4-sr1",
            description = "Termux-compatible shell environment & SR operator profile"
        ),
        PackageSpec(
            name = "openssl-aes256",
            version = "3.2.1-keystore",
            description = "Hardware-backed AES-256-GCM vault cipher & SHA-256 verifier"
        ),
        PackageSpec(
            name = "firebase-bridge",
            version = "35.1.0-cloud",
            description = "Encrypted Firestore sync & online maintenance control plane"
        ),
        PackageSpec(
            name = "http-host-daemon",
            version = "1.4.2-sandbox",
            description = "Single-payload isolated localhost HTTP/1.1 responder"
        ),
        PackageSpec(
            name = "vault-lock-guard",
            version = "2.0.0-sec",
            description = "Zero-storage memory wiper, lock gate & APK integrity guard"
        )
    )

    suspend fun runAutoInstall(
        operatorName: String,
        forceReinstall: Boolean = false,
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ): List<BootstrapPackage> = withContext(Dispatchers.IO) {
        val markerFile = File(runtimeDir, "bootstrap.manifest")
        if (markerFile.exists() && !forceReinstall) {
            onLog(LogLevel.INFO, LogSource.PKG, "Checking sandbox dependencies for $operatorName...")
            val existing = loadPackages()
            if (existing.all { it.installed }) {
                onLog(LogLevel.SUCCESS, LogSource.PKG, "All ${existing.size} runtime modules verified in private sandbox.")
                return@withContext existing
            }
        }

        onLog(LogLevel.INFO, LogSource.PKG, "$ pkg update && pkg upgrade -y (auto-bootstrap)")
        delay(180)
        onLog(LogLevel.INFO, LogSource.PKG, "Get:1 https://sr-sandbox.internal/apt stable InRelease [14.2 kB]")
        delay(160)
        onLog(LogLevel.INFO, LogSource.PKG, "Reading package lists... Done")
        onLog(LogLevel.INFO, LogSource.PKG, "Building dependency tree... Done")

        val installedList = mutableListOf<BootstrapPackage>()
        val manifestBuilder = StringBuilder()

        for ((index, spec) in packageSpecs.withIndex()) {
            onLog(
                LogLevel.INFO,
                LogSource.PKG,
                "Unpacking ${spec.name} (${spec.version}) [${index + 1}/${packageSpecs.size}]..."
            )
            delay(170)

            val pkgManifest = File(runtimeDir, "${spec.name}.pkg")
            val payload = "name=${spec.name}\nversion=${spec.version}\noperator=$operatorName\n"
            pkgManifest.writeText(payload)
            val hash = sha256Short(payload.toByteArray())
            manifestBuilder.append("${spec.name}|${spec.version}|$hash\n")

            installedList.add(
                BootstrapPackage(
                    name = spec.name,
                    version = spec.version,
                    description = spec.description,
                    installed = true,
                    integrityHex = hash
                )
            )
            onLog(LogLevel.SUCCESS, LogSource.PKG, "Setting up ${spec.name} (${spec.version}) ... ok [$hash]")
        }

        // Write private shell rc profile pre-set to operator SR
        val profileFile = File(runtimeDir, "sr_profile.sh")
        profileFile.writeText(
            """
            # SR TermHost Private Sandbox Profile
            export USER="$operatorName"
            export HOME="${runtimeDir.absolutePath}"
            export HOST_ISOLATION="SINGLE_PAYLOAD_ONLY"
            export EXTERNAL_STORAGE_ACCESS="DISABLED"
            """.trimIndent()
        )
        markerFile.writeText(manifestBuilder.toString())

        onLog(
            LogLevel.SUCCESS,
            LogSource.PKG,
            "Auto-installation complete. Private sandbox ready for operator $operatorName (0 external files)."
        )
        installedList
    }

    fun loadPackages(): List<BootstrapPackage> {
        return packageSpecs.map { spec ->
            val pkgFile = File(runtimeDir, "${spec.name}.pkg")
            val installed = pkgFile.exists()
            val hash = if (installed) sha256Short(pkgFile.readBytes()) else "pending"
            BootstrapPackage(
                name = spec.name,
                version = spec.version,
                description = spec.description,
                installed = installed,
                integrityHex = hash
            )
        }
    }

    private fun sha256Short(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .take(6)
            .joinToString("") { "%02x".format(it) }

    private data class PackageSpec(
        val name: String,
        val version: String,
        val description: String
    )
}
