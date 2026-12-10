package org.tsl.yuishulker.session

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.Chest
import org.bukkit.block.Container
import org.bukkit.block.DoubleChest
import org.bukkit.entity.Entity
import org.bukkit.inventory.BlockInventoryHolder
import org.bukkit.inventory.DoubleChestInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ChunkPos
import org.tsl.yuishulker.core.ContainerAnchor
import java.util.UUID
import kotlin.math.abs
import org.bukkit.block.data.type.Chest as ChestData

/** 世界容器内潜影盒的访问级别。 */
enum class ContainerAccess {
    /** 真实箱子（单/大）、陷阱箱、木桶：可编辑。 */
    EDITABLE,

    /** 潜影盒方块、发射器、投掷器、漏斗：仅可只读查看。 */
    READ_ONLY,
}

/** 区块就绪判定：所有区块已加载且归当前区域线程所有。测试可注入替身。 */
internal typealias ChunkGate = (World, Set<ChunkPos>) -> Boolean

/**
 * 捕获到的真实世界容器目标。
 * 仅保存纯数据锚点与校验签名，不持有任何 Inventory/BlockState 引用；每次 [resolve] 都重新查询真实容器。
 *
 * - [anchor]：`primary` 恒为 `blocks.min()`；`slot` 为完整上方栏原始下标（大箱子 0..53）；
 * - [location]：归一化为 `anchor.primary` 的方块坐标（与点击的是哪一半无关）。
 */
class ContainerTarget internal constructor(
    val anchor: ContainerAnchor,
    val access: ContainerAccess,
    /** 方块材质名（大箱子两半相同）。 */
    val material: String,
    /** 整个容器格数：单体为自身格数，大箱子为 54。 */
    val size: Int,
    world: World,
    /** 单体箱子签名；非箱子为 `null`，大箱子不用。 */
    private val singleState: String?,
    /** 大箱子左/右半坐标与签名；单体容器为 `null`。 */
    private val layout: DoubleLayout?,
) {
    internal data class DoubleLayout(
        val left: BlockPos,
        val right: BlockPos,
        val leftState: String,
        val rightState: String,
    )

    val worldId: UUID get() = anchor.primary.worldId
    val worldName: String = world.name

    val editable: Boolean get() = access == ContainerAccess.EDITABLE

    val isDouble: Boolean get() = layout != null

    private val primaryLocation: Location =
        Location(world, anchor.primary.x.toDouble(), anchor.primary.y.toDouble(), anchor.primary.z.toDouble())

    /** 归一化的 [ContainerAnchor.primary] 世界坐标；每次返回独立拷贝。 */
    val location: Location get() = primaryLocation.clone()

    /** 访问该容器前必须就绪的区块。 */
    val requiredChunks: Set<ChunkPos> =
        WorldContainers.requiredChunks(anchor.blocks, chestLike = material in WorldContainers.CHEST_MATERIALS)

    /**
     * 重新查询并返回**整个**真实容器（大箱子返回 54 格合并容器），以 [ContainerAnchor.slot] 原始下标寻址，
     * 以便调用方先查原槽、再按令牌扫描同一容器。
     *
     * 必须在拥有该容器区块的区域线程调用。以下任一情况返回 `null`，调用方应按失败即关处理：
     * 世界已卸载、相关区块未加载（绝不触发重新加载）、不归当前区域线程所有、材质改变、
     * 方块实体缺失、容器格数变化、单体/大箱子拓扑或左右顺序改变。
     */
    fun resolve(): Inventory? {
        val world = runCatching { Bukkit.getWorld(worldId) }.getOrNull() ?: return null
        return resolveIn(world, WorldContainers::chunksReady)
    }

    internal fun resolveIn(world: World, ready: ChunkGate): Inventory? = runCatching {
        resolveUnchecked(world, ready)
    }.getOrNull()

    private fun resolveUnchecked(world: World, ready: ChunkGate): Inventory? {
        if (world.uid != worldId) return null
        if (anchor.slot !in 0 until size) return null
        if (!ready(world, requiredChunks)) return null

        if (layout == null) {
            val pos = anchor.primary
            val block = world.getBlockAt(pos.x, pos.y, pos.z)
            if (block.type.name != material) return null
            if (WorldContainers.chestSignature(block) != singleState) return null
            val state = block.getState(false) as? Container ?: return null
            val live = state.inventory
            if (live is DoubleChestInventory || live.size != size) return null
            return live
        }

        val leftBlock = world.getBlockAt(layout.left.x, layout.left.y, layout.left.z)
        val rightBlock = world.getBlockAt(layout.right.x, layout.right.y, layout.right.z)
        if (leftBlock.type.name != material || rightBlock.type.name != material) return null
        if (WorldContainers.chestSignature(leftBlock) != layout.leftState) return null
        if (WorldContainers.chestSignature(rightBlock) != layout.rightState) return null
        val leftState = leftBlock.getState(false) as? Chest ?: return null
        val live = leftState.inventory as? DoubleChestInventory ?: return null
        if (live.size != size) return null
        if (WorldContainers.sidePos(live.leftSide) != layout.left) return null
        if (WorldContainers.sidePos(live.rightSide) != layout.right) return null
        return live
    }
}

