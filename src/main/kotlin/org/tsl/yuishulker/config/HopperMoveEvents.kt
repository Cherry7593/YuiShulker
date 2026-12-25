package org.tsl.yuishulker.config

import org.bukkit.configuration.ConfigurationSection
import java.lang.ref.WeakReference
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
 * 读到的是磁盘文件而非运行值，因此一旦确认禁用就锁存到该世界重新加载（或重启）为止，仅改文件不会恢复编辑。
 * 刷新串行执行，查询可在任意线程进行。
 */
class HopperEventMonitor(
    private val loadPaperConfig: () -> ConfigurationSection,
    private val warn: (String) -> Unit,
) {
    data class WorldStatus(val name: String, val state: HopperMoveEvents, val readOnly: Boolean)

    /** [instance] 是世界对象本身：同 UUID 换了对象才算重新加载，同一对象的重复通知不算。 */
    class LoadedWorld(val id: UUID, val name: String, val instance: Any)

    private val worlds = ConcurrentHashMap<UUID, WorldStatus>()
    // 以下三项仅在 synchronized 内访问
    private val warned = HashMap<UUID, HopperMoveEvents>()
    private val confirmedDisabled = HashSet<UUID>()
    private val instances = HashMap<UUID, WeakReference<Any>>() // 弱引用，不阻碍已卸载世界回收

    /** 尚未检查过的世界按只读处理。 */
    fun isReadOnly(worldId: UUID): Boolean = worlds[worldId]?.readOnly ?: true

    fun snapshot(): List<WorldStatus> = worlds.values.sortedBy { it.name }

    /**
     * 启用或重载：重查全部世界，并移除已卸载的世界。[notify] 为 false（箱内编辑已关闭）时不告警。
     * [loadedWorlds] 在锁内调用，避免用过期列表删掉其间刚加载的世界。
     */
    @Synchronized
    fun refreshAll(notify: Boolean, loadedWorlds: () -> List<LoadedWorld>) {
        val targets = loadedWorlds()
        val ids = targets.mapTo(HashSet()) { it.id }
        listOf(worlds.keys, warned.keys, confirmedDisabled, instances.keys).forEach { it.retainAll(ids) }
        update(targets, notify)
    }

    /** 收到世界加载通知：只检查该世界，其余保持不变。 */
    @Synchronized
    fun worldLoaded(world: LoadedWorld, notify: Boolean) = update(listOf(world), notify)

    private fun update(targets: List<LoadedWorld>, notify: Boolean) {
        val config = runCatching(loadPaperConfig)
        targets.forEach { world ->
            val id = world.id
            val name = world.name
            val reloaded = instances[id]?.get() !== world.instance
            if (reloaded) { // Paper 创建世界时会重新读取配置，旧结论作废
                instances[id] = WeakReference(world.instance)
                warned.remove(id)
                confirmedDisabled.remove(id)
            }
            val read = config.mapCatching { HopperMoveEvents.read(it, name) }
            val state = read.getOrDefault(HopperMoveEvents.UNKNOWN)
            if (state == HopperMoveEvents.DISABLED) confirmedDisabled += id
            val previous = if (reloaded) null else worlds[id]
            // 首次就读不到时按只读处理；之后一时读不到则沿用上次结论
            val readOnly = id in confirmedDisabled || (state == HopperMoveEvents.UNKNOWN && previous?.readOnly != false)
            worlds[id] = WorldStatus(name, state, readOnly)
            if (!readOnly && state == HopperMoveEvents.ENABLED) warned.remove(id)
            else if (notify && warned.put(id, state) != state) warn(warning(name, state, readOnly, read.exceptionOrNull()))
        }
    }

    private fun warning(name: String, state: HopperMoveEvents, readOnly: Boolean, error: Throwable?): String = when (state) {
        HopperMoveEvents.DISABLED ->
            "世界 $name 已禁用漏斗搬运事件，箱内编辑已自动降级为只读；" +
                "修复方法：把该世界的 paper-world.yml 或 config/paper-world-defaults.yml 中的 " +
                "hopper.disable-move-event 设为 false，重启服务器"
        HopperMoveEvents.ENABLED ->
            "世界 $name 的 hopper.disable-move-event 在文件中已是 false，但无法确认运行中已生效，箱内编辑继续保持只读；" +
                "重启服务器或重新加载该世界后自动恢复"
        HopperMoveEvents.UNKNOWN -> {
            val reason = error?.let { "：${it.message ?: it.javaClass.simpleName}" }.orEmpty()
            val effect = if (readOnly) "箱内编辑保持只读" else "箱内编辑沿用上次确认的可编辑状态"
            "无法读取世界 $name 的 hopper.disable-move-event$reason，$effect；" +
                "请检查该世界的 paper-world.yml 与 config/paper-world-defaults.yml，确认该项为 false"
        }
    }
}
