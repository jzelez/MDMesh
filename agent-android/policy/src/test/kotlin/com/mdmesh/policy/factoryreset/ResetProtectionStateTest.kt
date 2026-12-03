package com.mdmesh.policy.factoryreset

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResetProtectionStateTest {

    private val accounts = listOf("117234567890123456789", "109876543210987654321")

    @Test
    fun `a policy enforces the accounts only when enabled with exactly them in order`() {
        assertTrue(ResetProtectionState(accounts, enabled = true).enforces(accounts))
        assertFalse("disabled", ResetProtectionState(accounts, enabled = false).enforces(accounts))
        assertFalse("another order", ResetProtectionState(accounts.reversed(), enabled = true).enforces(accounts))
        assertFalse("one missing", ResetProtectionState(accounts.take(1), enabled = true).enforces(accounts))
        assertFalse("one more", ResetProtectionState(accounts + "1", enabled = true).enforces(accounts))
    }
}
