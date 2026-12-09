package org.tsl.yuishulker.listener

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenListenerTopFilterTest {

    @Test
    fun `allows real world containers when bound to location and vanilla holder`() {
        for (type in listOf("CHEST", "BARREL", "SHULKER_BOX", "DISPENSER", "DROPPER", "HOPPER")) {
            assertTrue(
                OpenListener.isAllowedVanillaTop(
                    typeName = type,
                    hasLocation = true,
                    isNullHolder = false,
                    isVanillaHolder = true,
                ),
                "Expected $type with real location and vanilla holder to be allowed",
            )
        }
    }

    @Test
    fun `blocks plugin menus and active portable shulker sessions`() {
        assertFalse(OpenListener.isAllowedVanillaTop("CHEST", hasLocation = false, isNullHolder = true, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("CHEST", hasLocation = false, isNullHolder = false, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("CHEST", hasLocation = true, isNullHolder = false, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("BARREL", hasLocation = false, isNullHolder = true, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("HOPPER", hasLocation = false, isNullHolder = false, isVanillaHolder = false))
        assertFalse(OpenListener.isAllowedVanillaTop("SHULKER_BOX", hasLocation = false, isNullHolder = true, isVanillaHolder = false))
        assertFalse(
            OpenListener.isAllowedVanillaTop(
                "SHULKER_BOX",
                hasLocation = true,
                isNullHolder = false,
                isVanillaHolder = true,
                isShulkerSession = true,
            ),
        )
    }

    @Test
    fun `allows vanilla workstations including portable workbench while blocking custom holders`() {
        for (type in listOf("WORKBENCH", "ANVIL", "ENCHANTING", "SMITHING", "STONECUTTER", "GRINDSTONE", "MERCHANT")) {
            assertTrue(
                OpenListener.isAllowedVanillaTop(type, hasLocation = false, isNullHolder = true, isVanillaHolder = false),
                "Expected $type with null holder to be allowed",
            )
            assertFalse(
                OpenListener.isAllowedVanillaTop(type, hasLocation = false, isNullHolder = false, isVanillaHolder = false),
                "Expected $type with custom plugin holder to be blocked",
            )
        }
        assertTrue(OpenListener.isAllowedVanillaTop("FURNACE", hasLocation = true, isNullHolder = false, isVanillaHolder = true))
        assertTrue(OpenListener.isAllowedVanillaTop("CRAFTER", hasLocation = true, isNullHolder = false, isVanillaHolder = true))
    }

    @Test
    fun `allows right click switching only for another single shulker in player inventory`() {
        assertTrue(
            OpenListener.canSwitchFromSessionClick(
                isOwnSessionTop = true,
                clickedIsPlayerInventory = true,
                itemAmount = 1,
                sameAnchor = false,
                canUseInventorySource = true,
            ),
        )
        assertFalse(OpenListener.canSwitchFromSessionClick(false, true, 1, false, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, false, 1, false, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, true, 2, false, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, true, 1, true, true))
        assertFalse(OpenListener.canSwitchFromSessionClick(true, true, 1, false, false))
    }

    @Test
    fun `allows container peek only for real world shared containers`() {
        for (type in listOf("CHEST", "BARREL", "SHULKER_BOX", "DISPENSER", "DROPPER", "HOPPER")) {
            assertTrue(OpenListener.isAllowedWorldContainerTop(type, hasLocation = true, isVanillaHolder = true))
            assertFalse(OpenListener.isAllowedWorldContainerTop(type, hasLocation = false, isVanillaHolder = true))
            assertFalse(OpenListener.isAllowedWorldContainerTop(type, hasLocation = true, isVanillaHolder = false))
        }
        assertFalse(
            OpenListener.isAllowedWorldContainerTop(
                "SHULKER_BOX",
                hasLocation = true,
                isVanillaHolder = true,
                isShulkerSession = true,
            ),
        )
        assertFalse(OpenListener.isAllowedWorldContainerTop("WORKBENCH", hasLocation = true, isVanillaHolder = true))
        assertFalse(OpenListener.isAllowedWorldContainerTop("ENDER_CHEST", hasLocation = true, isVanillaHolder = true))
    }
}
