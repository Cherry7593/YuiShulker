package org.tsl.yuishulker.core

import org.tsl.yuishulker.config.PluginSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContainerEditCheckTest {

    private val on = PluginSettings()

    @Test
    fun `editing requires both switches and a world that is not downgraded`() {
        assertTrue(ContainerEditCheck.editingAllowed(on, worldReadOnly = false))
        assertFalse(ContainerEditCheck.editingAllowed(on, worldReadOnly = true))
        assertFalse(ContainerEditCheck.editingAllowed(on.copy(enabled = false), worldReadOnly = false))
        val editOff = on.copy(opening = on.opening.copy(editInContainers = false))
        assertFalse(ContainerEditCheck.editingAllowed(editOff, worldReadOnly = false))
    }

    @Test
    fun `downgrade during an open edit rejects the click but keeps the final writeback`() {
        val writes = ContainerWriteback<String>()
        fun click(worldReadOnly: Boolean): ContainerEditCheck {
            val check = ContainerEditCheck.of(ContainerEditCheck.editingAllowed(on, worldReadOnly), { true }, { true })
            if (check == ContainerEditCheck.INVALIDATE) writes.invalidate()
            return check
        }
        assertEquals(ContainerEditCheck.ALLOW, click(worldReadOnly = false))
        writes.publish("降级前的改动")
        assertEquals(ContainerEditCheck.REJECT, click(worldReadOnly = true))
        assertFalse(writes.isInvalid)

        writes.seal()
        var saved: String? = null
        writes.complete({ saved = it }, {})
        assertEquals("降级前的改动", saved)
    }

    @Test
    fun `rejection never touches blocks and only a lost anchor invalidates`() {
        val untouched = { error("不应访问方块") }
        assertEquals(ContainerEditCheck.REJECT, ContainerEditCheck.of(false, untouched, untouched))
        assertEquals(ContainerEditCheck.REJECT, ContainerEditCheck.of(true, { false }, untouched))
        assertEquals(ContainerEditCheck.INVALIDATE, ContainerEditCheck.of(true, { true }, { false }))
    }
}
