package org.tsl.yuishulker.core

import org.tsl.yuishulker.config.PluginSettings

/** 箱内编辑每次交易前的判定：[REJECT] 只拦下本次操作，会话仍按正常流程写回；[INVALIDATE] 才表示锚点失效、丢弃快照。 */
internal enum class ContainerEditCheck {
    ALLOW, REJECT, INVALIDATE;

    companion object {
        /** 与玩家无关的编辑前提：总开关、箱内编辑开关，且该世界未降级为只读。 */
        fun editingAllowed(settings: PluginSettings, worldReadOnly: Boolean): Boolean =
            settings.enabled && settings.opening.editInContainers && !worldReadOnly

        /** 按序短路：不允许编辑时不查距离，够不着（含不归当前线程）时绝不触碰方块。 */
        fun of(editingAllowed: Boolean, reachable: () -> Boolean, anchored: () -> Boolean): ContainerEditCheck = when {
            !editingAllowed || !reachable() -> REJECT
            anchored() -> ALLOW
            else -> INVALIDATE
        }
    }
}
