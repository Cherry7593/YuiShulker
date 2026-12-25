package org.tsl.yuishulker.listener

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ContainerAnchor
import org.tsl.yuishulker.core.ContainerLockRegistry
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DestroyProtectionTest {

    private val worldId = UUID.randomUUID()
    private val left = BlockPos(worldId, 100, 49, 0)
    private val right = BlockPos(worldId, 101, 49, 0)
    private val locks = ContainerLockRegistry()
    private val closed = mutableListOf<BlockPos>()

    @Suppress("UNCHECKED_CAST")
    private fun <T> fake(type: Class<T>, answer: (String) -> Any? = { null }): T =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args[0]
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "Fake(${type.simpleName})"
                else -> answer(method.name) ?: throw UnsupportedOperationException(method.name)
            }
        } as T

    private val world = fake(World::class.java) { if (it == "getUID") worldId else null }

    private fun event(pos: BlockPos, cancelled: Boolean): BlockDestroyEvent {
        val block = fake(Block::class.java) {
            when (it) {
                "getWorld" -> world
                "getX" -> pos.x
                "getY" -> pos.y
                "getZ" -> pos.z
                else -> null
            }
        }
        val data = fake(BlockData::class.java)
        return BlockDestroyEvent(block, data, data, 0, true).apply { isCancelled = cancelled }
    }

    /** 按 onDestroy 的真实注解经 Bukkit 派发，已取消事件是否被跳过由注解决定。 */
    private fun dispatch(event: BlockDestroyEvent) {
        val annotation = ContainerProtectionListener::class.java
            .getMethod("onDestroy", BlockDestroyEvent::class.java).getAnnotation(EventHandler::class.java)
        val executor = EventExecutor { _, e -> saveBeforeDestroy(e as BlockDestroyEvent, locks, closed::add) }
        RegisteredListener(object : Listener {}, executor, annotation.priority, fake(Plugin::class.java), annotation.ignoreCancelled)
            .callEvent(event)
    }

    private fun lockDouble() =
        assertTrue(locks.tryAcquire(ContainerAnchor.double(left, right, 40), UUID.randomUUID(), UUID.randomUUID(), "token"))

    @Test
    fun `cancelled destroy still finishes the edit and keeps the cancellation`() {
        lockDouble()
        val event = event(right, cancelled = true)
        dispatch(event)
        assertEquals(listOf(right), closed)
        assertTrue(event.isCancelled)
    }

    @Test
    fun `normal destroy finishes the edit while unlocked blocks are ignored`() {
        dispatch(event(left, cancelled = false))
        assertTrue(closed.isEmpty())
        lockDouble()
        dispatch(event(left.offset(0, 0, 1), cancelled = false))
        assertTrue(closed.isEmpty())
        dispatch(event(left, cancelled = false))
        assertEquals(listOf(left), closed)
    }
}
