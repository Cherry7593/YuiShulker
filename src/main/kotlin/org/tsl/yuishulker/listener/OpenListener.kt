package org.tsl.yuishulker.listener

import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.Anchor
import org.tsl.yuishulker.core.OpenSource

/**
 * 三个打开入口：手持右键空气、自身背包界面右键、自身末影箱界面右键。
 * 普通箱子、木桶、交易与其他插件 GUI 一律不处理。
 */
class OpenListener(private val plugin: YuiShulkerPlugin) : Listener {

    private val service get() = plugin.service

    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(event: PlayerInteractEvent) {
        val action = event.action
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return
        if (event.useItemInHand() == Event.Result.DENY) return
        val item = event.item ?: return
        if (!service.items.isShulker(item)) return

        val player = event.player
        val settings = plugin.settings
        if (!settings.enabled) {
            if (action == Action.RIGHT_CLICK_AIR && player.hasPermission(Permissions.USE)) plugin.messages.chat(player, "player.disabled")
            return
        }
        if (settings.opening.handRequireSneak && !player.isSneaking) return
        if (action == Action.RIGHT_CLICK_BLOCK) {
            // 右键方块默认保持原版放置；禁止放置时才改为打开，且不抢占可交互方块
            if (!settings.protection.disableShulkerPlacing) return
            val block = event.clickedBlock
            if (block != null && isInteractable(block.type) && !player.isSneaking) return
        }
        if (!service.canUseSource(player, OpenSource.HAND)) return

        val anchor = when (event.hand) {
            EquipmentSlot.HAND -> Anchor.playerInventory(player.inventory.heldItemSlot)
            EquipmentSlot.OFF_HAND -> Anchor.playerInventory(Anchor.OFFHAND_SLOT)
            else -> return
        }
        event.setUseItemInHand(Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
        if (service.registry.has(player.uniqueId)) return
        service.open(player, anchor, OpenSource.HAND)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryClick(event: InventoryClickEvent) {
        if (event.click != ClickType.RIGHT) return
        val player = event.whoClicked as? Player ?: return
        val clicked = event.clickedInventory ?: return
        val current = event.currentItem
        if (!service.items.isShulker(current)) return
        val cursor = event.cursor
        if (!cursor.isEmpty) return

        val top = event.view.topInventory
        val (anchor, source) = when (top.type) {
            InventoryType.CRAFTING, InventoryType.PLAYER -> {
                if (clicked.type != InventoryType.PLAYER) return
                Anchor.playerInventory(event.slot) to OpenSource.INVENTORY
            }
            InventoryType.ENDER_CHEST -> {
                if (!isOwnEnderChest(player, top)) return
                when {
                    clicked == top -> Anchor.enderChest(event.slot) to OpenSource.ENDER_CHEST
                    clicked.type == InventoryType.PLAYER -> Anchor.playerInventory(event.slot) to OpenSource.ENDER_CHEST
                    else -> return
                }
            }
            else -> return
        }
        if (!service.canUseSource(player, source)) return
        if (service.registry.has(player.uniqueId)) return

        event.isCancelled = true
        // 点击事件内不能直接切换界面，延后到玩家线程的下一 tick 并在届时重新校验物品
        service.scheduleOpen(player, anchor, source)
    }

    /** 仅作启发式判断：右键箱子、门等可交互方块时保留原版交互。 */
    @Suppress("DEPRECATION")
    private fun isInteractable(type: org.bukkit.Material): Boolean = type.isInteractable

    /** 只认玩家自己的真实末影箱，其他插件伪造的 ENDER_CHEST 菜单一律不处理。 */
    private fun isOwnEnderChest(player: Player, top: org.bukkit.inventory.Inventory): Boolean =
        top == player.enderChest
}
