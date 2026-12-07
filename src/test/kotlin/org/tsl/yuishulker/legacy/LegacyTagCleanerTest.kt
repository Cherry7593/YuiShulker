package org.tsl.yuishulker.legacy

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 以 `ItemStack.serializeAsBytes()` 的结构构造 NBT，验证只剥离旧标签、其余数据逐字节保留。 */
class LegacyTagCleanerTest {

    private fun compound(vararg entries: Pair<String, NbtTag>) = NbtCompound(LinkedHashMap(entries.toMap()))

    private fun containerComponent() = NbtList(
        10,
        mutableListOf(
            compound(
                "slot" to NbtInt(0),
                "item" to compound("id" to NbtString("minecraft:diamond"), "count" to NbtInt(64)),
            ),
            compound(
                "slot" to NbtInt(26),
                "item" to compound("id" to NbtString("minecraft:elytra"), "count" to NbtInt(1)),
            ),
        ),
    )

    private fun item(customData: NbtCompound?): NbtDocument {
        val components = compound(
            "minecraft:container" to containerComponent(),
            "minecraft:custom_name" to NbtString("{\"text\":\"仓库\"}"),
        )
        if (customData != null) components.entries["minecraft:custom_data"] = customData
        val root = compound(
            "id" to NbtString("minecraft:shulker_box"),
            "count" to NbtInt(1),
            "components" to components,
            "DataVersion" to NbtInt(4900),
        )
        return NbtDocument("", root, compressed = true)
    }

    private val cleaner = LegacyTagCleaner(listOf("AxShulkers-UUID", "axshulkers:uuid"))

    @Test
    fun `strips legacy uuid and drops empty custom data while keeping container`() {
        val legacy = item(compound("AxShulkers-UUID" to NbtIntArray(intArrayOf(1, 2, 3, 4))))
        val input = NbtCodec.write(legacy)
        assertTrue(cleaner.hasLegacyTags(input))

        val output = requireNotNull(cleaner.strip(input))
        assertContentEquals(NbtCodec.write(item(null)), output, "除旧标签外数据必须逐字节一致")
        assertFalse(cleaner.hasLegacyTags(output))
        assertNull(cleaner.strip(output), "已清理的物品不应再次改动")
    }

    @Test
    fun `keeps other custom data and pdc keys`() {
        val other = { compound(
            "other_plugin" to NbtString("keep"),
            "PublicBukkitValues" to compound("yuishop:price" to NbtLong(42)),
        ) }
        val legacy = other().also {
            it.entries["axshulkers-uuid"] = NbtString("6b3c…")
            (it.entries["PublicBukkitValues"] as NbtCompound).entries["axshulkers:uuid"] = NbtString("x")
        }
        val output = requireNotNull(cleaner.strip(NbtCodec.write(item(legacy))))
        assertContentEquals(NbtCodec.write(item(other())), output)
    }

    @Test
    fun `returns null when nothing matches or cleaner disabled`() {
        val clean = NbtCodec.write(item(compound("other_plugin" to NbtByte(1))))
        assertNull(cleaner.strip(clean))
        assertNull(LegacyTagCleaner(emptyList()).strip(NbtCodec.write(item(compound("AxShulkers-UUID" to NbtByte(1))))))
        assertNull(cleaner.strip(NbtCodec.write(item(null))))
    }

    @Test
    fun `codec round trips every tag type byte for byte`() {
        val root = compound(
            "b" to NbtByte(-1), "s" to NbtShort(300), "i" to NbtInt(Int.MIN_VALUE), "l" to NbtLong(Long.MAX_VALUE),
            "f" to NbtFloat(1.5f), "d" to NbtDouble(-2.25), "ba" to NbtByteArray(byteArrayOf(1, 2, 3)),
            "str" to NbtString("潜影盒 ✔ \u0000"), "empty" to NbtList(0, mutableListOf()),
            "ia" to NbtIntArray(intArrayOf(7, 8)), "la" to NbtLongArray(longArrayOf(9L)),
            "nested" to compound("list" to NbtList(8, mutableListOf(NbtString("a"), NbtString("b")))),
        )
        for (compressed in listOf(true, false)) {
            val bytes = NbtCodec.write(NbtDocument("root", root, compressed))
            val parsed = NbtCodec.read(bytes)
            assertEquals("root", parsed.rootName)
            assertEquals(compressed, parsed.compressed)
            assertContentEquals(bytes, NbtCodec.write(parsed))
        }
    }

    @Test
    fun `malformed input is rejected instead of guessed`() {
        val result = runCatching { NbtCodec.read(byteArrayOf(10, 0, 0, 99)) }
        assertTrue(result.isFailure)
    }
}
