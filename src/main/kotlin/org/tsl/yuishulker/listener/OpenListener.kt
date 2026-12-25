package org.tsl.yuishulker.listener

import org.bukkit.GameMode
import org.bukkit.block.DoubleChest
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.BlockInventoryHolder
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.Anchor
import org.tsl.yuishulker.core.OpenSource
import org.tsl.yuishulker.core.ReturnRules
import org.tsl.yuishulker.core.ReturnTarget
import org.tsl.yuishulker.session.ParentViews
import org.tsl.yuishulker.session.QuickInsertResult
import org.tsl.yuishulker.session.ShulkerInventoryHolder
import org.tsl.yuishulker.session.WorldContainers

/** 共享容器内右键潜影盒时的处理方式。 */
internal enum class ContainerClickMode { EDIT, PEEK, NONE }

internal data class OpeningContext(val source: OpenSource, val returnTarget: ReturnTarget? = null)

/**
 * 打开入口：手持右键空气、自身背包界面右键、自身末影箱界面右键，
 * 以及开启原版容器/工作方块界面时右键下方自身背包里的潜影盒。
 * 真实世界原版共享容器上方的潜影盒：必须先通过真实容器身份核验（拒绝第三方菜单、伪造持有者与实体容器）；
 * 箱子/陷阱箱/木桶在开启 `edit-in-containers` 且有修改权限时可编辑，否则（或只读容器）降级为只读查看。
 */
class OpenListener(private val plugin: YuiShulkerPlugin) : Listener {

