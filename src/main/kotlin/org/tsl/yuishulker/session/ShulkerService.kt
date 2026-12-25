package org.tsl.yuishulker.session

import net.kyori.adventure.key.Key
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.config.PluginSettings
import org.tsl.yuishulker.core.Anchor
import org.tsl.yuishulker.core.AnchorType
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.ChunkPos
import org.tsl.yuishulker.core.ClickGuard
import org.tsl.yuishulker.core.CloseIntent
import org.tsl.yuishulker.core.ContainerTarget
import org.tsl.yuishulker.core.CooldownTracker
import org.tsl.yuishulker.core.DenyReason
import org.tsl.yuishulker.core.GuardContext
import org.tsl.yuishulker.core.ItemFacts
import org.tsl.yuishulker.core.OpenDenial
import org.tsl.yuishulker.core.OpenRequest
import org.tsl.yuishulker.core.OpenRules
import org.tsl.yuishulker.core.OpenSource
import org.tsl.yuishulker.core.ReturnRules
import org.tsl.yuishulker.core.ReturnScope
import org.tsl.yuishulker.core.ReturnTarget
import org.tsl.yuishulker.core.RuntimeStats
import org.tsl.yuishulker.core.SessionHandle
import org.tsl.yuishulker.core.SessionIo
import org.tsl.yuishulker.core.SessionLifecycle
import org.tsl.yuishulker.core.SessionRegistry
import org.tsl.yuishulker.core.SessionToken
import org.tsl.yuishulker.core.ShulkerSession
import org.tsl.yuishulker.core.TokenClassifier
import org.tsl.yuishulker.core.TokenState
import org.tsl.yuishulker.core.WritebackOutcome
import org.tsl.yuishulker.legacy.LegacyTagCleaner
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** 会话专属 27 格潜影盒容器，外部插件与漏斗无法访问；同窗口切盒时原地更新会话与标题，避免客户端重置光标。 */
class ShulkerInventoryHolder(session: ShulkerSession, title: Component) : InventoryHolder, SessionHandle {
    @Volatile
    override var session: ShulkerSession = session
        internal set

    @Volatile
    var title: Component = title
        internal set

    val playerId: UUID get() = session.playerId
    val sessionId: UUID get() = session.sessionId

    private val gui: Inventory = Bukkit.createInventory(this, InventoryType.SHULKER_BOX, title)

    override fun getInventory(): Inventory = gui
}

enum class CleanResult { NO_SHULKER, CLEANED, ALREADY_CLEAN }

data class QuickExtractResult(val updatedCursor: ItemStack, val extractedItem: ItemStack)

sealed interface QuickInsertResult {
    data class Inserted(val updatedShulker: ItemStack, val remainingItem: ItemStack?) : QuickInsertResult
    data object Full : QuickInsertResult
    data class Denied(val reason: DenyReason) : QuickInsertResult
}

internal data class QuickSlotState(val compatible: Boolean, val amount: Int, val maxStack: Int)

internal data class QuickSlotDelta(val slot: Int, val added: Int, val isNewSlot: Boolean)

internal data class QuickInsertPlan(val deltas: List<QuickSlotDelta>, val remaining: Int) {
    val inserted: Boolean get() = deltas.isNotEmpty()
}

/**
 * 会话编排：打开、实时写回、失败即关与幂等关闭。
 * 所有涉及玩家背包/末影箱的读写都发生在该玩家所属线程（事件线程或 `player.scheduler`）。
 */
class ShulkerService(private val plugin: YuiShulkerPlugin, val items: ShulkerItems) {

    val bootId: String = SessionToken.newBootId()
    val registry = SessionRegistry<ShulkerInventoryHolder>()
    val stats = RuntimeStats()
    val cooldowns = CooldownTracker()
    private val lifecycle = SessionLifecycle(registry, stats)
    private val containerEdits = ContainerEdits(plugin, this)
    val containerLocks get() = containerEdits.locks

    @Volatile
    private var legacy = buildLegacySupport()
    private val legacyErrorLogged = AtomicBoolean(false)

    private val settings get() = plugin.settings
    private val messages get() = plugin.messages

    fun onSettingsChanged() {
        legacy = buildLegacySupport()
    }

