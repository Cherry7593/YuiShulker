package org.tsl.yuishulker.core

import java.util.concurrent.atomic.AtomicBoolean

/**
 * 当前线程已拥有 [chunks] 全部区块时立即写回，消除多等一次区域任务的竞态窗口；
 * 只要有一个区块不归当前线程，就整体交给 [schedule] 回到方块所属区域执行。
 */
internal fun writeNowOrSchedule(
    chunks: Set<ChunkPos>, owned: (ChunkPos) -> Boolean, schedule: (() -> Unit) -> Unit, write: () -> Unit,
) = if (chunks.all(owned)) write() else schedule(write)

/** 玩家发布深拷贝快照；方块线程消费。关闭交接后，延迟到达的旧快照不得覆盖最终版本。 */
internal class ContainerWriteback<T : Any> {
    @Volatile private var latest: T? = null
    @Volatile var finalReady = false
        private set
    private val completed = AtomicBoolean()
    private val invalid = AtomicBoolean()

    val isInvalid get() = invalid.get()
    fun invalidate(): Boolean = invalid.compareAndSet(false, true)

    @Synchronized fun publish(snapshot: T) {
        if (!isInvalid && !finalReady) latest = snapshot
    }

    @Synchronized fun seal(snapshot: T? = null) {
        if (finalReady) return
        if (snapshot != null) latest = snapshot
        finalReady = true
    }

    fun forUpdate(): T? = latest.takeUnless { isInvalid || finalReady }

    /** 未曾开窗或失效时只剥令牌。无论存储成功、失效、抛错，锁都恰好在最终操作之后释放一次。 */
    fun <R> complete(persist: (T?) -> R, release: () -> Unit): R? {
        if (!completed.compareAndSet(false, true)) return null
        return try {
            persist(latest.takeUnless { isInvalid })
        } finally {
            release()
        }
    }
}