    private val service get() = plugin.service

    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(event: PlayerInteractEvent) {
        val action = event.action
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return
        if (event.useItemInHand() == Event.Result.DENY) return
        val item = event.item ?: return
        if (!service.items.isShulker(item)) return

        val player = event.player
        val settings = plugin.settings
        if (!settings.enabled) {
            if (action == Action.RIGHT_CLICK_AIR && player.hasPermission(Permissions.USE)) plugin.messages.chat(player, "player.disabled")
            return
        }
        if (settings.opening.handRequireSneak && !player.isSneaking) return
        if (action == Action.RIGHT_CLICK_BLOCK) {
            // 右键方块默认保持原版放置；禁止放置时才改为打开，且不抢占可交互方块
            if (!settings.protection.disableShulkerPlacing) return
            val block = event.clickedBlock
            if (block != null && isInteractable(block.type) && !player.isSneaking) return
        }
        if (!service.canUseSource(player, OpenSource.HAND)) return

        val anchor = when (event.hand) {
            EquipmentSlot.HAND -> Anchor.playerInventory(player.inventory.heldItemSlot)
            EquipmentSlot.OFF_HAND -> Anchor.playerInventory(Anchor.OFFHAND_SLOT)
            else -> return
        }
        event.setUseItemInHand(Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
        if (service.registry.has(player.uniqueId)) return
        service.open(player, anchor, OpenSource.HAND)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onInventoryClick(event: InventoryClickEvent) {
        if (event.click != ClickType.RIGHT) return
        val player = event.whoClicked as? Player ?: return
        val clicked = event.clickedInventory ?: return
        val current = event.currentItem
        val cursor = event.cursor

        val currentEmpty = current == null || current.isEmpty
        val cursorIsShulker = service.items.isShulker(cursor)
        if (cursorIsShulker) {
            if (currentEmpty) {
                handleCursorQuickExtract(event, player, clicked, cursor)
            } else {
                handleCursorQuickInsert(event, player, clicked, shulker = cursor, incoming = current, shulkerOnCursor = true)
            }
            return
        }
        if (!service.items.isShulker(current)) return
        if (!cursor.isEmpty) {
            handleCursorQuickInsert(event, player, clicked, shulker = current!!, incoming = cursor, shulkerOnCursor = false)
            return
        }

        val currentSession = service.registry.get(player.uniqueId)
        if (currentSession != null) {
            val targetAnchor = Anchor.playerInventory(event.slot)
            if (
                canSwitchFromSessionClick(
                    isOwnSessionTop = event.view.topInventory.getHolder(false) === currentSession,
                    clickedIsPlayerInventory = clicked is PlayerInventory,
                    itemAmount = current?.amount ?: 0,
                    sameAnchor = targetAnchor == currentSession.session.anchor,
                    canUseInventorySource = service.canUseSource(player, OpenSource.INVENTORY),
                )
            ) {
                event.isCancelled = true
                service.scheduleSwitch(player, targetAnchor, OpenSource.INVENTORY)
            }
            return
        }

        val top = event.view.topInventory
        if (clicked == top && isAllowedWorldContainerTop(top)) {
            if (current == null) return
            val canEdit = canEditInContainers(player)
            if (!canEdit && !service.canPeekInContainers(player, editable = true)) return
            // 编辑与预览都必须先通过真实容器身份核验；第三方菜单、伪造持有者、实体容器一律保持原版行为
            val target = WorldContainers.capture(top, event.slot) ?: return
            val canPeek = service.canPeekInContainers(player, target.editable)
            when (containerClickMode(editable = target.editable, canEdit = canEdit, canPeek = canPeek)) {
                ContainerClickMode.EDIT -> {
                    event.isCancelled = true
                    service.scheduleContainerOpen(player, target, current.clone())
                }
                ContainerClickMode.PEEK -> {
                    event.isCancelled = true
                    service.schedulePeek(player, current.clone(), target)
                }
                ContainerClickMode.NONE -> Unit
            }
            return
        }

        val (anchor, context) = resolveInventoryTarget(player, top, clicked, event.slot, captureParent = true) ?: return
        if (!service.canUseSource(player, context.source)) return

        event.isCancelled = true
        // 点击事件内不能直接切换界面，延后到玩家线程的下一 tick 并在届时重新校验物品
        service.scheduleOpen(player, anchor, context.source, context.returnTarget)
    }

    private fun handleCursorQuickExtract(
        event: InventoryClickEvent,
        player: Player,
        clicked: Inventory,
        cursor: ItemStack,
    ) {
        if (service.registry.has(player.uniqueId)) return
        if (!isQuickSlot(clicked is PlayerInventory, event.slotType, event.slot, clicked.size)) return
        val (_, context) = resolveInventoryTarget(player, event.view.topInventory, clicked, event.slot) ?: return
        val result = service.quickExtractFromCursor(player, cursor, context.source) ?: return

        event.isCancelled = true
        clicked.setItem(event.slot, result.extractedItem)
        event.view.setCursor(result.updatedCursor)
    }

    private fun handleCursorQuickInsert(
        event: InventoryClickEvent,
        player: Player,
        clicked: Inventory,
        shulker: ItemStack,
        incoming: ItemStack,
        shulkerOnCursor: Boolean,
    ) {
        if (service.registry.has(player.uniqueId)) return
        if (!isQuickSlot(clicked is PlayerInventory, event.slotType, event.slot, clicked.size)) return
        val (_, context) = resolveInventoryTarget(player, event.view.topInventory, clicked, event.slot) ?: return
        when (val result = service.quickInsert(player, shulker, incoming, context.source)) {
            null -> return
            is QuickInsertResult.Denied -> {
                event.isCancelled = true
                service.notifyDenied(player, result.reason)
            }
            QuickInsertResult.Full -> {
                event.isCancelled = true
            }
            is QuickInsertResult.Inserted -> {
                event.isCancelled = true
                if (shulkerOnCursor) {
                    clicked.setItem(event.slot, result.remainingItem)
                    event.view.setCursor(result.updatedShulker)
                } else {
                    clicked.setItem(event.slot, result.updatedShulker)
                    event.view.setCursor(result.remainingItem)
                }
            }
        }
    }

    private fun resolveInventoryTarget(
        player: Player,
        top: Inventory,
        clicked: Inventory,
        slot: Int,
        captureParent: Boolean = false,
    ): Pair<Anchor, OpeningContext>? {
        val anchor = when {
            clicked.type == InventoryType.PLAYER -> Anchor.playerInventory(slot)
            top.type == InventoryType.ENDER_CHEST && clicked == top -> Anchor.enderChest(slot)
            else -> return null
        }
        val context = openingContext(player, top, plugin.settings.opening.fromVanillaContainers, captureParent) ?: return null
        return anchor to context
    }

    /** 共享容器内编辑：总开关、`edit-in-containers`、沿用 `yuishulker.use` + `yuishulker.modify` 与创造模式规则；漏斗搬运事件被禁用的世界一律不可编辑。 */
    private fun canEditInContainers(player: Player): Boolean {
        val s = plugin.settings
        return canEditInContainers(
            enabled = s.enabled,
            editInContainers = s.opening.editInContainers,
            hasUse = player.hasPermission(Permissions.USE),
            hasModify = player.hasPermission(Permissions.MODIFY),
            worldReadOnly = plugin.hopperEvents.isReadOnly(player.world.uid),
            creativeBlocked = !s.opening.allowInCreative && player.gameMode == GameMode.CREATIVE,
        )
    }

    /** 仅作启发式判断：右键箱子、门等可交互方块时保留原版交互。 */
    @Suppress("DEPRECATION")
    private fun isInteractable(type: org.bukkit.Material): Boolean = type.isInteractable

    companion object {
        /** 容易被插件拿来伪装自定义菜单的容器类型：必须绑定真实世界坐标与原版容器持有者。 */
        private val WORLD_BOUND_CONTAINERS = WorldContainers.TOP_TYPES

        /**
         * 上方共享容器廉价预筛（不触碰方块）：仅方块/大箱子持有者，实体、第三方、会话持有者一律排除。
         * 通过后仍须 [WorldContainers.capture] 核验真实容器身份，编辑与预览都以其成功为前提。
         */
        internal fun isAllowedWorldContainerTop(top: Inventory): Boolean = WorldContainers.isCandidateTop(top)

        /** 右键与 Quick Shulker 共用来源判定，点击当下捕获，避免下一 tick 误记别的界面。 */
        internal fun openingContext(
            player: Player, top: Inventory, fromVanilla: Boolean, captureParent: Boolean = true,
        ): OpeningContext? {
            when (top.type) {
                InventoryType.CRAFTING, InventoryType.PLAYER -> return OpeningContext(OpenSource.INVENTORY)
                InventoryType.ENDER_CHEST -> return if (top == player.enderChest) {
                    OpeningContext(OpenSource.ENDER_CHEST, ReturnTarget.EnderChest)
                } else null
                else -> if (!fromVanilla) return null
            }
            if (top.type.name in WORLD_BOUND_CONTAINERS) {
                val target = WorldContainers.capture(top, 0) ?: return null
                return OpeningContext(OpenSource.INVENTORY, ReturnTarget.Container(target))
            }
            val holder = top.getHolder(false)
            val allowed = isAllowedVanillaTop(
                typeName = top.type.name,
                hasLocation = top.location != null,
                isNullHolder = holder == null,
                isVanillaHolder = isVanillaHolder(holder),
                isShulkerSession = holder is ShulkerInventoryHolder,
            )
            if (!allowed) return null
            val target = if (captureParent) ParentViews.workstation(player, top) else null
            return OpeningContext(OpenSource.INVENTORY, target)
        }

        internal fun isAllowedVanillaTop(
            typeName: String,
            hasLocation: Boolean,
            isNullHolder: Boolean,
            isVanillaHolder: Boolean,
            isShulkerSession: Boolean = false,
        ): Boolean {
            if (isShulkerSession) return false
            if (typeName in WORLD_BOUND_CONTAINERS) {
                return hasLocation && isVanillaHolder
            }
            if (ReturnRules.isWorkstation(typeName) || typeName == "MERCHANT" || typeName == "LECTERN") {
                return isNullHolder || isVanillaHolder
            }
            return false
        }

        internal fun canEditInContainers(
            enabled: Boolean,
            editInContainers: Boolean,
            hasUse: Boolean,
            hasModify: Boolean,
            creativeBlocked: Boolean,
            worldReadOnly: Boolean = false,
        ): Boolean = enabled && editInContainers && hasUse && hasModify && !creativeBlocked && !worldReadOnly

        /**
         * 已通过真实容器核验后的处理方式：编辑优先于预览开关；
         * 容器只读或编辑被开关/权限/创造模式禁止时，才回退为只读查看；两者都不可用则保持原版行为。
         */
        internal fun containerClickMode(editable: Boolean, canEdit: Boolean, canPeek: Boolean): ContainerClickMode = when {
            editable && canEdit -> ContainerClickMode.EDIT
            canPeek -> ContainerClickMode.PEEK
            else -> ContainerClickMode.NONE
        }

        internal fun canSwitchFromSessionClick(
            isOwnSessionTop: Boolean,
            clickedIsPlayerInventory: Boolean,
            itemAmount: Int,
            sameAnchor: Boolean,
            canUseInventorySource: Boolean,
        ): Boolean = isOwnSessionTop &&
            clickedIsPlayerInventory &&
            itemAmount == 1 &&
            !sameAnchor &&
            canUseInventorySource

        internal fun isQuickSlot(
            isPlayerInventory: Boolean,
            slotType: InventoryType.SlotType,
            slot: Int,
            inventorySize: Int,
        ): Boolean {
            if (slotType != InventoryType.SlotType.CONTAINER && slotType != InventoryType.SlotType.QUICKBAR) return false
            if (isPlayerInventory) return slot in 0..35
            return slot in 0 until inventorySize
        }

        private fun isVanillaHolder(holder: InventoryHolder?): Boolean =
            holder is BlockInventoryHolder || holder is DoubleChest || holder is Entity
    }
}
