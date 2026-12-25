package org.tsl.yuishulker.command

import net.kyori.adventure.text.Component
import org.tsl.yuishulker.config.HopperEventMonitor.WorldStatus
import org.tsl.yuishulker.config.HopperMoveEvents
import org.tsl.yuishulker.config.Messages

/** `/yuishulker status` 的箱内编辑部分；编辑开关关闭时各世界本就只读，不再列出世界状态。 */
internal fun containerEditStatus(messages: Messages, editing: Boolean, worlds: List<WorldStatus>): List<Component> = buildList {
    val state = messages.text(if (editing) "admin.state-enabled" else "admin.state-disabled")
    add(messages.text("admin.status-line-container-edit", mapOf("state" to state)))
    if (!editing) return@buildList
    fun line(key: String, matching: List<WorldStatus>) {
        if (matching.isNotEmpty()) add(messages.text(key, mapOf("worlds" to matching.joinToString(", ") { it.name })))
    }
    line("admin.status-line-container-read-only", worlds.filter { it.readOnly })
    line("admin.status-line-container-unknown", worlds.filter { it.state == HopperMoveEvents.UNKNOWN })
}
