package org.tsl.yuishulker.session

import org.bukkit.Location
import org.bukkit.inventory.ItemStack
import org.tsl.yuishulker.core.ContentsDelta
import org.tsl.yuishulker.core.DeltaAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ContainerAuditTest {
    data class Call(val user: String, val location: Location, val item: ItemStack, val action: String)

    class FakeApi(private val enabled: Boolean, private val reply: () -> Boolean) {
        val calls = mutableListOf<Call>()

        @Suppress("unused")
        fun isEnabled() = enabled

        @Suppress("unused")
        fun logContainerTransaction(user: String, location: Location, item: ItemStack, action: String): Boolean {
            calls += Call(user, location, item, action)
            return reply()
        }
    }

    class FakeProvider(@Suppress("unused") val api: FakeApi?) {
        @Suppress("unused")
        fun getAPI(): FakeApi? = api
    }

    /** 上游 CoreProtect 只有两参数版本。 */
    class LegacyApi {
        @Suppress("unused", "UNUSED_PARAMETER")
        fun logContainerTransaction(user: String, location: Location): Boolean = error("must not be called")
    }

    class LegacyProvider {
        @Suppress("unused")
        fun getAPI() = LegacyApi()
    }

    private class FakeItem : ItemStack()

    private val location = Location(null, 1.0, 64.0, -3.0)
    private val removed = FakeItem()
    private val added = FakeItem()
    private val deltas = listOf(
        ContentsDelta<ItemStack>(DeltaAction.REMOVE, removed),
        ContentsDelta<ItemStack>(DeltaAction.ADD, added),
    )
    private val warnings = mutableListOf<Throwable>()

    private fun audit(provider: () -> Any?) = ContainerAudit({ listOfNotNull(provider()) }, warnings::add)

    @Test
    fun `every delta reaches the API with user location item and action`() {
        val api = FakeApi(enabled = true) { true }
        val provider = FakeProvider(api)
        audit { provider }.record("Cherry", location, deltas)

        assertEquals(listOf("remove", "add"), api.calls.map { it.action })
        assertSame(removed, api.calls[0].item)
        assertSame(added, api.calls[1].item)
        assertTrue(api.calls.all { it.user == "Cherry" && it.location === location })
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `no change never looks up the provider`() {
        audit { error("must not be called") }.record("Cherry", location, emptyList())
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `missing disabled or incompatible providers are silent`() {
        val disabled = FakeApi(enabled = false) { true }
        listOf(null, FakeProvider(null), FakeProvider(disabled), LegacyProvider(), Any()).forEach { provider ->
            audit { provider }.record("Cherry", location, deltas)
        }
        assertTrue(disabled.calls.isEmpty())
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `rejected entries are not errors`() {
        val api = FakeApi(enabled = true) { false }
        val provider = FakeProvider(api)
        audit { provider }.record("Cherry", location, deltas)
        assertEquals(2, api.calls.size)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `API failures are contained and warned once with the real cause`() {
        val failure = NoClassDefFoundError("boom")
        val api = FakeApi(enabled = true) { throw failure }
        val provider = FakeProvider(api)
        val audit = audit { provider }
        repeat(3) { audit.record("Cherry", location, deltas) }
        assertEquals(6, api.calls.size)
        assertSame(failure, warnings.single())
    }

    @Test
    fun `lookup failures are contained`() {
        audit { error("lookup") }.record("Cherry", location, deltas)
        assertEquals("lookup", warnings.single().message)
    }

    @Test
    fun `a reloaded provider is bound again`() {
        val first = FakeApi(enabled = true) { true }
        val second = FakeApi(enabled = true) { true }
        var current: Any? = FakeProvider(first)
        val audit = audit { current }
        audit.record("Cherry", location, deltas)
        current = null
        audit.record("Cherry", location, deltas)
        current = FakeProvider(second)
        audit.record("Cherry", location, deltas)
        assertEquals(2, first.calls.size)
        assertEquals(2, second.calls.size)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `an unusable provider does not hide a compatible one`() {
        val broken = FakeApi(enabled = false) { true }
        listOf(LegacyProvider(), FakeProvider(null), FakeProvider(broken)).forEach { first ->
            val api = FakeApi(enabled = true) { true }
            val providers = listOf(first, FakeProvider(api))
            ContainerAudit({ providers }, warnings::add).record("Cherry", location, deltas)
            assertEquals(2, api.calls.size)
        }
        assertTrue(broken.calls.isEmpty())
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `only one provider records even when it rejects or is listed twice`() {
        val rejecting = FakeApi(enabled = true) { false }
        val second = FakeApi(enabled = true) { true }
        val first = FakeProvider(rejecting)
        val providers = listOf(first, first, FakeProvider(second))
        ContainerAudit({ providers }, warnings::add).record("Cherry", location, deltas)
        assertEquals(2, rejecting.calls.size)
        assertTrue(second.calls.isEmpty())
    }
}
