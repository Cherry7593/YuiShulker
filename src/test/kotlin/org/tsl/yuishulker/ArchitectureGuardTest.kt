package org.tsl.yuishulker

import java.nio.file.Files
import java.nio.file.Paths
import org.bukkit.configuration.file.YamlConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 基础架构与 2.0 文案/UI 红线守卫（对齐 TSLplugins）：
 * 1. Folia 线程安全零基线：严禁旧 BukkitScheduler；
 * 2. UI 规范：严禁已弃用的字符串 ItemMeta API；
 * 3. 文案 2.0：拦截玩家可见句末句号、「您」、半角中文括号、模糊「点击切换」与开发黑话。
 */
class ArchitectureGuardTest {

    private fun productionSources() = sequence {
        val srcRoot = Paths.get("src/main")
        if (!Files.exists(srcRoot)) return@sequence
        Files.walk(srcRoot).use { stream ->
            stream.filter { Files.isRegularFile(it) && (it.toString().endsWith(".kt") || it.toString().endsWith(".java")) }
                .toList()
        }.forEach { yield(it) }
    }

    @Test
    fun `production code never calls the legacy scheduler getter`() {
        val legacyGetter = Regex("""\.\s*getScheduler\s*\(\s*\)""")
        val violations = mutableListOf<String>()
        productionSources().forEach { file ->
            val text = Files.readString(file)
            legacyGetter.findAll(text).forEach { match ->
                val line = text.take(match.range.first).count { it == '\n' } + 1
                violations += "$file:$line"
            }
        }
        assertTrue(violations.isEmpty(), "禁止使用旧 BukkitScheduler（Folia 不兼容）:\n${violations.joinToString("\n")}")
    }

    @Test
    fun `production items use Adventure Component setters`() {
        val legacyItemSetter = Regex(
            """\b(?:setDisplayName|setLore)\s*\(|\b(?:\w*[Mm]eta|it)\s*\??\.\s*(?:lore|displayName)\s*=(?!=)""",
        )
        val violations = mutableListOf<String>()
        productionSources().forEach { file ->
            val text = Files.readString(file)
            legacyItemSetter.findAll(text).forEach { match ->
                val line = text.take(match.range.first).count { it == '\n' } + 1
                violations += "$file:$line: ${match.value}"
            }
        }
        assertTrue(violations.isEmpty(), "禁止回退到已弃用的字符串 ItemMeta API:\n${violations.joinToString("\n")}")
    }

