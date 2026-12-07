package org.tsl.yuishulker

import org.bukkit.plugin.java.JavaPlugin

class YuiShulkerPlugin : JavaPlugin() {

    override fun onEnable() {
        saveDefaultConfig()
        logger.info("${pluginMeta.name} v${pluginMeta.version} 已启用")
    }

    override fun onDisable() {
        logger.info("${pluginMeta.name} 已卸载")
    }
}
