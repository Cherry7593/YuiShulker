package org.tsl.yuishulker

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer

/** 递归禁斜体，防止菜单标题、物品名称与 Lore 继承客户端默认斜体。 */
fun Component.withoutItemItalics(): Component = decoration(TextDecoration.ITALIC, false)
    .children(children().map(Component::withoutItemItalics))

/** Component 转纯文本，用于黑名单名称匹配与日志。 */
fun Component.plainText(): String = PlainTextComponentSerializer.plainText().serialize(this)
