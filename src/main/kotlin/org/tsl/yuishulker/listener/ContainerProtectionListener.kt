package org.tsl.yuishulker.listener

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ChunkPos

/** 容器内编辑会话期间的方块保护：被锁定的容器不可破坏/移动，区块卸载时安全关会话。 */
class ContainerProtectionListener(private val plugin: YuiShulkerPlugin) : Listener {

    private val service get() = plugin.service
    private val locks get() = plugin.service.containerLocks

    private fun Block.pos() = BlockPos(world.uid, x, y, z)

    private fun isLocked(block: Block): Boolean = locks.isBlockLocked(block.pos())

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onMoveItem(event: InventoryMoveItemEvent) {
        if (!locks.hasActiveLocks()) return
        if (service.hasActiveToken(event.item)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        if (!locks.hasActiveLocks()) return
        if (!isLocked(event.block)) return
        event.isCancelled = true
        plugin.messages.actionBar(event.player, "player.container-locked")
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onEntityChange(event: EntityChangeBlockEvent) {
        if (!locks.hasActiveLocks()) return
        if (isLocked(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onBurn(event: BlockBurnEvent) {
        if (!locks.hasActiveLocks()) return
        if (isLocked(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        if (!locks.hasActiveLocks()) return
        event.blockList().removeIf(::isLocked)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        if (!locks.hasActiveLocks()) return
        event.blockList().removeIf(::isLocked)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        if (!locks.hasActiveLocks()) return
        if (event.blocks.any(::isLocked)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        if (!locks.hasActiveLocks()) return
        if (event.blocks.any(::isLocked)) event.isCancelled = true
    }

    /** 在已锁定的单箱旁放同类箱会并成大箱、改变容器形态，一律拒绝。 */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        if (!locks.hasActiveLocks()) return
        val placed = event.blockPlaced
        val type = placed.type
        if (type != Material.CHEST && type != Material.TRAPPED_CHEST) return
        val world = placed.world
        val sameMaterial = { pos: BlockPos ->
            // 无法安全核对相邻方块材质时，保守拒绝这次贴箱。
            !Bukkit.isOwnedByCurrentRegion(world, pos.chunk.chunkX, pos.chunk.chunkZ) ||
                world.getBlockAt(pos.x, pos.y, pos.z).type == type
        }
        if (locks.isAdjacentLockedSingle(placed.pos(), sameMaterial)) {
            event.isCancelled = true
            plugin.messages.actionBar(event.player, "player.container-locked")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        if (!locks.hasActiveLocks()) return
        val chunk = event.chunk
        val pos = ChunkPos(chunk.world.uid, chunk.x, chunk.z)
        if (locks.isChunkLocked(pos)) service.closeContainersInChunk(pos)
    }
}
