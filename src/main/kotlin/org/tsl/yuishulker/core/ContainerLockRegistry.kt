package org.tsl.yuishulker.core

import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 区块坐标（含世界 UUID）。 */
data class ChunkPos(val worldId: UUID, val chunkX: Int, val chunkZ: Int)

/** 方块坐标（含世界 UUID），纯数据，不依赖 Bukkit；按 worldId、x、y、z 排序。 */
data class BlockPos(val worldId: UUID, val x: Int, val y: Int, val z: Int) : Comparable<BlockPos> {
    val chunk: ChunkPos get() = ChunkPos(worldId, x shr 4, z shr 4)

    fun offset(dx: Int, dy: Int = 0, dz: Int = 0) = BlockPos(worldId, x + dx, y + dy, z + dz)

    override fun compareTo(other: BlockPos): Int {
        val w = worldId.compareTo(other.worldId)
        if (w != 0) return w
        val cx = x.compareTo(other.x)
        if (cx != 0) return cx
        val cy = y.compareTo(other.y)
        if (cy != 0) return cy
        return z.compareTo(other.z)
    }
}

/** 单个容器槽位的锁键：容器主方块 + 槽位。 */
data class ContainerSlotKey(val primary: BlockPos, val slot: Int)

/**
 * 被锁定的容器拓扑与槽位。[blocks] 为 1（单箱）或 2（双箱）个方块，[primary] 必须是其中最小者；
 * 槽位范围按完整容器计：单箱 0..26，双箱 0..53。
 */
data class ContainerAnchor(val primary: BlockPos, val blocks: Set<BlockPos>, val slot: Int) {
    init {
        require(blocks.size in 1..2) { "blocks must contain 1 or 2 positions" }
        require(primary == blocks.min()) { "primary must be the minimum block" }
        require(slot in 0 until blocks.size * 27) { "slot out of range: $slot" }
    }

    val key: ContainerSlotKey get() = ContainerSlotKey(primary, slot)

    companion object {
        fun single(pos: BlockPos, slot: Int) = ContainerAnchor(pos, setOf(pos), slot)

        /** 双箱归一化：与传入顺序无关，primary 取较小者。 */
        fun double(a: BlockPos, b: BlockPos, slot: Int): ContainerAnchor {
            require(a.worldId == b.worldId && a.y == b.y &&
                kotlin.math.abs(a.x.toLong() - b.x) + kotlin.math.abs(a.z.toLong() - b.z) == 1L)
            val set = setOf(a, b)
            return ContainerAnchor(set.min(), set, slot)
        }
    }
}

/**
 * 被便携会话占用（编辑锁定）的世界容器登记表。
 * 同一槽位独占，同一容器不同槽位可并发；写入串行化，读取走并发容器，可跨线程调用。
 */
class ContainerLockRegistry {
    private class Lease(
        val sessionId: UUID,
        val playerId: UUID,
        val token: String,
        val key: ContainerSlotKey,
        val blocks: Set<BlockPos>,
    ) {
        val chunks: Set<ChunkPos> = blocks.mapTo(HashSet()) { it.chunk }
    }

    private val lock = Any()
    private val leases = ConcurrentHashMap<UUID, Lease>()
    private val slotLocks = ConcurrentHashMap<ContainerSlotKey, UUID>()
    private val tokenLocks = ConcurrentHashMap<String, UUID>()
    private val blockRefCounts = ConcurrentHashMap<BlockPos, Int>()
    private val chunkRefCounts = ConcurrentHashMap<ChunkPos, Int>()
    /** 方块 -> 其所属容器拓扑（blocks 集合）。 */
    private val topology = ConcurrentHashMap<BlockPos, Set<BlockPos>>()
    /** 修改时按区块发布不可变快照；卸载回调无需遍历全服或复制玩家列表。 */
    private class Occupants(val sessions: Map<UUID, UUID>) {
        val players: Set<UUID> = Collections.unmodifiableSet(sessions.values.toSet())
    }
    private val chunkSessions = ConcurrentHashMap<ChunkPos, Occupants>()