    private fun buildLegacySupport() = LegacyTagSupport(LegacyTagCleaner(plugin.settings.migration.legacyKeys)) { error ->
        if (legacyErrorLogged.compareAndSet(false, true)) {
            plugin.logger.warning("旧插件标签剥离失败，已保留原物品不做改动: ${error.message}")
        }
    }

    // ---- 令牌 ----

    fun tokenState(raw: String?): TokenState = if (raw != null && containerLocks.hasToken(raw)) TokenState.ACTIVE
        else TokenClassifier.classify(raw, bootId, registry::isLive)

    fun hasActiveToken(item: ItemStack?): Boolean = tokenState(items.tokenOf(item)) == TokenState.ACTIVE

    // ---- 打开 ----

    /** 入口是否可用：总开关、入口开关、权限与创造模式。不满足时调用方应保持原版行为。 */
    fun canUseSource(player: Player, source: OpenSource): Boolean {
        val s = settings
        if (!s.enabled) return false
        val toggle = when (source) {
            OpenSource.HAND -> s.opening.fromHand
            OpenSource.INVENTORY -> s.opening.fromInventory
            OpenSource.ENDER_CHEST -> s.opening.fromEnderChest
        }
        if (!toggle) return false
        if (!player.hasPermission(Permissions.USE) || !player.hasPermission(source.permission)) return false
        if (!s.opening.allowInCreative && player.gameMode == GameMode.CREATIVE) return false
        return true
    }

    /** 是否允许在真实世界原版共享容器内只读查看潜影盒。 */
    fun canPeekInContainers(player: Player, editable: Boolean = false): Boolean {
        val s = settings
        val allowed = canPeek(
            settings = s,
            editable = editable,
            hasModify = player.hasPermission(Permissions.MODIFY),
            worldReadOnly = plugin.hopperEvents.isReadOnly(player.world.uid),
        )
        if (!allowed) return false
        if (!player.hasPermission(Permissions.USE)) return false
        if (!s.opening.allowInCreative && player.gameMode == GameMode.CREATIVE) return false
        return true
    }

    fun scheduleContainerOpen(player: Player, target: ContainerTarget, expected: ItemStack) =
        containerEdits.open(player, target, expected)

    internal fun prepareContainerItem(original: ItemStack): ItemStack {
        val copy = original.clone()
        items.removeToken(copy)
        return if (settings.migration.cleanLegacyTags) legacy.clean(copy) ?: copy else copy
    }

    fun scheduleOpen(player: Player, anchor: Anchor, source: OpenSource, returnTarget: ReturnTarget?) {
        player.scheduler.run(plugin, { _ -> open(player, anchor, source, returnTarget) }, null)
    }

    /** 延后一 tick 以纯内存只读快照打开共享容器中的潜影盒，绝不修改或写回原容器。 */
    fun schedulePeek(player: Player, snapshot: ItemStack, target: ContainerTarget) {
        player.scheduler.run(plugin, { _ -> openPreview(player, snapshot, target) }, null)
    }

    /** 在已打开便携潜影盒时，延后一 tick 先安全保存并关闭旧会话，再打开目标潜影盒。 */
    fun scheduleSwitch(player: Player, target: Anchor, source: OpenSource) {
        val session = registry.get(player.uniqueId)?.session ?: return
        player.scheduler.run(plugin, { _ ->
            if (registry.get(player.uniqueId)?.session === session) switchNow(player, target, source)
        }, null)
    }

