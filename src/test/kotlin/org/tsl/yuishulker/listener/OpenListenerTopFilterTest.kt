package org.tsl.yuishulker.listener

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Chest
import org.bukkit.block.Container
import org.bukkit.block.Dispenser
import org.bukkit.block.DoubleChest
import org.bukkit.block.Dropper
import org.bukkit.block.Hopper
import org.bukkit.block.ShulkerBox
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Entity
import org.bukkit.entity.minecart.StorageMinecart
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.BlockInventoryHolder
import org.bukkit.inventory.DoubleChestInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.tsl.yuishulker.config.PluginSettings
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ChunkPos
import org.tsl.yuishulker.core.ContainerAccess
import org.tsl.yuishulker.session.location
import org.tsl.yuishulker.session.requiredChunks
import org.tsl.yuishulker.session.resolveIn
import org.tsl.yuishulker.session.ShulkerService
import org.tsl.yuishulker.session.WorldContainers
import org.tsl.yuishulker.session.WorldContainers.HolderKind
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.bukkit.block.data.type.Chest as ChestData

class OpenListenerTopFilterTest {

    // ---------------------------------------------------------------------------------------------
    // 原版下方背包过滤（打开自身背包里的潜影盒）
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `allows real world containers when bound to location and vanilla holder`() {
        for (type in listOf("CHEST", "BARREL", "SHULKER_BOX", "DISPENSER", "DROPPER", "HOPPER")) {
            assertTrue(
                OpenListener.isAllowedVanillaTop(
                    typeName = type,
                    hasLocation = true,
                    isNullHolder = false,
                    isVanillaHolder = true,
                ),
                "Expected $type with real location and vanilla holder to be allowed",
            )
        }
    }

