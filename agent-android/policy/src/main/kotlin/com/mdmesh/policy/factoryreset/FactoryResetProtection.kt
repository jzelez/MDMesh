package com.mdmesh.policy.factoryreset

import android.app.admin.FactoryResetProtectionPolicy
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.mdmesh.policy.wifi.DpmHandle

/**
 * Enterprise factory reset protection (API 30): after an untrusted reset, setup asks for one of the policy's Google
 * accounts. Google Play services enforce it; the platform tells them about a new policy itself.
 *
 * Not a toggle: `config.apply.factoryResetProtection` sets it, `device.wipe` may clear it, `policy.apply` never.
 * [CAPABILITY_KEY] is advertised in `capabilities.policy` only while [isSupported].
 */
interface FactoryResetProtection {
    /**
     * Device Owner on API 30+, with an FRP agent on the platform. Throws when the check itself fails (a
     * `SecurityException`, a dead service): that is not "unsupported", so an apply reports it as failed.
     */
    fun isSupported(): Boolean

    /** The policy set now, null when none. */
    fun current(): ResetProtectionState?

    /** Sets an enabled policy with [accounts] (Google account IDs), in this order. */
    fun set(accounts: List<String>)

    /** Removes the policy. */
    fun clear()

    companion object {
        const val CAPABILITY_KEY = "factoryResetProtection"
    }
}

/** A factory reset protection policy as the platform holds it. */
data class ResetProtectionState(val accounts: List<String>, val enabled: Boolean) {
    /** True when this policy already is the enabled one with exactly [accounts], in order. */
    fun enforces(accounts: List<String>): Boolean = enabled && this.accounts == accounts
}

/** For wiring and tests without a device: never supported, and never touches one. */
object UnsupportedFactoryResetProtection : FactoryResetProtection {
    private const val NOT_SUPPORTED = "factory reset protection is not supported"

    override fun isSupported() = false
    override fun current(): ResetProtectionState? = null
    override fun set(accounts: List<String>) = throw UnsupportedOperationException(NOT_SUPPORTED)
    override fun clear() = throw UnsupportedOperationException(NOT_SUPPORTED)
}

/**
 * [FactoryResetProtection] through `DevicePolicyManager`. Without an FRP agent (no Play services) the platform throws
 * `UnsupportedOperationException` from `get/setFactoryResetProtectionPolicy`, so [isSupported] reads the policy once
 * ([supportedByRead]). Below API 30 nothing is called.
 */
class DpmFactoryResetProtection(private val handle: DpmHandle) : FactoryResetProtection {

    override fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        handle.dpm.isDeviceOwnerApp(handle.admin.packageName) &&
        supportedByRead { handle.dpm.getFactoryResetProtectionPolicy(handle.admin) }

    override fun current(): ResetProtectionState? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return handle.dpm.getFactoryResetProtectionPolicy(handle.admin)?.let {
            ResetProtectionState(it.factoryResetProtectionAccounts, it.isFactoryResetProtectionEnabled)
        }
    }

    override fun set(accounts: List<String>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw UnsupportedOperationException("factory reset protection needs Android 11")
        }
        val policy = FactoryResetProtectionPolicy.Builder()
            .setFactoryResetProtectionAccounts(accounts)
            .setFactoryResetProtectionEnabled(true)
            .build()
        handle.dpm.setFactoryResetProtectionPolicy(handle.admin, policy)
    }

    override fun clear() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw UnsupportedOperationException("factory reset protection needs Android 11")
        }
        handle.dpm.setFactoryResetProtectionPolicy(handle.admin, null)
    }

    companion object {
        /**
         * Whether [read] (a policy read) shows an FRP agent: only `UnsupportedOperationException` means none. Anything
         * else it throws (a `SecurityException`, a dead service) is passed on: the check failed, which is not
         * "unsupported".
         */
        fun supportedByRead(read: () -> Unit): Boolean = try {
            read()
            true
        } catch (_: UnsupportedOperationException) {
            false
        }
    }
}

/**
 * Tells Google Play services about every policy [platform] sets or clears: Google's DPC guide asks for an explicit
 * `FRP_CONFIG_CHANGED` broadcast to Play services after each one, besides the platform's own
 * `ACTION_RESET_PROTECTION_POLICY_CHANGED`. Sent only after the platform call returned; best effort, so a failure to
 * send is logged and never changes the outcome.
 */
class PlayServicesNotifyingFactoryResetProtection(
    private val platform: FactoryResetProtection,
    private val notify: () -> Unit,
    private val onNotifyFailed: (Throwable) -> Unit = { Log.w(TAG, "$FRP_CONFIG_CHANGED not sent", it) },
) : FactoryResetProtection by platform {

    override fun set(accounts: List<String>) {
        platform.set(accounts)
        notifyPlayServices()
    }

    override fun clear() {
        platform.clear()
        notifyPlayServices()
    }

    private fun notifyPlayServices() {
        runCatching(notify).onFailure(onNotifyFailed)
    }

    companion object {
        private const val TAG = "FactoryResetProtection"
        const val FRP_CONFIG_CHANGED = "com.google.android.gms.auth.FRP_CONFIG_CHANGED"
        const val PLAY_SERVICES = "com.google.android.gms"

        /** Sends [FRP_CONFIG_CHANGED] to Play services only (an explicit broadcast). */
        fun broadcast(context: Context): () -> Unit = {
            context.sendBroadcast(Intent(FRP_CONFIG_CHANGED).setPackage(PLAY_SERVICES))
        }
    }
}