    /**
     * 玩家线程内立即切换潜影盒：
     * 若玩家当前正查看自己的便携潜影盒界面，直接复用同一 27 格容器原地保存旧盒并加载新盒，
     * 不发送关闭容器包，避免客户端把鼠标光标强制拉回屏幕正中央。
     */
    fun switchNow(player: Player, target: Anchor, source: OpenSource): Boolean {
        if (!player.isOnline || player.isDead || !canUseSource(player, source)) return false
        val targetContainer = container(player, target.type) ?: return false
        val original = targetContainer.getItem(target.slot)
        val current = registry.get(player.uniqueId) ?: return false
        if (current.session.anchor == target) return false

        val now = System.currentTimeMillis()
        if (!checkAndNotifyOpen(player, items.facts(original), now, ignoreOpenSession = true)) return false
        if (original == null) return false

        val view = player.openInventory
        if (view.topInventory.getHolder(false) !== current) return false

        // 先安全保存并注销旧会话，但不调用 closeInventory，保持客户端当前界面开启
        if (current.session.anchor.type == AnchorType.CONTAINER && !containerEdits.validate(player, current)) return false
        val finishOutcome = finish(player, current, playSound = false, intent = CloseIntent.SWITCH)
        if (finishOutcome != WritebackOutcome.WRITTEN) {
            if (player.openInventory.topInventory.getHolder(false) === current) player.closeInventory()
            return false
        }

        val fresh = targetContainer.getItem(target.slot)
        if (fresh == null || !items.isShulker(fresh) || fresh.amount != 1) {
            if (player.openInventory.topInventory.getHolder(false) === current) player.closeInventory()
            return false
        }
        var item = fresh.clone()
        items.removeToken(item)
        if (settings.migration.cleanLegacyTags) legacy.clean(item)?.let { item = it }

        val sessionId = UUID.randomUUID()
        val token = SessionToken(bootId, sessionId).encode()
        val readOnly = !player.hasPermission(Permissions.MODIFY)
        val newSession = current.session.replacement(sessionId, token, target, readOnly, source)
        val oldTitle = current.title
        val newTitle = items.customTitle(item) ?: messages.text("shulker-title")

        current.session = newSession
        current.title = newTitle
        if (!registry.tryRegister(current)) {
            if (player.openInventory.topInventory.getHolder(false) === current) player.closeInventory()
            return false
        }

        items.setToken(item, token)
        targetContainer.setItem(target.slot, item)
        current.inventory.setContents(items.readContents(item))
        cooldowns.mark(player.uniqueId, now)
        stats.opens.incrementAndGet()

        if (newTitle != oldTitle) {
            updateViewTitle(view, newTitle)
        }
        playSound(player, settings.sounds.open)
        if (readOnly) messages.actionBar(player, "player.read-only")
        return true
    }

    fun open(player: Player, anchor: Anchor, source: OpenSource, returnTarget: ReturnTarget? = null): Boolean {
        val s = settings
        if (!player.isOnline || !canUseSource(player, source)) return false

        val container = container(player, anchor.type) ?: return false
        val original = container.getItem(anchor.slot)
        val now = System.currentTimeMillis()
        if (!checkAndNotifyOpen(player, items.facts(original), now)) return false
        if (original == null) return false

        var item = original.clone()
        items.removeToken(item) // 崩服残留令牌自愈
        if (s.migration.cleanLegacyTags) legacy.clean(item)?.let { item = it }

        val sessionId = UUID.randomUUID()
        val token = SessionToken(bootId, sessionId).encode()
        val readOnly = !player.hasPermission(Permissions.MODIFY)
        val session = ShulkerSession(player.uniqueId, sessionId, token, anchor, readOnly, source, returnTarget)
        val title = items.customTitle(item) ?: messages.text("shulker-title")
        val holder = ShulkerInventoryHolder(session, title)
        holder.inventory.setContents(items.readContents(item))

        if (!registry.tryRegister(holder)) return false
        items.setToken(item, token)
        container.setItem(anchor.slot, item)
        cooldowns.mark(player.uniqueId, now)
        stats.opens.incrementAndGet()

        val view = player.openInventory(holder.inventory)
        if (view == null || view.topInventory.getHolder(false) !== holder) {
            // 被其他插件取消打开：立即写回并剥离令牌
            finish(player, holder, playSound = false)
            return false
        }
        playSound(player, s.sounds.open)
        if (readOnly) messages.actionBar(player, "player.read-only")
        return true
    }