    @Test
    fun `blocks plugin menus and active portable shulker sessions`() {
        assertFalse(OpenListener.isAllowedVanillaTop("CHEST", hasLocation = false, isNullHolder = true, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("CHEST", hasLocation = false, isNullHolder = false, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("CHEST", hasLocation = true, isNullHolder = false, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("BARREL", hasLocation = false, isNullHolder = true, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("HOPPER", hasLocation = false, isNullHolder = false, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("SHULKER_BOX", hasLocation = false, isNullHolder = true, isVanillaHolder = false))
        assertFalse(
            OpenListener.isAllowedVanillaTop(
                "SHULKER_BOX",
                hasLocation = true,
                isNullHolder = false,
                isVanillaHolder = true,
                isShulkerSession = true,
            ),
        )
    }

    @Test
    fun `allows vanilla workstations including portable workbench while blocking custom holders`() {
        for (type in listOf("WORKBENCH", "ANVIL", "ENCHANTING", "SMITHING", "STONECUTTER", "GRINDSTONE", "MERCHANT")) {
            assertTrue(
                OpenListener.isAllowedVanillaTop(type, hasLocation = false, isNullHolder = true, isVanillaHolder = false),
                "Expected $type with null holder to be allowed",
            )
            assertFalse(
                OpenListener.isAllowedVanillaTop(type, hasLocation = false, isNullHolder = false, isVanillaHolder = false),
                "Expected $type with custom plugin holder to be blocked",
            )
        }
        assertTrue(OpenListener.isAllowedVanillaTop("FURNACE", hasLocation = true, isNullHolder = false, isVanillaHolder = true))
        assertTrue(OpenListener.isAllowedVanillaTop("CRAFTER", hasLocation = true, isNullHolder = false, isVanillaHolder = true))
    }

    @Test
    fun `allows right click switching only for another single shulker in player inventory`() {
        assertTrue(
            OpenListener.canSwitchFromSessionClick(
                isOwnSessionTop = true,
                clickedIsPlayerInventory = true,
                itemAmount = 1,
                sameAnchor = false,
                canUseInventorySource = true,
            ),
        )
        assertFalse(OpenListener.canSwitchFromSessionClick(false, true, 1, false, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, false, 1, false, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, true, 2, false, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, true, 1, true, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, true, 1, false, false))
    }

    // ---------------------------------------------------------------------------------------------
    // 上方共享容器：访问规格与点击决策
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `only real chest trapped chest and barrel are editable`() {
        assertEquals(ContainerAccess.EDITABLE, WorldContainers.accessFor("CHEST", "CHEST"))
        assertEquals(ContainerAccess.EDITABLE, WorldContainers.accessFor("CHEST", "TRAPPED_CHEST"))
        assertEquals(ContainerAccess.EDITABLE, WorldContainers.accessFor("BARREL", "BARREL"))
    }

    @Test
    fun `shulker boxes dispensers droppers and hoppers are read only`() {
        assertEquals(ContainerAccess.READ_ONLY, WorldContainers.accessFor("SHULKER_BOX", "SHULKER_BOX"))
        for (color in listOf("WHITE", "LIGHT_BLUE", "LIGHT_GRAY", "BLACK", "RED")) {
            assertEquals(ContainerAccess.READ_ONLY, WorldContainers.accessFor("SHULKER_BOX", "${color}_SHULKER_BOX"))
        }
        assertEquals(ContainerAccess.READ_ONLY, WorldContainers.accessFor("DISPENSER", "DISPENSER"))
        assertEquals(ContainerAccess.READ_ONLY, WorldContainers.accessFor("DROPPER", "DROPPER"))
        assertEquals(ContainerAccess.READ_ONLY, WorldContainers.accessFor("HOPPER", "HOPPER"))
    }

    @Test
    fun `copper chests unknown blocks and mismatched types are rejected`() {
        for (copper in listOf(
            "COPPER_CHEST", "EXPOSED_COPPER_CHEST", "OXIDIZED_COPPER_CHEST",
            "WAXED_COPPER_CHEST", "WAXED_EXPOSED_COPPER_CHEST", "WAXED_OXIDIZED_COPPER_CHEST",
        )) {
            assertNull(WorldContainers.accessFor("CHEST", copper), copper)
        }
        assertNull(WorldContainers.accessFor("CHEST", "BARREL"))
        assertNull(WorldContainers.accessFor("BARREL", "CHEST"))
        assertNull(WorldContainers.accessFor("SHULKER_BOX", "FAKE_SHULKER_BOX"))
        assertNull(WorldContainers.accessFor("SHULKER_BOX", "CHEST"))
        assertNull(WorldContainers.accessFor("DROPPER", "HOPPER"))
        assertNull(WorldContainers.accessFor("HOPPER", "DISPENSER"))
        assertNull(WorldContainers.accessFor("ENDER_CHEST", "ENDER_CHEST"))
        assertNull(WorldContainers.accessFor("WORKBENCH", "CRAFTING_TABLE"))
    }

    @Test
    fun `container edit requires toggle use modify and creative rule`() {
        assertTrue(OpenListener.canEditInContainers(true, true, hasUse = true, hasModify = true, creativeBlocked = false))
        assertFalse(OpenListener.canEditInContainers(false, true, hasUse = true, hasModify = true, creativeBlocked = false))
        assertFalse(OpenListener.canEditInContainers(true, false, hasUse = true, hasModify = true, creativeBlocked = false))
        assertFalse(OpenListener.canEditInContainers(true, true, hasUse = false, hasModify = true, creativeBlocked = false))
        assertFalse(OpenListener.canEditInContainers(true, true, hasUse = true, hasModify = false, creativeBlocked = false))
        assertFalse(OpenListener.canEditInContainers(true, true, hasUse = true, hasModify = true, creativeBlocked = true))
        assertFalse(
            OpenListener.canEditInContainers(true, true, hasUse = true, hasModify = true, creativeBlocked = false, worldReadOnly = true),
        )
    }

    @Test
    fun `downgraded world falls back to read only even when peeking is switched off`() {
        val defaults = PluginSettings()
        val noPeek = defaults.copy(opening = defaults.opening.copy(peekInContainers = false))
        assertTrue(ShulkerService.canPeek(noPeek, editable = true, hasModify = true, worldReadOnly = true))
        assertTrue(ShulkerService.canPeek(noPeek, editable = true, hasModify = false, worldReadOnly = false))
        assertFalse(ShulkerService.canPeek(noPeek, editable = true, hasModify = true, worldReadOnly = false))
        assertFalse(ShulkerService.canPeek(noPeek, editable = false, hasModify = true, worldReadOnly = true))
        assertFalse(ShulkerService.canPeek(defaults.copy(enabled = false), editable = true, hasModify = true, worldReadOnly = true))
        assertEquals(ContainerClickMode.PEEK, OpenListener.containerClickMode(editable = true, canEdit = false, canPeek = true))
    }

    @Test
    fun `edit takes priority over peek and falls back to peek only when editing is unavailable`() {
        // 可编辑容器：编辑优先，无论预览开关
        assertEquals(ContainerClickMode.EDIT, OpenListener.containerClickMode(editable = true, canEdit = true, canPeek = true))
        assertEquals(ContainerClickMode.EDIT, OpenListener.containerClickMode(editable = true, canEdit = true, canPeek = false))
        // 编辑被开关/权限禁止：回退预览，预览也关则保持原版
        assertEquals(ContainerClickMode.PEEK, OpenListener.containerClickMode(editable = true, canEdit = false, canPeek = true))
        assertEquals(ContainerClickMode.NONE, OpenListener.containerClickMode(editable = true, canEdit = false, canPeek = false))
        // 只读容器：即使有编辑权限也只能预览
        assertEquals(ContainerClickMode.PEEK, OpenListener.containerClickMode(editable = false, canEdit = true, canPeek = true))
        assertEquals(ContainerClickMode.NONE, OpenListener.containerClickMode(editable = false, canEdit = true, canPeek = false))
        assertEquals(ContainerClickMode.PEEK, OpenListener.containerClickMode(editable = false, canEdit = false, canPeek = true))
        assertEquals(ContainerClickMode.NONE, OpenListener.containerClickMode(editable = false, canEdit = false, canPeek = false))
    }

    @Test
    fun `world container top types stay in sync with listener filter`() {
        assertEquals(setOf("CHEST", "BARREL", "SHULKER_BOX", "DISPENSER", "DROPPER", "HOPPER"), WorldContainers.TOP_TYPES)
        assertEquals(setOf("CHEST", "TRAPPED_CHEST"), WorldContainers.CHEST_MATERIALS)
        for (type in listOf("ENDER_CHEST", "WORKBENCH", "FURNACE", "CRAFTER", "MERCHANT")) {
            assertFalse(type in WorldContainers.TOP_TYPES)
        }
    }

    @Test
    fun `candidate prefilter only admits block and double chest holders bound to a location`() {
        for (type in WorldContainers.TOP_TYPES) {
            assertTrue(WorldContainers.isCandidateTop(type, hasLocation = true, holder = HolderKind.BLOCK))
            assertTrue(WorldContainers.isCandidateTop(type, hasLocation = true, holder = HolderKind.DOUBLE_CHEST))
            assertFalse(WorldContainers.isCandidateTop(type, hasLocation = false, holder = HolderKind.BLOCK))
            for (kind in listOf(HolderKind.NONE, HolderKind.SESSION, HolderKind.ENTITY, HolderKind.OTHER)) {
                assertFalse(WorldContainers.isCandidateTop(type, hasLocation = true, holder = kind), "$type/$kind")
            }
        }
        assertFalse(WorldContainers.isCandidateTop("ENDER_CHEST", hasLocation = true, holder = HolderKind.BLOCK))
        assertFalse(WorldContainers.isCandidateTop("WORKBENCH", hasLocation = true, holder = HolderKind.BLOCK))
    }

    // ---------------------------------------------------------------------------------------------
    // 伪装风险：第三方菜单、伪造持有者、实体容器（走真实 isAllowedWorldContainerTop / capture 路径）
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `third party menus with custom or null holder are neither edited nor previewed`() {
        val world = FakeWorld()
        val loc = Location(world.world, 0.0, 64.0, 0.0)
        val customHolder = fake(InventoryHolder::class.java)
        for (type in listOf("CHEST", "BARREL", "HOPPER")) {
            val menu = fakeInventory(type, if (type == "HOPPER") 5 else 27, loc) { customHolder }
            assertEquals(HolderKind.OTHER, WorldContainers.holderKind(customHolder))
            assertFalse(candidate(menu), "custom $type")
            assertNull(capture(menu, 0, ALWAYS_READY), "custom $type")

            val nullHolderMenu = fakeInventory(type, if (type == "HOPPER") 5 else 27, null) { null }
            assertFalse(candidate(nullHolderMenu), "null holder $type")
            assertNull(capture(nullHolderMenu, 0, ALWAYS_READY), "null holder $type")
        }
    }

    @Test
    fun `entity containers are neither edited nor previewed even when posing as block holders`() {
        val world = FakeWorld()
        val loc = Location(world.world, 0.0, 64.0, 0.0)
        val minecart = fake(StorageMinecart::class.java)
        val disguised = fake(BlockInventoryHolder::class.java, Entity::class.java)
        assertEquals(HolderKind.ENTITY, WorldContainers.holderKind(minecart))
        assertEquals(HolderKind.ENTITY, WorldContainers.holderKind(disguised))
        for (holder in listOf<InventoryHolder>(minecart, disguised)) {
            val top = fakeInventory("CHEST", 27, loc) { holder }
            assertFalse(candidate(top))
            assertNull(capture(top, 0, ALWAYS_READY))
        }
    }

    @Test
    fun `forged holder pointing at a real container is rejected by identity check`() {
        // 第三方插件把真实木桶的方块状态当 holder 创建自定义菜单：预筛会通过，但真实身份核验必须拒绝
        val real = SingleScenario(Material.BARREL, "BARREL", 27, Barrel::class.java)
        val forgedMenu = fakeInventory("BARREL", 27, real.loc) { real.state }
        assertTrue(candidate(forgedMenu))
        assertNull(capture(forgedMenu, 0, ALWAYS_READY))
        // 对照：真实界面本身可以捕获，说明上面的拒绝来自身份核验而非替身缺陷
        assertNotNull(capture(real.top, 0, ALWAYS_READY))

        // 自定义 BlockInventoryHolder 指向真实方块
        val customBlockHolder = fake(BlockInventoryHolder::class.java) { name, _ ->
            if (name == "getBlock") real.block.block else Unhandled
        }
        val forged2 = fakeInventory("BARREL", 27, real.loc) { customBlockHolder }
        assertTrue(candidate(forged2))
        assertNull(capture(forged2, 0, ALWAYS_READY))
    }

    @Test
    fun `forged double chest sides are rejected`() {
        val real = DoubleScenario()
        val strangerSide = fakeInventory("CHEST", 27, real.loc) { real.leftState }
        val forged = fakeDouble(real.loc, strangerSide, real.rightSide)
        assertTrue(candidate(forged))
        assertNull(capture(forged, 0, ALWAYS_READY))
        assertNotNull(capture(real.top, 0, ALWAYS_READY))
    }

    // ---------------------------------------------------------------------------------------------
    // 真实容器捕获与重新定位
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `captures editable barrel single chest and trapped chest with normalized anchor`() {
        val cases = listOf(
            SingleScenario(Material.BARREL, "BARREL", 27, Barrel::class.java),
            SingleScenario(Material.CHEST, "CHEST", 27, Chest::class.java, ChestData.Type.SINGLE),
            SingleScenario(Material.TRAPPED_CHEST, "CHEST", 27, Chest::class.java, ChestData.Type.SINGLE),
        )
        for (s in cases) {
            assertTrue(candidate(s.top))
            val target = assertNotNull(capture(s.top, 13, ALWAYS_READY), s.block.material.name)
            assertEquals(ContainerAccess.EDITABLE, target.access)
            assertTrue(target.editable)
            assertFalse(target.isDouble)
            assertEquals(s.block.material.name, target.material)
            assertEquals(27, target.size)
            assertEquals(s.pos, target.anchor.primary)
            assertEquals(setOf(s.pos), target.anchor.blocks)
            assertEquals(13, target.anchor.slot)
            assertEquals(s.world.uid, target.worldId)
            assertLocationAt(target.anchor.primary.location(s.world.world), s.pos)
            assertSame(s.top, target.resolveIn(s.world.world, ALWAYS_READY))
        }
    }

    @Test
    fun `captures read only containers`() {
        val cases = listOf(
            SingleScenario(Material.SHULKER_BOX, "SHULKER_BOX", 27, ShulkerBox::class.java),
            SingleScenario(Material.PURPLE_SHULKER_BOX, "SHULKER_BOX", 27, ShulkerBox::class.java),
            SingleScenario(Material.DISPENSER, "DISPENSER", 9, Dispenser::class.java),
            SingleScenario(Material.DROPPER, "DROPPER", 9, Dropper::class.java),
            SingleScenario(Material.HOPPER, "HOPPER", 5, Hopper::class.java),
        )
        for (s in cases) {
            val target = assertNotNull(capture(s.top, 0, ALWAYS_READY), s.block.material.name)
            assertEquals(ContainerAccess.READ_ONLY, target.access, s.block.material.name)
            assertFalse(target.editable)
        }
    }

    @Test
    fun `copper chests are not captured as single or double`() {
        val single = SingleScenario(Material.COPPER_CHEST, "CHEST", 27, Chest::class.java, ChestData.Type.SINGLE)
        assertNull(capture(single.top, 0, ALWAYS_READY))
        val double = DoubleScenario(material = Material.WAXED_OXIDIZED_COPPER_CHEST)
        assertNull(capture(double.top, 0, ALWAYS_READY))
    }

    @Test
    fun `inventory type must match the real block material`() {
        // 漏斗方块却以投掷器界面呈现
        val s = SingleScenario(Material.HOPPER, "DROPPER", 9, Hopper::class.java)
        assertNull(capture(s.top, 0, ALWAYS_READY))
    }

    @Test
    fun `capture rejects out of range slots unready chunks and broken chest topology`() {
        val barrel = SingleScenario(Material.BARREL, "BARREL", 27, Barrel::class.java)
        assertNull(capture(barrel.top, -1, ALWAYS_READY))
        assertNull(capture(barrel.top, 27, ALWAYS_READY))
        assertNull(capture(barrel.top, 0) { _, _ -> false })

        // 单体界面却对应大箱子的一半
        val half = SingleScenario(Material.CHEST, "CHEST", 27, Chest::class.java, ChestData.Type.LEFT)
        assertNull(capture(half.top, 0, ALWAYS_READY))
    }

    @Test
    fun `double chest anchor keeps raw slot and primary is the minimum block`() {
        val s = DoubleScenario()
        assertTrue(candidate(s.top))
        for (slot in listOf(0, 26, 27, 40, 53)) {
            val target = assertNotNull(capture(s.top, slot, ALWAYS_READY), "slot $slot")
            assertEquals(ContainerAccess.EDITABLE, target.access)
            assertTrue(target.isDouble)
            assertEquals(54, target.size)
            assertEquals(slot, target.anchor.slot)
            assertEquals(setOf(s.leftPos, s.rightPos), target.anchor.blocks)
            assertEquals(target.anchor.blocks.min(), target.anchor.primary)
            assertEquals(s.rightPos, target.anchor.primary, "x=0 half is the minimum")
            assertLocationAt(target.anchor.primary.location(s.world.world), target.anchor.primary)
            // 返回整个 54 格大箱子而非单边
            val resolved = assertNotNull(target.resolveIn(s.world.world, ALWAYS_READY))
            assertSame(s.top, resolved)
            assertEquals(54, resolved.size)
        }
        assertNull(capture(s.top, 54, ALWAYS_READY))
    }

    @Test
    fun `trapped double chest is editable`() {
        val s = DoubleScenario(material = Material.TRAPPED_CHEST)
        val target = assertNotNull(capture(s.top, 30, ALWAYS_READY))
        assertTrue(target.editable)
        assertEquals("TRAPPED_CHEST", target.material)
    }

    @Test
    fun `double chest with mismatched materials or signatures is rejected`() {
        val mixed = DoubleScenario()
        mixed.right.material = Material.TRAPPED_CHEST
        assertNull(capture(mixed.top, 0, ALWAYS_READY))

        val sameSide = DoubleScenario(rightType = ChestData.Type.LEFT)
        assertNull(capture(sameSide.top, 0, ALWAYS_READY))

        val facing = DoubleScenario()
        facing.right.facing = BlockFace.SOUTH
        assertNull(capture(facing.top, 0, ALWAYS_READY))
    }

    @Test
    fun `resolve fails closed when the container changes or chunks are not ready`() {
        val barrel = SingleScenario(Material.BARREL, "BARREL", 27, Barrel::class.java)
        val target = assertNotNull(capture(barrel.top, 4, ALWAYS_READY))
        assertNull(target.resolveIn(barrel.world.world) { _, _ -> false })
        assertNull(target.resolveIn(FakeWorld().world, ALWAYS_READY), "other world")
        barrel.block.material = Material.HOPPER
        assertNull(target.resolveIn(barrel.world.world, ALWAYS_READY))

        val chest = SingleScenario(Material.CHEST, "CHEST", 27, Chest::class.java, ChestData.Type.SINGLE)
        val chestTarget = assertNotNull(capture(chest.top, 4, ALWAYS_READY))
        chest.block.chestType = ChestData.Type.LEFT
        assertNull(chestTarget.resolveIn(chest.world.world, ALWAYS_READY), "single became half of a double chest")

        val double = DoubleScenario()
        val doubleTarget = assertNotNull(capture(double.top, 40, ALWAYS_READY))
        double.left.chestType = ChestData.Type.SINGLE
        assertNull(doubleTarget.resolveIn(double.world.world, ALWAYS_READY))
    }

    @Test
    fun `barrel target only requires its own chunk`() {
        val s = SingleScenario(Material.BARREL, "BARREL", 27, Barrel::class.java)
        val target = assertNotNull(capture(s.top, 0, ALWAYS_READY))
        assertEquals(setOf(ChunkPos(s.world.uid, 0, 0)), target.requiredChunks)
    }

    // ---------------------------------------------------------------------------------------------
    // 纯判定
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `double chest halves must be horizontally adjacent in the same world and height`() {
        val w = UUID.randomUUID()
        val other = UUID.randomUUID()
        val origin = BlockPos(w, 0, 64, 0)
        assertTrue(WorldContainers.isAdjacentPair(origin, BlockPos(w, 1, 64, 0)))
        assertTrue(WorldContainers.isAdjacentPair(origin, BlockPos(w, -1, 64, 0)))
        assertTrue(WorldContainers.isAdjacentPair(origin, BlockPos(w, 0, 64, 1)))
        assertTrue(WorldContainers.isAdjacentPair(origin, BlockPos(w, 0, 64, -1)))
        assertFalse(WorldContainers.isAdjacentPair(origin, origin))
        assertFalse(WorldContainers.isAdjacentPair(origin, BlockPos(w, 1, 64, 1)))
        assertFalse(WorldContainers.isAdjacentPair(origin, BlockPos(w, 2, 64, 0)))
        assertFalse(WorldContainers.isAdjacentPair(origin, BlockPos(w, 0, 65, 0)))
        assertFalse(WorldContainers.isAdjacentPair(origin, BlockPos(other, 1, 64, 0)))
    }

    @Test
    fun `chest signatures validate single and paired topology`() {
        assertTrue(WorldContainers.isSingleSignature("SINGLE:NORTH"))
        assertFalse(WorldContainers.isSingleSignature("LEFT:NORTH"))
        assertFalse(WorldContainers.isSingleSignature("RIGHT:NORTH"))

        assertTrue(WorldContainers.isDoublePairSignature("LEFT:NORTH", "RIGHT:NORTH"))
        assertTrue(WorldContainers.isDoublePairSignature("RIGHT:EAST", "LEFT:EAST"))
        assertFalse(WorldContainers.isDoublePairSignature("LEFT:NORTH", "LEFT:NORTH"), "same side cannot pair")
        assertFalse(WorldContainers.isDoublePairSignature("LEFT:NORTH", "RIGHT:SOUTH"), "facing must match")
        assertFalse(WorldContainers.isDoublePairSignature("SINGLE:NORTH", "RIGHT:NORTH"))
        assertFalse(WorldContainers.isDoublePairSignature("LEFT", "RIGHT:NORTH"))
        assertFalse(WorldContainers.isDoublePairSignature("LEFT:", "RIGHT:"))
    }

    @Test
    fun `non chest containers only require their own chunk`() {
        val w = UUID.randomUUID()
        assertEquals(
            setOf(ChunkPos(w, 0, 0)),
            WorldContainers.requiredChunks(setOf(BlockPos(w, 15, 64, 15)), chestLike = false),
        )
    }

    @Test
    fun `chest containers also require neighbor chunks so merging never reaches unloaded or foreign regions`() {
        val w = UUID.randomUUID()
        assertEquals(
            setOf(ChunkPos(w, 0, 0), ChunkPos(w, -1, 0), ChunkPos(w, 0, 1)),
            WorldContainers.requiredChunks(setOf(BlockPos(w, 0, 64, 15)), chestLike = true),
        )
        assertEquals(
            setOf(ChunkPos(w, 0, 0)),
            WorldContainers.requiredChunks(setOf(BlockPos(w, 8, 64, 8)), chestLike = true),
        )
        assertEquals(
            setOf(ChunkPos(w, -1, 0), ChunkPos(w, 0, 0)),
            WorldContainers.requiredChunks(setOf(BlockPos(w, -1, 64, 8), BlockPos(w, 0, 64, 8)), chestLike = true),
        )
    }

    @Test
    fun `quick slot filter allows main inventory and ender chest while blocking armor offhand and crafting`() {
        assertTrue(OpenListener.isQuickSlot(isPlayerInventory = true, InventoryType.SlotType.QUICKBAR, 0, 41))
        assertTrue(OpenListener.isQuickSlot(isPlayerInventory = true, InventoryType.SlotType.CONTAINER, 35, 41))
        assertFalse(OpenListener.isQuickSlot(isPlayerInventory = true, InventoryType.SlotType.ARMOR, 36, 41))
        assertFalse(OpenListener.isQuickSlot(isPlayerInventory = true, InventoryType.SlotType.QUICKBAR, 40, 41))
        assertFalse(OpenListener.isQuickSlot(isPlayerInventory = true, InventoryType.SlotType.CRAFTING, 1, 41))
        assertFalse(OpenListener.isQuickSlot(isPlayerInventory = true, InventoryType.SlotType.RESULT, 0, 41))

        assertTrue(OpenListener.isQuickSlot(isPlayerInventory = false, InventoryType.SlotType.CONTAINER, 0, 27))
        assertTrue(OpenListener.isQuickSlot(isPlayerInventory = false, InventoryType.SlotType.CONTAINER, 26, 27))
        assertFalse(OpenListener.isQuickSlot(isPlayerInventory = false, InventoryType.SlotType.CONTAINER, 27, 27))
    }

    // ---------------------------------------------------------------------------------------------
    // Bukkit 接口替身（java.lang.reflect.Proxy，无需服务端）
    // ---------------------------------------------------------------------------------------------

    // InventoryType 的静态初始化需要真实 Paper RegistryAccess。只替换枚举到名称的读取，
    // 其余世界、持有者、容器身份与布局均走正式适配路径。
    private interface TypeName { fun inventoryTypeName(): String }

    private companion object {
        fun candidate(top: Inventory) = WorldContainers.isCandidateTop(
            (top as TypeName).inventoryTypeName(), top.location != null, WorldContainers.holderKind(top.getHolder(false)),
        )

        fun capture(top: Inventory, slot: Int, ready: (World, Set<ChunkPos>) -> Boolean) =
            WorldContainers.capture(top, slot, (top as TypeName).inventoryTypeName(), ready)

        val ALWAYS_READY: (World, Set<ChunkPos>) -> Boolean = { _, _ -> true }

        object Unhandled

        @Suppress("UNCHECKED_CAST")
        fun <T> fake(
            type: Class<T>,
            vararg extra: Class<*>,
            answer: (name: String, args: Array<Any?>) -> Any? = { _, _ -> Unhandled },
        ): T {
            val loader = OpenListenerTopFilterTest::class.java.classLoader
            return Proxy.newProxyInstance(loader, arrayOf(type, *extra)) { self, method, rawArgs ->
                val args: Array<Any?> = rawArgs ?: emptyArray()
                when (method.name) {
                    "equals" -> self === args[0]
                    "hashCode" -> System.identityHashCode(self)
                    "toString" -> "Fake(${type.simpleName})"
                    else -> {
                        val result = answer(method.name, args)
                        if (result === Unhandled) throw UnsupportedOperationException("${type.simpleName}.${method.name}")
                        result
                    }
                }
            } as T
        }

        fun fakeInventory(type: String, size: Int, location: Location?, holder: () -> InventoryHolder?): Inventory =
            fake(Inventory::class.java, TypeName::class.java) { name, _ ->
                when (name) {
                    "inventoryTypeName" -> type
                    "getSize" -> size
                    "getHolder" -> holder()
                    "getLocation" -> location
                    else -> Unhandled
                }
            }

        fun fakeDouble(location: Location, left: Inventory, right: Inventory): DoubleChestInventory {
            lateinit var self: DoubleChestInventory
            self = fake(DoubleChestInventory::class.java, TypeName::class.java) { name, _ ->
                when (name) {
                    "inventoryTypeName" -> "CHEST"
                    "getSize" -> left.size + right.size
                    "getHolder" -> DoubleChest(self)
                    "getLocation" -> location
                    "getLeftSide" -> left
                    "getRightSide" -> right
                    else -> Unhandled
                }
            }
            return self
        }

        fun assertLocationAt(location: Location, pos: BlockPos) {
            assertEquals(pos.x.toDouble(), location.x)
            assertEquals(pos.y.toDouble(), location.y)
            assertEquals(pos.z.toDouble(), location.z)
        }
    }

    private class FakeWorld(val uid: UUID = UUID.randomUUID()) {
        val blocks = HashMap<Triple<Int, Int, Int>, Block>()
        val world: World = fake(World::class.java) { name, args ->
            when (name) {
                "getUID" -> uid
                "getName" -> "fake-$uid"
                "getBlockAt" -> if (args.size == 3) blocks[Triple(args[0] as Int, args[1] as Int, args[2] as Int)] else Unhandled
                else -> Unhandled
            }
        }

        fun put(block: FakeBlock) {
            blocks[Triple(block.x, block.y, block.z)] = block.block
        }
    }

    private class FakeBlock(
        val world: FakeWorld,
        val x: Int,
        val y: Int,
        val z: Int,
        var material: Material,
        var chestType: ChestData.Type? = null,
        var facing: BlockFace = BlockFace.NORTH,
    ) {
        var state: Container? = null
        val pos = BlockPos(world.uid, x, y, z)
        val block: Block = fake(Block::class.java) { name, _ ->
            when (name) {
                "getWorld" -> world.world
                "getX" -> x
                "getY" -> y
                "getZ" -> z
                "getType" -> material
                "getBlockData" -> blockData()
                "getState" -> state
                "getLocation" -> Location(world.world, x.toDouble(), y.toDouble(), z.toDouble())
                else -> Unhandled
            }
        }

        private fun blockData(): BlockData {
            val type = chestType ?: return fake(BlockData::class.java)
            val face = facing
            return fake(ChestData::class.java) { name, _ ->
                when (name) {
                    "getType" -> type
                    "getFacing" -> face
                    else -> Unhandled
                }
            }
        }
    }

    /** 单体真实容器：方块实体的实时容器就是玩家看到的上方界面。 */
    private class SingleScenario(
        material: Material,
        inventoryType: String,
        size: Int,
        stateType: Class<out Container>,
        chestType: ChestData.Type? = null,
    ) {
        val world = FakeWorld()
        val block = FakeBlock(world, 5, 64, 7, material, chestType)
        val pos: BlockPos get() = block.pos
        val loc = Location(world.world, 5.5, 64.5, 7.5)
        val live: Inventory
        val state: Container = fake(stateType) { name, _ ->
            when (name) {
                "getBlock" -> block.block
                "getInventory", "getBlockInventory" -> live
                else -> Unhandled
            }
        }
        val top: Inventory = fakeInventory(inventoryType, size, loc) { state }

        init {
            live = top
            block.state = state
            world.put(block)
        }
    }

    /** 真实大箱子：左半 (1,64,0)，右半 (0,64,0)。 */
    private class DoubleScenario(
        material: Material = Material.CHEST,
        leftType: ChestData.Type = ChestData.Type.LEFT,
        rightType: ChestData.Type = ChestData.Type.RIGHT,
    ) {
        val world = FakeWorld()
        val left = FakeBlock(world, 1, 64, 0, material, leftType)
        val right = FakeBlock(world, 0, 64, 0, material, rightType)
        val leftPos: BlockPos get() = left.pos
        val rightPos: BlockPos get() = right.pos
        val loc = Location(world.world, 1.0, 64.5, 0.5)
        val top: DoubleChestInventory
        val leftState: Chest = chestState(left) { leftSide }
        val rightState: Chest = chestState(right) { rightSide }
        val leftSide: Inventory = fakeInventory("CHEST", 27, loc) { leftState }
        val rightSide: Inventory = fakeInventory("CHEST", 27, loc) { rightState }

        init {
            top = fakeDouble(loc, leftSide, rightSide)
            left.state = leftState
            right.state = rightState
            world.put(left)
            world.put(right)
        }

        private fun chestState(block: FakeBlock, own: () -> Inventory): Chest = fake(Chest::class.java) { name, _ ->
            when (name) {
                "getBlock" -> block.block
                "getInventory" -> top
                "getBlockInventory" -> own()
                else -> Unhandled
            }
        }
    }
}
