package org.tsl.yuishulker.config

import org.bukkit.configuration.ConfigurationSection
import org.tsl.yuishulker.core.BlacklistEntry
import org.tsl.yuishulker.core.CommandWhitelist
import org.tsl.yuishulker.core.ItemBlacklist
import org.tsl.yuishulker.core.WorldBlacklist

/** `config.yml` 的不可变快照；热重载时整体替换引用，跨线程读取无需加锁。 */
data class PluginSettings(
    val enabled: Boolean = true,
    val language: String = DEFAULT_LANGUAGE,
    val opening: Opening = Opening(),
    val sounds: Sounds = Sounds(),
    val protection: Protection = Protection(),
    val restrictions: Restrictions = Restrictions(),
    val migration: Migration = Migration(),
) {
    data class Opening(
        val fromHand: Boolean = true,
        val handRequireSneak: Boolean = false,
        val fromInventory: Boolean = true,
        val fromVanillaContainers: Boolean = true,
        val peekInContainers: Boolean = true,
        val editInContainers: Boolean = true,
        val fromEnderChest: Boolean = true,
        val returnToEnderChest: Boolean = false,
        val returnToWorkstation: Boolean = true,
        val returnToContainer: Boolean = true,
        val cursorQuickExtract: Boolean = true,
        val cursorQuickInsert: Boolean = true,
        val quickShulkerProtocol: Boolean = true,
        val allowInCreative: Boolean = true,
        val cooldownMs: Long = 0,
    )

    data class Sounds(
        val open: String? = "minecraft:block.shulker_box.open",
        val close: String? = "minecraft:block.shulker_box.close",
        val volume: Float = 0.6f,
        val pitch: Float = 1.0f,
    )

    data class Protection(
        val disableCommandsWhileOpen: Boolean = true,
        val commandWhitelist: CommandWhitelist = CommandWhitelist.EMPTY,
        val disableMovingWhileOpen: Boolean = false,
        val disableShulkerPlacing: Boolean = false,
        val disableShulkerDispensing: Boolean = false,
        val undestroyableShulkers: Boolean = false,
    )

    data class Restrictions(
        val blacklistedWorlds: WorldBlacklist = WorldBlacklist(emptyList()),
        val blacklistedItems: ItemBlacklist = ItemBlacklist.EMPTY,
    )

    data class Migration(
        val cleanLegacyTags: Boolean = true,
        val legacyKeys: List<String> = listOf("AxShulkers-UUID"),
    )

    companion object {
        const val DEFAULT_LANGUAGE = "zh_CN"
        private val SOUND_KEY = Regex("""^([a-z0-9_.-]+:)?[a-z0-9_./-]+$""")

        /** 缺失或非法的值一律回退到默认值，不抛异常。 */
        fun from(config: ConfigurationSection): PluginSettings {
            val defaults = PluginSettings()
            val openingDefaults = defaults.opening
            val soundDefaults = defaults.sounds
            val protectionDefaults = defaults.protection
            val migrationDefaults = defaults.migration

            return PluginSettings(
                enabled = config.getBoolean("enabled", defaults.enabled),
                language = config.getString("language")?.trim()?.takeIf { LANGUAGE.matches(it) } ?: DEFAULT_LANGUAGE,
                opening = Opening(
                    fromHand = config.getBoolean("opening.from-hand", openingDefaults.fromHand),
                    handRequireSneak = config.getBoolean("opening.hand-require-sneak", openingDefaults.handRequireSneak),
                    fromInventory = config.getBoolean("opening.from-inventory", openingDefaults.fromInventory),
                    fromVanillaContainers = config.getBoolean(
                        "opening.from-vanilla-containers",
                        openingDefaults.fromVanillaContainers,
                    ),
                    peekInContainers = config.getBoolean(
                        "opening.peek-in-containers",
                        openingDefaults.peekInContainers,
                    ),
                    editInContainers = config.getBoolean(
                        "opening.edit-in-containers",
                        openingDefaults.editInContainers,
                    ),
                    fromEnderChest = config.getBoolean("opening.from-enderchest", openingDefaults.fromEnderChest),
                    returnToEnderChest = config.getBoolean("opening.return-to-enderchest", openingDefaults.returnToEnderChest),
                    returnToWorkstation = config.getBoolean("opening.return-to-workstation", openingDefaults.returnToWorkstation),
                    returnToContainer = config.getBoolean("opening.return-to-container", openingDefaults.returnToContainer),
                    cursorQuickExtract = config.getBoolean("opening.cursor-quick-extract", openingDefaults.cursorQuickExtract),
                    cursorQuickInsert = config.getBoolean("opening.cursor-quick-insert", openingDefaults.cursorQuickInsert),
                    quickShulkerProtocol = config.getBoolean(
                        "opening.quickshulker-protocol",
                        openingDefaults.quickShulkerProtocol,
                    ),
                    allowInCreative = config.getBoolean("opening.allow-in-creative", openingDefaults.allowInCreative),
                    cooldownMs = config.getLong("opening.cooldown-ms", openingDefaults.cooldownMs).coerceAtLeast(0),
                ),
                sounds = Sounds(
                    open = soundKey(config, "sounds.open", soundDefaults.open),
                    close = soundKey(config, "sounds.close", soundDefaults.close),
                    volume = config.getDouble("sounds.volume", soundDefaults.volume.toDouble()).toFloat().coerceIn(0f, 10f),
                    pitch = config.getDouble("sounds.pitch", soundDefaults.pitch.toDouble()).toFloat().coerceIn(0.5f, 2f),
                ),
                protection = Protection(
                    disableCommandsWhileOpen = config.getBoolean(
                        "protection.disable-commands-while-open",
                        protectionDefaults.disableCommandsWhileOpen,
                    ),
                    commandWhitelist = CommandWhitelist(config.getStringList("protection.command-whitelist")),
                    disableMovingWhileOpen = config.getBoolean(
                        "protection.disable-moving-while-open",
                        protectionDefaults.disableMovingWhileOpen,
                    ),
                    disableShulkerPlacing = config.getBoolean(
                        "protection.disable-shulker-placing",
                        protectionDefaults.disableShulkerPlacing,
                    ),
                    disableShulkerDispensing = config.getBoolean(
                        "protection.disable-shulker-dispensing",
                        protectionDefaults.disableShulkerDispensing,
                    ),
                    undestroyableShulkers = config.getBoolean(
                        "protection.undestroyable-shulkers",
                        protectionDefaults.undestroyableShulkers,
                    ),
                ),
                restrictions = Restrictions(
                    blacklistedWorlds = WorldBlacklist(config.getStringList("restrictions.blacklisted-worlds")),
                    blacklistedItems = ItemBlacklist(parseBlacklist(config)),
                ),
                migration = Migration(
                    cleanLegacyTags = config.getBoolean("migration.clean-legacy-tags", migrationDefaults.cleanLegacyTags),
                    legacyKeys = if (config.isList("migration.legacy-keys")) {
                        config.getStringList("migration.legacy-keys").map(String::trim).filter(String::isNotEmpty)
                    } else {
                        migrationDefaults.legacyKeys
                    },
                ),
            )
        }

        private val LANGUAGE = Regex("""^[A-Za-z0-9_-]{1,32}$""")

        private fun soundKey(config: ConfigurationSection, path: String, fallback: String?): String? {
            if (!config.contains(path)) return fallback
            val raw = config.getString(path)?.trim()?.lowercase() ?: return null
            if (raw.isEmpty()) return null
            return raw.takeIf { SOUND_KEY.matches(it) }
        }

        /** 同时兼容列表写法与 AxShulkers 的分节写法。 */
        private fun parseBlacklist(config: ConfigurationSection): List<BlacklistEntry> {
            val path = "restrictions.blacklisted-items"
            config.getConfigurationSection(path)?.let { section ->
                return section.getKeys(false).mapNotNull { key ->
                    section.getConfigurationSection(key)?.let { entry ->
                        BlacklistEntry(entry.getString("material"), entry.getString("name-contains"))
                    }
                }.filterNot { it.isEmpty }
            }
            return config.getMapList(path).map { map ->
                BlacklistEntry(map["material"]?.toString(), map["name-contains"]?.toString())
            }.filterNot { it.isEmpty }
        }
    }
}
