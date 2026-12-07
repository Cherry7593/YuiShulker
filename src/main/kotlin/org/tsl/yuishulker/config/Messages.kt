package org.tsl.yuishulker.config

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * 玩家可见文案出口：
 * - [chat]：带前缀，用于权限/世界/违禁品/指令拦截、异常关闭与管理命令，可回看；
 * - [actionBar]：不带前缀，用于冷却、只读、槽位锁定、移动收起等高频即时反馈。
 */
class Messages(val language: String, private val bundle: LangBundle) {

    private val prefix: Component = bundle.render("prefix")

    fun text(key: String, placeholders: Map<String, Any> = emptyMap()): Component = bundle.render(key, placeholders)

    fun chat(audience: Audience, key: String, placeholders: Map<String, Any> = emptyMap()) {
        audience.sendMessage(Component.empty().append(prefix).append(text(key, placeholders)))
    }

    fun actionBar(audience: Audience, key: String, placeholders: Map<String, Any> = emptyMap()) {
        audience.sendActionBar(text(key, placeholders))
    }

    companion object {
        val BUNDLED_LANGUAGES = listOf("zh_CN", "en_US")

        /**
         * 从数据目录 `lang/<language>.yml` 加载；缺失时回退 zh_CN。
         * 缺失的键由 jar 内同名（或 zh_CN）默认文件补齐。YAML 语法错误会抛出异常，由调用方提示。
         */
        fun load(plugin: JavaPlugin, requested: String): Messages {
            BUNDLED_LANGUAGES.forEach { lang ->
                if (!File(plugin.dataFolder, "lang/$lang.yml").exists()) plugin.saveResource("lang/$lang.yml", false)
            }
            var language = requested
            var file = File(plugin.dataFolder, "lang/$language.yml")
            if (!file.exists()) {
                plugin.logger.warning("语言文件 lang/$language.yml 不存在，已回退到 ${PluginSettings.DEFAULT_LANGUAGE}")
                language = PluginSettings.DEFAULT_LANGUAGE
                file = File(plugin.dataFolder, "lang/$language.yml")
            }
            val config = YamlConfiguration()
            config.load(file)
            val bundledName = if (language in BUNDLED_LANGUAGES) language else PluginSettings.DEFAULT_LANGUAGE
            plugin.getResource("lang/$bundledName.yml")?.use { stream ->
                config.setDefaults(YamlConfiguration.loadConfiguration(InputStreamReader(stream, StandardCharsets.UTF_8)))
            }
            return Messages(language, LangBundle.from(config))
        }
    }
}
