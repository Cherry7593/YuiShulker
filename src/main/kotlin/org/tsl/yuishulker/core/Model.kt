package org.tsl.yuishulker.core

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 纯数据快照：把 Bukkit ItemStack 压平为防刷逻辑真正关心的几个事实，便于脱离服务端做单测。
 * 空槽位一律用 `null` 表示。
 */
data class ItemFacts(
    /** `Material.name`，例如 `SHULKER_BOX`、`BARRIER`。 */
    val material: String,
    val amount: Int,
    val isShulker: Boolean,
    /** 自定义名称去除颜色后的纯文本；无自定义名称时为 `null`。 */
    val plainName: String? = null,
    /** 物品 PDC 中的 `active_session` 令牌原文。 */
    val token: String? = null,
    /** 收纳袋等可携带容器内的物品，用于防止借容器夹带违禁品或潜影盒。 */
    val contained: List<ItemFacts> = emptyList(),
)

/** 会话锚定的容器类型；`PREVIEW` 表示箱内只读快照，不写回任何容器。 */
enum class AnchorType { PLAYER_INVENTORY, ENDER_CHEST, PREVIEW, CONTAINER }

/**
 * 锚定位置：`PLAYER_INVENTORY` 使用 `PlayerInventory` 下标（0-35 背包、36-39 盔甲、40 副手），
 * `ENDER_CHEST` 使用末影箱下标。
 */
data class Anchor(val type: AnchorType, val slot: Int, val container: ContainerAnchor? = null) {
    companion object {
        const val OFFHAND_SLOT = 40

        fun playerInventory(slot: Int) = Anchor(AnchorType.PLAYER_INVENTORY, slot)
        fun enderChest(slot: Int) = Anchor(AnchorType.ENDER_CHEST, slot)
        fun preview() = Anchor(AnchorType.PREVIEW, -1)
    }
}

/** 打开入口，用于配置开关与权限判定。 */
enum class OpenSource(val permission: String) {
    HAND("yuishulker.open.hand"),
    INVENTORY("yuishulker.open.inventory"),
    ENDER_CHEST("yuishulker.open.enderchest"),
}

/**
 * 单个便携潜影盒会话的纯状态机部分。
 * - `tryClose` 保证最终写回/清理只执行一次（幂等关闭）；
 * - `requestWrite` 把同一 tick 内的多次修改合并成一次延迟写回。
 */
class ShulkerSession(
    val playerId: UUID,
    val sessionId: UUID,
    val token: String,
    anchor: Anchor,
    val readOnly: Boolean,
    val source: OpenSource = OpenSource.HAND,
    val returnTarget: ReturnTarget? = null,
) {
    fun replacement(id: UUID, token: String, target: Anchor, readOnly: Boolean, source: OpenSource) =
        ShulkerSession(playerId, id, token, target, readOnly, source, returnTarget)

    @Volatile
    var anchor: Anchor = anchor
        internal set

    private val closed = AtomicBoolean(false)
    private val writePending = AtomicBoolean(false)

    val isClosed: Boolean get() = closed.get()

    /** 仅第一次调用返回 `true`。 */
    fun tryClose(): Boolean = closed.compareAndSet(false, true)

    /** 返回 `true` 表示调用方需要真正调度一次写回。 */
    fun requestWrite(): Boolean = !isClosed && writePending.compareAndSet(false, true)

    fun consumeWrite() = writePending.set(false)
}

/** 运行期统计，供 `/yuishulker status` 输出。 */
class RuntimeStats {
    val opens = AtomicLong()
    val blocked = AtomicLong()
}