    /**
     * 以纯内存只读模式查看共享容器内的潜影盒：
     * 不给原物品写令牌、不修改原容器、关闭时零写回，彻底避开多人并发与漏斗冲突。
     */
    private fun openPreview(player: Player, snapshot: ItemStack, target: ContainerTarget): Boolean {
        val s = settings
        if (!player.isOnline || !canPeekInContainers(player, target.editable)) return false
        val now = System.currentTimeMillis()
        if (!checkAndNotifyOpen(player, items.facts(snapshot), now)) return false

        val sessionId = UUID.randomUUID()
        val token = SessionToken(bootId, sessionId).encode()
        val session = ShulkerSession(
            playerId = player.uniqueId,
            sessionId = sessionId,
            token = token,
            anchor = Anchor.preview(),
            readOnly = true,
            source = OpenSource.INVENTORY,
            returnTarget = ReturnTarget.Container(target),
        )
        val title = items.customTitle(snapshot) ?: messages.text("shulker-title")
        val holder = ShulkerInventoryHolder(session, title)
        holder.inventory.setContents(items.readContents(snapshot))

        if (!registry.tryRegister(holder)) return false
        cooldowns.mark(player.uniqueId, now)
        stats.opens.incrementAndGet()

        val view = player.openInventory(holder.inventory)
        if (view == null || view.topInventory.getHolder(false) !== holder) {
            finish(player, holder, playSound = false)
            return false
        }
        playSound(player, s.sounds.open)
        messages.actionBar(player, "player.read-only")
        return true
    }

    internal fun checkAndNotifyOpen(
        player: Player,
        facts: ItemFacts?,
        now: Long,
        ignoreOpenSession: Boolean = false,
    ): Boolean {
        val s = settings
        val denial = OpenRules.check(
            OpenRequest(
                item = facts,
                hasOpenSession = !ignoreOpenSession && registry.has(player.uniqueId),
                worldBlocked = s.restrictions.blacklistedWorlds.isBlocked(player.world.name) &&
                    !player.hasPermission(Permissions.BYPASS_WORLDS),
                cooldownRemainingMs = if (player.hasPermission(Permissions.BYPASS_COOLDOWN)) {
                    0
                } else {
                    cooldowns.remainingMs(player.uniqueId, now, s.opening.cooldownMs)
                },
                tokenState = tokenState(facts?.token),
            ),
        )
        when (denial) {
            null -> return true
            OpenDenial.ALREADY_OPEN, OpenDenial.NOT_SHULKER -> return false
            OpenDenial.BLACKLISTED_WORLD -> return false.also { messages.chat(player, "player.blacklisted-world") }
            OpenDenial.STACKED -> return false.also { messages.chat(player, "player.stacked-shulker") }
            OpenDenial.COOLDOWN -> return false.also {
                val remaining = cooldowns.remainingMs(player.uniqueId, now, s.opening.cooldownMs)
                messages.actionBar(player, "player.cooldown", mapOf("seconds" to CooldownTracker.formatSeconds(remaining)))
            }
            OpenDenial.ACTIVE_TOKEN -> return false.also {
                // 同一启动周期内仍在使用中的令牌出现在另一件物品上，只可能是复制品
                stats.blocked.incrementAndGet()
                messages.chat(player, "player.session-invalidated")
            }
        }
    }

    /**
     * 光标持潜影盒右键空槽位时，原子取出盒内第一个非空物品。
     * 空盒、无修改权限、禁用世界、堆叠盒或含活跃会话令牌时返回 `null`，调用方回退原版行为。
     */
    fun quickExtractFromCursor(player: Player, cursor: ItemStack, source: OpenSource): QuickExtractResult? {
        val s = settings
        val facts = items.facts(cursor)
        val worldBlocked = s.restrictions.blacklistedWorlds.isBlocked(player.world.name) &&
            !player.hasPermission(Permissions.BYPASS_WORLDS)
        if (
            !canCursorQuickExtract(
                settings = s,
                canUseSource = canUseSource(player, source),
                canModify = player.hasPermission(Permissions.MODIFY),
                worldBlocked = worldBlocked,
                hasOpenSession = registry.has(player.uniqueId),
                cursor = facts,
                tokenState = tokenState(facts?.token),
            )
        ) {
            return null
        }

        val contents = items.readContents(cursor)
        val firstIndex = contents.indexOfFirst { it != null && !it.isEmpty }
        if (firstIndex < 0) return null

        val extracted = contents[firstIndex]!!.clone()
        contents[firstIndex] = null

        var updatedCursor = cursor.clone()
        items.removeToken(updatedCursor)
        if (s.migration.cleanLegacyTags) legacy.clean(updatedCursor)?.let { updatedCursor = it }
        items.writeContents(updatedCursor, contents)

        if (s.sounds.open != null) playSound(player, QUICK_EXTRACT_SOUND)
        return QuickExtractResult(updatedCursor = updatedCursor, extractedItem = extracted)
    }

