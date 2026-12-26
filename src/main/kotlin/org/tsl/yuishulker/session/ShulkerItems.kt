package org.tsl.yuishulker.session

import net.kyori.adventure.text.Component
import org.bukkit.NamespacedKey
import org.bukkit.Tag
import org.bukkit.block.ShulkerBox
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import org.tsl.yuishulker.core.ItemFacts
import org.tsl.yuishulker.legacy.LegacyTagCleaner
import org.tsl.yuishulker.plainText

/** 潜影盒物品读写：原版 `BlockStateMeta -> ShulkerBox` 容器数据是唯一事实源。 */
class ShulkerItems(val tokenKey: NamespacedKey) {

    fun isShulker(item: ItemStack?): Boolean =
        item != null && !item.isEmpty && isPortableShulker(Tag.SHULKER_BOXES.isTagged(item.type), isEquippable(item))

    /** 过滤带原版可穿戴组件（`equippable`）的潜影盒材质物品（如外观融合头盔、装饰帽），避免误开与拆解吞物。 */
    private fun isEquippable(item: ItemStack): Boolean =
        item.hasItemMeta() && item.itemMeta?.hasEquippable() == true

    fun tokenOf(item: ItemStack?): String? {
        if (item == null || item.isEmpty) return null
        return item.persistentDataContainer.get(tokenKey, PersistentDataType.STRING)
    }

    fun facts(item: ItemStack?): ItemFacts? = facts(item, 0)

    private fun facts(item: ItemStack?, depth: Int): ItemFacts? {
        if (item == null || item.isEmpty) return null
        val bundle = if (depth < MAX_BUNDLE_DEPTH && item.hasItemMeta()) item.itemMeta as? BundleMeta else null
        return ItemFacts(
            material = item.type.name,
            amount = item.amount,
            isShulker = isShulker(item),
            plainName = plainName(item),
            token = tokenOf(item),
            contained = bundle?.items?.mapNotNull { facts(it, depth + 1) }.orEmpty(),
        )
    }

    private fun plainName(item: ItemStack): String? {
        if (!item.hasItemMeta()) return null
        val meta = item.itemMeta ?: return null
        return when {
            meta.hasCustomName() -> meta.customName()?.plainText()
            meta.hasItemName() -> meta.itemName().plainText()
            else -> null
        }
    }

    fun setToken(item: ItemStack, token: String) {
        item.editPersistentDataContainer { it.set(tokenKey, PersistentDataType.STRING, token) }
    }

    /** @return 是否真的移除了令牌 */
    fun removeToken(item: ItemStack): Boolean {
        if (tokenOf(item) == null) return false
        item.editPersistentDataContainer { it.remove(tokenKey) }
        return true
    }

    /** 深拷贝潜影盒内 27 格物品。 */
    fun readContents(item: ItemStack): Array<ItemStack?> {
        val box = (item.itemMeta as? BlockStateMeta)?.blockState as? ShulkerBox
            ?: return arrayOfNulls(SIZE)
        val contents = box.inventory.contents
        return Array(SIZE) { idx -> contents.getOrNull(idx)?.takeUnless { it.isEmpty }?.clone() }
    }

    /** @return 盒内数据是否真的写入了 [item] */
    fun writeContents(item: ItemStack, contents: Array<ItemStack?>): Boolean {
        var written = false
        val applied = item.editMeta(BlockStateMeta::class.java) { meta ->
            val box = meta.blockState as? ShulkerBox ?: return@editMeta
            box.inventory.contents = Array(box.inventory.size) { idx ->
                contents.getOrNull(idx)?.takeUnless { it.isEmpty }?.clone()
            }
            meta.blockState = box
            written = true
        }
        return applied && written
    }

    /** 潜影盒自定义名称（原样 Component），无则返回 `null`。 */
    fun customTitle(item: ItemStack): Component? {
        if (!item.hasItemMeta()) return null
        val meta = item.itemMeta ?: return null
        return if (meta.hasCustomName()) meta.customName() else null
    }

    companion object {
        const val SIZE = 27
        private const val MAX_BUNDLE_DEPTH = 8

        internal fun isPortableShulker(taggedShulker: Boolean, equippable: Boolean): Boolean =
            taggedShulker && !equippable
    }
}

/**
 * 旧标签无损剥离的 Bukkit 适配：仅用 `serializeAsBytes()` / `deserializeBytes()` 两个公开 API。
 * 任一步失败都返回 `null`，调用方继续使用原物品，绝不影响打开与读写。
 */
class LegacyTagSupport(private val cleaner: LegacyTagCleaner, private val onError: (Throwable) -> Unit) {

    fun clean(item: ItemStack): ItemStack? {
        if (!cleaner.isActive || item.isEmpty) return null
        return try {
            val stripped = cleaner.strip(item.serializeAsBytes()) ?: return null
            val cleaned = ItemStack.deserializeBytes(stripped)
            cleaned.takeIf { it.type == item.type && it.amount == item.amount }
        } catch (error: Throwable) {
            onError(error)
            null
        }
    }
}
