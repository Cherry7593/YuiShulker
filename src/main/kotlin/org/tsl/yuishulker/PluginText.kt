package org.tsl.yuishulker

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.inventory.ItemStack

/** 递归禁斜体，防止菜单物品名称与 Lore 继承客户端默认斜体。 */
fun Component.withoutItemItalics(): Component = decoration(TextDecoration.ITALIC, false)
    .children(children().map(Component::withoutItemItalics))

/**
 * TSL 2.0 统一玩家可见文案与菜单辅助：
 * 暖琥珀金前缀、柔色语义板、非斜体保证、高亮可点按钮与黑玻璃边框。
 */
object PluginText {
    val BRAND: TextColor = TextColor.color(0xFFBB55)
    val FRAME: TextColor = TextColor.color(0xDDDDDD)
    val BODY: TextColor = TextColor.color(0xE2E8F0)
    val MUTED: TextColor = TextColor.color(0x9AA3A8)
    val OK: TextColor = TextColor.color(0x6FDB8A)
    val WARN: TextColor = TextColor.color(0xFFC53D)
    val ERR: TextColor = TextColor.color(0xFF6B6B)

    /** 独立插件保留英文名；新建插件时替换为插件名（如 YuiNewPlugin）。 */
    const val PLUGIN_LABEL = "YuiShulker"

    fun prefix(): Component = Component.text()
        .append(text("≡ ", FRAME))
        .append(text(PLUGIN_LABEL, BRAND, bold = true))
        .append(text(" » ", FRAME))
        .build()

    fun text(content: String, color: TextColor = BODY, bold: Boolean = false): Component {
        var styled = Component.text(content, color).decoration(TextDecoration.ITALIC, false)
        if (bold) styled = styled.decoration(TextDecoration.BOLD, true)
        return styled
    }

    fun message(vararg parts: Component): Component =
        parts.fold(prefix()) { acc, part -> acc.append(part.withoutItemItalics()) }

    fun ok(content: String): Component = message(text("✔ ", OK), text(content, BODY))
    fun warn(content: String): Component = message(text("⚠ ", WARN), text(content, WARN))
    fun err(content: String): Component = message(text("✖ ", ERR), text(content, ERR))

    /** 互动请求/通知高亮可点按钮：说明藏进悬停，聊天栏保持一行清爽。 */
    fun chatButton(
        label: String,
        command: String,
        hover: String,
        color: TextColor = BRAND,
    ): Component = text("[$label]", color, bold = true)
        .clickEvent(ClickEvent.runCommand(command))
        .hoverEvent(HoverEvent.showText(text(hover, MUTED)))

    /** 菜单默认黑玻璃外框：空白名称、无 Lore、非斜体。 */
    fun guiBorder(): ItemStack = guiItem(Material.BLACK_STAINED_GLASS_PANE, Component.empty())

    fun guiItem(
        material: Material,
        name: Component,
        lore: List<Component> = emptyList(),
    ): ItemStack = ItemStack.of(material).apply {
        editMeta { meta ->
            meta.displayName(name.withoutItemItalics())
            meta.lore(lore.map(Component::withoutItemItalics).ifEmpty { null })
        }
    }
}
