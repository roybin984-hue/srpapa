package com.example

import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.LockedPromptRule
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.server.BundledPayloadPackager
import com.example.server.LocalHostServer
import com.example.server.MountedPayload
import com.example.server.TermuxSandboxManager
import com.example.server.TermuxScriptRunner
import com.example.ui.HostViewModel
import com.example.ui.components.normalizeTelegramUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExampleUnitTest {

    @Test
    fun `local host server enforces sole payload, lock 423, and maintenance 503`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = LocalHostServer(scope) { _, _, _ -> }
        try {
            val port = server.start(0)
            val content = "SR_ENCRYPTED_PAYLOAD".toByteArray()
            server.mountPayload(
                MountedPayload(
                    fileId = "f1",
                    fileName = "payload.txt",
                    mimeType = "text/plain",
                    bytes = content,
                    sha256Hex = "a".repeat(64)
                )
            )

            val okProbe = server.probeEndpoint()
            assertEquals(200, okProbe.httpStatus)
            assertEquals("SR_ENCRYPTED_PAYLOAD", okProbe.bodyPreview)

            val otherConn = (URL("http://127.0.0.1:$port/secret").openConnection() as HttpURLConnection)
            assertEquals(404, otherConn.responseCode)
            otherConn.disconnect()

            server.maintenanceMode = true
            val maintProbe = server.probeEndpoint()
            assertEquals(503, maintProbe.httpStatus)
            server.maintenanceMode = false

            server.vaultLocked = true
            val lockProbe = server.probeEndpoint()
            assertEquals(423, lockProbe.httpStatus)
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun `termux script runner parses numbered options and auto enters locked SR identity`() = runBlocking {
        val script = """
            #!/data/data/com.termux/files/usr/bin/bash
            [1] India (IN-MUM)
            [2] United States (US-EAST)
            3) Singapore (SG-01)
            Enter your name:
            echo "Welcome ${'$'}NAME"
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val plan = TermuxScriptRunner.analyzeFileForRunner("country_bot.sh", script)
        assertEquals(3, plan.menuOptions.size)
        assertEquals("1", plan.menuOptions[0].number)
        assertEquals("India (IN-MUM)", plan.menuOptions[0].label)
        assertEquals("3", plan.menuOptions[2].number)
        assertEquals("Singapore (SG-01)", plan.menuOptions[2].label)
        assertTrue(plan.detectedNamePrompts.any { it.contains("Enter your name", ignoreCase = true) })

        val logged = mutableListOf<Triple<LogLevel, LogSource, String>>()
        TermuxScriptRunner.completeWithChoice(plan, plan.menuOptions[0]) { lvl, src, msg ->
            logged.add(Triple(lvl, src, msg))
        }

        assertTrue(logged.any { it.third.contains("[AUTO-ENTER] Locked Identity = 'SR'") })
        assertTrue(logged.any { it.third.contains("Welcome SR") })
    }

    @Test
    fun `termux script runner has no fake country defaults when file has no explicit menu`() = runBlocking {
        val plain = "print('hello host')".toByteArray(Charsets.UTF_8)
        val plan = TermuxScriptRunner.analyzeFileForRunner("app.py", plain)
        assertTrue(plan.menuOptions.isEmpty())
        assertTrue(plan.detectedNamePrompts.isNotEmpty())

        val logged = mutableListOf<String>()
        TermuxScriptRunner.runAutoCycle(plan) { _, _, msg -> logged.add(msg) }
        assertTrue(logged.any { it.contains("Auto-Cycle LIVE") })
    }

    @Test
    fun `termux script runner safely inspects zip archive and auto installs requirements`() = runBlocking {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("requirements.txt"))
            zos.write("requests==2.31.0\ncolorama\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("../../evil_traversal.py"))
            zos.write("import badpkg\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("bot_pack/main.py"))
            zos.write(
                """
                #!/usr/bin/env python3.12
                import aiohttp
                name = input("Enter your name: ")
                print("ZIP Running for {NAME}")
                """.trimIndent().toByteArray()
            )
            zos.closeEntry()
        }

        val plan = TermuxScriptRunner.analyzeFileForRunner("sr_bot.zip", baos.toByteArray())
        assertTrue(plan.isZipArchive)
        assertEquals("bot_pack/main.py", plan.entryScriptName)
        assertEquals("Python 3.12.7", plan.runtimeTag)
        assertTrue(plan.requiredModules.contains("requests"))
        assertTrue(plan.requiredModules.contains("colorama"))
        assertTrue(plan.requiredModules.contains("aiohttp"))
        assertTrue(!plan.requiredModules.contains("badpkg"))
        assertTrue(plan.menuOptions.isEmpty())

        val installed = mutableListOf<String>()
        val logged = mutableListOf<String>()
        TermuxScriptRunner.runAutoCycle(
            plan = plan,
            onAutoInstallModule = { installed.add(it) }
        ) { _, _, msg -> logged.add(msg) }

        assertTrue(installed.containsAll(listOf("requests", "colorama", "aiohttp")))
        assertTrue(logged.any { it.contains("ZIP Workspace Active") })
        assertTrue(logged.any { it.contains("ZIP Running for SR") })
        assertTrue(logged.any { it.contains("Auto-Cycle LIVE") })
    }

    @Test
    fun `termux script runner detects python version shebangs and auto installs required modules`() = runBlocking {
        val versions = listOf(
            "3.8" to "3.8.19",
            "3.9" to "3.9.20",
            "3.10" to "3.10.15",
            "3.11" to "3.11.10",
            "3.12" to "3.12.7",
            "3.13" to "3.13.1"
        )
        for ((shortVer, fullVer) in versions) {
            val pyScript = """
                #!/usr/bin/env python$shortVer
                import requests
                from aiohttp import ClientSession
                name = input("Enter your name: ")
                print("Hello {NAME}")
            """.trimIndent().toByteArray(Charsets.UTF_8)

            val plan = TermuxScriptRunner.analyzeFileForRunner("bot.py", pyScript)
            assertEquals("Python $fullVer", plan.runtimeTag)
            assertTrue(plan.requiredModules.contains("requests"))
            assertTrue(plan.requiredModules.contains("aiohttp"))
        }

        val samplePlan = TermuxScriptRunner.analyzeFileForRunner(
            "bot.py",
            "#!/usr/bin/env python3.13\nimport pycryptodome\nimport colorama\n".toByteArray(Charsets.UTF_8)
        )
        val autoInstalled = mutableListOf<String>()
        val logged = mutableListOf<String>()
        TermuxScriptRunner.runAutoCycle(
            plan = samplePlan,
            onAutoInstallModule = { mod -> autoInstalled.add(mod) }
        ) { _, _, msg -> logged.add(msg) }

        assertEquals(listOf("pycryptodome", "colorama"), autoInstalled)
        assertTrue(logged.any { it.contains("Python 3.13.1") })
        assertTrue(logged.any { it.contains("Auto-installed/verified module 'pycryptodome'") })
    }

    @Test
    fun `termux sandbox isolates storage per device and preserves delete lock`() {
        val tempDir = java.nio.file.Files.createTempDirectory("sr_termux_test").toFile()
        try {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("bot_dir/main.py"))
                zos.write("print('SR Bot Live')\n".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("bot_dir/payload.dex"))
                zos.write(byteArrayOf(1, 2, 3, 4))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("../../escape.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }

            val mgrA = TermuxSandboxManager(tempDir).apply { setDeviceId("phone_A") }
            val mgrB = TermuxSandboxManager(tempDir).apply { setDeviceId("phone_B") }
            val invA = mgrA.syncPayloadToSandbox("shared_zip_1", "sr_pack.zip", baos.toByteArray(), autoExtractZip = true)
            val invB = mgrB.syncPayloadToSandbox("shared_zip_1", "sr_pack.zip", baos.toByteArray(), autoExtractZip = true)

            assertTrue(invA.isZip)
            assertTrue(invA.workspacePath.contains("phone_A"))
            assertTrue(invB.workspacePath.contains("phone_B"))
            assertEquals("bot_dir/main.py", invA.entryPoint)
            assertTrue(invA.files.any { it.relativePath == "bot_dir/main.py" })
            assertTrue(invA.files.none { it.relativePath.endsWith(".dex") })
            assertTrue(!File(tempDir.parentFile, "escape.txt").exists())

            assertEquals(listOf("~/sr-sandbox"), mgrA.executeShellCommand("pwd"))
            val lsOut = mgrA.executeShellCommand("ls").orEmpty().joinToString(" ")
            assertTrue(lsOut.contains("bot_dir/"))

            val cdOut = mgrA.executeShellCommand("cd bot_dir").orEmpty().joinToString(" ")
            assertTrue(cdOut.contains("~/sr-sandbox/bot_dir"))

            val catOut = mgrA.executeShellCommand("cat main.py").orEmpty().joinToString("\n")
            assertTrue(catOut.contains("SR Bot Live"))

            val rmOut = mgrA.executeShellCommand("rm main.py").orEmpty().joinToString(" ")
            assertTrue(rmOut.contains("PROTECTED"))

            assertTrue(mgrA.upsertFileInWorkspace("bot_dir/extra.env", "PORT=8090\nTOKEN=SR_OK\n"))
            // Adding a file on phone_A does not leak into phone_B's isolated workspace
            assertEquals(null, mgrB.readFileInWorkspace("bot_dir/extra.env"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `termux script runner applies admin locked prompt rules, locked identity, and locked menu option`() = runBlocking {
        val script = """
            #!/usr/bin/env python3.12
            [1] Fast Node
            [2] Backup Node
            name = input("Enter your name: ")
            token = input("Enter API token: ")
            print("Running as {NAME}")
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val plan = TermuxScriptRunner.analyzeFileForRunner("locked_bot.py", script)
        assertTrue(plan.detectedPrompts.any { it.contains("API token", ignoreCase = true) })

        val policy = AdminPayloadPolicy(
            lockIdentityPrompt = true,
            lockedIdentityValue = "SR_ADMIN",
            lockedMenuOption = "2",
            promptRules = listOf(
                LockedPromptRule(
                    id = "r1",
                    promptPattern = "API token",
                    lockedValue = "LOCKED_TOK_99",
                    isLocked = true
                )
            )
        )

        val logged = mutableListOf<String>()
        TermuxScriptRunner.runAutoCycle(plan = plan, policy = policy) { _, _, msg ->
            logged.add(msg)
        }

        assertTrue(logged.any { it.contains("ADMIN-LOCK -> [2] Backup Node") })
        assertTrue(logged.any { it.contains("Locked 'SR_ADMIN'") })
        assertTrue(logged.any { it.contains("Rule 'API token' -> Auto-entered 'LOCKED_TOK_99'") })
        assertTrue(logged.any { it.contains("Running as SR_ADMIN") })
    }

    @Test
    fun `bundled 18 runtime assets sync cleanly and parse main py interactive preview steps`() {
        val candidateDirs = listOf(
            File("build/generated/assets/syncDebugSrBundleAssets/sr_bundle"),
            File("app/build/generated/assets/syncDebugSrBundleAssets/sr_bundle")
        )
        val bundleDir = candidateDirs.firstOrNull { it.exists() && it.isDirectory }
        assertNotNull("Expected synced sr_bundle directory", bundleDir)
        val assetFiles = bundleDir!!.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        assertEquals(18, assetFiles.size)
        val names = assetFiles.map { it.name }
        assertTrue(names.containsAll(listOf("main.py", "br_engine.py", "accounts.json", "requirements.txt", "token_cache.json")))

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            assetFiles.forEach { f ->
                zos.putNextEntry(ZipEntry(f.name))
                zos.write(f.readBytes())
                zos.closeEntry()
            }
        }
        val zipBytes = out.toByteArray()
        val plan = TermuxScriptRunner.analyzeFileForRunner(BundledPayloadPackager.BUNDLE_ZIP_NAME, zipBytes)
        assertTrue(plan.isZipArchive)
        assertEquals("main.py", plan.entryScriptName)
        assertTrue(plan.detectedPrompts.any { it.contains("Select option", ignoreCase = true) })
        assertTrue(plan.detectedPrompts.any { it.contains("Choose Server", ignoreCase = true) })
        assertTrue(plan.detectedPrompts.any { it.contains("Guild ID", ignoreCase = true) })

        val steps = TermuxScriptRunner.buildInteractiveSteps(plan, AdminPayloadPolicy())
        val serverStep = steps.firstOrNull { it.promptLine.contains("Choose Server", ignoreCase = true) }
        assertNotNull(serverStep)
        assertTrue(serverStep!!.options.any { it.label.contains("Bangladesh", ignoreCase = true) })
        assertTrue(serverStep.options.any { it.label.contains("India", ignoreCase = true) })
    }

    @Test
    fun `telegram url normalization and access duration formatting handle edge cases`() {
        assertEquals("https://t.me/sr_channel", normalizeTelegramUrl("@sr_channel"))
        assertEquals("https://t.me/sr_channel", normalizeTelegramUrl("t.me/sr_channel"))
        assertEquals("https://t.me/sr_channel", normalizeTelegramUrl("https://t.me/sr_channel"))
        assertEquals("https://t.me/sr_channel", normalizeTelegramUrl("sr_channel"))
        assertEquals("", normalizeTelegramUrl("   "))

        assertEquals("1m", HostViewModel.formatDurationShort(1L))
        assertEquals("10m", HostViewModel.formatDurationShort(10L))
        assertEquals("1h", HostViewModel.formatDurationShort(60L))
        assertEquals("1d", HostViewModel.formatDurationShort(1440L))
        assertEquals("01m 05s", HostViewModel.formatCountdown(65L))
    }

    @Test
    fun `single SR-BR-GLORY folder extracts all 18 files, reads full accounts json, and parses requirements`() {
        val candidateDirs = listOf(
            File("build/generated/assets/syncDebugSrBundleAssets/sr_bundle"),
            File("app/build/generated/assets/syncDebugSrBundleAssets/sr_bundle")
        )
        val bundleDir = candidateDirs.firstOrNull { it.exists() && it.isDirectory }
        assertNotNull("Expected synced sr_bundle directory", bundleDir)
        val assetFiles = bundleDir!!.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        assertEquals(18, assetFiles.size)

        // Package inside single SR-BR-GLORY/ folder
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("${BundledPayloadPackager.BUNDLE_FOLDER_NAME}/"))
            zos.closeEntry()
            assetFiles.forEach { f ->
                zos.putNextEntry(ZipEntry("${BundledPayloadPackager.BUNDLE_FOLDER_NAME}/${f.name}"))
                zos.write(f.readBytes())
                zos.closeEntry()
            }
        }
        val zipBytes = out.toByteArray()

        val tempDir = java.nio.file.Files.createTempDirectory("sr_glory_folder_test").toFile()
        try {
            val mgr = TermuxSandboxManager(tempDir).apply { setDeviceId("phone_glory_1") }
            val inv = mgr.syncPayloadToSandbox(
                fileId = BundledPayloadPackager.BUNDLE_FILE_ID,
                fileName = BundledPayloadPackager.BUNDLE_ZIP_NAME,
                plainBytes = zipBytes,
                autoExtractZip = true
            )
            assertEquals("SR-BR-GLORY", inv.projectFolder)
            assertEquals("SR-BR-GLORY/main.py", inv.entryPoint)
            assertEquals(18, inv.extractedCount)

            // Home dir shows the single SR-BR-GLORY/ folder
            val homeLs = mgr.executeShellCommand("ls").orEmpty().joinToString(" ")
            assertTrue(homeLs.contains("SR-BR-GLORY/"))

            // Entering project folder sets Termux prompt to ~/sr-sandbox/SR-BR-GLORY
            val promptDir = mgr.enterProjectDirectory(inv.projectFolder)
            assertEquals("~/sr-sandbox/SR-BR-GLORY", promptDir)

            // Full accounts.json reads without 16KB truncation and parses all 36 real accounts
            val rawAccounts = mgr.readFullTextFile("accounts.json", inv.projectFolder)
            assertNotNull(rawAccounts)
            val parsedAccounts = com.example.server.MainPyTermuxExecutor.loadAccountsFromJson(rawAccounts!!)
            assertEquals(36, parsedAccounts.size)
            assertEquals("8521736416", parsedAccounts.first().uid)

            // Parse requirements.txt from the same folder (all 9 deps)
            val rawReq = mgr.readFullTextFile("requirements.txt", inv.projectFolder)
            assertNotNull(rawReq)
            val reqLines = rawReq!!.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }
            assertEquals(9, reqLines.size)
            assertTrue(reqLines.containsAll(listOf("urllib3", "requests", "httpx", "aiohttp", "pycryptodome", "protobuf", "protobuf-decoder", "google-play-scraper", "colorama")))

            // MainPyTermuxExecutor detects main.py and renders Termux boxes & locks cleanly
            val rawMainPy = mgr.readFullTextFile("main.py", inv.projectFolder)
            assertNotNull(rawMainPy)
            assertTrue(com.example.server.MainPyTermuxExecutor.isMainPyRankGloryScript(rawMainPy!!))
            val banner = com.example.server.MainPyTermuxExecutor.buildMiniBannerLines(0, "OB55")
            assertEquals(8, banner.size)

            val lockPolicy = AdminPayloadPolicy(
                lockedMenuOption = "1",
                promptRules = listOf(
                    LockedPromptRule(id = "r_srv", promptPattern = "Choose Server", lockedValue = "2", isLocked = true),
                    LockedPromptRule(id = "r_gld", promptPattern = "Guild ID", lockedValue = "3057112074", isLocked = true)
                )
            )
            assertEquals("1", com.example.server.MainPyTermuxExecutor.resolveLockedLaunchMode(lockPolicy))
            assertEquals("2", com.example.server.MainPyTermuxExecutor.resolveLockedServerRegion(lockPolicy))
            assertEquals("3057112074", com.example.server.MainPyTermuxExecutor.resolveLockedGuildId(lockPolicy))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
