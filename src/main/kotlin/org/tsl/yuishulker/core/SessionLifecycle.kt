package org.tsl.yuishulker.core

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 会话句柄：Bukkit 侧由 `ShulkerInventoryHolder` 实现，单测中用假对象替代。 */
interface SessionHandle {
    val session: ShulkerSession
}

/** 每位玩家同时最多 1 个会话。 */
class SessionRegistry<H : SessionHandle> {
    private val byPlayer = ConcurrentHashMap<UUID, H>()
    private val liveSessions = ConcurrentHashMap.newKeySet<UUID>()

    val size: Int get() = byPlayer.size

    fun tryRegister(handle: H): Boolean {
        if (byPlayer.putIfAbsent(handle.session.playerId, handle) != null) return false
        liveSessions += handle.session.sessionId
        return true
    }

    fun get(playerId: UUID): H? = byPlayer[playerId]

    fun has(playerId: UUID): Boolean = byPlayer.containsKey(playerId)

    fun isLive(sessionId: UUID): Boolean = sessionId in liveSessions

    fun remove(handle: H): Boolean {
        val removed = byPlayer.remove(handle.session.playerId, handle)
        if (removed) liveSessions -= handle.session.sessionId
        return removed
    }

    fun snapshot(): List<H> = byPlayer.values.toList()
}

/** 写回所需的容器读写能力，Bukkit 侧在玩家所属线程上实现。 */
interface SessionIo {
    /** 锚定容器（玩家背包或末影箱）的大小。 */
    fun containerSize(): Int

    fun factsAt(slot: Int): ItemFacts?

    /** 把 GUI 当前内容写入容器 [slot] 处的潜影盒；[stripToken] 为真时同时移除会话令牌。 */
    fun writeContents(slot: Int, stripToken: Boolean)

    /** 清空 GUI 内容，绝不退还给玩家。 */
    fun discardGui()

    fun closeGui()

    fun notifyInvalidated()
}

enum class WritebackOutcome { WRITTEN, QUEUED, FAILED_CLOSED, SKIPPED }

object AnchorResolver {
    /** 先查锚定槽位，再在同一容器内按令牌兜底定位一次；找不到返回 `null`。 */
    fun resolve(anchorSlot: Int, token: String, size: Int, factsAt: (Int) -> ItemFacts?): Int? {
        fun valid(item: ItemFacts?) = item != null && item.isShulker && item.amount == 1 && item.token == token
        if (anchorSlot in 0 until size && valid(factsAt(anchorSlot))) return anchorSlot
        for (slot in 0 until size) {
            if (slot != anchorSlot && valid(factsAt(slot))) return slot
        }
        return null
    }
}

/**
 * 写回与关闭状态机：
 * - [validate]/[sync]：会话存活期间校验锚定，失败即关（清空 GUI、计数、注销、关闭界面）；
 * - [finish]：幂等最终写回 → 剥离令牌 → 清空 GUI → 注销。
 */
class SessionLifecycle<H : SessionHandle>(
    private val registry: SessionRegistry<H>,
    private val stats: RuntimeStats,
) {

    fun validate(handle: H, io: SessionIo): Boolean {
        if (handle.session.isClosed) return false
        if (handle.session.anchor.type == AnchorType.PREVIEW) return true
        if (locate(handle.session, io) != null) return true
        failClose(handle, io)
        return false
    }

    fun sync(handle: H, io: SessionIo): WritebackOutcome {
        val session = handle.session
        if (session.isClosed || session.anchor.type == AnchorType.PREVIEW) return WritebackOutcome.SKIPPED
        val slot = locate(session, io) ?: return failClose(handle, io)
        io.writeContents(slot, stripToken = false)
        return WritebackOutcome.WRITTEN
    }

    fun finish(handle: H, io: SessionIo): WritebackOutcome {
        val session = handle.session
        if (!session.tryClose()) return WritebackOutcome.SKIPPED
        if (session.anchor.type == AnchorType.PREVIEW) {
            try {
                io.discardGui()
            } finally {
                registry.remove(handle)
            }
            return WritebackOutcome.WRITTEN
        }
        val outcome = try {
            val slot = locate(session, io)
            if (slot != null) {
                io.writeContents(slot, stripToken = true)
                WritebackOutcome.WRITTEN
            } else {
                stats.blocked.incrementAndGet()
                WritebackOutcome.FAILED_CLOSED
            }
        } finally {
            io.discardGui()
            registry.remove(handle)
        }
        if (outcome == WritebackOutcome.FAILED_CLOSED) io.notifyInvalidated()
        return outcome
    }

    private fun failClose(handle: H, io: SessionIo): WritebackOutcome {
        if (!handle.session.tryClose()) return WritebackOutcome.SKIPPED
        try {
            io.discardGui()
            stats.blocked.incrementAndGet()
        } finally {
            registry.remove(handle)
        }
        io.closeGui()
        io.notifyInvalidated()
        return WritebackOutcome.FAILED_CLOSED
    }

    private fun locate(session: ShulkerSession, io: SessionIo): Int? {
        val anchor = session.anchor
        val slot = AnchorResolver.resolve(anchor.slot, session.token, io.containerSize(), io::factsAt) ?: return null
        if (slot != anchor.slot) session.anchor = anchor.copy(slot = slot)
        return slot
    }
}
