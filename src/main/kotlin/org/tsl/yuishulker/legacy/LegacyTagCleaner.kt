package org.tsl.yuishulker.legacy

import java.util.Locale

/**
 * 旧插件（如 AxShulkers）遗留标签剥离器。
 *
 * Paper 26.2 没有公开的 `minecraft:custom_data` 写入 API（`DataComponentTypes` 不含 CUSTOM_DATA），
 * 而 AxShulkers 借助 NBT-API 把 `AxShulkers-UUID` 写在 custom_data 根层，PDC 无法触及。
 * 这里只操作 `ItemStack.serializeAsBytes()` 产出的二进制 NBT：
 * - 删除 `components."minecraft:custom_data"` 根层中名称命中的键；
 * - 键名带冒号（`namespace:key`）时，同时删除 `PublicBukkitValues` 内的同名 PDC 键；
 * - 删空后移除空的 custom_data 组件，其余组件（容器物品、名称、附魔等）逐字节保持不变。
 * 未命中任何键时返回 `null`，调用方保持原物品不动。
 */
class LegacyTagCleaner(legacyKeys: Collection<String>) {

    private val keys: Set<String> = legacyKeys.map { it.trim() }.filter { it.isNotEmpty() }.map { it.lowercase(Locale.ROOT) }.toSet()

    val isActive: Boolean get() = keys.isNotEmpty()

    /** @return 剥离后的新字节；无需改动时返回 `null` */
    fun strip(serialized: ByteArray): ByteArray? {
        if (!isActive) return null
        val document = NbtCodec.read(serialized)
        val root = document.root as? NbtCompound ?: return null
        val components = root.entries["components"] as? NbtCompound ?: return null

        var changed = false
        for (componentKey in CUSTOM_DATA_KEYS) {
            val customData = components.entries[componentKey] as? NbtCompound ?: continue
            if (stripCompound(customData)) changed = true
            if (customData.entries.isEmpty()) components.entries.remove(componentKey)
        }
        if (!changed) return null
        if (components.entries.isEmpty()) root.entries.remove("components")
        return NbtCodec.write(document)
    }

    /** 仅检测是否存在遗留键，不做修改。 */
    fun hasLegacyTags(serialized: ByteArray): Boolean {
        if (!isActive) return false
        val root = NbtCodec.read(serialized).root as? NbtCompound ?: return false
        val components = root.entries["components"] as? NbtCompound ?: return false
        return CUSTOM_DATA_KEYS.any { key ->
            val customData = components.entries[key] as? NbtCompound ?: return@any false
            customData.entries.keys.any(::matches) ||
                ((customData.entries[PDC_ROOT] as? NbtCompound)?.entries?.keys?.any(::matches) == true)
        }
    }

    private fun stripCompound(customData: NbtCompound): Boolean {
        var changed = customData.entries.keys.removeIf(::matches)
        val pdc = customData.entries[PDC_ROOT] as? NbtCompound
        if (pdc != null) {
            if (pdc.entries.keys.removeIf(::matches)) changed = true
            if (pdc.entries.isEmpty()) customData.entries.remove(PDC_ROOT)
        }
        return changed
    }

    private fun matches(key: String): Boolean = key.lowercase(Locale.ROOT) in keys

    companion object {
        const val PDC_ROOT = "PublicBukkitValues"
        val CUSTOM_DATA_KEYS = listOf("minecraft:custom_data", "custom_data")
    }
}
