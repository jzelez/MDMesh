package com.mdmesh.core.config

import com.mdmesh.policy.factoryreset.FactoryResetProtection
import com.mdmesh.policy.factoryreset.ResetProtectionState

/**
 * The platform's factory reset protection policy, in memory; [error] makes every write throw, [checkError] the
 * support check.
 */
class FakeFactoryResetProtection(
    var supported: Boolean = true,
    var state: ResetProtectionState? = null,
    var error: Exception? = null,
    var checkError: Exception? = null,
) : FactoryResetProtection {
    val calls = mutableListOf<String>()

    override fun isSupported(): Boolean {
        checkError?.let { throw it }
        return supported
    }
    override fun current() = state

    override fun set(accounts: List<String>) {
        calls += "set ${accounts.joinToString(",")}"
        error?.let { throw it }
        state = ResetProtectionState(accounts, enabled = true)
    }

    override fun clear() {
        calls += "clear"
        error?.let { throw it }
        state = null
    }
}
