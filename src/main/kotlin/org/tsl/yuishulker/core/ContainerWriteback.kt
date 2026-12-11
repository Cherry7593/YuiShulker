package org.tsl.yuishulker.core

import java.util.concurrent.atomic.AtomicBoolean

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
