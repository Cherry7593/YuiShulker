package org.tsl.yuishulker.core

import org.bukkit.event.inventory.InventoryCloseEvent
import org.tsl.yuishulker.config.PluginSettings
import java.util.UUID

/** 只记最初的界面，不保存窗口、世界或方块引用，也不记录中间的潜影盒。 */
sealed interface ReturnTarget {
    data object EnderChest : ReturnTarget
    data class Workstation(val type: String, val pos: BlockPos?, val storageMaterial: String? = null) : ReturnTarget
    data class Container(val target: ContainerTarget) : ReturnTarget
}

/** 玩家可单独配置的关盒自动返回场景。 */
enum class ReturnScope(val commandKey: String, val pdcKey: String, val langKey: String) {
    WORKSTATION("workstation", "return_workstation", "player.return-scope-workstation"),
    CONTAINER("container", "return_container", "player.return-scope-container"),
    ENDERCHEST("enderchest", "return_enderchest", "player.return-scope-enderchest");

    companion object {
        fun of(target: ReturnTarget): ReturnScope = when (target) {
            is ReturnTarget.Workstation -> WORKSTATION
            is ReturnTarget.Container -> CONTAINER
            ReturnTarget.EnderChest -> ENDERCHEST
        }

        fun parse(raw: String): ReturnScope? = entries.firstOrNull { it.commandKey.equals(raw, ignoreCase = true) }
    }
}

enum class ContainerAccess { EDITABLE, READ_ONLY }

/** 真实容器的定位签名。双箱保留合并后的原始槽位与左右布局，主坐标取较小的一半。 */
class ContainerTarget internal constructor(
    val anchor: ContainerAnchor,
    val access: ContainerAccess,
    val material: String,
    val size: Int,
    val worldName: String,
    internal val singleState: String?,
    internal val layout: DoubleLayout?,
) {
    internal data class DoubleLayout(
        val left: BlockPos,
        val right: BlockPos,
        val leftState: String,
        val rightState: String,
    )

    val worldId: UUID get() = anchor.primary.worldId
    val editable: Boolean get() = access == ContainerAccess.EDITABLE
    val isDouble: Boolean get() = layout != null
}

enum class CloseIntent {
    PLAYER, SWITCH, OTHER;

    companion object {
        fun of(reason: InventoryCloseEvent.Reason) = if (reason == InventoryCloseEvent.Reason.PLAYER) PLAYER else OTHER
    }
}

object ReturnRules {
    private val menus = mapOf(
        "WORKBENCH" to setOf("CRAFTING_TABLE"),
        "ANVIL" to setOf("ANVIL", "CHIPPED_ANVIL", "DAMAGED_ANVIL"),
        "ENCHANTING" to setOf("ENCHANTING_TABLE"),
        "GRINDSTONE" to setOf("GRINDSTONE"),
        "STONECUTTER" to setOf("STONECUTTER"),
        "SMITHING" to setOf("SMITHING_TABLE"),
        "CARTOGRAPHY" to setOf("CARTOGRAPHY_TABLE"),
        "LOOM" to setOf("LOOM"),
        "BEACON" to setOf("BEACON"),
    )
    private val storage = mapOf(
        "FURNACE" to "FURNACE", "BLAST_FURNACE" to "BLAST_FURNACE", "SMOKER" to "SMOKER",
        "BREWING" to "BREWING_STAND", "CRAFTER" to "CRAFTER",
    )

    fun isWorkstation(type: String) = type in menus || type in storage

    fun portable(type: String, hasHolder: Boolean): ReturnTarget.Workstation? =
        if (!hasHolder && type in menus && type != "BEACON") ReturnTarget.Workstation(type, null) else null

    fun bound(type: String, pos: BlockPos, material: String): ReturnTarget.Workstation? = when {
        material in menus[type].orEmpty() -> ReturnTarget.Workstation(type, pos)
        storage[type] == material -> ReturnTarget.Workstation(type, pos, material)
        else -> null
    }

    fun globallyAllowed(settings: PluginSettings, target: ReturnTarget): Boolean =
        settings.enabled && (target != ReturnTarget.EnderChest || settings.opening.fromEnderChest)

    fun defaultEnabled(settings: PluginSettings, scope: ReturnScope): Boolean = when (scope) {
        ReturnScope.ENDERCHEST -> settings.opening.returnToEnderChest
        ReturnScope.WORKSTATION -> settings.opening.returnToWorkstation
        ReturnScope.CONTAINER -> settings.opening.returnToContainer
    }

    fun effectiveEnabled(settings: PluginSettings, scope: ReturnScope, override: Boolean? = null): Boolean {
        if (!settings.enabled) return false
        if (scope == ReturnScope.ENDERCHEST && !settings.opening.fromEnderChest) return false
        return override ?: defaultEnabled(settings, scope)
    }

    fun enabled(settings: PluginSettings, target: ReturnTarget, override: Boolean? = null): Boolean =
        effectiveEnabled(settings, ReturnScope.of(target), override)

    fun canReturn(intent: CloseIntent, outcome: WritebackOutcome, closedByDistance: Boolean = false): Boolean =
        intent == CloseIntent.PLAYER && !closedByDistance && outcome == WritebackOutcome.WRITTEN

    fun near(worldId: UUID, x: Double, y: Double, z: Double, blocks: Set<BlockPos>): Boolean {
        if (blocks.isEmpty() || blocks.any { it.worldId != worldId }) return false
        val dx = x - (blocks.sumOf { it.x.toDouble() } / blocks.size + 0.5)
        val dy = y - (blocks.first().y + 0.5)
        val dz = z - (blocks.sumOf { it.z.toDouble() } / blocks.size + 0.5)
        return dx * dx + dy * dy + dz * dz <= 64.0
    }
}
