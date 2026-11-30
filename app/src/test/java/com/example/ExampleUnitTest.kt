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
    fun `termux script runner provides country defaults when file has no explicit menu`() {
        val plain = "print('hello host')".toByteArray(Charsets.UTF_8)
        val plan = TermuxScriptRunner.analyzeFileForRunner("app.py", plain)
        assertEquals(3, plan.menuOptions.size)
        assertTrue(plan.menuOptions[0].label.contains("India"))
        assertTrue(plan.detectedNamePrompts.isNotEmpty())
    }
}
