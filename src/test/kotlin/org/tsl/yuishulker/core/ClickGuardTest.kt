package org.tsl.yuishulker.core

import org.bukkit.event.inventory.ClickType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClickGuardTest {

    private val token = "boot:00000000-0000-0000-0000-000000000001"
    private val anchored = ItemFacts("SHULKER_BOX", 1, isShulker = true, token = token)
    private val otherShulker = ItemFacts("RED_SHULKER_BOX", 1, isShulker = true)
    private val dirt = ItemFacts("DIRT", 32, isShulker = false)
    private val barrier = ItemFacts("BARRIER", 1, isShulker = false)
    private val namedSword = ItemFacts("DIAMOND_SWORD", 1, isShulker = false, plainName = "§6活动奖励之剑")

    private val blacklist = ItemBlacklist(
        listOf(BlacklistEntry("barrier", null), BlacklistEntry(null, "活动奖励")),
    )

    private fun ctx(anchorSlot: Int? = 3, canModify: Boolean = true, bypass: Boolean = false) =
        GuardContext(anchorSlot, token, canModify, blacklist, bypass)

    private fun reason(input: ClickInput, context: GuardContext = ctx()) = ClickGuard.evaluateClick(input, context).reason

    // ---- 锚定槽位锁定 ----

    @Test
    fun `plain and shift clicks on anchor slot are locked`() {
        for (kind in listOf(ClickKind.LEFT, ClickKind.RIGHT, ClickKind.SHIFT, ClickKind.MIDDLE, ClickKind.CREATIVE)) {
            assertEquals(
                DenyReason.SLOT_LOCKED,
                reason(ClickInput(ClickArea.BOTTOM, 3, kind, current = anchored)),
                "kind=$kind",
            )
        }
    }

    @Test
    fun `number key targeting anchor hotbar slot is locked from anywhere`() {
        val fromTop = ClickInput(ClickArea.TOP, 5, ClickKind.NUMBER_KEY, hotbarButton = 3, hotbarItem = anchored)
        val fromBottom = ClickInput(ClickArea.BOTTOM, 20, ClickKind.NUMBER_KEY, hotbarButton = 3, current = dirt)
        assertEquals(DenyReason.SLOT_LOCKED, reason(fromTop))
        assertEquals(DenyReason.SLOT_LOCKED, reason(fromBottom))
    }

    @Test
    fun `swap offhand is locked when anchored in offhand or when swapping the anchor`() {
        val offhandCtx = ctx(anchorSlot = Anchor.OFFHAND_SLOT)
        assertEquals(DenyReason.SLOT_LOCKED, reason(ClickInput(ClickArea.TOP, 0, ClickKind.SWAP_OFFHAND, offhandItem = anchored), offhandCtx))
        assertEquals(DenyReason.SLOT_LOCKED, reason(ClickInput(ClickArea.BOTTOM, 3, ClickKind.SWAP_OFFHAND, current = anchored)))
    }

    @Test
    fun `drop and control drop on anchor are locked`() {
        assertEquals(DenyReason.SLOT_LOCKED, reason(ClickInput(ClickArea.BOTTOM, 3, ClickKind.DROP, current = anchored)))
        assertEquals(DenyReason.SLOT_LOCKED, reason(ClickInput(ClickArea.BOTTOM, 3, ClickKind.CONTROL_DROP, current = anchored)))
    }

    @Test
    fun `double click collecting shulkers is locked`() {
        val input = ClickInput(ClickArea.BOTTOM, 10, ClickKind.DOUBLE_CLICK, cursor = otherShulker)
        assertEquals(DenyReason.SLOT_LOCKED, reason(input))
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.BOTTOM, 10, ClickKind.DOUBLE_CLICK, cursor = dirt), ctx()).allowed)
    }

    @Test
    fun `token carrying item is locked even when anchored in ender chest`() {
        val enderCtx = ctx(anchorSlot = null)
        assertEquals(DenyReason.SLOT_LOCKED, reason(ClickInput(ClickArea.BOTTOM, 7, ClickKind.LEFT, current = anchored), enderCtx))
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.BOTTOM, 3, ClickKind.LEFT, current = dirt), enderCtx).allowed)
    }

    @Test
    fun `unrelated bottom clicks stay allowed`() {
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.BOTTOM, 9, ClickKind.LEFT, current = otherShulker), ctx()).allowed)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.OUTSIDE, -1, ClickKind.LEFT, cursor = dirt), ctx()).allowed)
    }

    // ---- 潜影盒套娃 ----

    @Test
    fun `nested shulkers are blocked across every insertion path`() {
        val cases = listOf(
            ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = otherShulker),
            ClickInput(ClickArea.TOP, 0, ClickKind.RIGHT, cursor = otherShulker),
            ClickInput(ClickArea.BOTTOM, 12, ClickKind.SHIFT, current = otherShulker),
            ClickInput(ClickArea.TOP, 0, ClickKind.NUMBER_KEY, hotbarButton = 5, hotbarItem = otherShulker),
            ClickInput(ClickArea.TOP, 0, ClickKind.SWAP_OFFHAND, offhandItem = otherShulker),
            ClickInput(ClickArea.TOP, 0, ClickKind.OTHER, cursor = otherShulker),
        )
        cases.forEach { assertEquals(DenyReason.NESTED_SHULKER, reason(it), "case=$it") }
    }

    @Test
    fun `nested shulker drag into top is blocked while bottom only drag is allowed`() {
        assertEquals(
            DenyReason.NESTED_SHULKER,
            ClickGuard.evaluateDrag(setOf(1, 2), emptySet(), otherShulker, ctx()).reason,
        )
        assertTrue(ClickGuard.evaluateDrag(emptySet(), setOf(10, 11), otherShulker, ctx()).allowed)
    }

    @Test
    fun `drag touching anchor slot is locked`() {
        assertEquals(DenyReason.SLOT_LOCKED, ClickGuard.evaluateDrag(emptySet(), setOf(3, 4), dirt, ctx()).reason)
    }

    @Test
    fun `taking items out of the shulker is allowed`() {
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.TOP, 4, ClickKind.LEFT, current = otherShulker), ctx()).allowed)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.TOP, 4, ClickKind.SHIFT, current = dirt), ctx()).allowed)
    }

    // ---- 黑名单 ----

    @Test
    fun `blacklisted items are blocked unless bypassed`() {
        assertEquals(DenyReason.BANNED_ITEM, reason(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = barrier)))
        assertEquals(DenyReason.BANNED_ITEM, reason(ClickInput(ClickArea.BOTTOM, 20, ClickKind.SHIFT, current = namedSword)))
        assertEquals(DenyReason.BANNED_ITEM, ClickGuard.evaluateDrag(setOf(0), emptySet(), barrier, ctx()).reason)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = barrier), ctx(bypass = true)).allowed)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = dirt), ctx()).allowed)
    }

    @Test
    fun `bundles smuggling banned items or shulkers are blocked`() {
        val bundleWithBarrier = ItemFacts("BUNDLE", 1, isShulker = false, contained = listOf(dirt, barrier))
        val bundleWithShulker = ItemFacts("BUNDLE", 1, isShulker = false, contained = listOf(otherShulker))
        val nestedBundle = ItemFacts("BUNDLE", 1, isShulker = false, contained = listOf(bundleWithBarrier))
        val cleanBundle = ItemFacts("BUNDLE", 1, isShulker = false, contained = listOf(dirt))

        assertEquals(DenyReason.BANNED_ITEM, reason(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = bundleWithBarrier)))
        assertEquals(DenyReason.BANNED_ITEM, reason(ClickInput(ClickArea.BOTTOM, 20, ClickKind.SHIFT, current = nestedBundle)))
        assertEquals(DenyReason.NESTED_SHULKER, ClickGuard.evaluateDrag(setOf(2), emptySet(), bundleWithShulker, ctx()).reason)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = cleanBundle), ctx()).allowed)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = bundleWithBarrier), ctx(bypass = true)).allowed)
    }

    @Test
    fun `bypassing blacklist never allows nesting`() {
        assertEquals(
            DenyReason.NESTED_SHULKER,
            reason(ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, cursor = otherShulker), ctx(bypass = true)),
        )
    }

    @Test
    fun `evaluateIncomingItem checks blacklist and recursive bundle nesting`() {
        val bundleWithShulker = ItemFacts("BUNDLE", 1, isShulker = false, contained = listOf(otherShulker))
        val bundleWithBarrier = ItemFacts("BUNDLE", 1, isShulker = false, contained = listOf(barrier))
        assertEquals(DenyReason.NESTED_SHULKER, ClickGuard.evaluateIncomingItem(otherShulker, blacklist, bypassBlacklist = true))
        assertEquals(DenyReason.NESTED_SHULKER, ClickGuard.evaluateIncomingItem(bundleWithShulker, blacklist, bypassBlacklist = true))
        assertEquals(DenyReason.BANNED_ITEM, ClickGuard.evaluateIncomingItem(barrier, blacklist, bypassBlacklist = false))
        assertEquals(DenyReason.BANNED_ITEM, ClickGuard.evaluateIncomingItem(bundleWithBarrier, blacklist, bypassBlacklist = false))
        assertEquals(null, ClickGuard.evaluateIncomingItem(bundleWithBarrier, blacklist, bypassBlacklist = true))
        assertEquals(null, ClickGuard.evaluateIncomingItem(dirt, blacklist, bypassBlacklist = false))
    }

    // ---- 只读 ----

    @Test
    fun `read only blocks every top mutation but keeps bottom usable`() {
        val readOnly = ctx(canModify = false)
        listOf(
            ClickInput(ClickArea.TOP, 0, ClickKind.LEFT, current = dirt),
            ClickInput(ClickArea.TOP, 0, ClickKind.SHIFT, current = dirt),
            ClickInput(ClickArea.BOTTOM, 20, ClickKind.SHIFT, current = dirt),
            ClickInput(ClickArea.BOTTOM, 20, ClickKind.DOUBLE_CLICK, cursor = dirt),
            ClickInput(ClickArea.TOP, 0, ClickKind.NUMBER_KEY, hotbarButton = 5),
        ).forEach { assertEquals(DenyReason.READ_ONLY, reason(it, readOnly), "case=$it") }
        assertEquals(DenyReason.READ_ONLY, ClickGuard.evaluateDrag(setOf(0), emptySet(), dirt, readOnly).reason)
        assertTrue(ClickGuard.evaluateClick(ClickInput(ClickArea.BOTTOM, 20, ClickKind.LEFT, current = dirt), readOnly).allowed)
    }

    @Test
    fun `anchor lock wins over read only`() {
        assertEquals(
            DenyReason.SLOT_LOCKED,
            reason(ClickInput(ClickArea.BOTTOM, 3, ClickKind.LEFT, current = anchored), ctx(canModify = false)),
        )
    }

    @Test
    fun `bukkit click types map to guard kinds`() {
        assertEquals(ClickKind.SHIFT, ClickKind.of(ClickType.SHIFT_LEFT))
        assertEquals(ClickKind.SHIFT, ClickKind.of(ClickType.SHIFT_RIGHT))
        assertEquals(ClickKind.NUMBER_KEY, ClickKind.of(ClickType.NUMBER_KEY))
        assertEquals(ClickKind.SWAP_OFFHAND, ClickKind.of(ClickType.SWAP_OFFHAND))
        assertEquals(ClickKind.DOUBLE_CLICK, ClickKind.of(ClickType.DOUBLE_CLICK))
        assertEquals(ClickKind.CONTROL_DROP, ClickKind.of(ClickType.CONTROL_DROP))
        assertEquals(ClickKind.OTHER, ClickKind.of(ClickType.UNKNOWN))
        assertEquals(ClickKind.OTHER, ClickKind.of(ClickType.WINDOW_BORDER_LEFT))
    }
}
