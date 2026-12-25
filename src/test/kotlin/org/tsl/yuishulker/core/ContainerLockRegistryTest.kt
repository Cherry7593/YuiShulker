package org.tsl.yuishulker.core

import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContainerLockRegistryTest {
    private val world = UUID.randomUUID()
    private val s1 = UUID.randomUUID()
    private val s2 = UUID.randomUUID()
    private val s3 = UUID.randomUUID()
    private val p1 = UUID.randomUUID()
    private val p2 = UUID.randomUUID()
    private val left = BlockPos(world, 10, 64, 10)
    private val right = BlockPos(world, 11, 64, 10)

    @Test
    fun `anchor normalizes double chest and validates`() {
        val x = ContainerAnchor.double(right, left, 53)
        val y = ContainerAnchor.double(left, right, 53)
        assertEquals(left, x.primary)
        assertEquals(x, y)
        assertEquals(ContainerSlotKey(left, 53), x.key)
        assertFailsWith<IllegalArgumentException> { ContainerAnchor.single(left, 27) }
        assertFailsWith<IllegalArgumentException> { ContainerAnchor.double(left, right, 54) }
        assertFailsWith<IllegalArgumentException> { ContainerAnchor(right, setOf(left, right), 0) }
    }

    @Test
    fun `block ordering is world then x y z`() {
        assertTrue(BlockPos(world, 1, 5, 5) < BlockPos(world, 2, 0, 0))
        assertTrue(BlockPos(world, 1, 1, 9) < BlockPos(world, 1, 2, 0))
        assertTrue(BlockPos(world, 1, 1, 1) < BlockPos(world, 1, 1, 2))
    }

    @Test
    fun `same slot is exclusive and duplicate session or token rejected`() {
        val r = ContainerLockRegistry()
        val a = ContainerAnchor.single(left, 3)
        assertFalse(r.hasActiveLocks())
        assertTrue(r.tryAcquire(a, s1, p1, "t1"))
        assertTrue(r.hasActiveLocks())
        assertFalse(r.tryAcquire(a, s2, p2, "t2"))
        assertFalse(r.tryAcquire(ContainerAnchor.single(left, 4), s1, p1, "t3"))
        assertFalse(r.tryAcquire(ContainerAnchor.single(left, 4), s2, p2, "t1"))
    }

    @Test
    fun `different slots of same double chest run concurrently`() {
        val r = ContainerLockRegistry()
        assertTrue(r.tryAcquire(ContainerAnchor.double(left, right, 0), s1, p1, "t1"))
        assertTrue(r.tryAcquire(ContainerAnchor.double(right, left, 40), s2, p2, "t2"))
        assertFalse(r.tryAcquire(ContainerAnchor.double(left, right, 40), s3, p2, "t3"))
        assertTrue(r.release(s1))
        assertTrue(r.isBlockLocked(left))
        assertTrue(r.isBlockLocked(right))
        assertTrue(r.release(s2))
        assertFalse(r.isBlockLocked(left))
        assertFalse(r.isBlockLocked(right))
        assertFalse(r.hasActiveLocks())
    }

    @Test
    fun `simultaneous requests arbitrate by canonical double chest slot`() {
        val r = ContainerLockRegistry()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val start = CyclicBarrier(4)
            val results = (0..3).map { i -> pool.submit<Boolean> {
                val anchor = if (i % 2 == 0) ContainerAnchor.double(left, right, i / 2)
                else ContainerAnchor.double(right, left, i / 2)
                start.await(5, TimeUnit.SECONDS)
                r.tryAcquire(anchor, UUID.randomUUID(), UUID.randomUUID(), "token-$i")
            } }.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, results.take(2).count { it })
            assertEquals(1, results.takeLast(2).count { it })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `overlapping different topology is rejected`() {
        val r = ContainerLockRegistry()
        assertTrue(r.tryAcquire(ContainerAnchor.single(left, 0), s1, p1, "t1"))
        assertFalse(r.tryAcquire(ContainerAnchor.double(left, right, 1), s2, p2, "t2"))
        r.release(s1)
        assertTrue(r.tryAcquire(ContainerAnchor.double(left, right, 1), s2, p2, "t2"))
        assertFalse(r.tryAcquire(ContainerAnchor.single(right, 0), s3, p1, "t3"))
    }

    @Test
    fun `release is idempotent and clears token and session`() {
        val r = ContainerLockRegistry()
        r.tryAcquire(ContainerAnchor.single(left, 0), s1, p1, "t1")
        assertTrue(r.hasToken("t1"))
        assertTrue(r.isSessionLocked(s1))
        assertTrue(r.release(s1))
        assertFalse(r.release(s1))
        assertFalse(r.hasToken("t1"))
        assertFalse(r.isSessionLocked(s1))
        assertFalse(r.isBlockLocked(left))
        assertTrue(r.tryAcquire(ContainerAnchor.single(left, 0), s2, p2, "t1"))
    }

    @Test
    fun `chunk queries report locked chunks and players`() {
        val r = ContainerLockRegistry()
        val edgeL = BlockPos(world, 15, 64, 0)
        val edgeR = BlockPos(world, 16, 64, 0)
        val c0 = ChunkPos(world, 0, 0)
        val c1 = ChunkPos(world, 1, 0)
        assertEquals(ChunkPos(world, -1, -1), BlockPos(world, -1, 0, -16).chunk)
        assertTrue(r.tryAcquire(ContainerAnchor.double(edgeL, edgeR, 0), s1, p1, "t1"))
        assertTrue(r.tryAcquire(ContainerAnchor.double(edgeL, edgeR, 1), s2, p2, "t2"))
        assertTrue(r.isChunkLocked(c0))
        assertTrue(r.isChunkLocked(c1))
        assertEquals(setOf(p1, p2), r.sessionsInChunk(c1))
        r.release(s1)
        assertEquals(setOf(p2), r.sessionsInChunk(c0))
        r.release(s2)
        assertFalse(r.isChunkLocked(c0))
        assertEquals(emptySet(), r.sessionsInChunk(c1))
    }

    @Test
    fun `block query finds every session of that container from either half only`() {
        val r = ContainerLockRegistry()
        assertTrue(r.tryAcquire(ContainerAnchor.double(left, right, 0), s1, p1, "t1"))
        assertTrue(r.tryAcquire(ContainerAnchor.double(left, right, 53), s2, p2, "t2"))
        assertTrue(r.tryAcquire(ContainerAnchor.single(left.offset(0, 1), 0), s3, p1, "t3"))
        assertEquals(setOf(s1, s2), r.sessionIdsAtBlock(left))
        assertEquals(setOf(s1, s2), r.sessionIdsAtBlock(right))
        r.release(s1)
        assertEquals(setOf(s2), r.sessionIdsAtBlock(right))
        assertEquals(emptySet(), r.sessionIdsAtBlock(left.offset(0, 0, 1)))
    }

    @Test
    fun `adjacent locked single respects direction material and topology`() {
        val r = ContainerLockRegistry()
        r.tryAcquire(ContainerAnchor.single(left, 0), s1, p1, "t1")
        for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
            assertTrue(r.isAdjacentLockedSingle(left.offset(dx, 0, dz)) { true })
            assertFalse(r.isAdjacentLockedSingle(left.offset(dx, 0, dz)) { false })
        }
        assertFalse(r.isAdjacentLockedSingle(left.offset(0, 1, 0)) { true })
        assertFalse(r.isAdjacentLockedSingle(left.offset(1, 0, 1)) { true })
        assertFalse(r.isAdjacentLockedSingle(BlockPos(UUID.randomUUID(), 11, 64, 10)) { true })

        val far = BlockPos(world, 100, 64, 100)
        r.tryAcquire(ContainerAnchor.double(far, far.offset(1), 0), s2, p2, "t2")
        assertFalse(r.isAdjacentLockedSingle(far.offset(0, 0, 1)) { true })
    }
}
