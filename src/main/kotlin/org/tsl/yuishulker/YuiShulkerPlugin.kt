package org.tsl.yuishulker

import org.bstats.bukkit.Metrics
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import org.tsl.yuishulker.command.YuiShulkerCommand
import org.tsl.yuishulker.config.LangBundle
import org.tsl.yuishulker.config.Messages
import org.tsl.yuishulker.config.PluginSettings
import org.tsl.yuishulker.listener.ContainerProtectionListener
import org.tsl.yuishulker.listener.MoveListener
import org.tsl.yuishulker.listener.OpenListener
import org.tsl.yuishulker.listener.ProtectionListener
import org.tsl.yuishulker.listener.QuickShulkerProtocol
import org.tsl.yuishulker.listener.SessionGuardListener
import org.tsl.yuishulker.session.PlayerPreferences
import org.tsl.yuishulker.session.ShulkerItems
import org.tsl.yuishulker.session.ShulkerService
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

class YuiShulkerPlugin : JavaPlugin() {

    @Volatile
    var settings: PluginSettings = PluginSettings()
        private set

    @Volatile
    var messages: Messages = Messages(PluginSettings.DEFAULT_LANGUAGE, LangBundle(emptyMap()))
        private set

    lateinit var preferences: PlayerPreferences
        private set

    lateinit var service: ShulkerService
        private set

    private var metrics: Metrics? = null
    private val moveListener by lazy { MoveListener(this) }
    private val moveListenerRegistered = AtomicBoolean(false)
    private val quickShulkerProtocol by lazy { QuickShulkerProtocol(this) }

    override fun onEnable() {
        saveDefaultConfig()
        reloadAll().onFailure { error ->
            logger.severe("配置加载失败，已使用默认配置: ${error.message}")
            runCatching { messages = Messages.load(this, settings.language) }
                .onFailure { logger.severe("语言文件加载失败: ${it.message}") }
        }
        preferences = PlayerPreferences(this)
        service = ShulkerService(this, ShulkerItems(NamespacedKey(this, "active_session")))

        server.pluginManager.registerEvents(OpenListener(this), this)
        server.pluginManager.registerEvents(SessionGuardListener(this), this)
        server.pluginManager.registerEvents(ProtectionListener(this), this)
        server.pluginManager.registerEvents(ContainerProtectionListener(this), this)
        quickShulkerProtocol.register()
        syncMoveListener()

        getCommand("yuishulker")?.let { command ->
            val executor = YuiShulkerCommand(this)
            command.setExecutor(executor)
            command.tabCompleter = executor
        }
        metrics = Metrics(this, 36132)
        logger.info("${pluginMeta.name} v${pluginMeta.version} 已启用 · 语言 ${messages.language} · bootId ${service.bootId}")
    }

    override fun onDisable() {
        metrics?.shutdown()
        metrics = null
        quickShulkerProtocol.unregister()
        if (::service.isInitialized) {
            service.closeAllNow()
            service.cooldowns.clearAll()
        }
        logger.info("${pluginMeta.name} 已卸载")
    }

    /**
     * 热重载 `config.yml` 与语言文件。YAML 语法错误时保留旧配置并返回失败。
     * 总开关关闭时先安全保存并关闭所有会话；按需注册/注销移动监听器。
     */
    fun reloadAll(): Result<Unit> = runCatching {
        val file = File(dataFolder, "config.yml")
        if (!file.exists()) saveDefaultConfig()
        val config = YamlConfiguration()
        config.load(file)
        getResource("config.yml")?.use { stream ->
            config.setDefaults(YamlConfiguration.loadConfiguration(InputStreamReader(stream, StandardCharsets.UTF_8)))
        }
        val newSettings = PluginSettings.from(config)
        val newMessages = Messages.load(this, newSettings.language)

        val previousSettings = settings
        settings = newSettings
        messages = newMessages
        reloadConfig()

        if (::service.isInitialized) {
            service.onSettingsChanged()
            if (!newSettings.enabled) {
                service.closeAllAsync()
            } else if (previousSettings.opening.editInContainers && !newSettings.opening.editInContainers) {
                service.closeAllAsync(containersOnly = true)
            }
            syncMoveListener()
        }
    }

    private fun syncMoveListener() {
        if (settings.protection.disableMovingWhileOpen) {
            if (moveListenerRegistered.compareAndSet(false, true)) server.pluginManager.registerEvents(moveListener, this)
        } else if (moveListenerRegistered.compareAndSet(true, false)) {
            HandlerList.unregisterAll(moveListener)
        }
    }
}
