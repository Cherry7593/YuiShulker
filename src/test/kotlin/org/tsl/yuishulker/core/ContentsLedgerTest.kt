package org.tsl.yuishulker.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContentsLedgerTest {
    private data class Stack(val type: String, val amount: Int, val meta: String = "", val max: Int = 64)

    private object Ops : StackOps<Stack> {
        override fun amount(item: Stack) = if (item.type == "AIR") 0 else item.amount
        override fun maxStack(item: Stack) = item.max
        override fun similar(a: Stack, b: Stack) = a.type == b.type && a.meta == b.meta
        override fun copy(item: Stack, amount: Int) = item.copy(amount = amount)
    }

    private fun diff(before: List<Stack?>, after: List<Stack?>) = ContentsDiff.diff(before, after, Ops)
    private fun add(item: Stack) = ContentsDelta(DeltaAction.ADD, item)
    private fun remove(item: Stack) = ContentsDelta(DeltaAction.REMOVE, item)

    @Test
    fun `filling and emptying a slot`() {
        val stone = Stack("STONE", 10)
        assertEquals(listOf(add(stone)), diff(listOf(null, null), listOf(null, stone)))
        assertEquals(listOf(remove(stone)), diff(listOf(stone, null), listOf(null, null)))
    }

    @Test
    fun `stack growth and shrink only report the difference`() {
        assertEquals(listOf(add(Stack("STONE", 5))), diff(listOf(Stack("STONE", 10)), listOf(Stack("STONE", 15))))
        assertEquals(listOf(remove(Stack("STONE", 7))), diff(listOf(Stack("STONE", 10)), listOf(Stack("STONE", 3))))
    }

    @Test
    fun `unchanged moved split and merged contents produce nothing`() {
        val stone = Stack("STONE", 10)
        assertTrue(diff(listOf(stone, null), listOf(stone, null)).isEmpty())
        assertTrue(diff(listOf(stone, null), listOf(null, stone)).isEmpty())
        assertTrue(diff(listOf(stone, null), listOf(Stack("STONE", 4), Stack("STONE", 6))).isEmpty())
        assertTrue(diff(listOf(Stack("STONE", 4), Stack("STONE", 6)), listOf(stone, null)).isEmpty())
    }

    @Test
    fun `same material with different metadata is never merged`() {
        val sharpness = Stack("ENCHANTED_BOOK", 1, "sharpness", 1)
        val mending = Stack("ENCHANTED_BOOK", 1, "mending", 1)
        assertEquals(listOf(remove(sharpness), add(mending)), diff(listOf(sharpness), listOf(mending)))
    }

    @Test
    fun `swapping items reports removals before additions`() {
        val dirt = Stack("DIRT", 32)
        val stone = Stack("STONE", 16)
        val gold = Stack("GOLD", 1)
        assertEquals(
            listOf(remove(dirt), add(gold), add(stone)),
            diff(listOf(dirt, null), listOf(gold, stone)),
        )
    }

    @Test
    fun `large changes are split at the item stack limit`() {
        val full = List(3) { Stack("STONE", 50) }
        assertEquals(listOf(64, 64, 22), diff(emptyList(), full).map { it.item.amount })
        assertEquals(listOf(64, 64, 22), diff(full, emptyList()).map { it.item.amount })

        val pearls = Stack("ENDER_PEARL", 40, max = 16)
        assertEquals(listOf(16, 16, 8), diff(emptyList(), listOf(pearls)).map { it.item.amount })
        // 异常的堆叠上限也不能死循环
        assertEquals(listOf(1, 1), diff(emptyList(), listOf(Stack("ODD", 2, max = 0))).map { it.item.amount })
    }

    @Test
    fun `air and non-positive amounts are ignored`() {
        val junk = listOf(Stack("AIR", 1), Stack("STONE", 0), Stack("STONE", -3), null)
        assertTrue(diff(emptyList(), junk).isEmpty())
        assertTrue(diff(junk, emptyList()).isEmpty())
    }

    @Test
    fun `periodic and final writes never record the same change twice`() {
        val ledger = ContentsLedger(listOf(Stack("STONE", 10)), Ops)
        val writes = ContainerWriteback<List<Stack?>>()

        writes.publish(listOf(Stack("STONE", 20)))
        assertEquals(listOf(add(Stack("STONE", 10))), ledger.commit(writes.forUpdate()!!))
        assertTrue(ledger.commit(writes.forUpdate()!!).isEmpty())

        writes.seal(listOf(Stack("STONE", 25)))
        assertEquals(listOf(add(Stack("STONE", 5))), writes.complete({ ledger.commit(it!!) }, {}))
    }

    @Test
    fun `a failed write leaves its change for the next successful one`() {
        val ledger = ContentsLedger(listOf(null), Ops)
        // 与 ContainerEdits.persist 相同的顺序：写回成功才记账
        fun persist(saved: Boolean, contents: List<Stack?>?) =
            if (saved && contents != null) ledger.commit(contents) else emptyList()

        assertTrue(persist(saved = false, listOf(Stack("STONE", 5))).isEmpty())
        assertTrue(persist(saved = true, contents = null).isEmpty())
        assertEquals(listOf(add(Stack("STONE", 8))), persist(saved = true, listOf(Stack("STONE", 8))))
    }

    @Test
    fun `round trips across writes are recorded in both directions`() {
        val stone = Stack("STONE", 8)
        val ledger = ContentsLedger(listOf(stone), Ops)
        assertEquals(listOf(remove(stone)), ledger.commit(listOf(null)))
        assertEquals(listOf(add(stone)), ledger.commit(listOf(stone)))
    }
}
