package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.GuestHostDataStore
import com.example.security.CryptoVaultManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("SR TermHost", appName)
    }

    @Test
    fun `access key supports 100 phones, rejects 101st with Device already, and reset preserves logged-in devices`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = GuestHostDataStore(context, CryptoVaultManager(context))

        // Reject invalid prefixes
        assertTrue(store.createAccessKey("SR-KEY-BAD999", "Bad", 60L, 100L).isFailure)
        assertTrue(store.activateAccessKey("VIP-BAD999", "dev_001").isFailure)

        // Create 100-device key with mandatory SR-GAMER- prefix
        val keyCode = "SR-GAMER-HUNDRED1"
        val created = store.createAccessKey(keyCode, "100 Devices", 60L, 100L)
        assertTrue(created.isSuccess)

        // Bind 100 distinct phones
        for (i in 1..100) {
            val res = store.activateAccessKey(keyCode, "phone_$i")
            assertTrue("Expected phone_$i to bind cleanly", res.isSuccess)
            assertEquals(i, res.getOrThrow().boundDevicesCount)
        }

        // 101st phone is rejected with "Device already"
        val overLimit = store.activateAccessKey(keyCode, "phone_101")
        assertTrue(overLimit.isFailure)
        assertTrue(overLimit.exceptionOrNull()?.message.orEmpty().contains("Device already", ignoreCase = true))

        // Admin resets device slots WITHOUT logging out already-logged-in phones
        assertTrue(store.resetAccessKeyDevices(keyCode).isSuccess)
        assertTrue("Already logged-in phone_1 must stay active after reset", store.validateSession(keyCode, "phone_1").isSuccess)
        assertTrue("Already logged-in phone_50 must stay active after reset", store.validateSession(keyCode, "phone_50").isSuccess)

        // New phone_101 can now log in using the cleared slot
        val postReset = store.activateAccessKey(keyCode, "phone_101")
        assertTrue(postReset.isSuccess)
    }
}