    /**
     * 双向快捷塞物：支持「光标拿潜影盒右键非空槽位」与「光标拿普通物品右键潜影盒槽位」。
     * 不满足开关/权限/单堆条件，或目标本身也是潜影盒时返回 `null`，调用方回退原版交互。
     */
    fun quickInsert(player: Player, shulker: ItemStack, incoming: ItemStack, source: OpenSource): QuickInsertResult? {
        val s = settings
        val shulkerFacts = items.facts(shulker)
        val incomingFacts = items.facts(incoming)
        val worldBlocked = s.restrictions.blacklistedWorlds.isBlocked(player.world.name) &&
            !player.hasPermission(Permissions.BYPASS_WORLDS)
        if (
            !canCursorQuickInsert(
                settings = s,
                canUseSource = canUseSource(player, source),
                canModify = player.hasPermission(Permissions.MODIFY),
                worldBlocked = worldBlocked,
                hasOpenSession = registry.has(player.uniqueId),
                shulker = shulkerFacts,
                shulkerTokenState = tokenState(shulkerFacts?.token),
                incoming = incomingFacts,
                incomingTokenState = tokenState(incomingFacts?.token),
            )
        ) {
            return null
        }

        val denyReason = ClickGuard.evaluateIncomingItem(
            item = incomingFacts,
            blacklist = s.restrictions.blacklistedItems,
            bypassBlacklist = player.hasPermission(Permissions.BYPASS_BLACKLIST),
        )
        if (denyReason != null) {
            stats.blocked.incrementAndGet()
            return QuickInsertResult.Denied(denyReason)
        }

        val contents = items.readContents(shulker)
        val slotStates = contents.map { slot ->
            if (slot == null || slot.isEmpty) {
                null
            } else {
                QuickSlotState(
                    compatible = slot.isSimilar(incoming),
                    amount = slot.amount,
                    maxStack = slot.maxStackSize,
                )
            }
        }
        val plan = planQuickInsert(slotStates, incoming.amount, incoming.maxStackSize)
        if (!plan.inserted) {
            if (s.sounds.open != null) playSound(player, QUICK_INSERT_FAIL_SOUND)
            return QuickInsertResult.Full
        }

        for (delta in plan.deltas) {
            if (delta.isNewSlot) {
                contents[delta.slot] = incoming.clone().apply { amount = delta.added }
            } else {
                contents[delta.slot]!!.amount += delta.added
            }
        }

        var updatedShulker = shulker.clone()
        items.removeToken(updatedShulker)
        if (s.migration.cleanLegacyTags) legacy.clean(updatedShulker)?.let { updatedShulker = it }
        items.writeContents(updatedShulker, contents)

        val remainingItem = if (plan.remaining > 0) incoming.clone().apply { amount = plan.remaining } else null
        if (s.sounds.open != null) playSound(player, QUICK_INSERT_SOUND)
        return QuickInsertResult.Inserted(updatedShulker = updatedShulker, remainingItem = remainingItem)
    }

    // ---- 写回与关闭 ----

    fun scheduleWrite(player: Player, holder: ShulkerInventoryHolder) {
        val session = holder.session
        if (!session.requestWrite()) return
        val task = player.scheduler.run(
            plugin,
            { _ ->
                session.consumeWrite()
                if (registry.get(player.uniqueId) === holder && holder.session === session) {
                    if (session.anchor.type == AnchorType.CONTAINER) containerEdits.write(player, holder)
                    else lifecycle.sync(holder, BukkitSessionIo(player, holder))
                }
            },
            { session.consumeWrite() },
        )
        if (task == null) session.consumeWrite()
    }

    /** 每次点击前校验锚定，找不到令牌即失败关闭。 */
    fun validate(player: Player, holder: ShulkerInventoryHolder): Boolean =
        if (holder.session.anchor.type == AnchorType.CONTAINER) containerEdits.validate(player, holder)
        else lifecycle.validate(holder, BukkitSessionIo(player, holder))

