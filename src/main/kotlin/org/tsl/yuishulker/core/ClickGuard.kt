package org.tsl.yuishulker.core

import org.bukkit.event.inventory.ClickType

/** 被点击区域：会话 GUI 顶部容器、玩家背包或窗口外侧。 */
enum class ClickArea { TOP, BOTTOM, OUTSIDE }

/** 与 Bukkit `ClickType` 解耦的点击类别。 */
enum class ClickKind {
    LEFT, RIGHT, SHIFT, NUMBER_KEY, SWAP_OFFHAND, DROP, CONTROL_DROP, DOUBLE_CLICK, MIDDLE, CREATIVE, OTHER;

    companion object {
        fun of(type: ClickType): ClickKind = when (type) {
            ClickType.LEFT -> LEFT
            ClickType.RIGHT -> RIGHT
            ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT -> SHIFT
            ClickType.NUMBER_KEY -> NUMBER_KEY
            ClickType.SWAP_OFFHAND -> SWAP_OFFHAND
            ClickType.DROP -> DROP
            ClickType.CONTROL_DROP -> CONTROL_DROP
            ClickType.DOUBLE_CLICK -> DOUBLE_CLICK
            ClickType.MIDDLE -> MIDDLE
            ClickType.CREATIVE -> CREATIVE
            else -> OTHER
        }
    }
}

enum class DenyReason { SLOT_LOCKED, NESTED_SHULKER, BANNED_ITEM, READ_ONLY }

data class GuardVerdict(val reason: DenyReason?) {
    val allowed: Boolean get() = reason == null

    companion object {
        val ALLOW = GuardVerdict(null)
        fun deny(reason: DenyReason) = GuardVerdict(reason)
    }
}

data class ClickInput(
    val area: ClickArea,
    /** 被点击容器内的槽位下标；窗口外为 -1。 */
    val slot: Int,
    val kind: ClickKind,
    val hotbarButton: Int = -1,
    val cursor: ItemFacts? = null,
    val current: ItemFacts? = null,
    /** 数字键交换时对应热键栏的物品。 */
    val hotbarItem: ItemFacts? = null,
    /** 副手交换时的副手物品。 */
    val offhandItem: ItemFacts? = null,
)

data class GuardContext(
    /** 锚定在玩家背包时的槽位下标；锚定在末影箱时为 `null`。 */
    val anchorSlot: Int?,
    val token: String,
    val canModify: Boolean,
    val blacklist: ItemBlacklist = ItemBlacklist.EMPTY,
    val bypassBlacklist: Boolean = false,
)

/**
 * 会话 GUI 内点击/拖拽的防刷判定（纯函数）。
 * 判定顺序：锚定槽位锁定 → 只读 → 套娃 → 违禁品。
 */
object ClickGuard {

    fun evaluateClick(input: ClickInput, ctx: GuardContext): GuardVerdict {
        if (touchesAnchor(input, ctx)) return GuardVerdict.deny(DenyReason.SLOT_LOCKED)

        if (!ctx.canModify && touchesTop(input)) return GuardVerdict.deny(DenyReason.READ_ONLY)

        for (item in incomingItems(input)) {
            itemVerdict(item, ctx)?.let { return it }
        }
        return GuardVerdict.ALLOW
    }

    /**
     * @param topSlots 落在顶部容器内的槽位
     * @param bottomSlots 落在玩家背包内的槽位（PlayerInventory 下标）
     * @param dragged 拖拽前光标上的物品
     */
    fun evaluateDrag(topSlots: Set<Int>, bottomSlots: Set<Int>, dragged: ItemFacts?, ctx: GuardContext): GuardVerdict {
        if (ctx.anchorSlot != null && ctx.anchorSlot in bottomSlots) return GuardVerdict.deny(DenyReason.SLOT_LOCKED)
        if (dragged?.token == ctx.token) return GuardVerdict.deny(DenyReason.SLOT_LOCKED)
        if (topSlots.isEmpty()) return GuardVerdict.ALLOW
        if (!ctx.canModify) return GuardVerdict.deny(DenyReason.READ_ONLY)
        return itemVerdict(dragged, ctx) ?: GuardVerdict.ALLOW
    }

