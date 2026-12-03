package com.mdmesh.core.command

import com.mdmesh.core.command.handlers.DeviceWipeHandler
import com.mdmesh.core.command.handlers.WipeRestrictions
import com.mdmesh.core.command.handlers.WipeTarget
import com.mdmesh.policy.UserRestrictions
import com.mdmesh.policy.factoryreset.FactoryResetWipeHold
import com.mdmesh.policy.factoryreset.ResetProtectionState
import com.mdmesh.policy.factoryreset.SavedWipeHold
import com.mdmesh.policy.factoryreset.WipeHoldStore
import com.mdmesh.proto.CommandEnvelope
import com.mdmesh.proto.CommandResult
import com.mdmesh.proto.CommandStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHub #222: a vendor recovery (HyperOS) refused to format data while Factory reset: Block was set, leaving the
 * device stuck in recovery. The wipe lifts the block first and puts it back if the wipe call fails.
 */
class DeviceWipeHandlerTest {

    private class FakeDevice(
        var deviceOwner: Boolean = true,
        /** Our admin sets the block. */
        blocked: Boolean = false,
        /** Another source (another admin, a vendor default) sets the block, so clearing ours doesn't lift it. */
        private val blockedElsewhere: Boolean = false,
        private val wipeError: Exception? = null,
        /** The restriction check throws once something was cleared (a dying system service). */
        private val checkFailsAfterClear: Boolean = false,
        /** Putting a restriction back throws. */
        private val addFails: Boolean = false,
    ) : WipeTarget {
        /** Ours only. */
        val restrictions = if (blocked) mutableSetOf(KEY) else mutableSetOf()
        val calls = mutableListOf<String>()
        var onClear: () -> Unit = {}

        /** Clearing factory reset protection throws this. */
        var clearResetProtectionError: Exception? = null

        /** The factory reset protection policy the device holds. */
        var resetProtection: ResetProtectionState? = null

        /** Setting factory reset protection again throws this. */
        var restoreResetProtectionError: Exception? = null

        /** Reading factory reset protection throws this. */
        var readResetProtectionError: Exception? = null

        override fun isDeviceOwner() = deviceOwner
        override fun holdsRestriction(key: String) = key in restrictions
        override fun hasRestriction(key: String): Boolean {
            check(!(checkFailsAfterClear && calls.any { it.startsWith("clear") })) { "user manager gone" }
            return key in restrictions || (blockedElsewhere && key == KEY)
        }
        override fun addRestriction(key: String) {
            calls += "add $key"
            check(!addFails) { "add refused" }
            restrictions += key
        }
        override fun clearRestriction(key: String) {
            onClear()
            calls += "clear $key"
            restrictions -= key
        }
        override fun currentResetProtection(): ResetProtectionState? {
            readResetProtectionError?.let { throw it }
            return resetProtection
        }
        override fun clearResetProtection() {
            calls += "clear FRP"
            clearResetProtectionError?.let { throw it }
            resetProtection = null
        }
        override fun restoreResetProtection(prior: ResetProtectionState) {
            calls += "set FRP ${prior.accounts.joinToString(",")}"
            restoreResetProtectionError?.let { throw it }
            resetProtection = prior
        }
        override fun wipe(clearResetProtection: Boolean) {
            // Not through hasRestriction: that one may be set to throw.
            val frp = if (clearResetProtection) " +FRP" else ""
            calls += "wipe blocked=${KEY in restrictions || blockedElsewhere}$frp"
            wipeError?.let { throw it }
        }
    }

    private val command = CommandEnvelope(
        commandId = "c1",
        issuedAt = "2026-01-01T00:00:00Z",
        type = "device.wipe",
    )

    private suspend fun wipe(device: FakeDevice): CommandResult = DeviceWipeHandler(device).handle(command)

    private fun wipeWith(payload: JsonObject) = command.copy(payload = payload)

    private val clearResetProtection = wipeWith(buildJsonObject { put("resetProtection", "clear") })

    @Test
    fun `lifts Factory reset Block before wiping`() = runTest {
        val device = FakeDevice(blocked = true)

        val result = wipe(device)

        assertEquals(CommandStatus.DONE, result.status)
        assertEquals(listOf("clear $KEY", "wipe blocked=false"), device.calls)
    }

    @Test
    fun `restores Factory reset Block when the wipe call throws`() = runTest {
        val device = FakeDevice(blocked = true, wipeError = SecurityException("wipe refused"))

        val result = wipe(device)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals("wipe refused", result.detail)
        assertEquals(listOf("clear $KEY", "wipe blocked=false", "add $KEY"), device.calls)
        assertTrue(KEY in device.restrictions)
    }

