package org.tsl.yuishulker.core

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 用内存假容器模拟玩家背包/末影箱，验证写回、失败即关与幂等关闭。 */
class SessionLifecycleTest {

    private data class FakeItem(val material: String, val amount: Int = 1, var token: String? = null, var contents: List<String> = emptyList()) {
        val isShulker get() = material.endsWith("SHULKER_BOX")
        fun facts() = ItemFacts(material, amount, isShulker, token = token)
    }

    private class FakeHandle(override var session: ShulkerSession) : SessionHandle

    private class FakeIo(val container: MutableList<FakeItem?>, val gui: MutableList<String>) : SessionIo {
        var writes = 0
        var closes = 0
        var invalidations = 0

        override fun containerSize() = container.size
        override fun factsAt(slot: Int) = container[slot]?.facts()
        override fun writeContents(slot: Int, stripToken: Boolean) {
            writes++
            val item = container[slot]!!
            item.contents = gui.toList()
            if (stripToken) item.token = null
        }
        override fun discardGui() = gui.clear()
        override fun closeGui() {
            closes++
        }
        override fun notifyInvalidated() {
            invalidations++
        }
    }

    private val bootId = "boot-a"
    private val playerId = UUID.randomUUID()

    private fun fixture(anchorSlot: Int = 2): Triple<FakeHandle, FakeIo, Pair<SessionRegistry<FakeHandle>, RuntimeStats>> {
        val sessionId = UUID.randomUUID()
        val token = SessionToken(bootId, sessionId).encode()
        val session = ShulkerSession(playerId, sessionId, token, Anchor.playerInventory(anchorSlot), readOnly = false)
        val container = MutableList<FakeItem?>(41) { null }
        container[anchorSlot] = FakeItem("SHULKER_BOX", token = token, contents = listOf("DIAMOND"))
        val io = FakeIo(container, mutableListOf("DIAMOND", "EMERALD"))
        val registry = SessionRegistry<FakeHandle>()
        val handle = FakeHandle(session)
        assertTrue(registry.tryRegister(handle))
        return Triple(handle, io, registry to RuntimeStats())
    }

    @Test
    fun `matching token writes back and strips token on finish`() {
        val (handle, io, env) = fixture()
        val (registry, stats) = env
        val lifecycle = SessionLifecycle(registry, stats)

        assertEquals(WritebackOutcome.WRITTEN, lifecycle.sync(handle, io))
        assertEquals(listOf("DIAMOND", "EMERALD"), io.container[2]!!.contents)
        assertEquals(handle.session.token, io.container[2]!!.token)

        assertEquals(WritebackOutcome.WRITTEN, lifecycle.finish(handle, io))
        assertNull(io.container[2]!!.token, "关闭后潜影盒不能残留会话令牌")
        assertEquals(listOf("DIAMOND", "EMERALD"), io.container[2]!!.contents)
        assertTrue(io.gui.isEmpty())
        assertEquals(0, registry.size)
        assertEquals(0L, stats.blocked.get())
    }

    @Test
    fun `missing anchor fails closed and never keeps ghost items`() {
        val (handle, io, env) = fixture()
        val (registry, stats) = env
        val lifecycle = SessionLifecycle(registry, stats)
        io.container[2] = null // 被 /clear 没收

        assertFalse(lifecycle.validate(handle, io))
        assertTrue(io.gui.isEmpty(), "幽灵容器物品必须被清空")
        assertEquals(0, io.writes)
        assertEquals(1, io.closes)
        assertEquals(1, io.invalidations)
        assertEquals(1L, stats.blocked.get())
        assertEquals(0, registry.size)
        assertTrue(io.container.all { it == null }, "不能把物品退还到玩家容器")
    }

    @Test
    fun `token mismatch on anchor fails closed on final close`() {
        val (handle, io, env) = fixture()
        val (registry, stats) = env
        val lifecycle = SessionLifecycle(registry, stats)
        io.container[2] = FakeItem("SHULKER_BOX", token = SessionToken(bootId, UUID.randomUUID()).encode())

        assertEquals(WritebackOutcome.FAILED_CLOSED, lifecycle.finish(handle, io))
        assertEquals(0, io.writes)
        assertTrue(io.gui.isEmpty())
        assertEquals(1L, stats.blocked.get())
        assertEquals(1, io.invalidations)
    }

