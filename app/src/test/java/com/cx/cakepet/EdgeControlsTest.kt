package com.cx.cakepet

import org.junit.Assert.*
import org.junit.Test

class EdgeControlsTest {
    @Test fun foodFollowsTheOwnerWhenShowingOneOrAll() {
        val roles = setOf("one", "two")
        val hidden = EdgeControls(hiddenRoles = roles)
        assertFalse(hidden.canSpawn("one"))
        val partial = hidden.showRole("one", roles)
        assertTrue(partial.canSpawn("one"))
        assertFalse(partial.canSpawn("two"))
        assertFalse(partial.copy(pauseRefresh = true).canSpawn("one"))
        assertFalse(partial.copy(quiet = true).canSpawn("one"))
        assertTrue(partial.showRole("two", roles).canSpawn("two"))
    }

    @Test fun dimRestoresTheCurrentRoleOpacity() {
        val dim = EdgeControls(dim = true)
        assertEquals(0.35f, dim.opacity(0.7f), 0f)
        assertEquals(0.8f, dim.copy(dim = false).opacity(0.8f), 0f)
    }

    @Test fun appearanceChangesOnlySelectedTargetsAndUsesCurrentSettings() {
        val food = EdgeControls().resize(false, true, EdgeControls.Size.CUSTOM, 75).toggleDim(false, true)
        assertEquals(1.2f, food.scale(1.2f, 1.4f), 0.001f)
        assertEquals(1.5f, food.foodScale(2f, 1.4f), 0.001f)
        assertEquals(0.7f, food.opacity(0.7f), 0f)
        assertEquals(0.35f, food.foodOpacity(0.7f), 0f)
        val both = food.toggleDim(true, true).resize(true, true, EdgeControls.Size.CUSTOM, 50)
        assertTrue(both.dim && both.foodDim)
        assertEquals(0.6f, both.scale(1.2f, 1.4f), 0.001f)
        assertEquals(1f, both.foodScale(2f, 1.4f), 0.001f)
        assertEquals(EdgeControls(), both.toggleDim(true, true).resize(true, true, EdgeControls.Size.ROLE))
    }

    @Test fun quietPreservesIndependentRestrictions() {
        val before = EdgeControls(pauseRefresh = true, hideThinking = true, passThrough = true)
        val quiet = before.copy(quiet = true)
        assertTrue(quiet.blockRefresh)
        assertFalse(quiet.allowForage(true))
        assertFalse(quiet.showThinking(true))
        val after = quiet.copy(quiet = false)
        assertEquals(before, after)
        assertTrue(after.allowForage(true))
        assertFalse(after.allowForage(false))
        assertTrue(after.blockRefresh)
        assertFalse(after.showThinking(true))
    }

    @Test fun forageAndRefreshAreIndependentAndNeverEnableDisabledRoles() {
        val paused = EdgeControls(pauseForage = true)
        assertFalse(paused.blockRefresh)
        assertFalse(paused.allowForage(true))
        assertFalse(paused.showThinking(false))
        val restored = paused.copy(pauseForage = false)
        assertFalse(restored.allowForage(false))
        assertTrue(restored.allowForage(true))
        assertTrue(restored.copy(quiet = true).blockRefresh)
    }

    @Test fun restoreReadsCurrentSizeAndSmallNeverEnlarges() {
        val small = EdgeControls(size = EdgeControls.Size.SMALL)
        assertEquals(0.4f, small.scale(0.4f, 1.4f), 0f)
        assertEquals(0.7f, small.scale(2.2f, 1.4f), 0f)
        assertEquals(1.4f, small.copy(size = EdgeControls.Size.DEFAULT).scale(2.2f, 1.4f), 0f)
        assertEquals(2.4f, small.copy(size = EdgeControls.Size.ROLE).scale(2.4f, 1.4f), 0f)
    }

    @Test fun handleFollowsNearestSideAndRelativeHeightAfterRotation() {
        val dock = EdgeDock().moved(false, 300, 1200)
        assertFalse(dock.right)
        assertEquals(100, dock.top(400))
        assertEquals(400, dock.moved(true, 600, 400).top(400))
        assertEquals(0, dock.moved(false, -10, 400).top(400))
        assertEquals(0, dock.top(0))
        assertEquals(100, dock.moved(true, 0, 0).top(400))
    }

    @Test fun showOneDoesNotRevealOtherRolesOrResumeMovement() {
        val active = setOf("one", "two")
        val allHidden = EdgeControls(hiddenRoles = active, pauseMotion = true)
        assertFalse(allHidden.blockRefresh)
        val one = allHidden.showRole("one", active)
        assertFalse(one.isHidden("one"))
        assertTrue(one.isHidden("two"))
        assertFalse(one.allowMotion(true))
        assertFalse(one.allowForage(true, "one"))
        val resumed = one.copy(pauseMotion = false)
        assertTrue(resumed.allowForage(true, "one"))
        assertFalse(resumed.allowForage(true, "two"))
        assertFalse(resumed.allowMotion(false))
    }

    @Test fun showingOneDuringQuietLeavesOthersHidden() {
        val active = setOf("one", "two")
        val quiet = EdgeControls(quiet = true, passThrough = true)
        val partial = quiet.showRole("one", active)
        assertFalse(partial.quiet)
        assertTrue(partial.passThrough)
        assertEquals(setOf("two"), partial.hiddenRoles)
        assertTrue(partial.showRole("two", active).hiddenRoles.isEmpty())
    }
}
