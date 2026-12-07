package org.tsl.yuishulker.legacy

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInput
import java.io.DataInputStream
import java.io.DataOutput
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 极简无损二进制 NBT 编解码，仅用于处理 `ItemStack.serializeAsBytes()` 的产物。
 * 保留全部标签类型与顺序，不做任何数值转换，确保往返后数据逐字节等价。
 */
sealed class NbtTag(val typeId: Int)

class NbtByte(val value: Byte) : NbtTag(1)
class NbtShort(val value: Short) : NbtTag(2)
class NbtInt(val value: Int) : NbtTag(3)
class NbtLong(val value: Long) : NbtTag(4)
class NbtFloat(val value: Float) : NbtTag(5)
class NbtDouble(val value: Double) : NbtTag(6)
class NbtByteArray(val value: ByteArray) : NbtTag(7)
class NbtString(val value: String) : NbtTag(8)
class NbtList(val elementType: Int, val items: MutableList<NbtTag>) : NbtTag(9)
class NbtCompound(val entries: LinkedHashMap<String, NbtTag> = LinkedHashMap()) : NbtTag(10)
class NbtIntArray(val value: IntArray) : NbtTag(11)
class NbtLongArray(val value: LongArray) : NbtTag(12)

/** 带名称的根标签以及原始数据是否经过 GZIP 压缩。 */
class NbtDocument(val rootName: String, val root: NbtTag, val compressed: Boolean)

object NbtCodec {
    private const val MAX_DEPTH = 512

    fun read(bytes: ByteArray): NbtDocument {
        val compressed = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val raw = if (compressed) GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() } else bytes
        DataInputStream(ByteArrayInputStream(raw)).use { input ->
            val type = input.readUnsignedByte()
            if (type == 0) throw IOException("Root tag must not be TAG_End")
            val name = input.readUTF()
            val root = readPayload(input, type, 0)
            if (input.read() != -1) throw IOException("Trailing bytes after root tag")
            return NbtDocument(name, root, compressed)
        }
    }

    fun write(document: NbtDocument): ByteArray {
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { out ->
            out.writeByte(document.root.typeId)
            out.writeUTF(document.rootName)
            writePayload(out, document.root)
        }
        if (!document.compressed) return raw.toByteArray()
        val zipped = ByteArrayOutputStream()
        GZIPOutputStream(zipped).use { it.write(raw.toByteArray()) }
        return zipped.toByteArray()
    }

    private fun readPayload(input: DataInput, type: Int, depth: Int): NbtTag {
        if (depth > MAX_DEPTH) throw IOException("NBT nesting too deep")
        return when (type) {
            1 -> NbtByte(input.readByte())
            2 -> NbtShort(input.readShort())
            3 -> NbtInt(input.readInt())
            4 -> NbtLong(input.readLong())
            5 -> NbtFloat(input.readFloat())
            6 -> NbtDouble(input.readDouble())
            7 -> NbtByteArray(ByteArray(checkedLength(input.readInt())).also(input::readFully))
            8 -> NbtString(input.readUTF())
            9 -> {
                val elementType = input.readUnsignedByte()
                val length = checkedLength(input.readInt())
                if (elementType == 0 && length > 0) throw IOException("List of TAG_End must be empty")
                NbtList(elementType, MutableList(length) { readPayload(input, elementType, depth + 1) })
            }
            10 -> {
                val entries = LinkedHashMap<String, NbtTag>()
                while (true) {
                    val childType = input.readUnsignedByte()
                    if (childType == 0) break
                    val key = input.readUTF()
                    entries[key] = readPayload(input, childType, depth + 1)
                }
                NbtCompound(entries)
            }
            11 -> NbtIntArray(IntArray(checkedLength(input.readInt())) { input.readInt() })
            12 -> NbtLongArray(LongArray(checkedLength(input.readInt())) { input.readLong() })
            else -> throw IOException("Unknown NBT tag type $type")
        }
    }

    private fun writePayload(out: DataOutput, tag: NbtTag) {
        when (tag) {
            is NbtByte -> out.writeByte(tag.value.toInt())
            is NbtShort -> out.writeShort(tag.value.toInt())
            is NbtInt -> out.writeInt(tag.value)
            is NbtLong -> out.writeLong(tag.value)
            is NbtFloat -> out.writeFloat(tag.value)
            is NbtDouble -> out.writeDouble(tag.value)
            is NbtByteArray -> {
                out.writeInt(tag.value.size)
                out.write(tag.value)
            }
            is NbtString -> out.writeUTF(tag.value)
            is NbtList -> {
                out.writeByte(tag.elementType)
                out.writeInt(tag.items.size)
                tag.items.forEach { writePayload(out, it) }
            }
            is NbtCompound -> {
                tag.entries.forEach { (key, child) ->
                    out.writeByte(child.typeId)
                    out.writeUTF(key)
                    writePayload(out, child)
                }
                out.writeByte(0)
            }
            is NbtIntArray -> {
                out.writeInt(tag.value.size)
                tag.value.forEach(out::writeInt)
            }
            is NbtLongArray -> {
                out.writeInt(tag.value.size)
                tag.value.forEach(out::writeLong)
            }
        }
    }

    private fun checkedLength(length: Int): Int {
        if (length < 0 || length > 16 * 1024 * 1024) throw IOException("Invalid NBT array length $length")
        return length
    }
}
