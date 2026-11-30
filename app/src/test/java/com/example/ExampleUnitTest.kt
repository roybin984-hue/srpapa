package com.example

import com.example.data.model.LogLevel
import com.example.data.model.LogSource
import com.example.server.LocalHostServer
import com.example.server.MountedPayload
import com.example.server.TermuxScriptRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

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
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("requirements.txt"))
            zos.write("requests==2.31.0\ncolorama\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("../../evil_traversal.py"))
            zos.write("import badpkg\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("bot_pack/main.py"))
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
    fun `termux sandbox extracts zip safely, skips dex binaries, and executes real shell commands with delete lock`() {
        val tempDir = java.nio.file.Files.createTempDirectory("sr_termux_test").toFile()
        try {
            val baos = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("bot_dir/main.py"))
                zos.write("print('SR Bot Live')\n".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("bot_dir/payload.dex"))
                zos.write(byteArrayOf(1, 2, 3, 4))
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("../../escape.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }

            val mgr = com.example.server.TermuxSandboxManager(tempDir)
            val inv = mgr.syncPayloadToSandbox("shared_zip_1", "sr_pack.zip", baos.toByteArray(), autoExtractZip = true)

            assertTrue(inv.isZip)
            assertEquals("bot_dir/main.py", inv.entryPoint)
            assertTrue(inv.files.any { it.relativePath == "bot_dir/main.py" })
            assertTrue(inv.files.none { it.relativePath.endsWith(".dex") })
            assertTrue(!java.io.File(tempDir.parentFile, "escape.txt").exists())

            assertEquals(listOf("~/sr-sandbox"), mgr.executeShellCommand("pwd"))
            val lsOut = mgr.executeShellCommand("ls").orEmpty().joinToString(" ")
            assertTrue(lsOut.contains("bot_dir/"))

            val cdOut = mgr.executeShellCommand("cd bot_dir").orEmpty().joinToString(" ")
            assertTrue(cdOut.contains("~/sr-sandbox/bot_dir"))

            val catOut = mgr.executeShellCommand("cat main.py").orEmpty().joinToString("\n")
            assertTrue(catOut.contains("SR Bot Live"))

            val rmOut = mgr.executeShellCommand("rm main.py").orEmpty().joinToString(" ")
            assertTrue(rmOut.contains("PROTECTED"))

            assertTrue(mgr.upsertFileInWorkspace("bot_dir/extra.env", "PORT=8090\nTOKEN=SR_OK\n"))
            val findOut = mgr.executeShellCommand("find extra").orEmpty().joinToString(" ")
            assertTrue(findOut.contains("extra.env"))

            val grepOut = mgr.executeShellCommand("grep TOKEN extra.env").orEmpty().joinToString("\n")
            assertTrue(grepOut.contains("TOKEN=SR_OK"))

            val wcOut = mgr.executeShellCommand("wc extra.env").orEmpty().joinToString(" ")
            assertTrue(wcOut.contains("extra.env"))

            val cpOut = mgr.executeShellCommand("cp extra.env copy.env").orEmpty().joinToString(" ")
            assertTrue(cpOut.contains("copy.env"))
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

        val policy = com.example.data.model.AdminPayloadPolicy(
            lockIdentityPrompt = true,
            lockedIdentityValue = "SR_ADMIN",
            lockedMenuOption = "2",
            promptRules = listOf(
                com.example.data.model.LockedPromptRule(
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
}
