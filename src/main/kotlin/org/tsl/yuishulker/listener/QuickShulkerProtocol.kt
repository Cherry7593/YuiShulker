package org.tsl.yuishulker.listener

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.PlayerInventory
import org.bukkit.plugin.messaging.PluginMessageListener
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.Anchor
import org.tsl.yuishulker.core.OpenSource

/**
 * 兼容 Quick Shulker 客户端 Mod 协议（仅响应潜影盒）：
 * - 入站 `quickshulker:open_shulker_packet`：4 字节大端 int，表示当前容器视图中的 rawSlot；
 * - 出站 `quickshulker:open_inv`：0 字节空包，指示客户端在关闭当前潜影盒后自动切回背包界面。
 */
class QuickShulkerProtocol(private val plugin: YuiShulkerPlugin) : PluginMessageListener {

    private val service get() = plugin.service

    fun register() {
        val messenger = plugin.server.messenger
        messenger.registerIncomingPluginChannel(plugin, OPEN_SHULKER_CHANNEL, this)
        messenger.registerOutgoingPluginChannel(plugin, OPEN_INVENTORY_CHANNEL)
    }

    fun unregister() {
        val messenger = plugin.server.messenger
        messenger.unregisterIncomingPluginChannel(plugin, OPEN_SHULKER_CHANNEL, this)
        messenger.unregisterOutgoingPluginChannel(plugin, OPEN_INVENTORY_CHANNEL)
    }

    override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
        if (channel != OPEN_SHULKER_CHANNEL) return
        val settings = plugin.settings
        if (!settings.enabled || !settings.opening.quickShulkerProtocol) return
        val rawSlot = decodeOpenSlot(message) ?: return
        player.scheduler.run(plugin, { _ -> handleOpenRequest(player, rawSlot) }, null)
    }

    private fun handleOpenRequest(player: Player, rawSlot: Int) {
        val settings = plugin.settings
        if (!settings.enabled || !settings.opening.quickShulkerProtocol) return
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return

        val view = player.openInventory
        val clicked = runCatching { view.getInventory(rawSlot) }.getOrNull() ?: return
        if (clicked !is PlayerInventory) return

        val invSlot = view.convertSlot(rawSlot)
        if (!isAllowedPlayerSlot(invSlot)) return

        val anchor = Anchor.playerInventory(invSlot)
        val current = service.registry.get(player.uniqueId)
        if (current != null) {
            if (view.topInventory.getHolder(false) !== current) return
            if (current.session.anchor == anchor) {
                service.closeSession(player, playSound = true)
                sendOpenInventory(player)
                return
            }
            val target = player.inventory.getItem(invSlot)
            if (!service.items.isShulker(target)) return
            if (!service.canUseSource(player, OpenSource.INVENTORY)) return
            service.closeSession(player, playSound = false)
            service.open(player, anchor, OpenSource.INVENTORY)
            return
        }

        val target = player.inventory.getItem(invSlot)
        if (!service.items.isShulker(target)) return

        val source = resolveOpenSource(player, invSlot) ?: return
        service.open(player, anchor, source)
    }

    private fun resolveOpenSource(player: Player, invSlot: Int): OpenSource? {
        val top = player.openInventory.topInventory
        return when (top.type) {
            InventoryType.CRAFTING, InventoryType.PLAYER -> {
                val isHeld = invSlot == player.inventory.heldItemSlot || invSlot == Anchor.OFFHAND_SLOT
                if (isHeld && service.canUseSource(player, OpenSource.HAND)) OpenSource.HAND
                else OpenSource.INVENTORY
            }
            InventoryType.ENDER_CHEST -> {
                if (top == player.enderChest) OpenSource.ENDER_CHEST else null
            }
            else -> {
                if (plugin.settings.opening.fromVanillaContainers && OpenListener.isAllowedVanillaTop(top)) {
                    OpenSource.INVENTORY
                } else {
                    null
                }
            }
        }
    }

    private fun sendOpenInventory(player: Player) {
        if (!player.isOnline) return
        runCatching { player.sendPluginMessage(plugin, OPEN_INVENTORY_CHANNEL, EMPTY_PAYLOAD) }
    }

    companion object {
        const val OPEN_SHULKER_CHANNEL = "quickshulker:open_shulker_packet"
        const val OPEN_INVENTORY_CHANNEL = "quickshulker:open_inv"
        private val EMPTY_PAYLOAD = ByteArray(0)

        /** 仅接受 4 字节非负大端整数，过滤畸形或越界数据包。 */
        internal fun decodeOpenSlot(message: ByteArray): Int? {
            if (message.size != 4) return null
            val slot = ((message[0].toInt() and 0xFF) shl 24) or
                ((message[1].toInt() and 0xFF) shl 16) or
                ((message[2].toInt() and 0xFF) shl 8) or
                (message[3].toInt() and 0xFF)
            return slot.takeIf { it >= 0 }
        }

        /** 仅允许玩家主背包、快捷栏（0..35）与副手（40），排除盔甲槽（36..39）与其他非法下标。 */
        internal fun isAllowedPlayerSlot(invSlot: Int): Boolean =
            invSlot in 0..35 || invSlot == Anchor.OFFHAND_SLOT
    }
}
