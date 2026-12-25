package org.tsl.yuishulker.listener

import com.destroystokyo.paper.event.block.BlockDestroyEvent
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
import org.bukkit.event.world.PortalCreateEvent
import org.bukkit.event.world.WorldLoadEvent
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ChunkPos
import org.tsl.yuishulker.core.ContainerLockRegistry

/**
 * 从传送门/末地平台的放置列表里剔除被锁定的容器方块。Paper 的拆除、掉落与放置都遍历这同一个列表，
 * 剔除后该方块原样保留，其余方块照常重建。只读坐标，不访问方块。
 */
internal fun keepLockedBlocks(event: PortalCreateEvent, locks: ContainerLockRegistry) {
    if (!locks.hasActiveLocks()) return
    event.blocks.removeIf { locks.isBlockLocked(BlockPos(it.world.uid, it.x, it.y, it.z)) }
}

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

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPortalCreate(event: PortalCreateEvent) = keepLockedBlocks(event, locks)

    /**
     * Folia 重建末地平台时不派发 [PortalCreateEvent]，取消本事件也拦不住随后的覆盖放置。
     * 因此在掉落之前同步保存并解锁，让掉落物就是最新内容。
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDestroy(event: BlockDestroyEvent) {
        if (!locks.hasActiveLocks()) return
        val pos = event.block.pos()
        if (locks.isBlockLocked(pos)) service.closeContainersAtBlock(pos)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onWorldLoad(event: WorldLoadEvent) = plugin.checkHopperEvents(event.world)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        if (!locks.hasActiveLocks()) return
        val chunk = event.chunk
        val pos = ChunkPos(chunk.world.uid, chunk.x, chunk.z)
        if (locks.isChunkLocked(pos)) service.closeContainersInChunk(pos)
    }
}