/**
 * 真实世界原版容器的识别与重新定位（Bukkit 适配层）。
 *
 * 规格：
 * - 可编辑：真实 `CHEST`（单/大）、`TRAPPED_CHEST`（单/大）、`BARREL`；
 * - 只读：`SHULKER_BOX`（含各色）、`DISPENSER`、`DROPPER`、`HOPPER`；
 * - 拒绝：实体容器（矿车、船、驴等）、第三方菜单、伪造持有者、铜箱及其他未列出的方块。
 *
 * 编辑与只读查看都必须先通过 [capture] 的真实容器身份核验；所有方块访问前都先确认区块已加载且归当前区域线程所有。
 */
object WorldContainers {

    /** 可能对应真实世界容器的上方界面类型（第三方插件常拿这些类型伪装菜单，必须核验真实方块身份）。 */
    internal val TOP_TYPES: Set<String> = setOf(
        "CHEST",
        "BARREL",
        "SHULKER_BOX",
        "DISPENSER",
        "DROPPER",
        "HOPPER",
    )

    /** 允许的箱子材质；铜箱等其他箱子类方块一律不放开。 */
    internal val CHEST_MATERIALS: Set<String> = setOf("CHEST", "TRAPPED_CHEST")

    private val READ_ONLY_DEVICES: Set<String> = setOf("DISPENSER", "DROPPER", "HOPPER")

    private val SHULKER_COLORS: Set<String> = setOf(
        "WHITE", "ORANGE", "MAGENTA", "LIGHT_BLUE", "YELLOW", "LIME", "PINK", "GRAY",
        "LIGHT_GRAY", "CYAN", "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK",
    )

    private val CHEST_SIDES = setOf("LEFT", "RIGHT")

    /** 上方界面持有者分类；实体优先判定，避免同时实现方块持有者接口的实体被误放行。 */
    internal enum class HolderKind { NONE, SESSION, ENTITY, DOUBLE_CHEST, BLOCK, OTHER }

    internal fun holderKind(holder: InventoryHolder?): HolderKind = when (holder) {
        null -> HolderKind.NONE
        is ShulkerInventoryHolder -> HolderKind.SESSION
        is Entity -> HolderKind.ENTITY
        is DoubleChest -> HolderKind.DOUBLE_CHEST
        is BlockInventoryHolder -> HolderKind.BLOCK
        else -> HolderKind.OTHER
    }

    /**
     * 廉价预筛（不触碰方块）：界面类型在 [TOP_TYPES]、绑定世界坐标、持有者为方块或大箱子。
     * 通过预筛不代表真实，仍须 [capture] 核验身份。
     */
    fun isCandidateTop(top: Inventory): Boolean = runCatching {
        isCandidateTop(top.type.name, top.location != null, holderKind(top.getHolder(false)))
    }.getOrDefault(false)

    internal fun isCandidateTop(typeName: String, hasLocation: Boolean, holder: HolderKind): Boolean =
        typeName in TOP_TYPES &&
            hasLocation &&
            (holder == HolderKind.BLOCK || holder == HolderKind.DOUBLE_CHEST)

    /** 界面类型 + 真实方块材质 → 访问级别；类型与材质不符或不支持时返回 `null`。 */
    internal fun accessFor(inventoryType: String, material: String): ContainerAccess? = when (inventoryType) {
        "CHEST" -> if (material in CHEST_MATERIALS) ContainerAccess.EDITABLE else null
        "BARREL" -> if (material == "BARREL") ContainerAccess.EDITABLE else null
        "SHULKER_BOX" -> if (isShulkerBoxMaterial(material)) ContainerAccess.READ_ONLY else null
        in READ_ONLY_DEVICES -> if (material == inventoryType) ContainerAccess.READ_ONLY else null
        else -> null
    }

