package org.tsl.yuishulker.listener

import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPortalEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerKickEvent
import org.bukkit.event.player.PlayerPortalEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.PlayerInventory
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.Anchor
import org.tsl.yuishulker.core.AnchorType
import org.tsl.yuishulker.core.ClickArea
import org.tsl.yuishulker.core.ClickGuard
import org.tsl.yuishulker.core.ClickInput
import org.tsl.yuishulker.core.ClickKind
import org.tsl.yuishulker.core.DenyReason
import org.tsl.yuishulker.core.WritebackOutcome
import org.tsl.yuishulker.session.ShulkerInventoryHolder

/** 会话期间的全链路防刷锁与关闭即清理。 */
class SessionGuardListener(private val plugin: YuiShulkerPlugin) : Listener {

    private val service get() = plugin.service
    private val items get() = plugin.service.items

    // ---- 点击与拖拽 ----

    @EventHandler(priority = EventPriority.LOWEST)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        val view = event.view
        if (clickTouchesActiveToken(event, player)) {
            event.isCancelled = true
            service.notifyDenied(player, DenyReason.SLOT_LOCKED)
            return
        }
        val topHolder = view.topInventory.getHolder(false)
        val handle = service.registry.get(player.uniqueId)

        if (topHolder is ShulkerInventoryHolder && topHolder !== handle) {
            // 已失效会话的残留界面：一律拦截
            event.isCancelled = true
            return
        }
        if (handle == null) return

        val clicked = event.clickedInventory
        val ownView = topHolder === handle
        val area = when {
            clicked == null -> ClickArea.OUTSIDE
            ownView && clicked == view.topInventory -> ClickArea.TOP
            clicked is PlayerInventory -> ClickArea.BOTTOM
            else -> ClickArea.TOP
        }
        val kind = ClickKind.of(event.click)
        val input = ClickInput(
            area = area,
            slot = event.slot,
            kind = kind,
            hotbarButton = event.hotbarButton,
            cursor = items.facts(event.cursor),
            current = items.facts(event.currentItem),
            hotbarItem = if (kind == ClickKind.NUMBER_KEY && event.hotbarButton in 0..8) {
                items.facts(player.inventory.getItem(event.hotbarButton))
            } else {
                null
            },
            offhandItem = if (kind == ClickKind.SWAP_OFFHAND) items.facts(player.inventory.itemInOffHand) else null,
        )
        val context = service.guardContext(player, handle)

        if (!ownView) {
            // 会话存在但当前界面不是会话 GUI（如创造模式背包包）：仅执行锚定锁
            val verdict = ClickGuard.evaluateClick(input, context.copy(canModify = true, bypassBlacklist = true))
            if (verdict.reason == DenyReason.SLOT_LOCKED) {
                event.isCancelled = true
                service.notifyDenied(player, DenyReason.SLOT_LOCKED)
            }
            return
        }

        if (!service.validate(player, handle)) {
            event.isCancelled = true
            return
        }
        val verdict = ClickGuard.evaluateClick(input, context)
        val reason = verdict.reason
        if (reason != null) {
            event.isCancelled = true
            service.notifyDenied(player, reason)
            return
        }
        service.scheduleWrite(player, handle)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDrag(event: InventoryDragEvent) {
        val player = event.whoClicked as? Player ?: return
        val view = event.view
        if (service.hasActiveToken(event.oldCursor)) {
            event.isCancelled = true
            service.notifyDenied(player, DenyReason.SLOT_LOCKED)
            return
        }
        val topHolder = view.topInventory.getHolder(false)
        val handle = service.registry.get(player.uniqueId)
        if (topHolder is ShulkerInventoryHolder && topHolder !== handle) {
            event.isCancelled = true
            return
        }
        if (handle == null) return

        val ownView = topHolder === handle
        val topSize = view.topInventory.size
        val topSlots = if (ownView) event.rawSlots.filter { it < topSize }.toSet() else emptySet()
        val bottomSlots = event.rawSlots
            .filter { raw -> view.getInventory(raw) is PlayerInventory }
            .map(view::convertSlot)
            .toSet()

        if (ownView && !service.validate(player, handle)) {
            event.isCancelled = true
            return
        }
        val verdict = ClickGuard.evaluateDrag(topSlots, bottomSlots, items.facts(event.oldCursor), service.guardContext(player, handle))
        val reason = verdict.reason
        if (reason != null) {
            event.isCancelled = true
            service.notifyDenied(player, reason)
            return
        }
        if (ownView) service.scheduleWrite(player, handle)
    }