    @Test
    fun `stacked token copies are never treated as the anchor`() {
        val (handle, io, env) = fixture()
        val lifecycle = SessionLifecycle(env.first, env.second)
        io.container[2] = io.container[2]!!.copy(amount = 2)
        assertEquals(WritebackOutcome.FAILED_CLOSED, lifecycle.sync(handle, io))
        assertEquals(0, io.writes)
    }

    @Test
    fun `moved anchor is found once by token inside the same container`() {
        val (handle, io, env) = fixture()
        val lifecycle = SessionLifecycle(env.first, env.second)
        io.container[17] = io.container[2]
        io.container[2] = FakeItem("DIRT", 64)

        assertEquals(WritebackOutcome.WRITTEN, lifecycle.sync(handle, io))
        assertEquals(17, handle.session.anchor.slot)
        assertEquals(listOf("DIAMOND", "EMERALD"), io.container[17]!!.contents)
    }

    @Test
    fun `close quit and death are idempotent`() {
        val (handle, io, env) = fixture()
        val (registry, stats) = env
        val lifecycle = SessionLifecycle(registry, stats)

        assertEquals(WritebackOutcome.WRITTEN, lifecycle.finish(handle, io)) // InventoryCloseEvent
        assertEquals(WritebackOutcome.SKIPPED, lifecycle.finish(handle, io)) // PlayerQuitEvent
        assertEquals(WritebackOutcome.SKIPPED, lifecycle.finish(handle, io)) // PlayerDeathEvent
        assertEquals(WritebackOutcome.SKIPPED, lifecycle.sync(handle, io)) // 迟到的延迟写回
        assertFalse(lifecycle.validate(handle, io))
        assertEquals(1, io.writes)
        assertEquals(0L, stats.blocked.get())
    }

    @Test
    fun `registry allows a single session per player and removes only its own handle`() {
        val (handle, _, env) = fixture()
        val registry = env.first
        val second = FakeHandle(ShulkerSession(playerId, UUID.randomUUID(), "x", Anchor.playerInventory(0), false))
        assertFalse(registry.tryRegister(second))
        assertFalse(registry.remove(second))
        assertTrue(registry.isLive(handle.session.sessionId))
        assertTrue(registry.remove(handle))
        assertFalse(registry.isLive(handle.session.sessionId))
    }

    @Test
    fun `write requests coalesce until consumed`() {
        val session = ShulkerSession(playerId, UUID.randomUUID(), "t", Anchor.enderChest(0), false)
        assertTrue(session.requestWrite())
        assertFalse(session.requestWrite())
        session.consumeWrite()
        assertTrue(session.requestWrite())
        session.consumeWrite()
        session.tryClose()
        assertFalse(session.requestWrite())
    }

    // ---- 令牌 ----

    @Test
    fun `token round trips and classifies boot cycles`() {
        val sessionId = UUID.randomUUID()
        val raw = SessionToken("boot-a", sessionId).encode()
        assertEquals(SessionToken("boot-a", sessionId), SessionToken.parse(raw))

        assertEquals(TokenState.NONE, TokenClassifier.classify(null, "boot-a") { true })
        assertEquals(TokenState.ACTIVE, TokenClassifier.classify(raw, "boot-a") { it == sessionId })
        assertEquals(TokenState.STALE, TokenClassifier.classify(raw, "boot-a") { false }, "会话已结束的令牌属于残留")
        assertEquals(TokenState.STALE, TokenClassifier.classify(raw, "boot-b") { true }, "旧启动周期令牌必须视为过期")
        assertEquals(TokenState.STALE, TokenClassifier.classify("garbage", "boot-a") { true })
        assertNull(SessionToken.parse("boot:not-a-uuid"))
        assertNull(SessionToken.parse(":${UUID.randomUUID()}"))
    }

    @Test
    fun `boot ids are random per start`() {
        assertTrue(SessionToken.newBootId() != SessionToken.newBootId())
    }

    // ---- 打开前置校验 ----

    @Test
    fun `stacked shulkers are refused before anything else changes`() {
        val stacked = ItemFacts("SHULKER_BOX", 2, isShulker = true)
        assertEquals(OpenDenial.STACKED, OpenRules.check(OpenRequest(stacked)))
        assertEquals(OpenDenial.STACKED, OpenRules.check(OpenRequest(stacked.copy(amount = 64))))
        assertNull(OpenRules.check(OpenRequest(stacked.copy(amount = 1))))
    }