    /** 校验某件物品是否允许放入潜影盒（防套娃、黑名单及收纳袋递归夹带）。 */
    fun evaluateIncomingItem(
        item: ItemFacts?,
        blacklist: ItemBlacklist = ItemBlacklist.EMPTY,
        bypassBlacklist: Boolean = false,
    ): DenyReason? = itemVerdict(item, blacklist, bypassBlacklist)?.reason

    private fun itemVerdict(item: ItemFacts?, ctx: GuardContext, depth: Int = 0): GuardVerdict? =
        itemVerdict(item, ctx.blacklist, ctx.bypassBlacklist, depth)

    private fun itemVerdict(
        item: ItemFacts?,
        blacklist: ItemBlacklist,
        bypassBlacklist: Boolean,
        depth: Int = 0,
    ): GuardVerdict? {
        if (item == null) return null
        if (item.isShulker) return GuardVerdict.deny(DenyReason.NESTED_SHULKER)
        if (!bypassBlacklist && blacklist.isBanned(item)) return GuardVerdict.deny(DenyReason.BANNED_ITEM)
        if (depth >= MAX_CONTAINER_DEPTH) return null
        // 收纳袋等容器物品：逐个检查其中夹带的物品
        for (inner in item.contained) {
            itemVerdict(inner, blacklist, bypassBlacklist, depth + 1)?.let { return it }
        }
        return null
    }

    private const val MAX_CONTAINER_DEPTH = 8

    private fun touchesAnchor(input: ClickInput, ctx: GuardContext): Boolean {
        val anchor = ctx.anchorSlot
        if (anchor != null) {
            if (input.area == ClickArea.BOTTOM && input.slot == anchor) return true
            if (input.kind == ClickKind.NUMBER_KEY && input.hotbarButton == anchor) return true
            if (input.kind == ClickKind.SWAP_OFFHAND && anchor == Anchor.OFFHAND_SLOT) return true
        }
        // 兜底：无论锚定在哪，任何携带当前会话令牌的物品都不允许被搬动
        if (input.current?.token == ctx.token || input.cursor?.token == ctx.token) return true
        if (input.kind == ClickKind.NUMBER_KEY && input.hotbarItem?.token == ctx.token) return true
        if (input.kind == ClickKind.SWAP_OFFHAND && input.offhandItem?.token == ctx.token) return true
        // 双击聚合可能把同类潜影盒（含锚定盒）收集到光标
        if (input.kind == ClickKind.DOUBLE_CLICK && input.cursor?.isShulker == true) return true
        return false
    }

    private fun touchesTop(input: ClickInput): Boolean = when {
        input.area == ClickArea.TOP -> true
        input.area == ClickArea.BOTTOM && input.kind == ClickKind.SHIFT -> true
        input.kind == ClickKind.DOUBLE_CLICK -> true
        else -> false
    }

    /** 本次点击可能进入顶部容器的物品。 */
    private fun incomingItems(input: ClickInput): List<ItemFacts> = when (input.area) {
        ClickArea.TOP -> when (input.kind) {
            ClickKind.LEFT, ClickKind.RIGHT, ClickKind.CREATIVE -> listOfNotNull(input.cursor)
            ClickKind.NUMBER_KEY -> listOfNotNull(input.hotbarItem)
            ClickKind.SWAP_OFFHAND -> listOfNotNull(input.offhandItem)
            ClickKind.SHIFT, ClickKind.DROP, ClickKind.CONTROL_DROP, ClickKind.MIDDLE, ClickKind.DOUBLE_CLICK -> emptyList()
            ClickKind.OTHER -> listOfNotNull(input.cursor, input.hotbarItem, input.offhandItem)
        }
        ClickArea.BOTTOM -> if (input.kind == ClickKind.SHIFT) listOfNotNull(input.current) else emptyList()
        ClickArea.OUTSIDE -> emptyList()
    }
}
