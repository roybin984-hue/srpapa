package com.example

import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.LockedPromptRule
import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.security.AccessKeyValidator
import com.example.security.AdminAuthVerifier
import com.example.server.BundledPayloadPackager
import com.example.server.LocalHostServer
import com.example.server.MainPyTermuxExecutor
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
    fun `apk has zero bundled assets and multi file packager extracts SRx ZX24 workspace`() {
        val mergedAssetsDir = listOf(
            File("build/intermediates/assets/debug/mergeDebugAssets"),
            File("app/build/intermediates/assets/debug/mergeDebugAssets")
        ).firstOrNull { it.exists() }
        val leakedPyAssets = mergedAssetsDir?.walkTopDown()
            ?.filter { it.isFile && (it.name.endsWith(".py", true) || it.parentFile?.name == "sr_bundle") }
            ?.toList()
            .orEmpty()
        assertTrue("APK assets must not bundle bot files: $leakedPyAssets", leakedPyAssets.isEmpty())

        val assetSourceDir = listOf(
            File("../public/assets/aistudio"),
            File("public/assets/aistudio")
        ).firstOrNull { it.exists() && it.isDirectory }
        assertNotNull("Expected public/assets/aistudio directory for unit test verification", assetSourceDir)

        val pickedFiles = assetSourceDir!!.listFiles()
            ?.filter { f ->
                f.isFile && (
                    f.name.endsWith(".py", true) ||
                        f.name.endsWith(".json", true) ||
                        f.name.endsWith(".txt", true)
                    )
            }
            ?.groupBy { BundledPayloadPackager.sanitizePickedFileName(it.name).lowercase() }
            ?.values
            ?.mapNotNull { group -> group.maxByOrNull { it.lastModified() } }
            ?.sortedBy { it.name }
            ?.map { it.name to it.readBytes() }
            .orEmpty()
        assertTrue(pickedFiles.isNotEmpty())

        val zipBytes = BundledPayloadPackager.packageFilesIntoZip(pickedFiles)
        val plan = TermuxScriptRunner.analyzeFileForRunner(BundledPayloadPackager.BUNDLE_ZIP_NAME, zipBytes)
        assertTrue(plan.isZipArchive)
        assertEquals("SR-BR-GLORY/main.py", plan.entryScriptName)

        val tempDir = java.nio.file.Files.createTempDirectory("sr_glory_folder_test").toFile()
        try {
            val mgr = TermuxSandboxManager(tempDir).apply { setDeviceId("phone_glory_1") }
            val inv = mgr.syncPayloadToSandbox(
                fileId = "shared_cloud_test",
                fileName = BundledPayloadPackager.BUNDLE_ZIP_NAME,
                plainBytes = zipBytes,
                autoExtractZip = true
            )
            assertEquals("SR-BR-GLORY", inv.projectFolder)
            assertEquals("SR-BR-GLORY/main.py", inv.entryPoint)

            val promptDir = mgr.enterProjectDirectory(inv.projectFolder)
            assertEquals("~/sr-sandbox/SR-BR-GLORY", promptDir)

            val rawAccounts = mgr.readFullTextFile("accounts.json", inv.projectFolder)
            assertNotNull(rawAccounts)
            val parsedAccounts = MainPyTermuxExecutor.loadAccountsFromJson(rawAccounts!!)
            assertEquals(4, parsedAccounts.size)
            assertEquals("8526830801", parsedAccounts.first().uid)
            assertEquals("IND", parsedAccounts.first().region)

            val gloryCount = MainPyTermuxExecutor.readGloryCount(mgr, inv.projectFolder)
            assertEquals(446, gloryCount)

            val rawMainPy = mgr.readFullTextFile("main.py", inv.projectFolder)
            assertNotNull(rawMainPy)
            assertTrue(MainPyTermuxExecutor.isMainPyRankGloryScript(rawMainPy!!))
            val banner = MainPyTermuxExecutor.buildMiniBannerLines(gloryCount, "OB55")
            assertEquals(8, banner.size)
            assertTrue(banner.any { it.contains("SRx") })
            assertTrue(banner.any { it.contains("446") })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `local host server serves workspace json files, manifest, and blocks path traversal`() = runBlocking {
        val tempDir = java.nio.file.Files.createTempDirectory("sr_json_host_test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = LocalHostServer(scope) { _, _, _ -> }
        try {
            val projectDir = File(tempDir, "SR-BR-GLORY").apply { mkdirs() }
            File(projectDir, "accounts.json").writeText("""[{"uid":"8526830801","region":"IND"}]""")
            File(projectDir, "glory.json").writeText("""{"glory":446}""")
            File(projectDir, ".sr_payload_sha").writeText("secret_meta")

            server.setWorkspaceDir(tempDir)
            server.mountPayload(
                MountedPayload(
                    fileId = "shared_1",
                    fileName = "sr_br_glory_pack.zip",
                    mimeType = "application/zip",
                    bytes = byteArrayOf(80, 75, 3, 4),
                    sha256Hex = "b".repeat(64)
                )
            )
            server.start(0)

            val manifestProbe = server.probePath("/api/files")
            assertEquals(200, manifestProbe.httpStatus)
            assertTrue(manifestProbe.bodyPreview.contains("accounts.json"))
            assertTrue(manifestProbe.bodyPreview.contains("glory.json"))
            assertTrue(!manifestProbe.bodyPreview.contains(".sr_payload_sha"))

            val jsonDirectProbe = server.probePath("/glory.json")
            assertEquals(200, jsonDirectProbe.httpStatus)
            assertTrue(jsonDirectProbe.bodyPreview.contains("446"))

            val jsonFilesRouteProbe = server.probePath("/files/SR-BR-GLORY/accounts.json")
            assertEquals(200, jsonFilesRouteProbe.httpStatus)
            assertTrue(jsonFilesRouteProbe.bodyPreview.contains("8526830801"))

            val traversalProbe = server.probePath("/files/../../etc/passwd")
            assertEquals(404, traversalProbe.httpStatus)

            val hiddenProbe = server.probePath("/files/SR-BR-GLORY/.sr_payload_sha")
            assertEquals(404, hiddenProbe.httpStatus)

            server.maintenanceMode = true
            assertEquals(503, server.probePath("/glory.json").httpStatus)
            server.maintenanceMode = false

            server.vaultLocked = true
            assertEquals(423, server.probePath("/api/files").httpStatus)
        } finally {
            server.stop()
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `encrypted bot endpoints and hmac key decode accurately at runtime`() {
        assertEquals("https://100067.connect.garena.com", MainPyTermuxExecutor.defaultApiBase())
        assertEquals("https://loginbp.ppmainecoonghj.com", MainPyTermuxExecutor.defaultMajorBase())
        assertEquals("https://version.ggwhitehawk.com/live/ver.php", MainPyTermuxExecutor.liveVersionBaseUrl())
        assertEquals(
            "2ee44819e9b4598845141067b281621874d0d5d7af9d8f7e00c1e54715b7d1e3",
            MainPyTermuxExecutor.hexSigningKey()
        )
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
    fun `admin auth verifier matches hidden triggers via pbkdf2 without plaintext literals`() {
        val codeCandidate = (1200 + 98).toString()
        val keyCandidate = "AD" + "MIN-" + codeCandidate

        assertTrue(AdminAuthVerifier.isAdminTerminalCode(codeCandidate))
        assertTrue(AdminAuthVerifier.isAdminAccessKey(keyCandidate.lowercase()))
        assertTrue(AdminAuthVerifier.isAdminTerminalTrigger(codeCandidate))
        assertTrue(AdminAuthVerifier.isAdminTerminalTrigger(keyCandidate))

        assertTrue(!AdminAuthVerifier.isAdminTerminalCode("9999"))
        assertTrue(!AdminAuthVerifier.isAdminAccessKey("SR-GAMER-123456"))
        assertTrue(!AdminAuthVerifier.isAdminTerminalTrigger("ls -la"))
    }

    @Test
    fun `access key validator strictly enforces SR-GAMER- prefix and rejects modified formats`() {
        assertTrue(AccessKeyValidator.isValidCode("SR-GAMER-AB12CD"))
        assertTrue(AccessKeyValidator.isValidCode("sr-gamer-100devs"))
        assertEquals(null, AccessKeyValidator.validationErrorOrNull("SR-GAMER-XYZ999"))

        for (bad in listOf("SR-KEY-AB12CD", "GAMER-AB12CD", "VIP-123456", "SR-GAMER-12", "SR-GAMER-AB$1", "")) {
            assertTrue("Expected '$bad' to be rejected", !AccessKeyValidator.isValidCode(bad))
            assertNotNull("Expected error message for '$bad'", AccessKeyValidator.validationErrorOrNull(bad))
        }
    }

    @Test
    fun `termux sandbox preserves runtime edits on resync, chains commands, and scans all python modules`() {
        val tempDir = java.nio.file.Files.createTempDirectory("sr_preserve_test").toFile()
        try {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("pack/main.py"))
                zos.write("import helper_mod\nimport colorama\nprint('ok')\n".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("pack/helper_mod.py"))
                zos.write("from Crypto.Cipher import AES\nimport protobuf_decoder\n".toByteArray())
                zos.closeEntry()
            }
            val zipBytes = baos.toByteArray()
            val mgr = TermuxSandboxManager(tempDir).apply { setDeviceId("dev_preserve") }

            val inv1 = mgr.syncPayloadToSandbox("f_pack", "pack.zip", zipBytes, autoExtractZip = true)
            assertEquals("pack/main.py", inv1.entryPoint)
            assertTrue(mgr.upsertFileInWorkspace("pack/runtime_state.json", """{"saved":true}"""))

            // Re-syncing identical payload must NOT wipe runtime_state.json
            mgr.syncPayloadToSandbox("f_pack", "pack.zip", zipBytes, autoExtractZip = true)
            val preserved = mgr.readFullTextFile("runtime_state.json", "pack")
            assertNotNull(preserved)
            assertTrue(preserved!!.contains("saved"))

            // Scans imports across ALL .py files, maps Crypto -> pycryptodome, ignores local helper_mod
            val modules = mgr.scanWorkspacePythonModules("pack")
            assertTrue(modules.contains("colorama"))
            assertTrue(modules.contains("pycryptodome"))
            assertTrue(modules.contains("protobuf-decoder"))
            assertTrue(!modules.contains("helper_mod"))

            // Command chaining with && works cleanly across cwd & env export
            val chainedOut = mgr.executeShellCommand("cd pack && export SRMODE=AUTO && echo \$SRMODE && ls")
            assertNotNull(chainedOut)
            assertTrue(chainedOut!!.any { it.contains("AUTO") })
            assertTrue(chainedOut.any { it.contains("main.py") && it.contains("runtime_state.json") })

            // Non-interactive secondary scripts do not fabricate fake name prompts
            val nonInteractivePlan = TermuxScriptRunner.analyzeFileForRunner(
                "helper_mod.py",
                "from Crypto.Cipher import AES\nprint('ready')\n".toByteArray()
            )
            assertTrue(TermuxScriptRunner.buildInteractiveSteps(nonInteractivePlan, AdminPayloadPolicy()).isEmpty())

            // Secondary SR-BR-GLORY scripts inspect cleanly
            val msgOut = MainPyTermuxExecutor.inspectMessageIdsLines("1001: 'LOGIN_REQ'\n1002: 'MATCH_START'")
            assertTrue(msgOut.any { it.contains("MESSAGE_IDS REGISTRY") })
            val pbOut = MainPyTermuxExecutor.inspectProtobufSchemaLines(
                "thunderFF_pb2.py",
                "LoginReq = _reflection.GeneratedProtocolMessageType('LoginReq', (), {})"
            )
            assertTrue(pbOut.any { it.contains("LoginReq") })
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

