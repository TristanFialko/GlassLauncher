package com.glasslauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomePinsTest {
    @Test fun normalizeKeepsInstalledUniquePinsInOrderAndWithinCapacity() {
        assertEquals(
            listOf("a", "b"),
            HomePins.normalize(listOf("a", "missing", "b", "a", "c"), setOf("a", "b", "c"), 2),
        )
    }

    @Test fun toggleAddsAndRemovesWithoutReorderingOtherPins() {
        val installed = setOf("a", "b", "c")
        assertEquals(listOf("a", "b", "c"), HomePins.toggle(listOf("a", "b"), "c", installed, 3))
        assertEquals(listOf("a", "c"), HomePins.toggle(listOf("a", "b", "c"), "b", installed, 3))
    }

    @Test fun toggleRejectsUnavailableAppsAndFullHome() {
        assertNull(HomePins.toggle(listOf("a"), "b", setOf("a", "b"), 1))
        assertNull(HomePins.toggle(emptyList(), "missing", setOf("a"), 3))
    }
}