    internal fun isShulkerBoxMaterial(material: String): Boolean =
        material == "SHULKER_BOX" ||
            (material.endsWith("_SHULKER_BOX") && material.removeSuffix("_SHULKER_BOX") in SHULKER_COLORS)

    /**
     * 在玩家所在区域线程（点击事件内）捕获顶部容器 [top] 的 [slot] 对应的真实方块容器。
     * 仅接受真实方块容器（单体或大箱子），拒绝实体容器、第三方/自定义持有者、便携会话界面、
     * 伪造持有者（界面并非该方块实体本身的容器）与不支持的材质；任何校验失败返回 `null`。
     * 编辑与只读查看都必须以本函数成功为前提。
     */
    fun capture(top: Inventory, slot: Int): ContainerTarget? = capture(top, slot, top.type.name, ::chunksReady)

    internal fun capture(top: Inventory, slot: Int, typeName: String, ready: ChunkGate): ContainerTarget? =
        runCatching { captureUnchecked(top, slot, typeName, ready) }.getOrNull()

    private fun captureUnchecked(top: Inventory, slot: Int, typeName: String, ready: ChunkGate): ContainerTarget? {
        if (top.location == null || slot !in 0 until top.size) return null
        if (typeName !in TOP_TYPES) return null
        val holder = top.getHolder(false)
        return when (holderKind(holder)) {
            HolderKind.DOUBLE_CHEST -> captureDouble(top as? DoubleChestInventory ?: return null, typeName, slot, ready)
            HolderKind.BLOCK -> captureSingle(top, typeName, (holder as BlockInventoryHolder).block, slot, ready)
            else -> null
        }
    }

    private fun captureSingle(top: Inventory, typeName: String, block: Block, slot: Int, ready: ChunkGate): ContainerTarget? {
        if (top is DoubleChestInventory) return null
        val world = block.world
        val pos = posOf(block)
        // 先只确认自身区块，读到材质后才知道是否属于箱子类、需要一并确认相邻区块
        if (!ready(world, setOf(chunkOf(pos)))) return null
        val material = block.type.name
        val access = accessFor(typeName, material) ?: return null

        val chestLike = material in CHEST_MATERIALS
        val signature = if (chestLike) chestSignature(block) ?: return null else null
        if (signature != null) {
            // 单体界面却对应大箱子的一半：拓扑异常，拒绝
            if (!isSingleSignature(signature)) return null
            if (!ready(world, requiredChunks(setOf(pos), chestLike = true))) return null
        }

        val state = block.getState(false) as? Container ?: return null
        val live = state.inventory
        // 真实容器身份：界面背后的容器必须就是该方块实体自身的完整容器（拦截伪造持有者）
        if (live is DoubleChestInventory || live != top || live.size != top.size) return null

        val anchor = ContainerAnchor.single(pos, slot)
        return ContainerTarget(anchor, access, material, live.size, world, signature, layout = null)
    }

    private fun captureDouble(top: DoubleChestInventory, typeName: String, slot: Int, ready: ChunkGate): ContainerTarget? {
        if (typeName != "CHEST") return null
        val leftInv = top.leftSide
        val rightInv = top.rightSide
        if (leftInv.size + rightInv.size != top.size) return null
        val leftBlock = blockOf(leftInv) ?: return null
        val rightBlock = blockOf(rightInv) ?: return null
        val world = leftBlock.world
        if (rightBlock.world.uid != world.uid) return null

        val leftPos = posOf(leftBlock)
        val rightPos = posOf(rightBlock)
        if (!isAdjacentPair(leftPos, rightPos)) return null
        val blocks = setOf(leftPos, rightPos)
        if (!ready(world, requiredChunks(blocks, chestLike = true))) return null

        val material = leftBlock.type.name
        if (rightBlock.type.name != material) return null
        val access = accessFor(typeName, material) ?: return null
        val leftSignature = chestSignature(leftBlock) ?: return null
        val rightSignature = chestSignature(rightBlock) ?: return null
        if (!isDoublePairSignature(leftSignature, rightSignature)) return null

        // 真实容器身份与左右顺序：重新取实时大箱子容器，左右两半必须与当前界面及各自方块实体逐一对应
        val leftState = leftBlock.getState(false) as? Chest ?: return null
        val rightState = rightBlock.getState(false) as? Chest ?: return null
        val live = leftState.inventory as? DoubleChestInventory ?: return null
        if (live.size != top.size) return null
        if (live.leftSide != leftInv || live.rightSide != rightInv) return null
        if (leftState.blockInventory != leftInv || rightState.blockInventory != rightInv) return null
        if (sidePos(live.leftSide) != leftPos || sidePos(live.rightSide) != rightPos) return null

        // 归一化：primary 恒为 blocks.min()，与点击的是哪一半无关；slot 保留合并界面原始下标 0..53
        val anchor = ContainerAnchor.double(leftPos, rightPos, slot)
        val layout = ContainerTarget.DoubleLayout(leftPos, rightPos, leftSignature, rightSignature)
        return ContainerTarget(anchor, access, material, live.size, world, singleState = null, layout = layout)
    }

