package org.tsl.yuishulker.listener

import org.bukkit.entity.Item
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin

/** 全局防误用护栏：放置、发射、掉落物伤害与开盒期间指令。 */
class ProtectionListener(private val plugin: YuiShulkerPlugin) : Listener {

    private val service get() = plugin.service

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        val item = event.itemInHand
        if (!service.items.isShulker(item)) return
        if (service.hasActiveToken(item)) {
            event.isCancelled = true
            return
        }
        if (plugin.settings.protection.disableShulkerPlacing) {
            event.isCancelled = true
            plugin.messages.chat(event.player, "player.placing-disabled")
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onDispense(event: BlockDispenseEvent) {
        val item = event.item
        if (!service.items.isShulker(item)) return
        if (plugin.settings.protection.disableShulkerDispensing || service.hasActiveToken(item)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onItemDamage(event: EntityDamageEvent) {
        if (!plugin.settings.protection.undestroyableShulkers) return
        val entity = event.entity as? Item ?: return
        if (service.items.isShulker(entity.itemStack)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        val protection = plugin.settings.protection
        if (!protection.disableCommandsWhileOpen) return
        val player = event.player
        if (!service.registry.has(player.uniqueId)) return
        if (player.hasPermission(Permissions.BYPASS_COMMANDS)) return
        if (protection.commandWhitelist.allows(event.message)) return
        event.isCancelled = true
        plugin.messages.chat(player, "player.cant-run-commands")
    }
}

/** 仅在 `protection.disable-moving-while-open: true` 时注册，默认零空转开销。 */
class MoveListener(private val plugin: YuiShulkerPlugin) : Listener {

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        if (!event.hasChangedPosition()) return
        val player = event.player
        val service = plugin.service
        if (!service.registry.has(player.uniqueId)) return
        service.closeSession(player)
        plugin.messages.actionBar(player, "player.moving-disabled")
    }
}
