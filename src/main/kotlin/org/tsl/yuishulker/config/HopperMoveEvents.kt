package org.tsl.yuishulker.config

import org.bukkit.configuration.ConfigurationSection
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 某个世界是否派发漏斗搬运事件；[UNKNOWN] 表示配置读不到或无法识别。 */
enum class HopperMoveEvents {
    ENABLED, DISABLED, UNKNOWN;

    companion object {
        // Paper createLegacyObject 的固定结构：默认值与各世界配置分别挂在这两级之下
        private const val WORLDS = "__________WORLDS__________"
        private const val DEFAULTS = "__defaults__"
        private const val KEY = "hopper.disable-move-event"
        private const val VERSION = "_version"

        /**
         * 单世界配置优先，未覆盖时取默认值。
         * Paper 读文件失败时只记日志并返回空配置，正常文件必有版本号，据此区分「没有覆盖」与「没读到」。
         */
        fun read(paperConfig: ConfigurationSection, worldName: String): HopperMoveEvents {
            val worlds = paperConfig.getConfigurationSection(WORLDS) ?: return UNKNOWN
            val world = worlds.getConfigurationSection(worldName) ?: return UNKNOWN
            if (world.isSet(KEY)) return parse(world.get(KEY))
            if (!world.isSet(VERSION)) return UNKNOWN
            return parse(worlds.getConfigurationSection(DEFAULTS)?.get(KEY))
        }

        private fun parse(raw: Any?): HopperMoveEvents = when (raw?.toString()?.trim()?.lowercase()) {
            "true" -> DISABLED
            "false" -> ENABLED
            else -> UNKNOWN
        }
    }
}

/**
 * 各世界漏斗搬运事件状态。事件被禁用时无法阻止漏斗抽走编辑中的潜影盒，该世界的箱内编辑强制降级为只读。
 * 刷新串行执行，查询可在任意线程进行。
 */
class HopperEventMonitor(
    private val loadPaperConfig: () -> ConfigurationSection,
    private val warn: (String) -> Unit,
) {
    data class WorldStatus(val name: String, val state: HopperMoveEvents, val readOnly: Boolean)

    private val worlds = ConcurrentHashMap<UUID, WorldStatus>()
    private val warned = HashMap<UUID, HopperMoveEvents>() // 仅在 synchronized 内访问

    fun isReadOnly(worldId: UUID): Boolean = worlds[worldId]?.readOnly == true

    fun snapshot(): List<WorldStatus> = worlds.values.sortedBy { it.name }

    /** 启用或重载：重查全部世界，并移除已卸载的世界。[notify] 为 false（箱内编辑已关闭）时不告警。 */
    @Synchronized
    fun refreshAll(targets: Map<UUID, String>, notify: Boolean) {
        worlds.keys.retainAll(targets.keys)
        warned.keys.retainAll(targets.keys)
        refresh(targets, notify)
    }

    /** 世界加载：只更新 [targets]，其余世界保持不变。 */
    @Synchronized
    fun refresh(targets: Map<UUID, String>, notify: Boolean) {
        val config = runCatching(loadPaperConfig)
        targets.forEach { (id, name) ->
            val read = config.mapCatching { HopperMoveEvents.read(it, name) }
            val state = read.getOrDefault(HopperMoveEvents.UNKNOWN)
            // 已降级的世界一时读不到配置时保持降级，不能因读取失败重新放开编辑
            val readOnly = state == HopperMoveEvents.DISABLED || (state == HopperMoveEvents.UNKNOWN && isReadOnly(id))
            worlds[id] = WorldStatus(name, state, readOnly)
            if (state == HopperMoveEvents.ENABLED) warned.remove(id)
            else if (notify && warned.put(id, state) != state) warn(warning(name, state, readOnly, read.exceptionOrNull()))
        }
    }

    private fun warning(name: String, state: HopperMoveEvents, readOnly: Boolean, error: Throwable?): String =
        if (state == HopperMoveEvents.DISABLED) {
            "世界 $name 已禁用漏斗搬运事件，箱内编辑已自动降级为只读；" +
                "修复方法：把该世界的 paper-world.yml 或 config/paper-world-defaults.yml 中的 " +
                "hopper.disable-move-event 设为 false，重启服务器"
        } else {
            val reason = error?.let { "：${it.message ?: it.javaClass.simpleName}" }.orEmpty()
            val effect = if (readOnly) "箱内编辑继续保持只读" else "箱内编辑未自动降级"
            "无法读取世界 $name 的 hopper.disable-move-event$reason，$effect；" +
                "请人工确认该项为 false；如为 true，请关闭 opening.edit-in-containers"
        }
}
