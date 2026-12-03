package com.mdmesh.core.command.handlers

import android.app.admin.DevicePolicyManager
import android.os.Build
import android.os.UserManager
import com.mdmesh.core.command.CommandHandler
import com.mdmesh.core.command.CommandResults
import com.mdmesh.policy.factoryreset.FactoryResetProtection
import com.mdmesh.policy.factoryreset.FactoryResetWipeHold
import com.mdmesh.policy.factoryreset.ResetProtectionState
import com.mdmesh.policy.wifi.DpmHandle
import com.mdmesh.proto.CommandEnvelope
import com.mdmesh.proto.CommandResult
import com.mdmesh.proto.DeviceAction
import kotlinx.serialization.json.JsonPrimitive

/**
 * `device.wipe` — factory-reset the whole device. Irreversible. Gated by the `device.wipe`
 * capability token AND UI type-to-confirm. Reports `done` best-effort, though the process is
 * usually torn down before the ack is sent.
 *
 * The restrictions in [WipeRestrictions] (Factory reset: Block) are lifted first, since some vendor
 * recoveries enforce them (#222), and put back if the wipe call fails. Nothing in the lift stops the
 * wipe of a lost device: a block another admin or source keeps (stock Android wipes past it) and a
 * restriction call that threw are reported in the result, and the wipe is still made.
 *
 * [hold] is set before anything is lifted and released when the wipe call throws, so no apply can
 * put the block back once it is lifted: the wipe call can return before the reboot, and the process
 * can die between the lift and the call. A repeat wipe that throws keeps the hold an earlier accepted
 * wipe set: that one may still be heading into recovery. If no reboot follows, the hold expires and the
 * agent re-applies its configuration ([FactoryResetWipeHold]). [exclusive] keeps applies out from the
 * hold to the wipe call (check-in commands already run one at a time).
 *
 * [markConfigStale] (`ConfigStateStore.markStale`) runs before anything is lifted, so the server
 * re-sends the configuration too.
 *
 * Factory reset protection (1.13) is kept unless the payload is `{"resetProtection":"clear"}` (anything else, or
 * none, keeps it: right for a lost device). Clear first saves the enabled policy with [hold]
 * ([FactoryResetWipeHold.keepResetProtection]); if it can't read or save it, the command fails and nothing is
 * cleared or wiped. Then it takes the policy off (a failure is noted, the copy dropped, and the wipe still made) and
 * wipes with `WIPE_RESET_PROTECTION_DATA`. If the wipe call throws, the policy is set again at once (noted in the
 * result) and the copy dropped once that worked; if the call returns and no reset follows, the hold's expiry sets it
 * again (`FactoryResetProtectionSection`). It marks the configuration stale too.
 */
class DeviceWipeHandler(
    private val target: WipeTarget,
    private val hold: FactoryResetWipeHold = FactoryResetWipeHold(),
    private val markConfigStale: () -> Unit = {},
    private val exclusive: suspend (suspend () -> CommandResult) -> CommandResult = { it() },
) : CommandHandler {

    override val type: String = DeviceAction.WIPE

    override suspend fun handle(command: CommandEnvelope): CommandResult {
        if (!target.isDeviceOwner()) {
            return CommandResults.unsupported(command, "wipe requires Device Owner")
        }
        return exclusive { wipe(command) }
    }

    private fun wipe(command: CommandEnvelope): CommandResult {
        val clearProtection = clearsResetProtection(command)
        val wasHeld = hold.held
        hold.hold()
        var stale = false
        val markStale = {
            if (!stale) markConfigStale()
            stale = true
        }
        val lift = WipeRestrictions.lift(target, beforeClear = markStale)
        if (clearProtection) markStale()
        // Saved with the hold before it is cleared, so a wipe that doesn't reset can set it again; without that copy
        // nothing is cleared and nothing wiped.
        val prior = if (clearProtection) {
            runCatching { keepPriorResetProtection() }.getOrElse {
                return notWiped(command, wasHeld, lift, "could not save factory reset protection before clearing it " +
                    "(${it.message})")
            }
        } else {
            null
        }
        val protectionError = if (clearProtection) {
            runCatching { target.clearResetProtection() }.exceptionOrNull()?.let {
                if (prior != null) hold.dropResetProtection() // still in place: nothing to set again
                "could not clear factory reset protection (${it.message})"
            }
        } else {
            null
        }
        val cleared = prior.takeIf { protectionError == null }
        return runCatching {
            target.wipe(clearResetProtection = clearProtection)
            val notes = listOfNotNull(
                liftError(lift)?.let { "$it; wiped anyway" },
                protectionError?.let { "$it; wiped anyway" },
                lift.setElsewhere.takeIf { it.isNotEmpty() }?.let(::elsewhere),
            )
            CommandResults.done(command, notes.joinToString("; ").ifEmpty { null })
        }.getOrElse { error ->
            if (!wasHeld) hold.release()
            val notRestored = WipeRestrictions.restore(target, lift.lifted)
            val notes = listOfNotNull(
                error.message ?: "wipe failed",
                liftError(lift),
                protectionError,
                notRestored.takeIf { it.isNotEmpty() }?.let { "could not restore ${it.joinToString()}" },
                cleared?.let(::restoreResetProtection),
            )
            CommandResults.failed(command, notes.joinToString("; "))
        }
    }

    /** The enabled policy about to be cleared, saved with [hold] first; null when there is none to save. */
    private fun keepPriorResetProtection(): ResetProtectionState? =
        target.currentResetProtection()?.takeIf { it.enabled }?.also { hold.keepResetProtection(it.accounts) }

    /** Nothing was wiped: the hold and the lifted restrictions are put back, and the command fails with [reason]. */
    private fun notWiped(
        command: CommandEnvelope,
        wasHeld: Boolean,
        lift: WipeRestrictions.Lift,
        reason: String,
    ): CommandResult {
        if (!wasHeld) hold.release()
        val notRestored = WipeRestrictions.restore(target, lift.lifted)
        val notes = listOfNotNull(
            "$reason; not wiped",
            liftError(lift),
            notRestored.takeIf { it.isNotEmpty() }?.let { "could not restore ${it.joinToString()}" },
        )
        return CommandResults.failed(command, notes.joinToString("; "))
    }

    /**
     * Sets the enabled policy the wipe took off again; what happened, for the result. The kept copy goes only once
     * that worked; otherwise the next configuration apply sets it ([FactoryResetWipeHold.keptResetProtection]).
     */
    private fun restoreResetProtection(prior: ResetProtectionState): String =
        runCatching { target.restoreResetProtection(prior) }.fold(
            onSuccess = {
                hold.dropResetProtection()
                "factory reset protection set again"
            },
            onFailure = {
                "could not set factory reset protection again (${it.message}); the next configuration apply sets it"
            },
        )

    private fun liftError(lift: WipeRestrictions.Lift) =
        lift.error?.let { "could not lift the factory reset block (${it.message})" }

    private fun elsewhere(keys: List<String>) =
        "another admin or source also blocks factory reset (${keys.joinToString()}); " +
            "some vendor recoveries may refuse it"

    /** Lenient: only a string `clear` clears; a missing or other value keeps the protection. */
    private fun clearsResetProtection(command: CommandEnvelope): Boolean =
        (command.payload?.get(RESET_PROTECTION) as? JsonPrimitive)?.takeIf { it.isString }?.content ==
            RESET_PROTECTION_CLEAR

    companion object {
        const val RESET_PROTECTION = "resetProtection"
        const val RESET_PROTECTION_CLEAR = "clear"
    }
}