    // ---- Bukkit 适配小工具 ----

    /** 世界方块坐标的唯一构造入口；世界键统一使用世界 UID，与区块卸载、方块保护等监听器保持同一口径。 */
    fun posOf(world: World, x: Int, y: Int, z: Int): BlockPos = BlockPos(world.uid, x, y, z)

    fun posOf(block: Block): BlockPos = posOf(block.world, block.x, block.y, block.z)

    fun chunkOf(pos: BlockPos): ChunkPos = ChunkPos(pos.worldId, pos.x shr 4, pos.z shr 4)

    private fun blockOf(side: Inventory): Block? {
        val holder = side.getHolder(false)
        if (holderKind(holder) != HolderKind.BLOCK) return null
        return (holder as BlockInventoryHolder).block
    }

    internal fun sidePos(side: Inventory): BlockPos? = blockOf(side)?.let(::posOf)

    /** 箱子类方块的 `类型:朝向` 签名；非箱子返回 `null`。 */
    internal fun chestSignature(block: Block): String? =
        (block.blockData as? ChestData)?.let { "${it.type.name}:${it.facing.name}" }

    /** 所有区块均已加载且归当前区域线程所有；绝不触发区块加载。 */
    internal fun chunksReady(world: World, chunks: Set<ChunkPos>): Boolean = chunks.all { chunk ->
        chunk.worldId == world.uid &&
            world.isChunkLoaded(chunk.chunkX, chunk.chunkZ) &&
            Bukkit.isOwnedByCurrentRegion(world, chunk.chunkX, chunk.chunkZ)
    }

    // ---- 纯判定（单测覆盖） ----

    /**
     * 访问这些方块前必须就绪的区块：
     * 非箱子容器只需自身区块；箱子类方块在取合并容器时会读取相邻方块，因此还包含各方块水平四邻所在区块。
     */
    internal fun requiredChunks(blocks: Set<BlockPos>, chestLike: Boolean): Set<ChunkPos> {
        val result = LinkedHashSet<ChunkPos>()
        for (pos in blocks) {
            result += chunkOf(pos)
            if (chestLike) {
                for ((dx, dz) in HORIZONTAL) result += chunkOf(BlockPos(pos.worldId, pos.x + dx, pos.y, pos.z + dz))
            }
        }
        return result
    }

    /** 大箱子两半必须同世界、同高度且水平相邻。 */
    internal fun isAdjacentPair(a: BlockPos, b: BlockPos): Boolean =
        a.worldId == b.worldId && a.y == b.y && abs(a.x - b.x) + abs(a.z - b.z) == 1

    internal fun isSingleSignature(signature: String): Boolean = signature.substringBefore(':') == "SINGLE"

    /** 两半签名必须分别为 LEFT/RIGHT（互异）且朝向一致，才可能是同一个大箱子。 */
    internal fun isDoublePairSignature(a: String, b: String): Boolean {
        val (typeA, facingA) = splitSignature(a) ?: return false
        val (typeB, facingB) = splitSignature(b) ?: return false
        return typeA in CHEST_SIDES && typeB in CHEST_SIDES && typeA != typeB && facingA == facingB
    }

    private fun splitSignature(signature: String): Pair<String, String>? {
        val idx = signature.indexOf(':')
        if (idx <= 0 || idx == signature.length - 1) return null
        return signature.substring(0, idx) to signature.substring(idx + 1)
    }

    private val HORIZONTAL = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}
