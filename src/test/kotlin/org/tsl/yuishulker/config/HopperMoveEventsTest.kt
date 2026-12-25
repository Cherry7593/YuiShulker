package org.tsl.yuishulker.config

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import org.tsl.yuishulker.command.containerEditStatus
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HopperMoveEventsTest {

    private fun yaml(text: String) = YamlConfiguration().apply { loadFromString(text) }

    private fun setting(value: Any) = "_version: 31\nhopper:\n  disable-move-event: $value"

    /** 与 Paper 的 createLegacyObject 同构：各文件整体挂到固定节点下。 */
    private fun paper(defaults: String, vararg worlds: Pair<String, String>) = YamlConfiguration().apply {
        val section = createSection("__________WORLDS__________")
        section.set("__defaults__", yaml(defaults))
        worlds.forEach { (name, text) -> section.set(name, yaml(text)) }
    }

    private val noOverride = "_version: 31"

    // ---- 读取 ----

    @Test
    fun `world without override inherits defaults`() {
        assertEquals(HopperMoveEvents.DISABLED, HopperMoveEvents.read(paper(setting(true), "world" to noOverride), "world"))
        assertEquals(HopperMoveEvents.ENABLED, HopperMoveEvents.read(paper(setting(false), "world" to noOverride), "world"))
    }

    @Test
    fun `single world override wins in both directions and stays isolated`() {
        val config = paper(setting(false), "world" to noOverride, "farm.v2" to setting(true))
        assertEquals(HopperMoveEvents.ENABLED, HopperMoveEvents.read(config, "world"))
        assertEquals(HopperMoveEvents.DISABLED, HopperMoveEvents.read(config, "farm.v2"))
        assertEquals(HopperMoveEvents.ENABLED, HopperMoveEvents.read(paper(setting(true), "world" to setting(false)), "world"))
    }

    @Test
    fun `unreadable files and unknown values are never mistaken for enabled`() {
        // Paper 读取损坏或缺失的文件时返回空配置
        assertEquals(HopperMoveEvents.UNKNOWN, HopperMoveEvents.read(paper(setting(false), "world" to ""), "world"))
        assertEquals(HopperMoveEvents.UNKNOWN, HopperMoveEvents.read(paper("", "world" to noOverride), "world"))
        assertEquals(HopperMoveEvents.UNKNOWN, HopperMoveEvents.read(paper(setting(false)), "missing"))
        assertEquals(HopperMoveEvents.UNKNOWN, HopperMoveEvents.read(paper(setting("maybe"), "world" to noOverride), "world"))
        assertEquals(HopperMoveEvents.UNKNOWN, HopperMoveEvents.read(yaml(""), "world"))
    }

    // ---- 降级与告警 ----

    private val overworld = UUID.randomUUID()
    private val farm = UUID.randomUUID()
    private val both = mapOf(overworld to "world", farm to "farm")
    private var config: () -> YamlConfiguration = { paper(setting(false), "world" to noOverride, "farm" to setting(true)) }
    private val warnings = mutableListOf<String>()
    private val monitor = HopperEventMonitor({ config() }, warnings::add)

    @Test
    fun `only disabled worlds are downgraded and warned once with name and fix`() {
        monitor.refreshAll(both, notify = true)
        assertFalse(monitor.isReadOnly(overworld))
        assertTrue(monitor.isReadOnly(farm))
        val warning = warnings.single()
        assertTrue("farm" in warning && "hopper.disable-move-event" in warning && "false" in warning)

        monitor.refreshAll(both, notify = true)
        assertEquals(1, warnings.size)
    }

    private val fixed = { paper(setting(false), "world" to noOverride, "farm" to noOverride) }

    @Test
    fun `editing the file without a restart keeps the downgrade until the world is loaded again`() {
        monitor.refreshAll(both, notify = true)
        warnings.clear()
        config = fixed
        repeat(2) { monitor.refreshAll(both, notify = true) }
        assertTrue(monitor.isReadOnly(farm))
        assertTrue("farm" in warnings.single() && "重启" in warnings.single())
        monitor.worldLoaded(overworld, "world", notify = true) // 其他世界加载不解除锁存
        assertTrue(monitor.isReadOnly(farm))

        monitor.worldLoaded(farm, "farm", notify = true)
        assertFalse(monitor.isReadOnly(farm))
        assertEquals(1, warnings.size)
    }

    @Test
    fun `downgrade survives a failed read followed by a fixed file`() {
        monitor.refreshAll(both, notify = true)
        config = { error("boom") }
        monitor.refreshAll(both, notify = true)
        config = fixed
        monitor.refreshAll(both, notify = true)
        assertTrue(monitor.isReadOnly(farm))
        assertFalse(monitor.isReadOnly(overworld))
    }

    @Test
    fun `loading a world that is still disabled downgrades and warns again`() {
        monitor.refreshAll(both, notify = true)
        monitor.worldLoaded(farm, "farm", notify = true)
        assertTrue(monitor.isReadOnly(farm))
        assertEquals(2, warnings.size)
    }

    @Test
    fun `first read failure is read only and recovers once the file is readable`() {
        config = { error("boom") }
        monitor.refreshAll(both, notify = true)
        assertTrue(monitor.isReadOnly(overworld) && monitor.isReadOnly(farm))
        assertTrue(warnings.size == 2 && warnings.all { "保持只读" in it })
        config = fixed
        monitor.refreshAll(both, notify = true)
        assertFalse(monitor.isReadOnly(overworld) || monitor.isReadOnly(farm))

        config = { error("boom") }
        monitor.worldLoaded(farm, "farm", notify = true) // 重新加载后旧结论作废，读不到即只读
        assertTrue(monitor.isReadOnly(farm))
    }

    @Test
    fun `world load only touches that world and full refresh drops unloaded ones`() {
        monitor.refreshAll(mapOf(overworld to "world"), notify = true)
        assertFalse(monitor.isReadOnly(farm))
        monitor.worldLoaded(farm, "farm", notify = true)
        assertTrue(monitor.isReadOnly(farm))
        assertEquals(listOf("farm", "world"), monitor.snapshot().map { it.name })
        monitor.refreshAll(mapOf(overworld to "world"), notify = true)
        assertEquals(listOf("world"), monitor.snapshot().map { it.name })
    }

    @Test
    fun `later read failure warns explicitly and keeps the last known result`() {
        monitor.refreshAll(both, notify = true)
        warnings.clear()
        config = { throw UnsupportedOperationException("Not supported yet.") }
        monitor.refreshAll(both, notify = true)
        assertEquals(2, warnings.size)
        assertTrue(warnings.all { "无法读取" in it && "Not supported yet." in it })
        assertFalse(monitor.isReadOnly(overworld))
        assertTrue(monitor.isReadOnly(farm))
        assertTrue(monitor.snapshot().all { it.state == HopperMoveEvents.UNKNOWN })
    }

    @Test
    fun `editing switched off stays silent but enabling it later still warns`() {
        monitor.refreshAll(both, notify = false)
        assertTrue(warnings.isEmpty())
        assertTrue(monitor.isReadOnly(farm))
        monitor.refreshAll(both, notify = true)
        assertEquals(1, warnings.size)
    }

    // ---- /ys status ----

    private fun status(editing: Boolean, language: String = "zh_CN"): List<String> {
        val lang = requireNotNull(javaClass.getResourceAsStream("/lang/$language.yml")).use {
            YamlConfiguration.loadConfiguration(InputStreamReader(it, StandardCharsets.UTF_8))
        }
        return containerEditStatus(Messages(language, LangBundle.from(lang)), editing, monitor.snapshot())
            .map(PlainTextComponentSerializer.plainText()::serialize)
    }

    @Test
    fun `status lists downgraded worlds`() {
        monitor.refreshAll(both, notify = true)
        assertEquals(
            listOf("• 箱内编辑：已开启", "⚠ 漏斗搬运事件被禁用或未能确认，以下世界的箱内编辑已降级为只读：farm"),
            status(editing = true),
        )
        assertTrue(status(editing = true, language = "en_US").last().endsWith("read-only in: farm"))
    }

    @Test
    fun `status reports unreadable worlds and stays short when healthy or switched off`() {
        config = { error("boom") }
        monitor.refreshAll(both, notify = true)
        assertEquals(
            listOf(
                "• 箱内编辑：已开启",
                "⚠ 漏斗搬运事件被禁用或未能确认，以下世界的箱内编辑已降级为只读：farm, world",
                "✖ 无法读取以下世界的漏斗搬运事件设置，请人工核对：farm, world",
            ),
            status(editing = true),
        )
        assertEquals(listOf("• 箱内编辑：已关闭"), status(editing = false))

        config = fixed
        monitor.refreshAll(both, notify = true)
        assertEquals(listOf("• 箱内编辑：已开启"), status(editing = true))
    }
}
