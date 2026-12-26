package org.tsl.yuishulker.session

import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.Anchor
import org.tsl.yuishulker.core.AnchorResolver
import org.tsl.yuishulker.core.AnchorType
import org.tsl.yuishulker.core.AuditedStore
import org.tsl.yuishulker.core.ChunkPos
import org.tsl.yuishulker.core.CloseIntent
import org.tsl.yuishulker.core.ContainerLockRegistry
import org.tsl.yuishulker.core.ContainerTarget
import org.tsl.yuishulker.core.ContentsLedger
import org.tsl.yuishulker.core.OpenSource
import org.tsl.yuishulker.core.ReturnTarget
import org.tsl.yuishulker.core.ReturnRules
import org.tsl.yuishulker.core.SessionToken
import org.tsl.yuishulker.core.ShulkerSession
import org.tsl.yuishulker.core.WritebackOutcome
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.tsl.yuishulker.core.ContainerEditCheck
import org.tsl.yuishulker.core.ContainerWriteback
import org.tsl.yuishulker.core.BlockPos
import org.tsl.yuishulker.core.writeNowOrSchedule
import org.bukkit.inventory.InventoryView
import net.kyori.adventure.text.Component
import org.tsl.yuishulker.core.ItemFacts

/** 箱子线程只接收独立物品快照；玩家线程不持有真实容器的引用。 */
internal class ContainerEdits(private val plugin: YuiShulkerPlugin, private val service: ShulkerService) {
    val locks = ContainerLockRegistry()
    private val items get() = service.items
    private val edits = ConcurrentHashMap<UUID, Edit>() // 从申请成功到最终写回完成（含未开窗及关窗后）
    private val ticketRefs = ConcurrentHashMap<ChunkPos, Int>()
    private val audit = ContainerAudit.forPlugin(plugin)

    /** [playerName] 在打开时记录，玩家离线后的最终写回仍能归属到本人。 */
    private class Edit(val session: ShulkerSession, val target: ContainerTarget, val playerName: String) {
        val id get() = session.sessionId
        val pinned = mutableListOf<ChunkPos>() // 仅由坐标所属 region 线程操作
        val writes = ContainerWriteback<Array<ItemStack?>>()
        var tagged = false // 坐标线程确认落入真实槽后才允许写回
        @Volatile var ledger: ContentsLedger<ItemStack>? = null // 与 tagged 同时建立，仅随成功写回推进
        @Volatile var timer: ScheduledTask? = null
        @Volatile var closedByDistance = false
        @Volatile var closeIntent = CloseIntent.OTHER
    }

    private fun near(player: Player, target: ContainerTarget) = ParentViews.near(player, target.anchor.blocks)

    private fun editingAllowed(target: ContainerTarget) =
        ContainerEditCheck.editingAllowed(plugin.settings, plugin.hopperEvents.isReadOnly(target.worldId))

    // 事件、玩家任务，或已确认为实体 owner 的区域线程才可读取可变玩家状态。
    private fun eligible(player: Player, target: ContainerTarget): Boolean {
        val s = plugin.settings
        return editingAllowed(target) && target.editable && player.isOnline && !player.isDead &&
            player.hasPermission(Permissions.USE) && player.hasPermission(Permissions.MODIFY) &&
            (s.opening.allowInCreative || player.gameMode != GameMode.CREATIVE) && near(player, target)
    }

    fun open(player: Player, target: ContainerTarget, expected: ItemStack) {
        val now = System.currentTimeMillis()
        val facts = items.facts(expected) ?: return
        if (!eligible(player, target) || !service.checkAndNotifyOpen(player, facts, now)) return
        val sourceView = player.openInventory
        val id = UUID.randomUUID()
        val playerId = player.uniqueId
        val anchor = Anchor(AnchorType.CONTAINER, target.anchor.slot, target.anchor)
        val session = ShulkerSession(
            playerId, id, SessionToken(service.bootId, id).encode(), anchor, false, OpenSource.INVENTORY,
            ReturnTarget.Container(target),
        )
        val edit = Edit(session, target, player.name)
        plugin.server.regionScheduler.run(plugin, target.anchor.primary.location(player.world)) { _ ->
            if (!Bukkit.isOwnedByCurrentRegion(player) || !eligible(player, target) || player.openInventory !== sourceView ||
                !service.checkAndNotifyOpen(player, facts, System.currentTimeMillis())
            ) return@run
            val inv = target.resolve() ?: return@run
            val original = inv.getItem(anchor.slot) ?: return@run
            if (service.hasActiveToken(original) || !locks.tryAcquire(target.anchor, id, playerId, session.token)) {
                player.scheduler.run(plugin, { _ -> plugin.messages.actionBar(player, "player.container-in-use") }, null)
                return@run
            }
            edits[id] = edit
            var handedOff = false
            try {
                if (original != expected || original.amount != 1 || !items.isShulker(original)) return@run
                pin(edit)
                val item = service.prepareContainerItem(original)
                val contents = items.readContents(item)
                val title = items.customTitle(item) ?: plugin.messages.text("shulker-title")
                items.setToken(item, session.token)
                inv.setItem(anchor.slot, item)
                edit.tagged = true
                edit.ledger = ContentsLedger(contents.map { it?.clone() }, ItemStackOps)
                handedOff = player.scheduler.run(plugin, { _ ->
                    attach(player, edit, sourceView, facts, contents, title)
                }, { rollback(edit) }) != null
            } finally {
                if (!handedOff) complete(edit)
            }
        }
    }

