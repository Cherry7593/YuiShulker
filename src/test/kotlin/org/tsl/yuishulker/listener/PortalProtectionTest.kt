package org.tsl.yuishulker.listener

import org.bukkit.World
import org.bukkit.block.BlockState
import org.bukkit.event.world.PortalCreateEvent
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ContainerAnchor
import org.tsl.yuishulker.core.ContainerLockRegistry
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortalProtectionTest {

    private val worldId = UUID.randomUUID()
    private val world = fake(World::class.java) { if (it == "getUID") worldId else null }

    @Suppress("UNCHECKED_CAST")
    private fun <T> fake(type: Class<T>, answer: (String) -> Any?): T =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args[0]
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "Fake(${type.simpleName})"
                else -> answer(method.name) ?: throw UnsupportedOperationException(method.name)
            }
        } as T

    private fun state(pos: BlockPos, onRead: () -> Unit = {}): BlockState = fake(BlockState::class.java) {
        onRead()
        when (it) {
            "getWorld" -> world
            "getX" -> pos.x
            "getY" -> pos.y
            "getZ" -> pos.z
            else -> null // 含 getBlock/getType：保护逻辑不得访问真实方块
        }
    }

    /** 末地平台范围：5x5，高度 -1..2。 */
    private val platform = (-2..2).flatMap { x -> (-2..2).flatMap { z -> (48..51).map { y -> BlockPos(worldId, 100 + x, y, z) } } }

    private fun event(positions: List<BlockPos> = platform, onRead: () -> Unit = {}) = PortalCreateEvent(
        positions.mapTo(ArrayList()) { state(it, onRead) }, world, null, PortalCreateEvent.CreateReason.END_PLATFORM,
    )

    private fun PortalCreateEvent.positions() = blocks.map { BlockPos(worldId, it.x, it.y, it.z) }

    private fun lock(locks: ContainerLockRegistry, anchor: ContainerAnchor): UUID = UUID.randomUUID().also {
        assertTrue(locks.tryAcquire(anchor, it, UUID.randomUUID(), "token-$it"))
    }

    @Test
    fun `locked single chest is kept while the rest of the platform is rebuilt`() {
        val locks = ContainerLockRegistry()
        val chest = BlockPos(worldId, 101, 49, 1)
        lock(locks, ContainerAnchor.single(chest, 0))
        val event = event()
        keepLockedBlocks(event, locks)
        assertEquals(platform - chest, event.positions())
        assertFalse(event.isCancelled)
    }

    @Test
    fun `both halves of a locked double chest are kept`() {
        val locks = ContainerLockRegistry()
        val left = BlockPos(worldId, 100, 49, 0)
        val right = BlockPos(worldId, 101, 49, 0)
        lock(locks, ContainerAnchor.double(left, right, 40))
        val event = event()
        keepLockedBlocks(event, locks)
        assertEquals(platform - left - right, event.positions())
    }

    @Test
    fun `double chest crossing the platform edge keeps the half inside`() {
        val locks = ContainerLockRegistry()
        val inside = BlockPos(worldId, 102, 49, 0)
        lock(locks, ContainerAnchor.double(inside, BlockPos(worldId, 103, 49, 0), 0))
        val event = event()
        keepLockedBlocks(event, locks)
        assertEquals(platform - inside, event.positions())
    }

    @Test
    fun `no active locks returns before reading any block`() {
        val locks = ContainerLockRegistry()
        locks.release(lock(locks, ContainerAnchor.single(BlockPos(worldId, 100, 49, 0), 0)))
        var reads = 0
        val event = event(onRead = { reads++ })
        keepLockedBlocks(event, locks)
        assertEquals(0, reads)
        assertEquals(platform.size, event.blocks.size)
    }

    @Test
    fun `locks in another world do not affect the platform`() {
        val locks = ContainerLockRegistry()
        lock(locks, ContainerAnchor.single(BlockPos(UUID.randomUUID(), 100, 49, 0), 0))
        val event = event()
        keepLockedBlocks(event, locks)
        assertEquals(platform, event.positions())
    }
}