    @Test
    fun `open rules order and denials`() {
        val box = ItemFacts("SHULKER_BOX", 1, isShulker = true)
        assertEquals(OpenDenial.ALREADY_OPEN, OpenRules.check(OpenRequest(box, hasOpenSession = true, worldBlocked = true)))
        assertEquals(OpenDenial.BLACKLISTED_WORLD, OpenRules.check(OpenRequest(box, worldBlocked = true)))
        assertEquals(OpenDenial.NOT_SHULKER, OpenRules.check(OpenRequest(ItemFacts("CHEST", 1, isShulker = false))))
        assertEquals(OpenDenial.NOT_SHULKER, OpenRules.check(OpenRequest(null)))
        assertEquals(OpenDenial.COOLDOWN, OpenRules.check(OpenRequest(box, cooldownRemainingMs = 500)))
        assertEquals(OpenDenial.ACTIVE_TOKEN, OpenRules.check(OpenRequest(box, tokenState = TokenState.ACTIVE)))
        assertNull(OpenRules.check(OpenRequest(box, tokenState = TokenState.STALE)), "残留令牌应自愈而不是拒绝")
    }

    @Test
    fun `preview session never writes back and closes cleanly`() {
        val sessionId = UUID.randomUUID()
        val token = SessionToken(bootId, sessionId).encode()
        val session = ShulkerSession(playerId, sessionId, token, Anchor.preview(), readOnly = true)
        val io = FakeIo(mutableListOf(), mutableListOf("DIAMOND", "EMERALD"))
        val registry = SessionRegistry<FakeHandle>()
        val stats = RuntimeStats()
        val handle = FakeHandle(session)
        assertTrue(registry.tryRegister(handle))
        val lifecycle = SessionLifecycle(registry, stats)

        assertTrue(lifecycle.validate(handle, io))
        assertEquals(WritebackOutcome.SKIPPED, lifecycle.sync(handle, io))
        assertEquals(WritebackOutcome.WRITTEN, lifecycle.finish(handle, io))
        assertEquals(0, io.writes)
        assertEquals(0, io.invalidations)
        assertEquals(0L, stats.blocked.get())
        assertTrue(io.gui.isEmpty())
        assertEquals(0, registry.size)
        assertEquals(WritebackOutcome.SKIPPED, lifecycle.finish(handle, io))
    }

    @Test
    fun `reusing same handle for in-place switch finishes old box and binds new session cleanly`() {
        val (handle, io, env) = fixture(anchorSlot = 2)
        val (registry, stats) = env
        val lifecycle = SessionLifecycle(registry, stats)
        val oldSession = handle.session

        // 目标潜影盒在槽位 5
        val newSessionId = UUID.randomUUID()
        val newToken = SessionToken(bootId, newSessionId).encode()
        io.container[5] = FakeItem("BLUE_SHULKER_BOX", token = null, contents = listOf("GOLD_INGOT"))

        // 1. 落盘并注销旧盒（不关窗）
        assertEquals(WritebackOutcome.WRITTEN, lifecycle.finish(handle, io))
        assertNull(io.container[2]!!.token)
        assertEquals(listOf("DIAMOND", "EMERALD"), io.container[2]!!.contents)
        assertFalse(registry.isLive(oldSession.sessionId))
        assertEquals(0, io.closes)

        // 2. 原地复用同一句柄绑定新会话
        val newSession = ShulkerSession(playerId, newSessionId, newToken, Anchor.playerInventory(5), readOnly = false)
        handle.session = newSession
        io.container[5]!!.token = newToken
        io.gui.addAll(listOf("GOLD_INGOT", "NETHERITE_INGOT"))
        assertTrue(registry.tryRegister(handle))
        assertTrue(registry.isLive(newSessionId))

        // 3. 新会话正常落盘，旧盒不受影响
        assertEquals(WritebackOutcome.WRITTEN, lifecycle.finish(handle, io))
        assertNull(io.container[5]!!.token)
        assertEquals(listOf("GOLD_INGOT", "NETHERITE_INGOT"), io.container[5]!!.contents)
        assertEquals(listOf("DIAMOND", "EMERALD"), io.container[2]!!.contents)
        assertEquals(0, registry.size)
        assertEquals(0L, stats.blocked.get())
    }
}
