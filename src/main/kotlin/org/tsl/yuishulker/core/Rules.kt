package org.tsl.yuishulker.core

import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 单条违禁规则：同时配置 material 与 name-contains 时两者都需命中。 */
data class BlacklistEntry(val material: String?, val nameContains: String?) {
    private val normalizedMaterial = material?.let(::normalizeMaterial)?.takeIf { it.isNotEmpty() }
    private val normalizedName = nameContains?.let { ItemBlacklist.stripColors(it).trim().lowercase(Locale.ROOT) }?.takeIf { it.isNotEmpty() }

    val isEmpty: Boolean get() = normalizedMaterial == null && normalizedName == null

    fun matches(item: ItemFacts): Boolean {
        if (isEmpty) return false
        if (normalizedMaterial != null && normalizeMaterial(item.material) != normalizedMaterial) return false
        if (normalizedName != null) {
            val name = item.plainName?.let { ItemBlacklist.stripColors(it).lowercase(Locale.ROOT) } ?: return false
            if (normalizedName !in name) return false
        }
        return true
    }

    private companion object {
        fun normalizeMaterial(raw: String): String = raw.trim().removePrefix("minecraft:").uppercase(Locale.ROOT)
    }
}

class ItemBlacklist(entries: Collection<BlacklistEntry>) {
    val entries: List<BlacklistEntry> = entries.filterNot { it.isEmpty }

    fun isBanned(item: ItemFacts?): Boolean = item != null && entries.any { it.matches(item) }

    companion object {
        val EMPTY = ItemBlacklist(emptyList())

        private val colorCodes = Regex(
            """(?i)[§&]x(?:[§&][0-9a-f]){6}|[§&]#[0-9a-f]{6}|<#[0-9a-f]{6}>|[§&][0-9a-fk-or]""",
        )

        /** 去除 `§a`/`&a`/`&#RRGGBB`/`§x§R§R§G§G§B§B`/`<#RRGGBB>` 等颜色与格式代码。 */
        fun stripColors(text: String): String = text.replace(colorCodes, "")
    }
}

/** 打开冷却：仅存放上次打开时间戳，退服时必须调用 [clear] 防止内存泄漏。 */
class CooldownTracker {
    private val lastOpen = ConcurrentHashMap<UUID, Long>()

    val size: Int get() = lastOpen.size

    fun remainingMs(playerId: UUID, nowMs: Long, cooldownMs: Long): Long {
        if (cooldownMs <= 0) return 0
        val last = lastOpen[playerId] ?: return 0
        return (last + cooldownMs - nowMs).coerceAtLeast(0)
    }

    fun mark(playerId: UUID, nowMs: Long) {
        lastOpen[playerId] = nowMs
    }

    fun clear(playerId: UUID) {
        lastOpen.remove(playerId)
    }

    fun clearAll() = lastOpen.clear()

    companion object {
        /** 剩余毫秒转为一位小数的秒数文本，最少显示 0.1 */
        fun formatSeconds(remainingMs: Long): String =
            String.format(Locale.ROOT, "%.1f", (remainingMs.coerceAtLeast(100)) / 1000.0)
    }
}

/** 打开潜影盒期间允许执行的指令白名单，同时兼容 `/minecraft:tell` 这类命名空间写法。 */
class CommandWhitelist(entries: Collection<String>) {
    val labels: Set<String> = entries.mapNotNull(::labelOf).toSet()

    fun allows(message: String): Boolean {
        val label = labelOf(message) ?: return false
        return label in labels || label.substringAfter(':') in labels
    }

    companion object {
        val EMPTY = CommandWhitelist(emptyList())

        fun labelOf(raw: String): String? =
            raw.trim().removePrefix("/").trim().substringBefore(' ').lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
    }
}

/** 世界黑名单，大小写不敏感。 */
class WorldBlacklist(worlds: Collection<String>) {
    val worlds: Set<String> = worlds.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()

    fun isBlocked(world: String): Boolean = world.lowercase(Locale.ROOT) in worlds
}
