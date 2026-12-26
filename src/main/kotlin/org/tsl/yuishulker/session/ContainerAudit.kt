package org.tsl.yuishulker.session

import org.bukkit.Location
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.tsl.yuishulker.core.ContentsDelta
import org.tsl.yuishulker.core.StackOps
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

internal object ItemStackOps : StackOps<ItemStack> {
    override fun amount(item: ItemStack) = if (item.isEmpty) 0 else item.amount
    override fun maxStack(item: ItemStack) = item.maxStackSize
    override fun similar(a: ItemStack, b: ItemStack) = a.isSimilar(b)
    override fun copy(item: ItemStack, amount: Int): ItemStack = item.clone().also { it.amount = amount }
}

/**
 * CoreProtect / HyperProtect 的可选反射桥接，不产生编译依赖。
 * 未安装、未启用或没有四参数 `logContainerTransaction` 时静默跳过；任何异常都不会传给写回流程。
 */
internal class ContainerAudit(
    private val findProviders: () -> List<Any>,
    private val warn: (Throwable) -> Unit,
) {
    private class Binding(val provider: Any, val getApi: Method?, val isEnabled: Method?, val log: Method?)

    // 绑定到具体插件实例，对方被热重载后会自动重新解析
    @Volatile private var bindings: List<Binding> = emptyList()
    private val warned = AtomicBoolean()

    fun record(user: String, location: Location, deltas: List<ContentsDelta<ItemStack>>) {
        if (deltas.isEmpty()) return
        guarded {
            val known = bindings
            val current = findProviders().map { p -> known.firstOrNull { it.provider === p } ?: bind(p) }
            bindings = current
            for (bound in current) {
                val log = bound.log ?: continue
                val api = usableApi(bound) ?: continue
                // 返回 false 表示对方按黑名单等规则拒收，属于正常结果，不转投其他插件；单项异常不影响其余记录
                for (delta in deltas) guarded { log.invoke(api, user, location, delta.item, delta.action.id) }
                return
            }
        }
    }

    private fun usableApi(bound: Binding): Any? {
        guarded {
            val api = bound.getApi?.invoke(bound.provider) ?: return null
            return api.takeUnless { bound.isEnabled?.invoke(it) == false }
        }
        return null
    }

    private fun bind(provider: Any): Binding {
        val getApi = provider.javaClass.methodOrNull("getAPI")
        val api = getApi?.returnType
        return Binding(
            provider,
            getApi,
            api?.methodOrNull("isEnabled"),
            api?.methodOrNull(
                "logContainerTransaction",
                String::class.java, Location::class.java, ItemStack::class.java, String::class.java,
            ),
        )
    }

    private fun Class<*>.methodOrNull(name: String, vararg types: Class<*>): Method? = try {
        getMethod(name, *types)
    } catch (_: NoSuchMethodException) {
        null
    }

    /** 首个异常只提示一次，避免每次写回都刷屏。 */
    inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            reportOnce(error)
        }
    }

    fun reportOnce(error: Throwable) {
        if (!warned.compareAndSet(false, true)) return
        warn((error as? InvocationTargetException)?.targetException ?: error)
    }

    companion object {
        private val PROVIDERS = listOf("CoreProtect", "HyperProtect")

        fun forPlugin(plugin: Plugin) = ContainerAudit(
            // HyperProtect 声明 provides: CoreProtect，两个名字可能指向同一实例；只会使用首个可用的
            findProviders = { PROVIDERS.mapNotNull { name -> plugin.server.pluginManager.getPlugin(name)?.takeIf { it.isEnabled } } },
            warn = { plugin.logger.warning("容器存取审计记录失败，潜影盒读写不受影响: $it") },
        )
    }
}
