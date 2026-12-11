package org.tsl.yuishulker.session

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.block.Container
import org.bukkit.entity.Player
import org.bukkit.inventory.BlockInventoryHolder
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.MenuType
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ReturnRules
import org.tsl.yuishulker.core.ReturnTarget

/** 点击时只捕获定位数据；重开时只用玩家线程上重新核验过的实时方块。 */
internal object ParentViews {
    fun workstation(player: Player, top: Inventory): ReturnTarget.Workstation? = runCatching {
        val type = top.type.name
        if (!ReturnRules.isWorkstation(type)) return null
        val holder = top.getHolder(false)
        val ownWorkbench = type == "WORKBENCH" && holder === player
        val loc = top.location ?: return ReturnRules.portable(type, holder != null && !ownWorkbench)
        val world = loc.world ?: return null
        if (world.uid != player.world.uid || !ready(loc)) return null
        val block = loc.block
        val pos = WorldContainers.posOf(block)
        val target = ReturnRules.bound(type, pos, block.type.name) ?: return null
        if (target.storageMaterial != null) {
            if (holder !is Container || (block.getState(false) as? Container)?.inventory != top) return null
        } else if (holder != null && !ownWorkbench) {
            val validBlockHolder = (holder is BlockInventoryHolder && holder.block == block && holder.inventory == top) ||
                (type == "BEACON" && holder is org.bukkit.block.Beacon && holder.block == block)
            if (!validBlockHolder) return null
        }
        target
    }.getOrNull()

    private fun ready(loc: Location): Boolean {
        val world = loc.world ?: return false
        return world.isChunkLoaded(loc.blockX shr 4, loc.blockZ shr 4) && Bukkit.isOwnedByCurrentRegion(loc)
    }

    fun near(player: Player, blocks: Set<BlockPos>): Boolean {
        val pos = player.location
        return ReturnRules.near(player.world.uid, pos.x, pos.y, pos.z, blocks)
    }

    fun reopen(player: Player, target: ReturnTarget) {
        when (target) {
            ReturnTarget.EnderChest -> player.openInventory(player.enderChest)
            is ReturnTarget.Container -> {
                if (!near(player, target.target.anchor.blocks)) return
                val inventory = target.target.resolve() ?: return
                player.openInventory(inventory)
            }
            is ReturnTarget.Workstation -> openWorkstation(player, target)
        }
    }

    private fun openWorkstation(player: Player, target: ReturnTarget.Workstation) {
        val pos = target.pos
        val loc = if (pos == null) {
            if (ReturnRules.portable(target.type, hasHolder = false) != target) return
            null
        } else {
            if (!near(player, setOf(pos))) return
            val loc = pos.location(player.world)
            if (!ready(loc)) return
            val block = loc.block
            if (ReturnRules.bound(target.type, pos, block.type.name) != target) return
            if (target.storageMaterial != null) {
                val inventory = (block.getState(false) as? Container)?.inventory ?: return
                player.openInventory(inventory)
                return
            }
            loc
        }
        val menu = when (target.type) {
            "WORKBENCH" -> MenuType.CRAFTING
            "ANVIL" -> MenuType.ANVIL
            "ENCHANTING" -> MenuType.ENCHANTMENT
            "GRINDSTONE" -> MenuType.GRINDSTONE
            "STONECUTTER" -> MenuType.STONECUTTER
            "SMITHING" -> MenuType.SMITHING
            "CARTOGRAPHY" -> MenuType.CARTOGRAPHY_TABLE
            "LOOM" -> MenuType.LOOM
            "BEACON" -> MenuType.BEACON
            else -> return
        }
        val builder = menu.builder()
        if (loc != null) builder.location(loc)
        builder.checkReachable(loc != null).build(player).open()
    }
}
