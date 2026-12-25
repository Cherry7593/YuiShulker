package org.tsl.yuishulker.config

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsAndLangTest {

    private fun resource(path: String): YamlConfiguration {
        val stream = requireNotNull(javaClass.getResourceAsStream("/$path")) { "缺少资源 $path" }
        return stream.use { YamlConfiguration.loadConfiguration(InputStreamReader(it, StandardCharsets.UTF_8)) }
    }

    private fun yaml(text: String) = YamlConfiguration().apply { loadFromString(text) }

    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

    // ---- config.yml ----

    @Test
    fun `bundled config matches documented defaults`() {
        val settings = PluginSettings.from(resource("config.yml"))
        assertEquals(PluginSettings().copy(protection = settings.protection, restrictions = settings.restrictions), settings)
        assertTrue(settings.enabled)
        assertEquals("zh_CN", settings.language)
        assertTrue(settings.opening.fromHand && settings.opening.fromInventory && settings.opening.fromEnderChest)
        assertTrue(settings.opening.peekInContainers)
        assertTrue(settings.opening.editInContainers)
        assertFalse(settings.opening.returnToEnderChest)
        assertTrue(settings.opening.returnToWorkstation)
        assertTrue(settings.opening.returnToContainer)
        assertTrue(settings.opening.cursorQuickExtract)
        assertTrue(settings.opening.cursorQuickInsert)
        assertTrue(settings.opening.quickShulkerProtocol)
        assertFalse(settings.opening.handRequireSneak)
        assertEquals(0, settings.opening.cooldownMs)
        assertEquals("minecraft:block.shulker_box.open", settings.sounds.open)
        assertTrue(settings.protection.disableCommandsWhileOpen)
        assertFalse(settings.protection.disableMovingWhileOpen)
        assertTrue(settings.protection.commandWhitelist.labels.isEmpty())
        assertTrue(settings.restrictions.blacklistedItems.entries.isEmpty(), "默认不能误拦任何原版物品")
        assertTrue(settings.restrictions.blacklistedWorlds.worlds.isEmpty())
        assertTrue(settings.migration.cleanLegacyTags)
        assertEquals(listOf("AxShulkers-UUID"), settings.migration.legacyKeys)
    }

    @Test
    fun `old configs inherit enabled returns and each switch can be overridden separately`() {
        val old = yaml("opening:\n  return-to-enderchest: true")
        val defaults = PluginSettings.from(old).opening
        assertTrue(defaults.returnToEnderChest && defaults.returnToWorkstation && defaults.returnToContainer)
        old.set("opening.return-to-workstation", false)
        assertEquals(defaults.copy(returnToWorkstation = false), PluginSettings.from(old).opening)
        old.set("opening.return-to-workstation", null)
        old.set("opening.return-to-container", false)
        assertEquals(defaults.copy(returnToContainer = false), PluginSettings.from(old).opening)
    }

    @Test
    fun `empty config falls back to defaults`() {
        val settings = PluginSettings.from(yaml(""))
        assertEquals(PluginSettings().copy(protection = settings.protection, restrictions = settings.restrictions), settings)
        assertTrue(settings.protection.disableCommandsWhileOpen)
    }

    @Test
    fun `invalid values are clamped or reset`() {
        val settings = PluginSettings.from(
            yaml(
                """
                language: "../../evil"
                opening:
                  cooldown-ms: -50
                sounds:
                  open: ""
                  close: "Not A Key!"
                  volume: 99
                  pitch: 0.1
                migration:
                  legacy-keys: []
                """.trimIndent(),
            ),
        )
        assertEquals("zh_CN", settings.language)
        assertEquals(0, settings.opening.cooldownMs)
        assertNull(settings.sounds.open, "留空即关闭音效")
        assertNull(settings.sounds.close)
        assertEquals(10f, settings.sounds.volume)
        assertEquals(0.5f, settings.sounds.pitch)
        assertTrue(settings.migration.legacyKeys.isEmpty())
    }

    @Test
    fun `blacklist supports list and AxShulkers section formats`() {
        val list = PluginSettings.from(
            yaml(
                """
                restrictions:
                  blacklisted-worlds: [Event_World]
                  blacklisted-items:
                    - material: BARRIER
                    - name-contains: "绑定"
                    - material: DIAMOND_SWORD
                      name-contains: "活动奖励"
                    - {}
                protection:
                  command-whitelist: ["/msg", "tell"]
                """.trimIndent(),
            ),
        )
        assertEquals(3, list.restrictions.blacklistedItems.entries.size)
        assertTrue(list.restrictions.blacklistedWorlds.isBlocked("event_world"))
        assertTrue(list.protection.commandWhitelist.allows("/msg a b"))

        val section = PluginSettings.from(
            yaml(
                """
                restrictions:
                  blacklisted-items:
                    "1":
                      material: "barrier"
                      name-contains: "Banned item's name"
                """.trimIndent(),
            ),
        )
        assertEquals(1, section.restrictions.blacklistedItems.entries.size)
    }

    // ---- 语言文件 ----

    private val languages = listOf("zh_CN", "en_US")

    private fun bundle(lang: String) = LangBundle.from(resource("lang/$lang.yml"))

    @Test
    fun `language files have identical key sets and placeholders`() {
        val zh = bundle("zh_CN")
        val en = bundle("en_US")
        assertEquals(zh.keys, en.keys, "zh_CN 与 en_US 键集必须完全对称")
        zh.keys.forEach { key ->
            assertEquals(
                LangBundle.placeholdersIn(zh.raw(key)!!),
                LangBundle.placeholdersIn(en.raw(key)!!),
                "占位符不一致: $key",
            )
        }
    }

    @Test
    fun `every message key used by code exists`() {
        val used = setOf(
            "prefix", "shulker-title",
            "player.no-permission", "player.disabled", "player.cooldown", "player.blacklisted-world",
            "player.banned-item", "player.nested-shulker", "player.read-only", "player.stacked-shulker",
            "player.cant-run-commands", "player.moving-disabled", "player.placing-disabled", "player.slot-locked",
            "player.session-invalidated", "player.container-in-use", "player.container-locked",
            "player.too-far-from-container",
            "player.return-usage", "player.return-header", "player.return-line", "player.return-hint",
            "player.return-updated", "player.return-reset", "player.return-all-updated", "player.return-all-reset",
            "player.return-scope-workstation", "player.return-scope-container", "player.return-scope-enderchest",
            "player.return-source-custom", "player.return-source-default",
            "admin.player-only", "admin.reloaded", "admin.reload-failed", "admin.no-shulker-in-hand", "admin.cleaned",
            "admin.already-clean", "admin.usage", "admin.version", "admin.status-header", "admin.status-line-state",
            "admin.status-line-sessions", "admin.status-line-openers", "admin.status-line-container-edit",
            "admin.status-line-container-read-only", "admin.status-line-container-unknown", "admin.state-enabled", "admin.state-disabled",
        )
        languages.forEach { lang -> assertEquals(used, bundle(lang).keys, "$lang 键集与代码使用不一致") }
    }

    @Test
    fun `placeholders are replaced as plain text without tag injection`() {
        val zh = bundle("zh_CN")
        val cooldown = plain(zh.render("player.cooldown", mapOf("seconds" to "1.5")))
        assertEquals("⚠ 请等待 1.5 秒后再打开潜影盒", cooldown)

        val failed = plain(zh.render("admin.reload-failed", mapOf("error" to "<red>boom</red>")))
        assertEquals("✖ 配置重载失败：<red>boom</red>", failed)

        val state = plain(
            zh.render(
                "admin.status-line-state",
                mapOf("state" to zh.render("admin.state-enabled"), "language" to "zh_CN", "version" to "0.1.0"),
            ),
        )
        assertEquals("• 状态：已开启 · 语言：zh_CN · 版本：0.1.0", state)

        assertEquals("用法：/yuishulker <return|status|reload|version|clean>", plain(zh.render("admin.usage")))
        assertEquals("missing.key", plain(zh.render("missing.key")))
    }

    @Test
    fun `rendered messages are explicitly non italic`() {
        val component = bundle("en_US").render("player.slot-locked")
        assertEquals(TextDecoration.State.FALSE, component.decoration(TextDecoration.ITALIC))
    }

    @Test
    fun `default language fallback merges missing keys`() {
        val partial = yaml("player:\n  cooldown: \"<red>wait {seconds}\"")
        partial.setDefaults(resource("lang/zh_CN.yml"))
        val merged = LangBundle.from(partial)
        assertEquals("wait 3", plain(merged.render("player.cooldown", mapOf("seconds" to 3))))
        assertEquals("✖ 该物品不能放入潜影盒", plain(merged.render("player.banned-item")))
    }
}