    private fun rollback(edit: Edit) {
        if (edit.session.tryClose()) {
            edit.writes.seal()
            queueFinal(edit)
        }
    }

    private fun attach(
        player: Player, edit: Edit, sourceView: InventoryView, facts: ItemFacts,
        contents: Array<ItemStack?>, title: Component,
    ) {
        var opened = false
        var holder: ShulkerInventoryHolder? = null
        val session = edit.session
        try {
            if (edit.writes.isInvalid || session.isClosed || !eligible(player, edit.target) ||
                player.openInventory !== sourceView || !service.checkAndNotifyOpen(player, facts, System.currentTimeMillis())
            ) return
            holder = ShulkerInventoryHolder(session, title)
            holder.inventory.contents = contents
            if (!service.registry.tryRegister(holder)) return
            // 登记后复查：降级或关闭开关可能恰好发生在上次检查与登记之间，那时的关闭扫描看不到本会话
            if (session.isClosed || !eligible(player, edit.target)) return
            val view = player.openInventory(holder.inventory)
            if (view?.topInventory?.getHolder(false) !== holder || session.isClosed) return
            edit.timer = player.scheduler.runAtFixedRate(plugin, { task ->
                if (session.isClosed) task.cancel()
                else if (player.openInventory.topInventory.getHolder(false) !== holder) service.closeSession(player)
                else if (!near(player, edit.target)) {
                    edit.closedByDistance = true
                    service.closeSession(player)
                }
            }, { retire(holder) }, 10L, 10L) ?: return
            service.cooldowns.mark(session.playerId, System.currentTimeMillis())
            service.stats.opens.incrementAndGet()
            opened = true
            service.playSound(player, plugin.settings.sounds.open)
        } finally {
            if (!opened) {
                try {
                    holder?.let { h ->
                        h.inventory.clear()
                        service.registry.remove(h)
                        if (player.openInventory.topInventory.getHolder(false) === h) player.closeInventory()
                    }
                } finally {
                    rollback(edit)
                }
            }
        }
    }

    /** 保持需要读写的区块加载到最终写回。引用计数仅在各区块所属线程上改变。 */
    private fun pin(edit: Edit) {
        val world = requireNotNull(Bukkit.getWorld(edit.target.worldId))
        for (chunk in edit.target.requiredChunks) {
            if (ticketRefs[chunk] == null) world.addPluginChunkTicket(chunk.chunkX, chunk.chunkZ, plugin)
            ticketRefs.merge(chunk, 1, Int::plus)
            edit.pinned += chunk
        }
    }

    private fun locate(edit: Edit, inventory: Inventory): Int? = AnchorResolver.resolve(
        edit.target.anchor.slot, edit.session.token, inventory.size,
    ) { slot -> items.facts(inventory.getItem(slot)) }

    /** contents == null 用于未开窗回滚：仅剥离令牌，不覆盖任何物品。 */
    private fun persist(edit: Edit, contents: Array<ItemStack?>?, strip: Boolean): Boolean {
        val inv = edit.target.resolve() ?: return false
        val slot = locate(edit, inv) ?: return false
        val copy = inv.getItem(slot)?.clone() ?: return false
        return AuditedStore.run(
            contents,
            write = { items.writeContents(copy, it) },
            prepare = { !strip || items.removeToken(copy) },
            store = { inv.setItem(slot, copy) },
            audit = { recordAudit(edit, it) },
        )
    }

