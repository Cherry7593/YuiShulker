package org.tsl.yuishulker.core

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContainerWritebackTest {
    @Test
    fun `latest snapshot wins and closing keeps token until final IO returns`() {
        val writes = ContainerWriteback<List<Int>>()
        val locks = ContainerLockRegistry()
        val id = UUID.randomUUID()
        val pos = BlockPos(UUID.randomUUID(), 0, 64, 0)
        assertTrue(locks.tryAcquire(ContainerAnchor.single(pos, 0), id, UUID.randomUUID(), "token"))
        writes.publish(listOf(1))
        writes.publish(listOf(2))
        assertEquals(listOf(2), writes.forUpdate())
        writes.seal(listOf(3))
        writes.publish(listOf(4))
        writes.seal(listOf(5))
        assertNull(writes.forUpdate())
        writes.complete({ final ->
            assertTrue(locks.hasToken("token"))
            assertTrue(locks.isBlockLocked(pos))
            assertEquals(listOf(3), final)
        }, { locks.release(id) })
        assertFalse(locks.hasActiveLocks())
        writes.complete({ error("second write") }, { error("second release") })
    }

    @Test
    fun `owned chunks write immediately and foreign chunks go through the region task`() {
        val world = UUID.randomUUID()
        val near = ChunkPos(world, 0, 0)
        val far = ChunkPos(world, 1, 0)
        var writes = 0
        val queued = mutableListOf<() -> Unit>()
        fun submit(owned: Set<ChunkPos>) =
            writeNowOrSchedule(setOf(near, far), owned::contains, { queued += it }) { writes++ }

        submit(setOf(near, far))
        assertEquals(1, writes)
        assertTrue(queued.isEmpty())

        submit(setOf(near)) // 双箱跨区块时，只拥有一半也不能直接写
        assertEquals(1, writes)
        queued.single()()
        assertEquals(2, writes)
    }

    @Test
    fun `cancelled open only strips its token`() {
        val writes = ContainerWriteback<Int>()
        writes.seal()
        var released = false
        writes.complete({ assertNull(it) }, { released = true })
        assertTrue(released)
    }

    @Test
    fun `invalidation discards snapshots even if the final submit was already queued`() {
        val writes = ContainerWriteback<Int>()
        writes.publish(1)
        writes.seal(2)
        assertTrue(writes.invalidate())
        assertFalse(writes.invalidate())
        writes.complete({ assertNull(it) }, {})
    }

    @Test
    fun `retired owner keeps last published snapshot and releases even on failed IO`() {
        val writes = ContainerWriteback<Int>()
        writes.publish(7)
        writes.seal()
        var released = false
        assertFailsWith<IllegalStateException> {
            writes.complete({ assertEquals(7, it); error("write failed") }, { released = true })
        }
        assertTrue(released)
    }
}