    /** 全服任何人：点击涉及带活跃令牌的盒子（当前格、光标、数字键、副手交换、双击聚合）即拒绝。 */
    private fun clickTouchesActiveToken(event: InventoryClickEvent, player: Player): Boolean {
        if (service.hasActiveToken(event.currentItem) || service.hasActiveToken(event.cursor)) return true
        if (event.click == ClickType.DOUBLE_CLICK || event.action == InventoryAction.COLLECT_TO_CURSOR) {
            val material = event.cursor.type
            val view = event.view
            if (sequenceOf(view.topInventory, view.bottomInventory).any { inv ->
                    inv.any { it?.type == material && service.hasActiveToken(it) }
                }) return true
        }
        when (event.click) {
            ClickType.NUMBER_KEY ->
                if (event.hotbarButton in 0..8 && service.hasActiveToken(player.inventory.getItem(event.hotbarButton))) return true
            ClickType.SWAP_OFFHAND ->
                if (service.hasActiveToken(player.inventory.itemInOffHand)) return true
            else -> Unit
        }
        return false
    }

    // ---- 锚定物品的其他移动途径 ----

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        val anchor = service.registry.get(event.player.uniqueId)?.session?.anchor
        val lockedSlot = anchor?.type == AnchorType.PLAYER_INVENTORY &&
            (anchor.slot == event.player.inventory.heldItemSlot || anchor.slot == Anchor.OFFHAND_SLOT)
        if (lockedSlot || service.hasActiveToken(event.mainHandItem) || service.hasActiveToken(event.offHandItem)) {
            event.isCancelled = true
            service.notifyDenied(event.player, DenyReason.SLOT_LOCKED)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onDrop(event: PlayerDropItemEvent) {
        if (!service.hasActiveToken(event.itemDrop.itemStack)) return
        event.isCancelled = true
        service.notifyDenied(event.player, DenyReason.SLOT_LOCKED)
    }

    // ---- 会话期间的世界交互锁 ----
    // 原版客户端开着界面时不会发出这些交互；外挂客户端可在同一 tick 内先改动 GUI、再把锚定盒塞进
    // 装饰罐/展示框等外部容器，借下一 tick 才写回的窗口刷物，因此会话期间一律拒绝

    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteractWhileOpen(event: PlayerInteractEvent) {
        if (!service.registry.has(event.player.uniqueId)) return
        event.setUseItemInHand(Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onInteractEntityWhileOpen(event: PlayerInteractEntityEvent) {
        if (service.registry.has(event.player.uniqueId)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onInteractAtEntityWhileOpen(event: PlayerInteractAtEntityEvent) {
        if (service.registry.has(event.player.uniqueId)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onArmorStandWhileOpen(event: PlayerArmorStandManipulateEvent) {
        if (service.registry.has(event.player.uniqueId)) event.isCancelled = true
    }

    // ---- 关闭即清理 ----

    @EventHandler(priority = EventPriority.MONITOR)
    fun onClose(event: InventoryCloseEvent) {
        val holder = event.inventory.getHolder(false) as? ShulkerInventoryHolder ?: return
        val player = event.player as? Player ?: return
        if (service.registry.get(player.uniqueId) !== holder) return
        val outcome = service.finish(player, holder, playSound = true)
        if (event.reason == InventoryCloseEvent.Reason.PLAYER && outcome == WritebackOutcome.WRITTEN) {
            service.maybeReturnToEnderChest(player, holder.session)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        service.closeSession(event.player, playSound = false)
        service.cooldowns.clear(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onKick(event: PlayerKickEvent) {
        service.closeSession(event.player, playSound = false)
    }

    /** LOWEST：让墓碑类插件看到已写回、已剥离令牌的掉落物。 */
    @EventHandler(priority = EventPriority.LOWEST)
    fun onDeath(event: PlayerDeathEvent) {
        service.finishOnDeath(event.player, event.drops)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChangedWorld(event: PlayerChangedWorldEvent) {
        service.closeSession(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlayerPortal(event: PlayerPortalEvent) {
        service.closeSession(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityPortal(event: EntityPortalEvent) {
        val player = event.entity as? Player ?: return
        service.closeSession(player)
    }
}