    @Test
    fun `leaves the restrictions alone when Factory reset is not blocked`() = runTest {
        val device = FakeDevice(blocked = false, wipeError = IllegalStateException("boom"))

        wipe(device)

        assertEquals(listOf("wipe blocked=false"), device.calls)
        assertFalse(KEY in device.restrictions)
    }

    /** Stock Android wipes past another admin's block; refusing would stop wiping a lost device. */
    @Test
    fun `lifts ours and still wipes when another source also blocks, and says so`() = runTest {
        val device = FakeDevice(blocked = true, blockedElsewhere = true)

        val result = wipe(device)

        assertEquals(CommandStatus.DONE, result.status)
        assertEquals(
            "another admin or source also blocks factory reset ($KEY); some vendor recoveries may refuse it",
            result.detail,
        )
        assertEquals(listOf("clear $KEY", "wipe blocked=true"), device.calls)
    }

    @Test
    fun `wipes without touching our restrictions when only another source blocks`() = runTest {
        val device = FakeDevice(blocked = false, blockedElsewhere = true)

        val result = wipe(device)

        assertEquals(CommandStatus.DONE, result.status)
        assertTrue(result.detail.orEmpty().startsWith("another admin or source also blocks factory reset"))
        // Never cleared, so never restored: no block of ours is added that the configuration didn't set.
        assertEquals(listOf("wipe blocked=true"), device.calls)
        assertFalse(KEY in device.restrictions)
    }

    /**
     * PR #227 review: a lost device is always wiped. A check that throws after ours was cleared doesn't stop the wipe,
     * and ours stays off for it: putting it back first is what stopped HyperOS recovery (#222).
     */
    @Test
    fun `still wipes with ours lifted when checking the block throws, and says so`() = runTest {
        val device = FakeDevice(blocked = true, checkFailsAfterClear = true)

        val result = wipe(device)

        assertEquals(CommandStatus.DONE, result.status)
        assertEquals("could not lift the factory reset block (user manager gone); wiped anyway", result.detail)
        assertEquals(listOf("clear $KEY", "wipe blocked=false"), device.calls)
    }

    @Test
    fun `still wipes when clearing the block throws`() = runTest {
        val device = FakeDevice(blocked = true).apply { onClear = { throw SecurityException("clear refused") } }

        val result = wipe(device)

        assertEquals(CommandStatus.DONE, result.status)
        assertEquals("could not lift the factory reset block (clear refused); wiped anyway", result.detail)
        assertEquals(listOf("wipe blocked=true"), device.calls)
    }

    @Test
    fun `reports the lift error, the wipe error and what it could not put back`() = runTest {
        val device = FakeDevice(
            blocked = true,
            checkFailsAfterClear = true,
            addFails = true,
            wipeError = SecurityException("wipe refused"),
        )

        val result = wipe(device)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals(
            "wipe refused; could not lift the factory reset block (user manager gone); could not restore $KEY",
            result.detail,
        )
        assertEquals(listOf("clear $KEY", "wipe blocked=false", "add $KEY"), device.calls)
    }

    /** No apply may put the block back once it is lifted, even if the process dies before the wipe call. */
    @Test
    fun `holds before lifting the block`() = runTest {
        val hold = FactoryResetWipeHold()
        val heldAtClear = mutableListOf<Boolean>()
        val device = FakeDevice(blocked = true).apply { onClear = { heldAtClear += hold.held } }

        DeviceWipeHandler(device, hold).handle(command)

        assertEquals(listOf(true), heldAtClear)
        assertTrue(hold.held)
    }

    @Test
    fun `keeps the hold when the lift check fails and the wipe goes ahead`() = runTest {
        val hold = FactoryResetWipeHold()

        DeviceWipeHandler(FakeDevice(blocked = true, checkFailsAfterClear = true), hold).handle(command)

        assertTrue(hold.held)
    }

    @Test
    fun `releases the hold when the wipe call throws`() = runTest {
        val hold = FactoryResetWipeHold()

        DeviceWipeHandler(FakeDevice(blocked = true, wipeError = SecurityException("no")), hold).handle(command)

        assertFalse(hold.held)
    }

    @Test
    fun `says so when our block can't be put back after the wipe call throws`() = runTest {
        val device = FakeDevice(blocked = true, wipeError = SecurityException("wipe refused"), addFails = true)

        val result = wipe(device)

        assertEquals("wipe refused; could not restore $KEY", result.detail)
    }

    @Test
    fun `restores the block when checking it throws after the clear and the wipe throws too`() = runTest {
        val device = FakeDevice(blocked = true, checkFailsAfterClear = true, wipeError = SecurityException("no"))

        val result = wipe(device)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals(listOf("clear $KEY", "wipe blocked=false", "add $KEY"), device.calls)
        assertTrue(KEY in device.restrictions)
    }

    @Test
    fun `lifts only the factory reset block, never the kiosk's safe boot block`() {
        assertEquals(listOf(KEY), WipeRestrictions.keys)
        assertFalse(UserRestrictions.DISALLOW_SAFE_BOOT in WipeRestrictions.keys)
    }