    /** 仅在真实写回之后调用。审计失败不得影响写回结果。 */
    private fun recordAudit(edit: Edit, written: Array<ItemStack?>) {
        audit.guarded {
            val deltas = edit.ledger?.commit(written.asList()) ?: return
            val world = Bukkit.getWorld(edit.target.worldId) ?: return
            audit.record(edit.playerName, edit.target.anchor.primary.location(world), deltas)
        }
    }

    private fun snapshot(holder: ShulkerInventoryHolder) = holder.inventory.contents.map { it?.clone() }.toTypedArray()

    fun validate(player: Player, holder: ShulkerInventoryHolder): Boolean {
        val edit = edits[holder.sessionId] ?: return false
        if (edit.session.isClosed || edit.writes.isInvalid) return false
        val check = ContainerEditCheck.of(
            // 降级或关闭开关后，异步关闭任务执行之前也不能再改动
            editingAllowed = editingAllowed(edit.target),
            // 距离监视器执行前也不能再做跨区域交易。仅在当前线程拥有方块时核验真实锚点。
            reachable = {
                near(player, edit.target) && Bukkit.isOwnedByCurrentRegion(edit.target.anchor.primary.location(player.world))
            },
            anchored = { edit.target.resolve()?.let { locate(edit, it) } != null },
        )
        if (check == ContainerEditCheck.INVALIDATE) invalidate(player, holder, edit)
        return check == ContainerEditCheck.ALLOW
    }

    fun write(player: Player, holder: ShulkerInventoryHolder) {
        val edit = edits[holder.sessionId] ?: return
        if (edit.session.isClosed || edit.writes.isInvalid) return
        edit.writes.publish(snapshot(holder))
        val world = Bukkit.getWorld(edit.target.worldId) ?: return invalidate(player, holder, edit)
        writeNowOrSchedule(
            chunks = edit.target.requiredChunks,
            owned = { Bukkit.isOwnedByCurrentRegion(world, it.chunkX, it.chunkZ) },
            schedule = { write ->
                plugin.server.regionScheduler.run(plugin, edit.target.anchor.primary.location(world)) { _ -> write() }
            },
        ) { storeLatest(player, holder, edit) }
    }

    /** 仅在拥有方块的线程调用。即使多个区域任务延迟到同一 tick，也只会写当前最新快照。 */
    private fun storeLatest(player: Player, holder: ShulkerInventoryHolder, edit: Edit) {
        if (edit.session.isClosed || edit.writes.isInvalid) return
        val contents = edit.writes.forUpdate() ?: return
        if (!runCatching { persist(edit, contents, false) }.getOrDefault(false)) invalidate(player, holder, edit)
    }

    private fun invalidate(player: Player, holder: ShulkerInventoryHolder, edit: Edit) {
        if (!edit.writes.invalidate()) return
        player.scheduler.run(plugin, { _ ->
            if (service.registry.get(holder.playerId) === holder) service.closeSession(player, playSound = false)
        }, { retire(holder) }) ?: retire(holder)
    }

    fun finish(holder: ShulkerInventoryHolder, intent: CloseIntent = CloseIntent.OTHER): WritebackOutcome {
        val edit = edits[holder.sessionId] ?: return WritebackOutcome.SKIPPED
        if (!edit.session.tryClose()) return WritebackOutcome.SKIPPED
        var outcome = WritebackOutcome.QUEUED
        try {
            val contents = if (edit.writes.isInvalid) null else snapshot(holder)
            edit.closeIntent = intent
            edit.writes.seal(contents)
        } finally {
            try {
                edit.timer?.cancel()
                holder.inventory.clear()
            } finally {
                service.registry.remove(holder) // 令牌仍受 locks 保护，直到 complete 的 finally
                // 切盒前 validate 已确认玩家线程也拥有原箱，必须先保存解锁，才能复用窗口。
                if (intent == CloseIntent.SWITCH) outcome = complete(edit) else queueFinal(edit)
            }
        }
        return if (edit.writes.isInvalid) WritebackOutcome.FAILED_CLOSED else outcome
    }

    /** 已退休的实体没有合法玩家线程。只提交最后一次独立快照，不访问玩家或 GUI。 */
    fun retire(holder: ShulkerInventoryHolder) {
        val edit = edits[holder.sessionId] ?: return
        if (!edit.session.tryClose()) return
        edit.timer?.cancel()
        edit.writes.seal()
        service.registry.remove(holder)
        queueFinal(edit)
    }

