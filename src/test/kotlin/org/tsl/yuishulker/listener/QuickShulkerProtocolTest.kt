package org.tsl.yuishulker.listener

import org.tsl.yuishulker.core.Anchor
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickShulkerProtocolTest {

    private fun intBytes(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    @Test
    fun `decodes valid big endian slot numbers`() {
        assertEquals(0, QuickShulkerProtocol.decodeOpenSlot(intBytes(0)))
        assertEquals(36, QuickShulkerProtocol.decodeOpenSlot(intBytes(36)))
        assertEquals(45, QuickShulkerProtocol.decodeOpenSlot(intBytes(45)))
        assertEquals(62, QuickShulkerProtocol.decodeOpenSlot(intBytes(62)))
    }

    @Test
    fun `rejects malformed or negative payloads`() {
        assertNull(QuickShulkerProtocol.decodeOpenSlot(ByteArray(0)))
        assertNull(QuickShulkerProtocol.decodeOpenSlot(byteArrayOf(0, 0, 36)))
        assertNull(QuickShulkerProtocol.decodeOpenSlot(byteArrayOf(0, 0, 0, 36, 1)))
        assertNull(QuickShulkerProtocol.decodeOpenSlot(intBytes(-1)))
        assertNull(QuickShulkerProtocol.decodeOpenSlot(intBytes(Int.MIN_VALUE)))
    }

    @Test
    fun `allows only player inventory and offhand slots`() {
        for (slot in 0..35) {
            assertTrue(QuickShulkerProtocol.isAllowedPlayerSlot(slot), "slot $slot should be allowed")
        }
        assertTrue(QuickShulkerProtocol.isAllowedPlayerSlot(Anchor.OFFHAND_SLOT))

        for (armor in 36..39) {
            assertFalse(QuickShulkerProtocol.isAllowedPlayerSlot(armor), "armor slot $armor must be rejected")
        }
        assertFalse(QuickShulkerProtocol.isAllowedPlayerSlot(-1))
        assertFalse(QuickShulkerProtocol.isAllowedPlayerSlot(41))
    }
}