    /** If the process dies between the lift and the wipe call, the server must re-send the configuration. */
    @Test
    fun `marks the configuration stale before lifting the block`() = runTest {
        val device = FakeDevice(blocked = true)

        DeviceWipeHandler(device, markConfigStale = { device.calls += "stale" }).handle(command)

        assertEquals(listOf("stale", "clear $KEY", "wipe blocked=false"), device.calls)
    }

    @Test
    fun `leaves the configuration alone when nothing is lifted`() = runTest {
        val device = FakeDevice(blocked = false)

        DeviceWipeHandler(device, markConfigStale = { device.calls += "stale" }).handle(command)

        assertEquals(listOf("wipe blocked=false"), device.calls)
    }

    @Test
    fun `is unsupported without Device Owner`() = runTest {
        val device = FakeDevice(deviceOwner = false, blocked = true)

        val result = wipe(device)

        assertEquals(CommandStatus.UNSUPPORTED, result.status)
        assertTrue(device.calls.isEmpty())
    }

    @Test
    fun `runs the lift and the wipe as one exclusive step`() = runTest {
        val device = FakeDevice(blocked = true)
        val trace = mutableListOf<String>()
        val handler = DeviceWipeHandler(device) { block ->
            trace += "lock"
            block().also { trace += "unlock after ${device.calls}" }
        }

        handler.handle(command)

        assertEquals(listOf("lock", "unlock after [clear $KEY, wipe blocked=false]"), trace)
    }

    /** A lost or stolen device keeps its factory reset protection: the default, and anything but `clear`. */
    @Test
    fun `keeps factory reset protection unless the payload says clear`() = runTest {
        val payloads = listOf(
            null,
            buildJsonObject { put("resetProtection", "keep") },
            buildJsonObject { put("resetProtection", "CLEAR") },
            buildJsonObject { put("resetProtection", true) },
            buildJsonObject { putJsonObject("resetProtection") { put("mode", "clear") } },
            buildJsonObject { put("other", "clear") },
        )
        for (payload in payloads) {
            val device = FakeDevice(blocked = true)

            val result = DeviceWipeHandler(device).handle(command.copy(payload = payload))

            assertEquals("$payload", CommandStatus.DONE, result.status)
            assertEquals("$payload", listOf("clear $KEY", "wipe blocked=false"), device.calls)
        }
    }

    @Test
    fun `clear takes the policy off after the lift, then wipes the protection data too`() = runTest {
        val device = FakeDevice(blocked = true)

        val result = DeviceWipeHandler(device, markConfigStale = { device.calls += "stale" })
            .handle(clearResetProtection)

        assertEquals(CommandStatus.DONE, result.status)
        assertEquals(listOf("stale", "clear $KEY", "clear FRP", "wipe blocked=false +FRP"), device.calls)
    }

    /** A wipe that then fails leaves the device without its policy: the re-sent configuration sets it again. */
    @Test
    fun `clear marks the configuration stale even when no block is lifted`() = runTest {
        val device = FakeDevice(blocked = false)

        DeviceWipeHandler(device, markConfigStale = { device.calls += "stale" }).handle(clearResetProtection)

        assertEquals(listOf("stale", "clear FRP", "wipe blocked=false +FRP"), device.calls)
    }

    @Test
    fun `still wipes when clearing the protection throws, and says so`() = runTest {
        val device = FakeDevice().apply { clearResetProtectionError = SecurityException("no FRP agent") }

        val result = DeviceWipeHandler(device).handle(clearResetProtection)

        assertEquals(CommandStatus.DONE, result.status)
        assertEquals("could not clear factory reset protection (no FRP agent); wiped anyway", result.detail)
        assertEquals(listOf("clear FRP", "wipe blocked=false +FRP"), device.calls)
    }

    @Test
    fun `a failed wipe after clearing reports both and restores the block`() = runTest {
        val device = FakeDevice(blocked = true, wipeError = SecurityException("wipe refused"))
            .apply { clearResetProtectionError = IllegalStateException("gone") }

        val result = DeviceWipeHandler(device).handle(clearResetProtection)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals("wipe refused; could not clear factory reset protection (gone)", result.detail)
        assertEquals(listOf("clear $KEY", "clear FRP", "wipe blocked=false +FRP", "add $KEY"), device.calls)
    }

    @Test
    fun `a failed wipe after clearing sets the protection again`() = runTest {
        val prior = ResetProtectionState(listOf("117234567890123456789"), enabled = true)
        val device = FakeDevice(wipeError = SecurityException("wipe refused")).apply { resetProtection = prior }

        val result = DeviceWipeHandler(device).handle(clearResetProtection)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals("wipe refused; factory reset protection set again", result.detail)
        assertEquals(listOf("clear FRP", "wipe blocked=false +FRP", "set FRP 117234567890123456789"), device.calls)
        assertEquals(prior, device.resetProtection)
    }