    @Test
    fun `player-facing strings follow TSL copy 2_0 baseline`() {
        val stringLiteral = Regex(""""([^"\\]*(?:\\.[^"\\]*)*)"""")
        val logLine = Regex("""(logger\.|logDebug|logWarning|logInfo|logSevere|IllegalArgumentException|IllegalStateException|^\s*(?://|\*))""")
        val cnParen = Regex("""[\p{IsHan}]\s*\([^()\n]*(?:[\p{IsHan}0-9]|\{[\w.-]+})[^()\n]*\)""")
        val forbiddenCopy = Regex("回退命令|首期|点击切换")
        val violations = mutableListOf<String>()

        productionSources().forEach { file ->
            Files.readAllLines(file).forEachIndexed { idx, line ->
                if (logLine.containsMatchIn(line)) return@forEachIndexed
                stringLiteral.findAll(line).forEach { m ->
                    val v = m.groupValues[1].trim()
                    if (v.endsWith('。')) violations += "$file:${idx + 1}: 句末句号 -> $v"
                    if ('您' in v) violations += "$file:${idx + 1}: 禁用「您」 -> $v"
                    if (cnParen.containsMatchIn(v)) violations += "$file:${idx + 1}: 中文半角括号 -> $v"
                    if (forbiddenCopy.containsMatchIn(v)) violations += "$file:${idx + 1}: 禁用文案 -> $v"
                }
            }
        }
        assertTrue(violations.isEmpty(), "发现不符合 TSL 文案 2.0 标准的字符串:\n${violations.joinToString("\n")}")
    }

    private val langFiles = listOf("zh_CN", "en_US")

    private fun langValues(lang: String): Map<String, String> {
        val file = Paths.get("src/main/resources/lang/$lang.yml")
        assertTrue(Files.exists(file), "缺少语言文件 $file")
        val yaml = YamlConfiguration.loadConfiguration(file.toFile())
        return yaml.getKeys(true).filterNot(yaml::isConfigurationSection).associateWith { yaml.getString(it).orEmpty() }
    }

    @Test
    fun `language files are symmetric`() {
        val zh = langValues("zh_CN").keys
        val en = langValues("en_US").keys
        assertEquals(zh, en, "双语键集必须完全对称，缺失: zh=${en - zh} en=${zh - en}")
    }

    @Test
    fun `language files follow TSL copy 2_0 baseline`() {
        val tags = Regex("""<[^<>]*>""")
        val cnParen = Regex("""[\p{IsHan}]\s*\([^()\n]*\)|\([^()\n]*[\p{IsHan}][^()\n]*\)""")
        val jargon = Regex("(?i)回退命令|首期|点击切换|\\bnbt\\b|\\bpdc\\b|\\btoken\\b|\\buuid\\b|\\bnull\\b|\\bexception\\b")
        val violations = mutableListOf<String>()
        langFiles.forEach { lang ->
            langValues(lang).forEach { (key, raw) ->
                val text = raw.replace(tags, "").trim()
                if (text.endsWith('。') || (text.endsWith('.') && !text.endsWith(".."))) violations += "$lang/$key: 句末句号 -> $text"
                if ('您' in text) violations += "$lang/$key: 禁用「您」 -> $text"
                if (cnParen.containsMatchIn(text)) violations += "$lang/$key: 半角括号 -> $text"
                if (jargon.containsMatchIn(text)) violations += "$lang/$key: 开发黑话 -> $text"
            }
        }
        assertTrue(violations.isEmpty(), "语言文件不符合 TSL 文案 2.0:\n${violations.joinToString("\n")}")
    }

    @Test
    fun `plugin yml declares every permission with documented defaults`() {
        // 权限节点自带点号，改用 / 作为路径分隔符
        val yaml = YamlConfiguration().apply {
            options().pathSeparator('/')
            load(Paths.get("src/main/resources/plugin.yml").toFile())
        }
        val expected = mapOf(
            "yuishulker.use" to "true",
            "yuishulker.modify" to "true",
            "yuishulker.open.hand" to "true",
            "yuishulker.open.inventory" to "true",
            "yuishulker.open.enderchest" to "true",
            "yuishulker.bypass.cooldown" to "op",
            "yuishulker.bypass.blacklist" to "op",
            "yuishulker.bypass.worlds" to "op",
            "yuishulker.bypass.commands" to "op",
            "yuishulker.admin" to "op",
        )
        val permissions = requireNotNull(yaml.getConfigurationSection("permissions"))
        assertEquals(expected.keys, permissions.getKeys(false))
        expected.forEach { (node, default) ->
            assertEquals(default, permissions.getString("$node/default"), node)
        }
        assertEquals(listOf("yshulker", "ys"), yaml.getStringList("commands/yuishulker/aliases"))
        assertTrue(yaml.getBoolean("folia-supported"))
        assertEquals(listOf("CoreProtect", "HyperProtect"), yaml.getStringList("softdepend"))
        assertTrue(yaml.getStringList("depend").isEmpty(), "审计插件只能是可选依赖")
    }

    @Test
    fun `no database or third party NBT dependency sneaks in`() {
        val build = Files.readString(Paths.get("build.gradle.kts"))
        val forbidden = Regex("""(?i)h2database|sqlite|mysql|mariadb|hikari|nbt-?api|item-nbt-api|exposed""")
        assertTrue(!forbidden.containsMatchIn(build), "禁止引入数据库或第三方 NBT 依赖")
        val nms = Regex("""\bnet\.minecraft\.|org\.bukkit\.craftbukkit""")
        val violations = productionSources().filter { nms.containsMatchIn(Files.readString(it)) }.toList()
        assertTrue(violations.isEmpty(), "禁止直接引用 NMS/CraftBukkit:\n${violations.joinToString("\n")}")
    }
}