/** The device calls a wipe makes; [DpmWipeTarget] on a device, a fake in tests. */
interface WipeTarget {
    fun isDeviceOwner(): Boolean
    /** Whether our admin sets [key]. */
    fun holdsRestriction(key: String): Boolean

    /** Whether [key] is in force from any source (another admin, the system), ours included. */
    fun hasRestriction(key: String): Boolean
    fun addRestriction(key: String)
    fun clearRestriction(key: String)

    /** The factory reset protection policy the device holds; null when none, or where it is unsupported. */
    fun currentResetProtection(): ResetProtectionState?

    /** Takes the factory reset protection policy off, if the device can hold one. */
    fun clearResetProtection()

    /** Sets [prior], a policy [clearResetProtection] took off, again. */
    fun restoreResetProtection(prior: ResetProtectionState)

    /** [clearResetProtection] true also wipes the protection data (`WIPE_RESET_PROTECTION_DATA`). */
    fun wipe(clearResetProtection: Boolean)
}

/**
 * On API 34+ a Device Owner must use [android.app.admin.DevicePolicyManager.wipeDevice] for a
 * full factory reset; the legacy [android.app.admin.DevicePolicyManager.wipeData] is treated as
 * "remove the calling user", which fails on the system user ("User 0 ... cannot be removed").
 * [holdsRestriction] reads our admin's own restrictions; [hasRestriction] asks [UserManager], which
 * sees every source.
 */
class DpmWipeTarget(
    private val handle: DpmHandle,
    private val users: UserManager,
    private val resetProtection: FactoryResetProtection,
) : WipeTarget {
    override fun isDeviceOwner() = handle.dpm.isDeviceOwnerApp(handle.admin.packageName)
    override fun holdsRestriction(key: String) = handle.dpm.getUserRestrictions(handle.admin).getBoolean(key)
    override fun hasRestriction(key: String) = users.hasUserRestriction(key)
    override fun addRestriction(key: String) = handle.dpm.addUserRestriction(handle.admin, key)
    override fun clearRestriction(key: String) = handle.dpm.clearUserRestriction(handle.admin, key)

    override fun currentResetProtection(): ResetProtectionState? =
        if (resetProtection.isSupported()) resetProtection.current() else null

    /** Nothing to clear where the policy is unsupported (below API 30, no FRP agent). */
    override fun clearResetProtection() {
        if (resetProtection.isSupported()) resetProtection.clear()
    }

    override fun restoreResetProtection(prior: ResetProtectionState) = resetProtection.set(prior.accounts)

    override fun wipe(clearResetProtection: Boolean) {
        val flags = if (clearResetProtection) DevicePolicyManager.WIPE_RESET_PROTECTION_DATA else 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            handle.dpm.wipeDevice(flags)
        } else {
            @Suppress("DEPRECATION")
            handle.dpm.wipeData(flags)
        }
    }
}