    @Test
    fun `a wipe call that returns keeps the cleared policy with the hold, one that throws drops it`() = runTest {
        val prior = ResetProtectionState(listOf("117234567890123456789"), enabled = true)
        var nowMs = 1_000L
        val hold = FactoryResetWipeHold(nowMs = { nowMs })

        DeviceWipeHandler(FakeDevice().apply { resetProtection = prior }, hold).handle(clearResetProtection)
        nowMs += FactoryResetWipeHold.MAX_HOLD_MS
        assertEquals("no reset followed: the hold's expiry sets it again", prior.accounts, hold.keptResetProtection())

        hold.dropResetProtection()
        val failing = FakeDevice(wipeError = SecurityException("wipe refused")).apply { resetProtection = prior }
        DeviceWipeHandler(failing, hold).handle(clearResetProtection)
        assertNull("set again at once instead", hold.keptResetProtection())
        assertEquals(prior, failing.resetProtection)
    }

    @Test
    fun `a failed wipe says when the protection could not be set again`() = runTest {
        val device = FakeDevice(wipeError = SecurityException("wipe refused")).apply {
            resetProtection = ResetProtectionState(listOf("11"), enabled = true)
            restoreResetProtectionError = IllegalStateException("FRP agent gone")
        }

        val result = DeviceWipeHandler(device).handle(clearResetProtection)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals(
            "wipe refused; could not set factory reset protection again (FRP agent gone); " +
                "the next configuration apply sets it",
            result.detail,
        )
    }

    @Test
    fun `a policy that can't be set again stays kept for the next configuration apply`() = runTest {
        val hold = FactoryResetWipeHold()
        val device = FakeDevice(wipeError = SecurityException("wipe refused")).apply {
            resetProtection = ResetProtectionState(listOf("11"), enabled = true)
            restoreResetProtectionError = IllegalStateException("FRP agent gone")
        }

        DeviceWipeHandler(device, hold).handle(clearResetProtection)

        assertEquals("released, but the copy stays", listOf("11"), hold.keptResetProtection())
    }

    @Test
    fun `nothing is cleared or wiped when the policy can't be saved first`() = runTest {
        val store = object : WipeHoldStore {
            override var saved: SavedWipeHold? = null
            override var resetProtection: List<String>?
                get() = null
                set(v) = check(v == null) { "disk full" }
        }
        val prior = ResetProtectionState(listOf("11"), enabled = true)
        val device = FakeDevice(blocked = true).apply { resetProtection = prior }
        val hold = FactoryResetWipeHold(store)

        val result = DeviceWipeHandler(device, hold).handle(clearResetProtection)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals(
            "could not save factory reset protection before clearing it (disk full); not wiped",
            result.detail,
        )
        assertEquals("the block is back, nothing else happened", listOf("clear $KEY", "add $KEY"), device.calls)
        assertEquals(prior, device.resetProtection)
        assertFalse(hold.held)
    }

    @Test
    fun `nothing is cleared or wiped when the policy can't be read first`() = runTest {
        val device = FakeDevice().apply { readResetProtectionError = SecurityException("no FRP agent") }

        val result = DeviceWipeHandler(device).handle(clearResetProtection)

        assertEquals(CommandStatus.FAILED, result.status)
        assertEquals(
            "could not save factory reset protection before clearing it (no FRP agent); not wiped",
            result.detail,
        )
        assertTrue(device.calls.toString(), device.calls.isEmpty())
    }

    @Test
    fun `a clear that throws drops the saved copy and still wipes`() = runTest {
        val hold = FactoryResetWipeHold()
        val device = FakeDevice().apply {
            resetProtection = ResetProtectionState(listOf("11"), enabled = true)
            clearResetProtectionError = SecurityException("no FRP agent")
        }

        val result = DeviceWipeHandler(device, hold).handle(clearResetProtection)

        assertEquals(CommandStatus.DONE, result.status)
        hold.release()
        assertNull(hold.keptResetProtection())
    }

    @Test
    fun `a failed wipe sets nothing again when there was no enabled policy`() = runTest {
        for (prior in listOf(null, ResetProtectionState(listOf("11"), enabled = false))) {
            val device = FakeDevice(wipeError = SecurityException("wipe refused")).apply { resetProtection = prior }

            val result = DeviceWipeHandler(device).handle(clearResetProtection)

            assertEquals("$prior", "wipe refused", result.detail)
            assertEquals("$prior", listOf("clear FRP", "wipe blocked=false +FRP"), device.calls)
        }
    }

    private companion object {
        const val KEY = UserRestrictions.DISALLOW_FACTORY_RESET
    }
}
