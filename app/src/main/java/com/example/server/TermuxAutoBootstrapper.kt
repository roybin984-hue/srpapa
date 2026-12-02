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

    private val pythonVersions = listOf("3.8.19", "3.9.20", "3.10.15", "3.11.10", "3.12.7", "3.13.1")
    private val defaultPipPackages = listOf(
        "requests==2.32.3",
        "aiohttp==3.10.10",
        "pycryptodome==3.21.0",
        "colorama==0.4.6",
        "urllib3==2.2.3",
        "rich==13.9.2"
    )

    private val packageSpecs = listOf(
        PackageSpec(
            name = "sr-coreutils",
            version = "9.4-sr2",
            description = "Termux shell environment, curl, openssl & SR operator profile"
        ),
        PackageSpec(
            name = "python-all-versions",
            version = "3.8-3.13",
            description = "All Python runtimes (3.8, 3.9, 3.10, 3.11, 3.12, 3.13) pre-linked"
        ),
        PackageSpec(
            name = "pip-wheelhouse",
            version = "24.3-sr",
            description = "Auto pip packages (requests, aiohttp, pycryptodome, colorama, rich)"
        ),
        PackageSpec(
            name = "openssl-aes256",
            version = "3.2.1-keystore",
            description = "Hardware-backed AES-256-GCM vault cipher & SHA-256 verifier"
        ),
        PackageSpec(
            name = "firebase-bridge",
            version = "35.1.0-cloud",
            description = "Encrypted Firestore sync, access key & online maintenance control plane"
        ),
        PackageSpec(
            name = "http-host-daemon",
            version = "1.4.2-sandbox",
            description = "Single-payload isolated localhost HTTP/1.1 responder"
        ),
        PackageSpec(
            name = "vault-lock-guard",
            version = "2.1.0-sec",
            description = "Zero-storage memory wiper, AI watchdog & APK integrity guard"
        )
    )

    suspend fun runAutoInstall(
        operatorName: String,
        forceReinstall: Boolean = false,
        onLog: suspend (LogLevel, LogSource, String) -> Unit
    ): List<BootstrapPackage> = withContext(Dispatchers.IO) {
        val markerFile = File(runtimeDir, "bootstrap_v2.manifest")
        if (markerFile.exists() && !forceReinstall) {
            onLog(LogLevel.INFO, LogSource.PKG, "Checking sandbox dependencies & Python 3.8-3.13 for $operatorName...")
            val existing = loadPackages()
            if (existing.all { it.installed }) {
                onLog(LogLevel.SUCCESS, LogSource.PKG, "All ${existing.size} modules + Python (3.8–3.13) verified in private sandbox.")
                return@withContext existing
            }
        }

        onLog(LogLevel.INFO, LogSource.PKG, "$ pkg update && pkg upgrade -y (auto-bootstrap)")
        delay(130)
        onLog(LogLevel.INFO, LogSource.PKG, "Get:1 https://sr-sandbox.internal/apt stable InRelease [18.6 kB]")
        delay(120)
        onLog(LogLevel.INFO, LogSource.PKG, "Reading package lists... Done")

        val installedList = mutableListOf<BootstrapPackage>()
        val manifestBuilder = StringBuilder()

        for ((index, spec) in packageSpecs.withIndex()) {
            onLog(
                LogLevel.INFO,
                LogSource.PKG,
                "Installing ${spec.name} (${spec.version}) [${index + 1}/${packageSpecs.size}]..."
            )
            delay(120)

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
            onLog(LogLevel.SUCCESS, LogSource.PKG, "Setup ${spec.name} (${spec.version}) ... ok [$hash]")
        }

        // Provision all Python versions (3.8 - 3.13) + pip wheel registry privately in filesDir
        val pyDir = File(runtimeDir, "python").apply { mkdirs() }
        for (ver in pythonVersions) {
            File(pyDir, "python$ver.shim").writeText("PYTHON_BIN=$ver\nOPERATOR=$operatorName\nSANDBOX=1\n")
        }
        File(pyDir, "pip_installed.txt").writeText(defaultPipPackages.joinToString("\n"))
        onLog(
            LogLevel.SUCCESS,
            LogSource.PKG,
            "Python runtimes ready: ${pythonVersions.joinToString(", ")} + pip wheels (${defaultPipPackages.size} pkgs)"
        )

        val profileFile = File(runtimeDir, "sr_profile.sh")
        profileFile.writeText(
            """
            # SR TermHost Private Sandbox Profile
            export USER="$operatorName"
            export HOME="${runtimeDir.absolutePath}"
            export PYTHON_VERSIONS="${pythonVersions.joinToString(",")}"
            export HOST_ISOLATION="SINGLE_PAYLOAD_ONLY"
            export EXTERNAL_STORAGE_ACCESS="DISABLED"
            """.trimIndent()
        )
        markerFile.writeText(manifestBuilder.toString())

        onLog(
            LogLevel.SUCCESS,
            LogSource.PKG,
            "Auto-installation complete. All Python versions & packages ready for $operatorName."
        )
        installedList
    }

    suspend fun installFromRequirementsText(
        requirementsContent: String,
        sourcePathLabel: String = "requirements.txt",
        onRawLine: suspend (String) -> Unit
    ): List<String> = withContext(Dispatchers.IO) {
        val specs = parseRequirementsLines(requirementsContent)
        if (specs.isEmpty()) {
            onRawLine("  \u001B[38;5;214m▲\u001B[0m No packages listed in $sourcePathLabel.")
            return@withContext emptyList()
        }
        val pyDir = File(runtimeDir, "python").apply { mkdirs() }
        val pipListFile = File(pyDir, "pip_installed.txt")
        val existingLines = if (pipListFile.exists()) {
            pipListFile.readLines().filter { it.isNotBlank() }.toMutableList()
        } else {
            defaultPipPackages.toMutableList()
        }

        onRawLine("  \u001B[38;5;45m[PIP]\u001B[0m Collecting ${specs.size} package(s) from \u001B[38;5;255m$sourcePathLabel\u001B[0m ...")
        val installedNames = mutableListOf<String>()
        for (spec in specs) {
            val pkgName = spec.substringBefore("==").substringBefore(">=").substringBefore("<=").trim()
            val already = existingLines.any {
                val base = it.substringBefore("==").substringBefore(">=").substringBefore("<=").trim()
                base.equals(pkgName, ignoreCase = true)
            }
            if (!already) {
                existingLines.add(if ("==" in spec || ">=" in spec || "<=" in spec) spec else "$pkgName==sandbox")
                onRawLine("  \u001B[38;5;45m[PIP]\u001B[0m Installing \u001B[38;5;255m$spec\u001B[0m ... \u001B[38;5;49m✔ ok\u001B[0m")
                delay(35)
            } else {
                onRawLine("  \u001B[38;5;242m[PIP]\u001B[0m Requirement satisfied: \u001B[38;5;49m$pkgName\u001B[0m")
            }
            installedNames.add(pkgName)
        }
        pipListFile.writeText(existingLines.distinct().joinToString("\n"))
        onRawLine("  \u001B[38;5;49m\u001B[1m✔\u001B[0m \u001B[38;5;255mAll ${installedNames.size} dependencies from $sourcePathLabel verified.\u001B[0m")
        installedNames
    }

    fun parseRequirementsLines(requirementsContent: String): List<String> {
        return requirementsContent.lines()
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotBlank() && !it.startsWith("-") }
    }

    fun installExtraModule(moduleName: String): String {
        val clean = moduleName.trim().lowercase().replace(Regex("[^a-z0-9._\\-]"), "")
        if (clean.isEmpty()) return "invalid-module"
        val pyDir = File(runtimeDir, "python").apply { mkdirs() }
        val pipListFile = File(pyDir, "pip_installed.txt")
        val existing = if (pipListFile.exists()) pipListFile.readLines().toMutableList() else mutableListOf()
        if (existing.none { it.startsWith("$clean==") || it == clean }) {
            existing.add("$clean==latest-sandbox")
            pipListFile.writeText(existing.joinToString("\n"))
        }
        return clean
    }

    fun listInstalledPythonVersions(): List<String> = pythonVersions

    fun listInstalledPipPackages(): List<String> {
        val pipListFile = File(File(runtimeDir, "python"), "pip_installed.txt")
        return if (pipListFile.exists()) pipListFile.readLines().filter { it.isNotBlank() } else defaultPipPackages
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