    fun finish(
        player: Player, holder: ShulkerInventoryHolder, playSound: Boolean, intent: CloseIntent = CloseIntent.OTHER,
    ): WritebackOutcome {
        val session = holder.session
        val outcome = if (session.anchor.type == AnchorType.CONTAINER) containerEdits.finish(holder, intent)
        else lifecycle.finish(holder, BukkitSessionIo(player, holder))
        if (playSound && (outcome == WritebackOutcome.WRITTEN || outcome == WritebackOutcome.QUEUED)) {
            playSound(player, settings.sounds.close)
        }
        if (ReturnRules.canReturn(intent, outcome)) scheduleReturn(player, session.returnTarget)
        return outcome
    }

    /** 也可从箱子线程提交；玩家个人偏好与状态一律在下一 tick 的玩家线程复核。 */
    internal fun scheduleReturn(player: Player, target: ReturnTarget?) {
        if (target == null || !plugin.isEnabled || !ReturnRules.globallyAllowed(settings, target)) return
        player.scheduler.run(
            plugin,
            { _ ->
                val override = plugin.preferences.get(player, ReturnScope.of(target))
                if (!ReturnRules.enabled(settings, target, override)) return@run
                if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return@run
                if (registry.has(player.uniqueId)) return@run
                if (player.openInventory.topInventory.type != InventoryType.CRAFTING) return@run
                ParentViews.reopen(player, target)
            },
            null,
        )
    }

    /** 最终写回并关闭界面；用于换世界、传送门、移动、踢出与重载。 */
    fun closeSession(player: Player, playSound: Boolean = true): WritebackOutcome {
        val holder = registry.get(player.uniqueId) ?: return WritebackOutcome.SKIPPED
        val closedSession = holder.session
        val outcome = finish(player, holder, playSound)
        if (player.openInventory.topInventory.getHolder(false) === holder && holder.session === closedSession) {
            player.closeInventory()
        }
        return outcome
    }

    /** 死亡：同步写回背包与掉落列表中的同一件潜影盒，并保证掉落物不带令牌。 */
    fun finishOnDeath(player: Player, drops: MutableList<ItemStack>) {
        val holder = registry.get(player.uniqueId) ?: return
        val closedSession = holder.session
        val token = closedSession.token
        val dropIndex = drops.indexOfFirst { items.tokenOf(it) == token }
        val outcome = finish(player, holder, playSound = false)
        val anchor = closedSession.anchor
        if (outcome == WritebackOutcome.WRITTEN && dropIndex >= 0 && anchor.type == AnchorType.PLAYER_INVENTORY) {
            player.inventory.getItem(anchor.slot)?.takeIf(items::isShulker)?.let { drops[dropIndex] = it.clone() }
        }
        drops.forEach { if (items.tokenOf(it) == token) items.removeToken(it) }
        // 死亡事件可能被其他插件取消，此时服务端不会关闭界面，延后一 tick 关闭已失效的会话界面
        player.scheduler.run(
            plugin,
            { _ ->
                if (player.openInventory.topInventory.getHolder(false) === holder && holder.session === closedSession) {
                    player.closeInventory()
                }
            },
            null,
        )
    }

    fun closeContainersInChunk(chunk: ChunkPos) = containerEdits.closeInChunk(chunk)

    fun closeContainersAtBlock(pos: BlockPos) = containerEdits.closeAtBlock(pos)

    /** 重载关闭开关时，在各玩家线程保存并关闭对应的会话。 */
    fun closeAllAsync(containersOnly: Boolean = false) =
        closeAsync { !containersOnly || it.anchor.type == AnchorType.CONTAINER }

    /** 所在世界已降级为只读的箱内编辑：保存并关闭。 */
    fun closeReadOnlyWorldEdits() = closeAsync { session ->
        session.anchor.container?.let { plugin.hopperEvents.isReadOnly(it.primary.worldId) } == true
    }

    private fun closeAsync(matches: (ShulkerSession) -> Boolean) {
        registry.snapshot().forEach { holder ->
            val session = holder.session
            if (!matches(session)) return@forEach
            val player = Bukkit.getPlayer(holder.playerId)
            if (player == null) {
                abandon(holder)
            } else {
                val task = player.scheduler.run(plugin, { _ ->
                    if (registry.get(player.uniqueId) === holder && holder.session === session) closeSession(player)
                }, { abandon(holder) })
                if (task == null) abandon(holder)
            }
        }
    }

