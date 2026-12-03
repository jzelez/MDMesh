package com.mdmesh.core.config

import android.content.ComponentName
import com.mdmesh.core.kiosk.KioskApplier
import com.mdmesh.core.kiosk.KioskHomeSwitch
import com.mdmesh.core.store.InMemoryConfigStateStore
import com.mdmesh.core.store.InMemoryKioskStateStore
import com.mdmesh.kiosk.KioskController
import com.mdmesh.kiosk.KioskResult
import com.mdmesh.policy.ResolvedToggles
import com.mdmesh.policy.factoryreset.FactoryResetWipeHold
import com.mdmesh.policy.factoryreset.ResetProtectionState
import com.mdmesh.policy.factoryreset.WipeHeldFactoryResetPolicy
import com.mdmesh.proto.ConfigApplyPayload
import com.mdmesh.proto.ConfigFactoryResetProtection
import com.mdmesh.proto.ConfigOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The `factoryResetProtection` section of config.apply (protocol 1.13). */
class ConfigApplierResetProtectionTest {

    private object NoKiosk : KioskController {
        override fun enter(homeComponent: ComponentName, allowedPackages: List<String>, features: Int) =
            KioskResult.Ok
        override fun exit() = KioskResult.Ok
        override fun isLocked(context: android.content.Context) = false
        override fun allowedPackages(): List<String> = emptyList()
    }

    private object NoHome : KioskHomeSwitch {
        override fun setClaimEnabled(enabled: Boolean) = Unit
        override fun showLauncher() = Unit
        override fun showOemHome() = Unit
    }

    private val accounts = listOf("117234567890123456789", "109876543210987654321")
    private val store = InMemoryConfigStateStore()
    private val frp = FakeFactoryResetProtection()
    private var nowMs = 1_000L
    private val hold = FactoryResetWipeHold(nowMs = { nowMs })

    private val applier = ConfigApplier(
        { ResolvedToggles(emptyMap()) },
        KioskApplier(NoKiosk, InMemoryKioskStateStore(), NoHome, ComponentName("a", "b")) { false },
        setLocationMode = {},
        store = store,
        setPowerMode = {},
        resetProtection = frp,
        wipeHold = hold,
    )

    private fun doc(revision: String, accounts: List<String>?) = ConfigApplyPayload(
        revision = revision,
        factoryResetProtection = accounts?.let(::ConfigFactoryResetProtection),
    )

    @Test
    fun `absent leaves the device as it is`() = runTest {
        frp.state = ResetProtectionState(accounts, enabled = true)

        val result = applier.apply(doc("r1", null))

        assertFalse(KEY in result.outcomes)
        assertEquals(emptyList<String>(), frp.calls)
        assertEquals("r1", store.load()?.revision)
    }

    @Test
    fun `accounts set an enabled policy, and the same again writes nothing`() = runTest {
        val first = applier.apply(doc("r1", accounts))
        val again = applier.apply(doc("r2", accounts))
        val reapply = applier.reapplyPersisted()!!

        assertEquals(ConfigOutcome.APPLIED, first.outcomes[KEY])
        assertEquals(ConfigOutcome.APPLIED, again.outcomes[KEY])
        assertEquals(ConfigOutcome.APPLIED, reapply.outcomes[KEY])
        assertEquals(listOf("set ${accounts.joinToString(",")}"), frp.calls)
        assertEquals(ResetProtectionState(accounts, enabled = true), frp.state)
        assertEquals("r2", store.load()?.revision)
    }

    @Test
    fun `a policy that differs is written again`() = runTest {
        frp.state = ResetProtectionState(accounts.reversed(), enabled = true)
        applier.apply(doc("r1", accounts))
        frp.state = ResetProtectionState(accounts, enabled = false)
        applier.apply(doc("r2", accounts))

        assertEquals(List(2) { "set ${accounts.joinToString(",")}" }, frp.calls)
    }

    @Test
    fun `no accounts clear the policy, and only when one is set`() = runTest {
        frp.state = ResetProtectionState(accounts, enabled = true)

        val cleared = applier.apply(doc("r1", emptyList()))
        val again = applier.apply(doc("r2", emptyList()))

        assertEquals(ConfigOutcome.APPLIED, cleared.outcomes[KEY])
        assertEquals(ConfigOutcome.APPLIED, again.outcomes[KEY])
        assertEquals(listOf("clear"), frp.calls)
        assertNull(frp.state)
    }

    @Test
    fun `unsupported where the device can't hold it, and the document is saved`() = runTest {
        frp.supported = false

        val result = applier.apply(doc("r1", accounts))

        assertEquals(ConfigOutcome.UNSUPPORTED, result.outcomes[KEY])
        assertEquals(emptyList<String>(), frp.calls)
        assertEquals("r1", store.load()?.revision)
    }

    @Test
    fun `a section without accounts fails and leaves the device as it is`() = runTest {
        frp.state = ResetProtectionState(accounts, enabled = true)

        val result = applier.apply(
            ConfigApplyPayload(revision = "r1", factoryResetProtection = ConfigFactoryResetProtection(accounts = null)),
        )

        assertEquals(
            ConfigOutcome.failed("factoryResetProtection without accounts; device left as it is"),
            result.outcomes[KEY],
        )
        assertEquals(emptyList<String>(), frp.calls)
        assertEquals(ResetProtectionState(accounts, enabled = true), frp.state)
        assertNull(store.load())
    }

