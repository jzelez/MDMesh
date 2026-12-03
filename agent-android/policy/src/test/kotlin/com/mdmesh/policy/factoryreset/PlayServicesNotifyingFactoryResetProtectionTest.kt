package com.mdmesh.policy.factoryreset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PlayServicesNotifyingFactoryResetProtectionTest {

    private val events = mutableListOf<String>()

    /** The platform as a record of calls; [error] makes every write throw. */
    private inner class Platform(var error: Exception? = null) : FactoryResetProtection {
        override fun isSupported() = true
        override fun current(): ResetProtectionState? = null
        override fun set(accounts: List<String>) {
            error?.let { throw it }
            events += "set ${accounts.joinToString(",")}"
        }
        override fun clear() {
            error?.let { throw it }
            events += "clear"
        }
    }

    private fun notifying(platform: FactoryResetProtection, notify: () -> Unit = { events += "notify" }) =
        PlayServicesNotifyingFactoryResetProtection(platform, notify) { events += "notify failed: ${it.message}" }

    @Test
    fun `Play services are told after every set and every clear`() {
        val frp = notifying(Platform())
        frp.set(listOf("117", "109"))
        frp.clear()

        assertEquals(listOf("set 117,109", "notify", "clear", "notify"), events)
    }

    @Test
    fun `nothing is sent when the platform call fails`() {
        val frp = notifying(Platform(error = SecurityException("not owner")))

        assertThrows(SecurityException::class.java) { frp.set(listOf("117")) }
        assertThrows(SecurityException::class.java) { frp.clear() }
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun `nothing is sent where factory reset protection is unsupported`() {
        val frp = notifying(UnsupportedFactoryResetProtection)

        assertThrows(UnsupportedOperationException::class.java) { frp.set(listOf("117")) }
        assertThrows(UnsupportedOperationException::class.java) { frp.clear() }
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun `a broadcast that fails is logged and the set and clear still succeed`() {
        val frp = notifying(Platform()) { throw IllegalStateException("no Play services") }
        frp.set(listOf("117"))
        frp.clear()

        assertEquals(
            listOf("set 117", "notify failed: no Play services", "clear", "notify failed: no Play services"),
            events,
        )
    }
}