    /** 插件卸载：同步收尾，单个失败不影响其他会话。 */
    fun closeAllNow() {
        registry.snapshot().forEach { holder ->
            val player = Bukkit.getPlayer(holder.playerId)
            try {
                if (player != null && Bukkit.isOwnedByCurrentRegion(player)) {
                    closeSession(player, playSound = false)
                } else if (holder.session.anchor.type == AnchorType.CONTAINER) {
                    // 停用期间无法再派发实体任务。只排空插件自有的虚拟库存，不操作异区玩家。
                    containerEdits.finish(holder)
                } else abandon(holder)
            } catch (error: Throwable) {
                plugin.logger.warning("卸载时收尾会话失败 ${holder.playerId}: ${error.message}")
                abandon(holder)
            }
        }
        containerEdits.shutdown()
    }

    private fun abandon(holder: ShulkerInventoryHolder) {
        if (holder.session.anchor.type == AnchorType.CONTAINER) {
            containerEdits.retire(holder)
            return
        }
        if (holder.session.tryClose()) stats.blocked.incrementAndGet()
        holder.inventory.clear()
        registry.remove(holder)
    }

    // ---- 管理 ----

    fun cleanHeld(player: Player): CleanResult {
        val held = player.inventory.itemInMainHand
        if (!items.isShulker(held)) return CleanResult.NO_SHULKER
        var item = held.clone()
        var changed = false
        if (tokenState(items.tokenOf(item)) == TokenState.STALE) changed = items.removeToken(item)
        if (settings.migration.cleanLegacyTags) {
            legacy.clean(item)?.let {
                item = it
                changed = true
            }
        }
        if (!changed) return CleanResult.ALREADY_CLEAN
        player.inventory.setItemInMainHand(item)
        return CleanResult.CLEANED
    }

    fun guardContext(player: Player, holder: ShulkerInventoryHolder): GuardContext {
        val session = holder.session
        val anchor = session.anchor
        return GuardContext(
            anchorSlot = if (anchor.type == AnchorType.PLAYER_INVENTORY) anchor.slot else null,
            token = session.token,
            canModify = !session.readOnly,
            blacklist = settings.restrictions.blacklistedItems,
            bypassBlacklist = player.hasPermission(Permissions.BYPASS_BLACKLIST),
        )
    }

    fun notifyDenied(player: Player, reason: DenyReason) {
        when (reason) {
            DenyReason.SLOT_LOCKED -> messages.actionBar(player, "player.slot-locked")
            DenyReason.READ_ONLY -> messages.actionBar(player, "player.read-only")
            DenyReason.NESTED_SHULKER -> messages.chat(player, "player.nested-shulker")
            DenyReason.BANNED_ITEM -> messages.chat(player, "player.banned-item")
        }
    }

    private fun container(player: Player, type: AnchorType): Inventory? = when (type) {
        AnchorType.PLAYER_INVENTORY -> player.inventory
        AnchorType.ENDER_CHEST -> player.enderChest
        AnchorType.PREVIEW, AnchorType.CONTAINER -> null
    }

    /** Paper 26.2 原地改标题的公开 API 仅有 `setTitle(String)`，不发送关闭包以保持客户端光标位置。 */
    @Suppress("DEPRECATION")
    private fun updateViewTitle(view: org.bukkit.inventory.InventoryView, title: Component) {
        runCatching { view.setTitle(LegacyComponentSerializer.legacySection().serialize(title)) }
    }

    internal fun playSound(player: Player, key: String?) {
        if (key == null) return
        val s = settings.sounds
        runCatching { player.playSound(Sound.sound(Key.key(key), Sound.Source.BLOCK, s.volume, s.pitch)) }
    }

