package org.tsl.yuishulker.config

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.configuration.ConfigurationSection
import org.tsl.yuishulker.withoutItemItalics

/**
 * 语言文件：MiniMessage 文本 + `{name}` 占位符。
 * 占位符值为 String 时按纯文本插入（不解析标签，防注入），为 Component 时原样插入。
 */
class LangBundle(private val entries: Map<String, String>) {

    val keys: Set<String> get() = entries.keys

    fun raw(key: String): String? = entries[key]

    fun render(key: String, placeholders: Map<String, Any> = emptyMap()): Component =
        renderText(entries[key] ?: key, placeholders)

    companion object {
        private val miniMessage = MiniMessage.miniMessage()
        private val placeholderPattern = Regex("""\{([a-z0-9_-]+)}""")
        private const val TAG_PREFIX = "ys_ph_"

        /** 递归展开为 `player.cooldown` 这类点分键，自动合并 [ConfigurationSection.getDefaults]。 */
        fun from(section: ConfigurationSection): LangBundle {
            val keys = section.getKeys(true) + (section.defaultSection?.getKeys(true) ?: emptySet())
            return LangBundle(
                keys.filterNot(section::isConfigurationSection)
                    .mapNotNull { key -> section.getString(key)?.let { key to it } }
                    .toMap(),
            )
        }

        fun placeholdersIn(text: String): Set<String> =
            placeholderPattern.findAll(text).map { it.groupValues[1] }.toSet()

        fun renderText(text: String, placeholders: Map<String, Any> = emptyMap()): Component {
            val resolvers = mutableListOf<TagResolver>()
            val prepared = placeholderPattern.replace(text) { match ->
                val name = match.groupValues[1]
                when (val value = placeholders[name]) {
                    null -> match.value
                    is Component -> {
                        resolvers += Placeholder.component(TAG_PREFIX + name, value)
                        "<$TAG_PREFIX$name>"
                    }
                    else -> {
                        resolvers += Placeholder.unparsed(TAG_PREFIX + name, value.toString())
                        "<$TAG_PREFIX$name>"
                    }
                }
            }
            return miniMessage.deserialize(prepared, TagResolver.resolver(resolvers)).withoutItemItalics()
        }
    }
}
