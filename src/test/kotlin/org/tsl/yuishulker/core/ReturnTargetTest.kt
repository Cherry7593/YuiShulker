package org.tsl.yuishulker.core

import org.bukkit.event.inventory.InventoryCloseEvent
import org.tsl.yuishulker.config.PluginSettings
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReturnTargetTest {
    private val pos = BlockPos(UUID.randomUUID(), -1, 64, 5)
    private val anchor = ContainerAnchor.single(pos, 3)
    private val container = ReturnTarget.Container(
        ContainerTarget(anchor, ContainerAccess.EDITABLE, "BARREL", 27, "world", null, null),
    )
    private val workstation = ReturnTarget.Workstation("WORKBENCH", pos)

    @Test
    fun `three independent return switches and master switch`() {
        for (mask in 0..7) {
            val opening = PluginSettings.Opening(
                returnToEnderChest = mask and 1 != 0,
                returnToWorkstation = mask and 2 != 0,
                returnToContainer = mask and 4 != 0,
            )
            val settings = PluginSettings(opening = opening)
            for ((index, target) in listOf(ReturnTarget.EnderChest, workstation, container).withIndex()) {
                assertEquals(mask and (1 shl index) != 0, ReturnRules.enabled(settings, target))
                assertFalse(ReturnRules.enabled(settings.copy(enabled = false), target))
            }
        }
    }

    @Test
    fun `portable menus require no holder and only eight workstations qualify`() {
        val types = listOf("WORKBENCH", "ANVIL", "ENCHANTING", "GRINDSTONE", "STONECUTTER", "SMITHING", "CARTOGRAPHY", "LOOM")
        for (type in types) {
            assertEquals(ReturnTarget.Workstation(type, null), ReturnRules.portable(type, hasHolder = false))
            assertNull(ReturnRules.portable(type, hasHolder = true))
        }
        for (type in listOf("BEACON", "FURNACE", "BLAST_FURNACE", "SMOKER", "BREWING", "CRAFTER", "MERCHANT", "LECTERN")) {
            assertNull(ReturnRules.portable(type, hasHolder = false))
        }
    }

    @Test
    fun `block menus only match their vanilla materials including all three anvil states`() {
        val menus = mapOf(
            "CRAFTING_TABLE" to "WORKBENCH", "ANVIL" to "ANVIL", "CHIPPED_ANVIL" to "ANVIL",
            "DAMAGED_ANVIL" to "ANVIL", "ENCHANTING_TABLE" to "ENCHANTING", "GRINDSTONE" to "GRINDSTONE",
            "STONECUTTER" to "STONECUTTER", "SMITHING_TABLE" to "SMITHING", "CARTOGRAPHY_TABLE" to "CARTOGRAPHY",
            "LOOM" to "LOOM", "BEACON" to "BEACON",
        )
        val storage = mapOf(
            "FURNACE" to "FURNACE", "BLAST_FURNACE" to "BLAST_FURNACE", "SMOKER" to "SMOKER",
            "BREWING_STAND" to "BREWING", "CRAFTER" to "CRAFTER",
        )
        val allowed = menus + storage
        for (type in allowed.values + listOf("MERCHANT", "LECTERN", "CHEST", "CRAFTING", "CUSTOM")) {
            for (material in allowed.keys + listOf("LECTERN", "CHEST", "AIR", "CUSTOM")) {
                val actual = ReturnRules.bound(type, pos, material)
                if (allowed[material] == type) {
                    assertEquals(ReturnTarget.Workstation(type, pos, material.takeIf { it in storage }), actual)
                } else assertNull(actual, "$type / $material")
            }
        }
    }

    @Test
    fun `only normal player close after successful final write permits return`() {
        for (reason in InventoryCloseEvent.Reason.entries) {
            for (outcome in WritebackOutcome.entries) {
                val intent = CloseIntent.of(reason)
                val expected = reason == InventoryCloseEvent.Reason.PLAYER && outcome == WritebackOutcome.WRITTEN
                assertEquals(expected, ReturnRules.canReturn(intent, outcome), "$reason / $outcome")
                assertFalse(ReturnRules.canReturn(intent, outcome, closedByDistance = true))
            }
        }
        assertFalse(ReturnRules.canReturn(CloseIntent.OTHER, WritebackOutcome.WRITTEN))
    }

    @Test
    fun `replacing any anchor keeps only the original parent and never returns mid switch`() {
        val starts = listOf(
            Anchor.playerInventory(0) to null,
            Anchor.playerInventory(0) to workstation,
            Anchor.playerInventory(0) to container,
            Anchor.playerInventory(0) to ReturnTarget.EnderChest,
            Anchor.enderChest(0) to ReturnTarget.EnderChest,
            Anchor.preview() to container,
            Anchor(AnchorType.CONTAINER, anchor.slot, anchor) to container,
        )
        for ((start, parent) in starts) {
            val source = if (parent == ReturnTarget.EnderChest) OpenSource.ENDER_CHEST else OpenSource.INVENTORY
            var session = ShulkerSession(UUID.randomUUID(), UUID.randomUUID(), "a", start, start == Anchor.preview(), source, parent)
            for (slot in 1..3) {
                assertTrue(session.tryClose())
                assertFalse(ReturnRules.canReturn(CloseIntent.SWITCH, WritebackOutcome.QUEUED))
                assertFalse(ReturnRules.canReturn(CloseIntent.SWITCH, WritebackOutcome.WRITTEN))
                session = session.replacement(UUID.randomUUID(), "b$slot", Anchor.playerInventory(slot), false, OpenSource.INVENTORY)
                assertSame(parent, session.returnTarget)
                assertFalse(session.isClosed)
            }
        }
        val held = ShulkerSession(UUID.randomUUID(), UUID.randomUUID(), "hand", Anchor.playerInventory(4), false)
        assertNull(held.replacement(UUID.randomUUID(), "b", Anchor.playerInventory(1), false, OpenSource.INVENTORY).returnTarget)
    }

    @Test
    fun `eight blocks measured from block or double chest center in the same world`() {
        val single = setOf(pos)
        assertTrue(ReturnRules.near(pos.worldId, 7.5, 64.5, 5.5, single))
        assertFalse(ReturnRules.near(pos.worldId, 7.501, 64.5, 5.5, single))
        assertFalse(ReturnRules.near(UUID.randomUUID(), -0.5, 64.5, 5.5, single))
        val double = ContainerAnchor.double(pos, pos.offset(1), 34).blocks
        assertTrue(ReturnRules.near(pos.worldId, 8.0, 64.5, 5.5, double))
        assertFalse(ReturnRules.near(pos.worldId, 8.0, 64.51, 5.5, double))
    }

    @Test
    fun `queued close is not eligible until the write has stripped the token and released the lock`() {
        val writes = ContainerWriteback<String>()
        val locks = ContainerLockRegistry()
        val id = UUID.randomUUID()
        assertTrue(locks.tryAcquire(anchor, id, UUID.randomUUID(), "token"))
        writes.seal("contents")
        assertFalse(ReturnRules.canReturn(CloseIntent.PLAYER, WritebackOutcome.QUEUED))
        val outcome = writes.complete({
            assertNotNull(it)
            assertTrue(locks.hasToken("token"))
            WritebackOutcome.WRITTEN
        }, { locks.release(id) })
        assertFalse(locks.hasToken("token"))
        assertFalse(locks.isBlockLocked(pos))
        assertTrue(ReturnRules.canReturn(CloseIntent.PLAYER, assertNotNull(outcome)))
        assertNull(writes.complete({ WritebackOutcome.WRITTEN }, { error("duplicate release") }))
    }

    @Test
    fun `player override takes precedence over server default while respecting master switches`() {
        val allOff = PluginSettings(
            opening = PluginSettings.Opening(
                fromEnderChest = true,
                returnToEnderChest = false,
                returnToWorkstation = false,
                returnToContainer = false,
            ),
        )
        val allOn = PluginSettings(
            opening = PluginSettings.Opening(
                fromEnderChest = true,
                returnToEnderChest = true,
                returnToWorkstation = true,
                returnToContainer = true,
            ),
        )
        for (target in listOf(ReturnTarget.EnderChest, workstation, container)) {
            assertTrue(ReturnRules.globallyAllowed(allOff, target))
            assertFalse(ReturnRules.enabled(allOff, target, override = null))
            assertTrue(ReturnRules.enabled(allOff, target, override = true))
            assertFalse(ReturnRules.enabled(allOn, target, override = false))
            assertTrue(ReturnRules.enabled(allOn, target, override = null))
            assertFalse(ReturnRules.enabled(allOn.copy(enabled = false), target, override = true))
        }
        val noEnder = allOn.copy(opening = allOn.opening.copy(fromEnderChest = false))
        assertFalse(ReturnRules.globallyAllowed(noEnder, ReturnTarget.EnderChest))
        assertFalse(ReturnRules.enabled(noEnder, ReturnTarget.EnderChest, override = true))
    }

    @Test
    fun `return scope maps every target and parses case-insensitively`() {
        assertEquals(ReturnScope.WORKSTATION, ReturnScope.of(workstation))
        assertEquals(ReturnScope.CONTAINER, ReturnScope.of(container))
        assertEquals(ReturnScope.ENDERCHEST, ReturnScope.of(ReturnTarget.EnderChest))
        assertEquals(ReturnScope.WORKSTATION, ReturnScope.parse("Workstation"))
        assertEquals(ReturnScope.CONTAINER, ReturnScope.parse("CONTAINER"))
        assertEquals(ReturnScope.ENDERCHEST, ReturnScope.parse("enderchest"))
        assertNull(ReturnScope.parse("all"))
        assertNull(ReturnScope.parse("unknown"))
    }
}
