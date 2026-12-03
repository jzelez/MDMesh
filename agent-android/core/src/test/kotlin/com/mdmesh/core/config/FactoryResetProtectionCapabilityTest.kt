package com.mdmesh.core.config

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mdmesh.core.command.handlers.PolicyApplyHandler
import com.mdmesh.policy.CapabilityRegistry
import com.mdmesh.policy.factoryreset.FactoryResetProtection
import com.mdmesh.policy.wifi.DpmHandle
import com.mdmesh.proto.CommandEnvelope
import com.mdmesh.proto.CommandStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** `factoryResetProtection` is advertised only where it works, and is never a `policy.apply` toggle. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FactoryResetProtectionCapabilityTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val handle = DpmHandle(
        context.getSystemService(DevicePolicyManager::class.java),
        ComponentName(context, "com.mdmesh.agent.AdminReceiver"),
    )
    private val key = FactoryResetProtection.CAPABILITY_KEY

    private fun registry(frp: FakeFactoryResetProtection) = CapabilityRegistry(handle, resetProtection = frp)

    @Test
    fun `advertised only while supported`() {
        val frp = FakeFactoryResetProtection(supported = true)
        val registry = registry(frp)
        assertTrue(key in registry.supportedPolicyKeys())

        frp.supported = false
        assertFalse(key in registry.supportedPolicyKeys())
    }

    @Test
    fun `a check that throws keeps the last answer, and only unsupported withdraws it`() {
        val frp = FakeFactoryResetProtection(supported = true)
        val registry = registry(frp)
        assertTrue(key in registry.supportedPolicyKeys())

        frp.checkError = SecurityException("service gone")
        assertTrue("kept while the check throws", key in registry.supportedPolicyKeys())

        frp.checkError = null
        frp.supported = false
        assertFalse(key in registry.supportedPolicyKeys())

        frp.checkError = SecurityException("service gone")
        assertFalse("still unsupported while the check throws", key in registry.supportedPolicyKeys())
    }

    @Test
    fun `left out when the first check throws`() {
        val frp = FakeFactoryResetProtection(supported = true, checkError = SecurityException("service gone"))
        assertFalse(key in registry(frp).supportedPolicyKeys())
    }

    @Test
    fun `policy apply with the key stays unsupported`() = runTest {
        val frp = FakeFactoryResetProtection(supported = true)
        val registry = registry(frp)
        val command = CommandEnvelope(
            commandId = "p1", issuedAt = "2026-01-01T00:00:00Z", type = PolicyApplyHandler.TYPE,
            payload = buildJsonObject {
                put("policy", key)
                put("value", true)
            },
        )

        val result = PolicyApplyHandler(registry::togglePolicies).handle(command)

        assertEquals(CommandStatus.UNSUPPORTED, result.status)
        assertEquals(emptyList<String>(), frp.calls)
    }
}
