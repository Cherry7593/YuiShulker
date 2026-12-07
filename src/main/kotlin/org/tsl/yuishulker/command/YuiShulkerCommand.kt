package org.tsl.yuishulker.command

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.session.CleanResult
import java.util.Locale

/** `/yuishulker <status|reload|version|clean>`，别名 `yshulker`、`ys`。 */
class YuiShulkerCommand(private val plugin: YuiShulkerPlugin) : TabExecutor {

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        val messages = plugin.messages
        if (!sender.hasPermission(Permissions.ADMIN)) {
            messages.chat(sender, "player.no-permission")
            return true
        }
        when (args.firstOrNull()?.lowercase(Locale.ROOT)) {
            "status" -> status(sender)
            "reload" -> reload(sender)
            "version" -> messages.chat(sender, "admin.version", mapOf("version" to version(), "server" to serverSummary()))
            "clean" -> clean(sender)
            else -> messages.chat(sender, "admin.usage")
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> {
        if (!sender.hasPermission(Permissions.ADMIN) || args.size != 1) return emptyList()
        val prefix = args[0].lowercase(Locale.ROOT)
        return SUBCOMMANDS.filter { it.startsWith(prefix) }
    }

    private fun status(sender: CommandSender) {
        val messages = plugin.messages
        val settings = plugin.settings
        val service = plugin.service
        fun state(on: Boolean): Component = messages.text(if (on) "admin.state-enabled" else "admin.state-disabled")

        sender.sendMessage(messages.text("admin.status-header"))
        sender.sendMessage(
            messages.text(
                "admin.status-line-state",
                mapOf("state" to state(settings.enabled), "language" to messages.language, "version" to version()),
            ),
        )
        sender.sendMessage(
            messages.text(
                "admin.status-line-sessions",
                mapOf(
                    "active" to service.registry.size,
                    "opens" to service.stats.opens.get(),
                    "blocked" to service.stats.blocked.get(),
                ),
            ),
        )
        sender.sendMessage(
            messages.text(
                "admin.status-line-openers",
                mapOf(
                    "hand" to state(settings.opening.fromHand),
                    "inventory" to state(settings.opening.fromInventory),
                    "enderchest" to state(settings.opening.fromEnderChest),
                ),
            ),
        )
    }

    private fun reload(sender: CommandSender) {
        val result = plugin.reloadAll()
        val error = result.exceptionOrNull()
        if (error == null) {
            plugin.messages.chat(sender, "admin.reloaded")
        } else {
            plugin.messages.chat(sender, "admin.reload-failed", mapOf("error" to (error.message ?: error.javaClass.simpleName)))
        }
    }

    private fun clean(sender: CommandSender) {
        val messages = plugin.messages
        val player = sender as? Player ?: run {
            messages.chat(sender, "admin.player-only")
            return
        }
        when (plugin.service.cleanHeld(player)) {
            CleanResult.NO_SHULKER -> messages.chat(player, "admin.no-shulker-in-hand")
            CleanResult.CLEANED -> messages.chat(player, "admin.cleaned")
            CleanResult.ALREADY_CLEAN -> messages.chat(player, "admin.already-clean")
        }
    }

    private fun version(): String = plugin.pluginMeta.version

    private fun serverSummary(): String =
        "${Bukkit.getName()} ${Bukkit.getMinecraftVersion()} · Java ${Runtime.version().feature()}"

    private companion object {
        val SUBCOMMANDS = listOf("status", "reload", "version", "clean")
    }
}
