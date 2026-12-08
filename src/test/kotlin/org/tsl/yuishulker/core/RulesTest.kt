package org.tsl.yuishulker.core

import org.tsl.yuishulker.config.PluginSettings
import org.tsl.yuishulker.session.ShulkerItems
import org.tsl.yuishulker.session.ShulkerService
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RulesTest {

    @Test
    fun `blacklist matches by material ignoring case and namespace`() {
        val list = ItemBlacklist(listOf(BlacklistEntry("minecraft:barrier", null)))
        assertTrue(list.isBanned(ItemFacts("BARRIER", 1, false)))
        assertFalse(list.isBanned(ItemFacts("STONE", 1, false)))
        assertFalse(list.isBanned(null))
    }

    @Test
    fun `blacklist name contains strips color codes and ignores case`() {
        val list = ItemBlacklist(listOf(BlacklistEntry(null, "&cBound Item")))
        assertTrue(list.isBanned(ItemFacts("STONE", 1, false, plainName = "§x§f§f§0§0§0§0Legendary §lBOUND§r item")))
        assertTrue(list.isBanned(ItemFacts("STONE", 1, false, plainName = "<#FF0000>a bound item")))
        assertFalse(list.isBanned(ItemFacts("STONE", 1, false, plainName = "Unbound")))
        assertFalse(list.isBanned(ItemFacts("STONE", 1, false)), "无名称物品不应命中名称规则")
    }

    @Test
    fun `combined blacklist entry requires both conditions`() {
        val list = ItemBlacklist(listOf(BlacklistEntry("DIAMOND_SWORD", "活动奖励")))
        assertTrue(list.isBanned(ItemFacts("DIAMOND_SWORD", 1, false, plainName = "§6活动奖励之剑")))
        assertFalse(list.isBanned(ItemFacts("DIAMOND_SWORD", 1, false, plainName = "普通剑")))
        assertFalse(list.isBanned(ItemFacts("IRON_SWORD", 1, false, plainName = "活动奖励")))
    }

    @Test
    fun `empty blacklist entries are dropped`() {
        assertEquals(0, ItemBlacklist(listOf(BlacklistEntry(null, null), BlacklistEntry(null, "  "))).entries.size)
    }

    @Test
    fun `world blacklist is case insensitive`() {
        val worlds = WorldBlacklist(listOf("World_Nether", " "))
        assertTrue(worlds.isBlocked("world_nether"))
        assertFalse(worlds.isBlocked("world"))
        assertEquals(setOf("world_nether"), worlds.worlds)
    }

    @Test
    fun `cooldown counts down and is cleared on quit`() {
        val tracker = CooldownTracker()
        val id = UUID.randomUUID()
        assertEquals(0, tracker.remainingMs(id, 1_000, 3_000))
        tracker.mark(id, 1_000)
        assertEquals(2_000, tracker.remainingMs(id, 2_000, 3_000))
        assertEquals(0, tracker.remainingMs(id, 4_000, 3_000))
        assertEquals(0, tracker.remainingMs(id, 1_500, 0), "冷却为 0 时不限制")
        assertEquals(1, tracker.size)
        tracker.clear(id)
        assertEquals(0, tracker.size, "退服后不应残留冷却条目")
        assertEquals("1.5", CooldownTracker.formatSeconds(1_500))
        assertEquals("0.1", CooldownTracker.formatSeconds(10))
    }

    @Test
    fun `command whitelist parses labels and namespaces`() {
        val whitelist = CommandWhitelist(listOf("/msg", "TELL", " r ", ""))
        assertEquals(setOf("msg", "tell", "r"), whitelist.labels)
        assertTrue(whitelist.allows("/msg Cherry hi"))
        assertTrue(whitelist.allows("/minecraft:tell Cherry hi"))
        assertTrue(whitelist.allows("/R ok"))
        assertFalse(whitelist.allows("/ah sell 100"))
        assertFalse(whitelist.allows("/"))
        assertFalse(CommandWhitelist.EMPTY.allows("/msg a"))
    }

    @Test
    fun `equippable shulker-material items are excluded from portable shulkers`() {
        assertTrue(ShulkerItems.isPortableShulker(taggedShulker = true, equippable = false))
        assertFalse(ShulkerItems.isPortableShulker(taggedShulker = true, equippable = true))
        assertFalse(ShulkerItems.isPortableShulker(taggedShulker = false, equippable = false))
    }

    @Test
    fun `return to ender chest only triggers for ender chest sessions when enabled`() {
        val defaults = PluginSettings()
        assertTrue(ShulkerService.shouldReturnToEnderChest(defaults, OpenSource.ENDER_CHEST))
        assertFalse(ShulkerService.shouldReturnToEnderChest(defaults, OpenSource.HAND))
        assertFalse(ShulkerService.shouldReturnToEnderChest(defaults, OpenSource.INVENTORY))
        assertFalse(
            ShulkerService.shouldReturnToEnderChest(
                defaults.copy(opening = defaults.opening.copy(returnToEnderChest = false)),
                OpenSource.ENDER_CHEST,
            ),
        )
        assertFalse(
            ShulkerService.shouldReturnToEnderChest(
                defaults.copy(opening = defaults.opening.copy(fromEnderChest = false)),
                OpenSource.ENDER_CHEST,
            ),
        )
        assertFalse(ShulkerService.shouldReturnToEnderChest(defaults.copy(enabled = false), OpenSource.ENDER_CHEST))
    }

    @Test
    fun `cursor quick extract enforces toggle permissions stack size and active token`() {
        val defaults = PluginSettings()
        val shulker = ItemFacts("SHULKER_BOX", 1, isShulker = true)
        assertTrue(
            ShulkerService.canCursorQuickExtract(
                settings = defaults,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                cursor = shulker,
                tokenState = TokenState.NONE,
            ),
        )
        assertTrue(
            ShulkerService.canCursorQuickExtract(
                settings = defaults,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                cursor = shulker,
                tokenState = TokenState.STALE,
            ),
            "崩服残留令牌应允许自愈并继续取出",
        )
        assertFalse(
            ShulkerService.canCursorQuickExtract(
                settings = defaults.copy(opening = defaults.opening.copy(cursorQuickExtract = false)),
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                cursor = shulker,
                tokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickExtract(
                settings = defaults,
                canUseSource = true,
                canModify = false,
                worldBlocked = false,
                hasOpenSession = false,
                cursor = shulker,
                tokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickExtract(
                settings = defaults,
                canUseSource = true,
                canModify = true,
                worldBlocked = true,
                hasOpenSession = false,
                cursor = shulker,
                tokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickExtract(
                settings = defaults,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                cursor = shulker.copy(amount = 2),
                tokenState = TokenState.NONE,
            ),
        )
        assertFalse(
            ShulkerService.canCursorQuickExtract(
                settings = defaults,
                canUseSource = true,
                canModify = true,
                worldBlocked = false,
                hasOpenSession = false,
                cursor = shulker,
                tokenState = TokenState.ACTIVE,
            ),
        )
    }
}