    @Test
    fun `a support check that throws fails instead of reporting unsupported`() = runTest {
        frp.checkError = SecurityException("not the device owner any more")

        val result = applier.apply(doc("r1", accounts))

        assertEquals(ConfigOutcome.failed("not the device owner any more"), result.outcomes[KEY])
        assertEquals(emptyList<String>(), frp.calls)
        assertNull(store.load())
    }

    @Test
    fun `a write that throws fails, so the document is not saved and is sent again`() = runTest {
        frp.error = IllegalStateException("FRP agent gone")

        val result = applier.apply(doc("r1", accounts))

        assertEquals(ConfigOutcome.failed("FRP agent gone"), result.outcomes[KEY])
        assertNull(store.load())
        assertFalse(KEY in store.unreleased)
    }

    @Test
    fun `nothing is written while a wipe is under way, and the rest applies`() = runTest {
        hold.hold()

        val result = applier.apply(doc("r1", accounts))

        assertEquals(ConfigOutcome.deferred(WipeHeldFactoryResetPolicy.WIPING), result.outcomes[KEY])
        assertEquals(emptyList<String>(), frp.calls)
        assertEquals("r1", store.load()?.revision)
    }

    @Test
    fun `after a wipe that didn't reset, a configuration without FRP sets the cleared policy again`() = runTest {
        hold.hold()
        hold.keepResetProtection(accounts)
        assertNull("not while the wipe is under way", applier.apply(doc("r1", null)).outcomes[KEY])
        assertEquals(emptyList<String>(), frp.calls)

        nowMs += FactoryResetWipeHold.MAX_HOLD_MS
        applier.apply(doc("r1", null))

        assertEquals(listOf("set ${accounts.joinToString(",")}"), frp.calls)
        assertNull("set once, then dropped", hold.keptResetProtection())
        applier.apply(doc("r1", null))
        assertEquals(1, frp.calls.size)
    }

    @Test
    fun `after a wipe that didn't reset, a configuration with FRP applies its own and drops the kept one`() = runTest {
        hold.hold()
        hold.keepResetProtection(listOf("11"))
        nowMs += FactoryResetWipeHold.MAX_HOLD_MS

        val result = applier.apply(doc("r1", accounts))

        assertEquals(ConfigOutcome.APPLIED, result.outcomes[KEY])
        assertEquals(listOf("set ${accounts.joinToString(",")}"), frp.calls)
        assertNull(hold.keptResetProtection())
    }

    @Test
    fun `a policy that can't be set again is kept for the next apply`() = runTest {
        hold.hold()
        hold.keepResetProtection(accounts)
        nowMs += FactoryResetWipeHold.MAX_HOLD_MS
        frp.error = IllegalStateException("FRP agent gone")

        val result = applier.apply(doc("r1", null))

        assertEquals(accounts, hold.keptResetProtection())
        assertEquals(
            "said, and the document re-sent",
            ConfigOutcome.failed("could not set again the protection a wipe took off (FRP agent gone)"),
            result.outcomes[KEY],
        )
        assertNull(store.load())
    }

    @Test
    fun `a configuration whose own FRP write fails keeps the copy too`() = runTest {
        hold.hold()
        hold.keepResetProtection(listOf("11"))
        nowMs += FactoryResetWipeHold.MAX_HOLD_MS
        frp.error = IllegalStateException("FRP agent gone")

        applier.apply(doc("r1", accounts))

        assertEquals(listOf("11"), hold.keptResetProtection())
    }

    @Test
    fun `a configuration that finds FRP unsupported keeps the copy`() = runTest {
        hold.hold()
        hold.keepResetProtection(listOf("11"))
        nowMs += FactoryResetWipeHold.MAX_HOLD_MS
        frp.supported = false

        val result = applier.apply(doc("r1", accounts))

        assertEquals(ConfigOutcome.UNSUPPORTED, result.outcomes[KEY])
        assertEquals(listOf("11"), hold.keptResetProtection())
    }

    @Test
    fun `a policy the device can't hold now is kept, unsupported, and the document saves`() = runTest {
        hold.hold()
        hold.keepResetProtection(accounts)
        nowMs += FactoryResetWipeHold.MAX_HOLD_MS
        frp.error = UnsupportedOperationException("no FRP agent")

        val result = applier.apply(doc("r1", null))

        assertEquals(ConfigOutcome.UNSUPPORTED, result.outcomes[KEY])
        assertEquals(accounts, hold.keptResetProtection())
        assertEquals("converges instead of failing forever", "r1", store.load()?.revision)

        frp.error = null
        applier.apply(doc("r2", null))
        val set = "set ${accounts.joinToString(",")}"
        assertEquals("tried again later", listOf(set, set), frp.calls)
        assertNull(hold.keptResetProtection())
    }

    private companion object {
        const val KEY = "factoryResetProtection"
    }
}
