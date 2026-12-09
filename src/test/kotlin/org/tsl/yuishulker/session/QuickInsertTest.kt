package org.tsl.yuishulker.session

import org.tsl.yuishulker.config.PluginSettings
import org.tsl.yuishulker.core.ItemFacts
import org.tsl.yuishulker.core.TokenState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuickInsertTest {

    private val shulker = ItemFacts("SHULKER_BOX", 1, isShulker = true)
    private val stackedShulker = ItemFacts("SHULKER_BOX", 2, isShulker = true)
    private val cobble = ItemFacts("COBBLESTONE", 64, isShulker = false)

    @Test
    fun `canCursorQuickInsert enforces toggles permissions single shulker and non-shulker target`() {
        val enabled = PluginSettings()
        assertTrue(
            ShulkerService.canCursorQuickInsert(
                settings = enabled,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                shulker = shulker,
                shulkerTokenState = TokenState.NONE,
                incoming = cobble,
                incomingTokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickInsert(
                settings = enabled.copy(opening = enabled.opening.copy(cursorQuickInsert = false)),
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                shulker = shulker,
                shulkerTokenState = TokenState.NONE,
                incoming = cobble,
                incomingTokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickInsert(
                settings = enabled,
                canUseSource = true,
                canModify = false,
                worldBlocked = false,
                hasOpenSession = false,
                shulker = shulker,
                shulkerTokenState = TokenState.NONE,
                incoming = cobble,
                incomingTokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickInsert(
                settings = enabled,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = true,
                shulker = shulker,
                shulkerTokenState = TokenState.NONE,
                incoming = cobble,
                incomingTokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickInsert(
                settings = enabled,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                shulker = stackedShulker,
                shulkerTokenState = TokenState.NONE,
                incoming = cobble,
                incomingTokenState = TokenState.NONE,
            ),
        )
        // 潜影盒右键潜影盒直接回退原版交换，不走快塞
        assertFalse(
            ShulkerService.canCursorQuickInsert(
                settings = enabled,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                shulker = shulker,
                shulkerTokenState = TokenState.NONE,
                incoming = shulker,
                incomingTokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickInsert(
                settings = enabled,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                shulker = shulker,
                shulkerTokenState = TokenState.ACTIVE,
                incoming = cobble,
                incomingTokenState = TokenState.NONE,
            ),
        )
    }

    @Test
    fun `planQuickInsert merges compatible stacks before filling empty slots`() {
        val slots = listOf(
            QuickSlotState(compatible = false, amount = 10, maxStack = 64),
            QuickSlotState(compatible = true, amount = 50, maxStack = 64),
            null,
            QuickSlotState(compatible = true, amount = 60, maxStack = 64),
        )
        val plan = ShulkerService.planQuickInsert(slots, incomingAmount = 30, incomingMaxStack = 64)
        assertTrue(plan.inserted)
        assertEquals(0, plan.remaining)
        assertEquals(
            listOf(
                QuickSlotDelta(slot = 1, added = 14, isNewSlot = false),
                QuickSlotDelta(slot = 3, added = 4, isNewSlot = false),
                QuickSlotDelta(slot = 2, added = 12, isNewSlot = true),
            ),
            plan.deltas,
        )
    }

    @Test
    fun `planQuickInsert leaves overflow untouched when box has partial space`() {
        val slots = listOf(
            QuickSlotState(compatible = true, amount = 54, maxStack = 64),
            QuickSlotState(compatible = false, amount = 1, maxStack = 1),
        )
        val plan = ShulkerService.planQuickInsert(slots, incomingAmount = 32, incomingMaxStack = 64)
        assertTrue(plan.inserted)
        assertEquals(22, plan.remaining)
        assertEquals(listOf(QuickSlotDelta(slot = 0, added = 10, isNewSlot = false)), plan.deltas)
    }

    @Test
    fun `planQuickInsert respects non-stackable items and reports full boxes`() {
        val withEmpty = listOf(
            QuickSlotState(compatible = true, amount = 1, maxStack = 1),
            null,
        )
        val toolPlan = ShulkerService.planQuickInsert(withEmpty, incomingAmount = 1, incomingMaxStack = 1)
        assertTrue(toolPlan.inserted)
        assertEquals(0, toolPlan.remaining)
        assertEquals(listOf(QuickSlotDelta(slot = 1, added = 1, isNewSlot = true)), toolPlan.deltas)

        val full = listOf(
            QuickSlotState(compatible = true, amount = 64, maxStack = 64),
            QuickSlotState(compatible = false, amount = 12, maxStack = 64),
        )
        val fullPlan = ShulkerService.planQuickInsert(full, incomingAmount = 16, incomingMaxStack = 64)
        assertFalse(fullPlan.inserted)
        assertEquals(16, fullPlan.remaining)
        assertTrue(fullPlan.deltas.isEmpty())
    }
}
