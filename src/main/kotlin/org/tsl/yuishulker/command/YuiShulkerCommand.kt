package org.tsl.yuishulker.command

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import org.tsl.yuishulker.Permissions
import org.tsl.yuishulker.YuiShulkerPlugin
import org.tsl.yuishulker.core.ReturnRules
import org.tsl.yuishulker.core.ReturnScope
import org.tsl.yuishulker.session.CleanResult
import java.util.Locale

/** `/yuishulker <return|status|reload|version|clean>`，别名 `yshulker`、`ys`。 */
class YuiShulkerCommand(private val plugin: YuiShulkerPlugin) : TabExecutor {

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        val messages = plugin.messages
        val sub = args.firstOrNull()?.lowercase(Locale.ROOT)
        if (sub == "return") {
            handleReturn(sender, args)
            return true
        }
        if (sub == null && !sender.hasPermission(Permissions.ADMIN)) {
            if (sender.hasPermission(Permissions.USE)) {
                handleReturn(sender, args)
            } else {
                messages.chat(sender, "player.no-permission")
            }
            return true
        }
        if (!sender.hasPermission(Permissions.ADMIN)) {
            messages.chat(sender, "player.no-permission")
            return true
        }
        when (sub) {
            "status" -> status(sender)
            "reload" -> reload(sender)
            "version" -> messages.chat(sender, "admin.version", mapOf("version" to version(), "server" to serverSummary()))
            "clean" -> clean(sender)
            else -> messages.chat(sender, "admin.usage")
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> {
        val isAdmin = sender.hasPermission(Permissions.ADMIN)
        val canReturn = sender.hasPermission(Permissions.USE) || isAdmin
        return when (args.size) {
            1 -> {
                val options = buildList {
                    if (canReturn) add("return")
                    if (isAdmin) addAll(ADMIN_SUBCOMMANDS)
                }
                filterPrefix(options, args[0])
            }
            2 -> if (canReturn && args[0].equals("return", ignoreCase = true)) {
                filterPrefix(RETURN_SCOPES, args[1])
            } else {
                emptyList()
            }
            3 -> if (canReturn && args[0].equals("return", ignoreCase = true) && isValidReturnScopeArg(args[1])) {
                filterPrefix(RETURN_MODES, args[2])
            } else {
                emptyList()
            }
            else -> emptyList()
        }
    }

    private fun handleReturn(sender: CommandSender, args: Array<out String>) {
        val messages = plugin.messages
        if (!sender.hasPermission(Permissions.USE) && !sender.hasPermission(Permissions.ADMIN)) {
            messages.chat(sender, "player.no-permission")
            return
        }
        val player = sender as? Player ?: run {
            messages.chat(sender, "admin.player-only")
            return
        }
        if (args.size <= 1) {
            showReturnPreferences(player)
            return
        }
        val scopeArg = args[1].lowercase(Locale.ROOT)
        val modeArg = args.getOrNull(2)?.lowercase(Locale.ROOT)
        if (args.size > 3 || (modeArg != null && modeArg !in VALID_MODE_INPUTS)) {
            messages.chat(player, "player.return-usage")
            return
        }

        val settings = plugin.settings
        val prefs = plugin.preferences
        if (scopeArg == "all") {
            val newValue: Boolean? = when (modeArg) {
                "on" -> true
                "off" -> false
                "default", "reset" -> null
                null -> !ReturnScope.entries.any { ReturnRules.effectiveEnabled(settings, it, prefs.get(player, it)) }
                else -> return
            }
            prefs.setAll(player, newValue)
            if (newValue == null) {
                messages.chat(player, "player.return-all-reset")
            } else {
                messages.chat(player, "player.return-all-updated", mapOf("state" to stateComponent(newValue)))
            }
            return
        }

        val scope = ReturnScope.parse(scopeArg) ?: run {
            messages.chat(player, "player.return-usage")
            return
        }
        val currentOverride = prefs.get(player, scope)
        val currentEffective = ReturnRules.effectiveEnabled(settings, scope, currentOverride)
        val newValue: Boolean? = when (modeArg) {
            "on" -> true
            "off" -> false
            "default", "reset" -> null
            null -> !currentEffective
            else -> return
        }
        prefs.set(player, scope, newValue)
        val scopeLabel = messages.text(scope.langKey)
        if (newValue == null) {
            val defaultEffective = ReturnRules.effectiveEnabled(settings, scope, null)
            messages.chat(
                player,
                "player.return-reset",
                mapOf("scope" to scopeLabel, "state" to stateComponent(defaultEffective)),
            )
        } else {
            messages.chat(
                player,
                "player.return-updated",
                mapOf("scope" to scopeLabel, "state" to stateComponent(newValue)),
            )
        }
    }

    private fun showReturnPreferences(player: Player) {
        val messages = plugin.messages
        val settings = plugin.settings
        val prefs = plugin.preferences
        player.sendMessage(messages.text("player.return-header"))
        ReturnScope.entries.forEach { scope ->
            val override = prefs.get(player, scope)
            val effective = ReturnRules.effectiveEnabled(settings, scope, override)
            val sourceKey = if (override == null) "player.return-source-default" else "player.return-source-custom"
            player.sendMessage(
                messages.text(
                    "player.return-line",
                    mapOf(
                        "scope" to messages.text(scope.langKey),
                        "state" to stateComponent(effective),
                        "source" to messages.text(sourceKey),
                    ),
                ),
            )
        }
        player.sendMessage(messages.text("player.return-hint"))
    }

    private fun status(sender: CommandSender) {
        val messages = plugin.messages
        val settings = plugin.settings
        val service = plugin.service

        sender.sendMessage(messages.text("admin.status-header"))
        sender.sendMessage(
            messages.text(
                "admin.status-line-state",
                mapOf("state" to stateComponent(settings.enabled), "language" to messages.language, "version" to version()),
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
                    "hand" to stateComponent(settings.opening.fromHand),
                    "inventory" to stateComponent(settings.opening.fromInventory),
                    "enderchest" to stateComponent(settings.opening.fromEnderChest),
                ),
            ),
        )
        containerEditStatus(messages, settings.opening.editInContainers, plugin.hopperEvents.snapshot())
            .forEach(sender::sendMessage)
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

    private fun stateComponent(on: Boolean): Component =
        plugin.messages.text(if (on) "admin.state-enabled" else "admin.state-disabled")

    private fun version(): String = plugin.pluginMeta.version

    private fun serverSummary(): String =
        "${Bukkit.getName()} ${Bukkit.getMinecraftVersion()} · Java ${Runtime.version().feature()}"

    private fun filterPrefix(options: List<String>, input: String): List<String> {
        val prefix = input.lowercase(Locale.ROOT)
        return options.filter { it.startsWith(prefix) }
    }

    private fun isValidReturnScopeArg(raw: String): Boolean =
        raw.equals("all", ignoreCase = true) || ReturnScope.parse(raw) != null

    private companion object {
        val ADMIN_SUBCOMMANDS = listOf("status", "reload", "version", "clean")
        val RETURN_SCOPES = listOf("workstation", "container", "enderchest", "all")
        val RETURN_MODES = listOf("on", "off", "default")
        val VALID_MODE_INPUTS = setOf("on", "off", "default", "reset")
    }
}
