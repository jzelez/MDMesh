package com.mdmesh.policy.factoryreset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only a missing FRP agent means unsupported; any other failure of the policy read is passed on. */
class DpmFactoryResetProtectionSupportTest {

    @Test
    fun `a read that returns means supported`() {
        assertTrue(DpmFactoryResetProtection.supportedByRead {})
    }

    @Test
    fun `UnsupportedOperationException means no FRP agent`() {
        assertFalse(DpmFactoryResetProtection.supportedByRead { throw UnsupportedOperationException("no FRP agent") })
    }

    @Test
    fun `any other failure is passed on, not taken as unsupported`() {
        val error = assertThrows(SecurityException::class.java) {
            DpmFactoryResetProtection.supportedByRead { throw SecurityException("not the device owner") }
        }
        assertEquals("not the device owner", error.message)
        assertThrows(IllegalStateException::class.java) {
            DpmFactoryResetProtection.supportedByRead { throw IllegalStateException("service gone") }
        }
    }
}