    private inner class BukkitSessionIo(
        private val player: Player,
        private val holder: ShulkerInventoryHolder,
    ) : SessionIo {
        private fun container(): Inventory? = container(player, holder.session.anchor.type)

        override fun containerSize(): Int = container()?.size ?: 0

        override fun factsAt(slot: Int) = items.facts(container()?.getItem(slot))

        override fun writeContents(slot: Int, stripToken: Boolean) {
            val target = container() ?: return
            val current = target.getItem(slot) ?: return
            val updated = current.clone()
            items.writeContents(updated, holder.inventory.contents)
            if (stripToken) items.removeToken(updated)
            target.setItem(slot, updated)
        }

        override fun discardGui() = holder.inventory.clear()

        override fun closeGui() {
            val closedSession = holder.session
            // 可能处于点击事件内，延后一 tick 关闭；会话已注销，残留界面的任何点击都会被拦截
            player.scheduler.run(
                plugin,
                { _ ->
                    if (player.openInventory.topInventory.getHolder(false) === holder && holder.session === closedSession) {
                        player.closeInventory()
                    }
                },
                null,
            )
        }

        override fun notifyInvalidated() {
            if (player.isOnline) messages.chat(player, "player.session-invalidated")
        }
    }

    companion object {
        private const val QUICK_EXTRACT_SOUND = "minecraft:item.bundle.remove_one"
        private const val QUICK_INSERT_SOUND = "minecraft:item.bundle.insert"
        private const val QUICK_INSERT_FAIL_SOUND = "minecraft:item.bundle.insert_fail"

        /** 箱内只读查看：预览开关开启，或本可编辑但因缺少修改权限、世界降级而只能看。 */
        internal fun canPeek(
            settings: PluginSettings, editable: Boolean, hasModify: Boolean, worldReadOnly: Boolean,
        ): Boolean = settings.enabled && (settings.opening.peekInContainers ||
            (editable && settings.opening.editInContainers && (!hasModify || worldReadOnly)))

        internal fun canCursorQuickExtract(
            settings: PluginSettings,
            canUseSource: Boolean,
            canModify: Boolean,
            worldBlocked: Boolean,
            hasOpenSession: Boolean,
            cursor: ItemFacts?,
            tokenState: TokenState,
        ): Boolean = settings.enabled &&
            settings.opening.cursorQuickExtract &&
            canUseSource &&
            canModify &&
            !worldBlocked &&
            !hasOpenSession &&
            cursor != null &&
            cursor.isShulker &&
            cursor.amount == 1 &&
            tokenState != TokenState.ACTIVE

        internal fun canCursorQuickInsert(
            settings: PluginSettings,
            canUseSource: Boolean,
            canModify: Boolean,
            worldBlocked: Boolean,
            hasOpenSession: Boolean,
            shulker: ItemFacts?,
            shulkerTokenState: TokenState,
            incoming: ItemFacts?,
            incomingTokenState: TokenState,
        ): Boolean = settings.enabled &&
            settings.opening.cursorQuickInsert &&
            canUseSource &&
            canModify &&
            !worldBlocked &&
            !hasOpenSession &&
            shulker != null &&
            shulker.isShulker &&
            shulker.amount == 1 &&
            shulkerTokenState != TokenState.ACTIVE &&
            incoming != null &&
            incoming.amount > 0 &&
            !incoming.isShulker &&
            incomingTokenState != TokenState.ACTIVE

        internal fun planQuickInsert(
            slots: List<QuickSlotState?>,
            incomingAmount: Int,
            incomingMaxStack: Int,
        ): QuickInsertPlan {
            if (incomingAmount <= 0 || incomingMaxStack <= 0) {
                return QuickInsertPlan(emptyList(), incomingAmount.coerceAtLeast(0))
            }
            var remaining = incomingAmount
            val deltas = mutableListOf<QuickSlotDelta>()
            for (idx in slots.indices) {
                if (remaining <= 0) break
                val state = slots[idx] ?: continue
                if (!state.compatible) continue
                val cap = minOf(state.maxStack, incomingMaxStack)
                val room = (cap - state.amount).coerceAtLeast(0)
                if (room <= 0) continue
                val add = minOf(remaining, room)
                deltas += QuickSlotDelta(idx, add, isNewSlot = false)
                remaining -= add
            }
            for (idx in slots.indices) {
                if (remaining <= 0) break
                if (slots[idx] != null) continue
                val add = minOf(remaining, incomingMaxStack)
                deltas += QuickSlotDelta(idx, add, isNewSlot = true)
                remaining -= add
            }
            return QuickInsertPlan(deltas, remaining)
        }
    }
}