    private fun queueFinal(edit: Edit) {
        if (!plugin.isEnabled) return // onDisable 统一处理仍在途的记录
        try {
            val world = Bukkit.getWorld(edit.target.worldId)
            if (world == null) complete(edit)
            else plugin.server.regionScheduler.run(plugin, edit.target.anchor.primary.location(world)) { _ -> complete(edit) }
        } catch (e: RuntimeException) {
            if (plugin.isEnabled) {
                plugin.logger.warning("提交容器最终写回失败 ${edit.id}: ${e.message}")
                complete(edit) // resolve 的所有权检查会拒绝跨区访问
            }
        }
    }

    private fun persistFinal(edit: Edit, contents: Array<ItemStack?>?): WritebackOutcome {
        if (!edit.tagged) return WritebackOutcome.SKIPPED
        val saved = try {
            persist(edit, contents, true)
        } catch (e: RuntimeException) {
            plugin.logger.warning("容器最终写回失败 ${edit.target.worldName} ${edit.target.anchor.primary}: ${e.message}")
            false
        }
        return when {
            !saved || edit.writes.isInvalid -> WritebackOutcome.FAILED_CLOSED
            contents == null -> WritebackOutcome.SKIPPED
            else -> WritebackOutcome.WRITTEN
        }
    }

    private fun complete(edit: Edit): WritebackOutcome {
        val outcome = edit.writes.complete({ persistFinal(edit, it) }) {
            try {
                val world = Bukkit.getWorld(edit.target.worldId)
                for (chunk in edit.pinned) {
                    if (ticketRefs.computeIfPresent(chunk) { _, n -> (n - 1).takeIf { it > 0 } } == null &&
                        world != null && Bukkit.isOwnedByCurrentRegion(world, chunk.chunkX, chunk.chunkZ)
                    ) world.removePluginChunkTicket(chunk.chunkX, chunk.chunkZ, plugin)
                }
            } finally {
                locks.release(edit.id)
                edits.remove(edit.id, edit)
            }
        } ?: return WritebackOutcome.SKIPPED
        // 只有实际执行最终写回的调用才能取得结果，此时坐标锁已经释放。
        if (outcome == WritebackOutcome.FAILED_CLOSED) reportInvalid(edit)
        if (plugin.isEnabled && outcome == WritebackOutcome.WRITTEN) {
            val player = Bukkit.getPlayer(edit.session.playerId) ?: return outcome
            if (edit.closedByDistance) {
                player.scheduler.run(plugin, { _ -> plugin.messages.actionBar(player, "player.too-far-from-container") }, null)
            } else if (ReturnRules.canReturn(edit.closeIntent, outcome)) {
                service.scheduleReturn(player, edit.session.returnTarget)
            }
        }
        return outcome
    }

    private fun reportInvalid(edit: Edit) {
        service.stats.blocked.incrementAndGet()
        if (!plugin.isEnabled) return
        val player = Bukkit.getPlayer(edit.session.playerId) ?: return
        player.scheduler.run(plugin, { _ -> plugin.messages.chat(player, "player.session-invalidated") }, null)
    }

    /** 区块票据通常使此路径只发生在强制卸载。 */
    fun closeInChunk(chunk: ChunkPos) = closeNow(locks.sessionIdsInChunk(chunk))

    /** 方块即将被服务端拆除：先把最新内容写回并剥离令牌，随后的掉落物才不会是旧副本。 */
    fun closeAtBlock(pos: BlockPos) = closeNow(locks.sessionIdsAtBlock(pos))

    /** 须在方块所属线程调用。包括还未开窗或已关窗、等待写回的会话。 */
    private fun closeNow(sessionIds: Set<UUID>) {
        for (sessionId in sessionIds) {
            val edit = edits[sessionId] ?: continue
            val id = edit.session.playerId
            val holder = service.registry.get(id)?.takeIf { it.session === edit.session }
            if (holder == null) {
                if (edit.session.tryClose()) edit.writes.seal()
                if (edit.writes.finalReady) complete(edit)
                continue
            }
            val player = Bukkit.getPlayer(id)
            if (player == null) {
                retire(holder)
                complete(edit) // 已在方块线程，不等排队的任务，否则掉落或卸载会先发生
            } else if (Bukkit.isOwnedByCurrentRegion(player)) {
                service.closeSession(player)
                complete(edit)
            } else player.scheduler.run(plugin, { _ ->
                if (service.registry.get(id) === holder && holder.session === edit.session) service.closeSession(player)
            }, { retire(holder) }) ?: retire(holder)
        }
    }

    fun shutdown() {
        edits.values.toList().forEach { edit ->
            runCatching { complete(edit) }.onFailure { plugin.logger.warning("卸载时清理容器失败 ${edit.id}: ${it.message}") }
        }
    }
}
