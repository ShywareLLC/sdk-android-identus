package com.sayists.shyware.identus

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom

/**
 * Runs the Identus edge agent's own code on this module's resolved ktor and
 * SQLDelight: Pluto opens its database through TenantDbConnection, the agent
 * sets up mediation with the live mediator over Identus's ktor client and
 * picks up messages for a few seconds, then the holder reads its credentials
 * back from Pluto. A throwaway tenant and random device secret, erased after.
 */
@RunWith(AndroidJUnit4::class)
class IdentusHolderDeviceTest {
    @Test
    fun holderStartsMediatesAndReadsPlutoOnResolvedLibraries() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tenant = "devicetest"
        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        IdentusHolder.erase(context, tenant)
        val holder = IdentusHolder.start(context, tenant, secret,
            "https://quorum.bigglom.com/mediator", "https://quorum.bigglom.com/cloud-agent")
        try {
            delay(6_000)
            assertTrue("A fresh holder has no credentials", holder.credentials().isEmpty())
        } finally {
            holder.stop()
            IdentusHolder.erase(context, tenant)
        }
    }
}
