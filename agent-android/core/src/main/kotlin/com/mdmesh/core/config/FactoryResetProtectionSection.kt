package com.mdmesh.core.config

import com.mdmesh.policy.factoryreset.FactoryResetProtection
import com.mdmesh.policy.factoryreset.FactoryResetWipeHold
import com.mdmesh.policy.factoryreset.WipeHeldFactoryResetPolicy
import com.mdmesh.proto.ConfigApplyPayload
import com.mdmesh.proto.ConfigOutcome

/**
 * The `factoryResetProtection` section of config.apply (1.13), one outcome on [KEY], for [ConfigApplier]:
 * - absent: not managed, the device keeps its policy;
 * - accounts: an enabled policy with exactly these accounts, in order; one already in place is not written again,
 *   so a re-apply doesn't make the platform tell the FRP agent again;
 * - no accounts: the policy is cleared, unless there is none;
 * - a section without `accounts` (`{}`, a misspelled key): `failed`, and the device is left as it is.
 *
 * `unsupported` where the device can't hold the policy; a check or a write that throws is `failed`, so the document
 * is not saved and is re-sent.
 *
 * While a wipe is under way ([FactoryResetWipeHold.held]) nothing is written: the section is `deferred`, and the hold's
 * expiry re-applies the configuration. A wipe that cleared the policy and ended without a reset left it with the hold
 * ([FactoryResetWipeHold.keptResetProtection]): a configuration that doesn't manage FRP sets it again, one that does
 * applies its own; the kept copy is dropped only after that write was `applied`. A write that fails keeps it and is
 * `failed`; on a device that can't hold the policy now it is kept too, and the result is `unsupported`.
 */
internal class FactoryResetProtectionSection(
    private val protection: FactoryResetProtection,
    private val wipeHold: FactoryResetWipeHold,
) {

    fun apply(doc: ConfigApplyPayload, outcomes: MutableMap<String, String>) {
        val section = doc.factoryResetProtection
        when {
            wipeHold.held -> if (section != null) outcomes[KEY] = ConfigOutcome.deferred(WIPING)
            section == null -> wipeHold.keptResetProtection()?.let { setAgain(it, outcomes) }
            else -> {
                val result = outcome(section.accounts)
                outcomes[KEY] = result
                // The configuration's own setting is in place: the copy a wipe kept is no longer needed. Not on
                // `unsupported`: the copy waits for a device that can hold the policy again.
                if (result == ConfigOutcome.APPLIED && wipeHold.keptResetProtection() != null) {
                    wipeHold.dropResetProtection()
                }
            }
        }
    }

    private fun outcome(accounts: List<String>?): String =
        if (accounts == null) {
            ConfigOutcome.failed("factoryResetProtection without accounts; device left as it is")
        } else {
            write(accounts)
        }

    private fun write(accounts: List<String>): String = runCatching {
        when {
            !protection.isSupported() -> return@runCatching ConfigOutcome.UNSUPPORTED
            accounts.isEmpty() -> if (protection.current() != null) protection.clear()
            protection.current()?.enforces(accounts) != true -> protection.set(accounts)
        }
        ConfigOutcome.APPLIED
    }.getOrElse { ConfigOutcome.failed(it.message ?: "factory reset protection threw ${it.javaClass.simpleName}") }

    /**
     * The policy a wipe took off, set again. If that throws, the copy stays for the next apply. Where the device can't
     * hold the policy now (`UnsupportedOperationException`) the result is `unsupported`, so the document still saves;
     * any other failure is `failed`, so the document is not saved and is sent again.
     */
    private fun setAgain(accounts: List<String>, outcomes: MutableMap<String, String>) {
        runCatching { protection.set(accounts) }
            .onSuccess { wipeHold.dropResetProtection() }
            .onFailure {
                outcomes[KEY] = if (it is UnsupportedOperationException) {
                    ConfigOutcome.UNSUPPORTED
                } else {
                    ConfigOutcome.failed("$NOT_SET_AGAIN (${it.message})")
                }
            }
    }

    companion object {
        const val KEY = FactoryResetProtection.CAPABILITY_KEY
        private const val WIPING = WipeHeldFactoryResetPolicy.WIPING
        private const val NOT_SET_AGAIN = "could not set again the protection a wipe took off"
    }
}
