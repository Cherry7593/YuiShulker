package org.tsl.yuishulker.core

/** 差异计算所需的物品操作；Bukkit 适配在 `session/`，测试可注入纯数据替身。 */
internal interface StackOps<T : Any> {
    /** 空气或无效物品必须返回 0。 */
    fun amount(item: T): Int
    fun maxStack(item: T): Int

    /** 忽略数量的精确匹配：类型与全部元数据一致。 */
    fun similar(a: T, b: T): Boolean

    /** 返回独立副本，不得修改 [item]。 */
    fun copy(item: T, amount: Int): T
}

internal enum class DeltaAction(val id: String) { REMOVE("remove"), ADD("add") }

internal data class ContentsDelta<T : Any>(val action: DeltaAction, val item: T)

internal object ContentsDiff {
    private class Group<T>(val sample: T, var net: Int)

    /** 按物品汇总净变化，与槽位无关；先列取出再列存入，单项数量不超过堆叠上限。 */
    fun <T : Any> diff(before: List<T?>, after: List<T?>, ops: StackOps<T>): List<ContentsDelta<T>> {
        val groups = mutableListOf<Group<T>>()
        fun tally(items: List<T?>, sign: Int) {
            for (item in items) {
                val amount = item?.let(ops::amount) ?: continue
                if (amount <= 0) continue
                val group = groups.firstOrNull { ops.similar(it.sample, item) } ?: Group(item, 0).also(groups::add)
                group.net += sign * amount
            }
        }
        tally(before, -1)
        tally(after, 1)

        val deltas = mutableListOf<ContentsDelta<T>>()
        fun emit(action: DeltaAction, sample: T, total: Int) {
            val limit = ops.maxStack(sample).coerceAtLeast(1)
            var left = total
            while (left > 0) {
                val part = minOf(left, limit)
                deltas += ContentsDelta(action, ops.copy(sample, part))
                left -= part
            }
        }
        groups.forEach { emit(DeltaAction.REMOVE, it.sample, -it.net) }
        groups.forEach { emit(DeltaAction.ADD, it.sample, it.net) }
        return deltas
    }
}

/** 容器写回与记账的唯一顺序：只有内容确实写入且 [store] 正常返回后才会记账。 */
internal object AuditedStore {
    /**
     * @param contents `null` 表示回滚，只存回物品，不写内容也不记账
     * @param write 把内容写入物品副本，返回是否真的写入
     * @param prepare 存回前的最后处理，返回 `false` 则放弃存回
     * @return 物品是否已存回真实容器
     */
    inline fun <C : Any> run(
        contents: C?, write: (C) -> Boolean, prepare: () -> Boolean, store: () -> Unit, audit: (C) -> Unit,
    ): Boolean {
        val written = contents?.takeIf { write(it) }
        if (!prepare()) return false
        store()
        if (written != null) audit(written)
        return true
    }
}

/**
 * 单个会话的审计基线。只能在真实写回成功后调用 [commit]，因此失败与回滚不会产生记录，
 * 周期写回与最终写回共用同一基线也不会重复记账。传入的快照之后不得再被修改。
 */
internal class ContentsLedger<T : Any>(initial: List<T?>, private val ops: StackOps<T>) {
    private var baseline = initial

    /** 返回相对上次成功写回的净变化，并推进基线。 */
    @Synchronized fun commit(written: List<T?>): List<ContentsDelta<T>> {
        val deltas = ContentsDiff.diff(baseline, written, ops)
        baseline = written
        return deltas
    }
}
