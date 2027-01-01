package com.cx.cakepet

import org.junit.Assert.*
import org.junit.Test

class EdgeControlsTest {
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
}
