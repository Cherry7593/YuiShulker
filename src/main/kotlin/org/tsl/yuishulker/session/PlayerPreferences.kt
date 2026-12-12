package org.tsl.yuishulker.session

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.tsl.yuishulker.core.ReturnScope

/**
 * 玩家个人返回偏好（零数据库，直接存放在玩家原版容器数据里）。
 * 三态语义：`null` 跟随服务器默认，`true` 强制返回，`false` 强制直接退出。
 */
class PlayerPreferences(plugin: Plugin) {

    private val keys: Map<ReturnScope, NamespacedKey> = ReturnScope.entries.associateWith {
        NamespacedKey(plugin, it.pdcKey)
    }

    fun get(player: Player, scope: ReturnScope): Boolean? = get(player.persistentDataContainer, scope)

    fun set(player: Player, scope: ReturnScope, value: Boolean?) {
        set(player.persistentDataContainer, scope, value)
    }

    fun setAll(player: Player, value: Boolean?) {
        val pdc = player.persistentDataContainer
        ReturnScope.entries.forEach { set(pdc, it, value) }
    }

    internal fun get(pdc: PersistentDataContainer, scope: ReturnScope): Boolean? {
        val key = keys.getValue(scope)
        return when (pdc.get(key, PersistentDataType.BYTE)) {
            VALUE_ON -> true
            VALUE_OFF -> false
            else -> null
        }
    }

    internal fun set(pdc: PersistentDataContainer, scope: ReturnScope, value: Boolean?) {
        val key = keys.getValue(scope)
        when (value) {
            null -> pdc.remove(key)
            true -> pdc.set(key, PersistentDataType.BYTE, VALUE_ON)
            false -> pdc.set(key, PersistentDataType.BYTE, VALUE_OFF)
        }
    }

    private companion object {
        const val VALUE_OFF: Byte = 0
        const val VALUE_ON: Byte = 1
    }
}