    /** 超快早退：当前是否存在任何锁。 */
    fun hasActiveLocks(): Boolean = !leases.isEmpty()

    /**
     * 为会话获取 [anchor] 的槽位锁。槽位已被占用、会话/令牌重复、
     * 或与已锁定的不同拓扑（单箱/双箱）重叠时返回 `false`。
     */
    fun tryAcquire(anchor: ContainerAnchor, sessionId: UUID, playerId: UUID, token: String): Boolean =
        synchronized(lock) {
            if (leases.containsKey(sessionId) || tokenLocks.containsKey(token)) return false
            if (anchor.blocks.any { b -> topology[b]?.let { it != anchor.blocks } == true }) return false
            val key = anchor.key
            if (slotLocks.containsKey(key)) return false

            val lease = Lease(sessionId, playerId, token, key, anchor.blocks.toSet())
            slotLocks[key] = sessionId
            tokenLocks[token] = sessionId
            for (b in lease.blocks) {
                blockRefCounts.merge(b, 1, Int::plus)
                topology[b] = lease.blocks
            }
            for (c in lease.chunks) {
                chunkRefCounts.merge(c, 1, Int::plus)
                val previous = chunkSessions[c]?.sessions.orEmpty()
                chunkSessions[c] = Occupants(previous + (sessionId to playerId))
            }
            leases[sessionId] = lease // 所有保护索引就绪之后才发布快速入口
            true
        }

    /** 释放会话持有的锁；幂等，返回是否确实释放了东西。 */
    fun release(sessionId: UUID): Boolean = synchronized(lock) {
        val lease = leases.remove(sessionId) ?: return false
        slotLocks.remove(lease.key, sessionId)
        tokenLocks.remove(lease.token, sessionId)
        for (b in lease.blocks) {
            if (blockRefCounts.merge(b, -1, Int::plus) == 0) {
                blockRefCounts.remove(b)
                topology.remove(b)
            }
        }
        for (c in lease.chunks) {
            if (chunkRefCounts.merge(c, -1, Int::plus) == 0) chunkRefCounts.remove(c)
            chunkSessions.computeIfPresent(c) { _, occupants ->
                if (occupants.sessions.size == 1) null else Occupants(occupants.sessions - sessionId)
            }
        }
        true
    }

    fun isBlockLocked(pos: BlockPos): Boolean = blockRefCounts.containsKey(pos)

    fun isChunkLocked(chunk: ChunkPos): Boolean = chunkRefCounts.containsKey(chunk)

    fun isSessionLocked(sessionId: UUID): Boolean = leases.containsKey(sessionId)

    fun hasToken(token: String): Boolean = tokenLocks.containsKey(token)

    /** 在指定区块内持有锁的玩家集合。 */
    fun sessionsInChunk(chunk: ChunkPos): Set<UUID> =
        chunkSessions[chunk]?.players.orEmpty()

    internal fun sessionIdsInChunk(chunk: ChunkPos): Set<UUID> = chunkSessions[chunk]?.sessions?.keys.orEmpty()

    /** 正在编辑 [pos] 所属容器（含双箱另一半）的会话。 */
    internal fun sessionIdsAtBlock(pos: BlockPos): Set<UUID> {
        if (!isBlockLocked(pos)) return emptySet()
        return sessionIdsInChunk(pos.chunk).filterTo(HashSet()) { leases[it]?.blocks?.contains(pos) == true }
    }

    /**
     * 新放置的容器 [placedPos] 是否会与相邻已锁定的单箱并成大箱子。
     * 仅检查同世界水平四邻；邻居必须是已锁定单箱且 [sameMaterial] 判定材质相同。
     */
    fun isAdjacentLockedSingle(placedPos: BlockPos, sameMaterial: (BlockPos) -> Boolean): Boolean {
        if (!hasActiveLocks()) return false
        return HORIZONTAL.any { (dx, dz) ->
            val neighbor = placedPos.offset(dx, 0, dz)
            topology[neighbor]?.size == 1 && sameMaterial(neighbor)
        }
    }

    private companion object {
        val HORIZONTAL = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
    }
}
