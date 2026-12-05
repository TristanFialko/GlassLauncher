package com.glasslauncher

/** Pure pin-list rules shared by Home, All Apps and persistence. */
object HomePins {
    fun normalize(ids: Iterable<String>, installed: Set<String>, capacity: Int): List<String> =
        ids.filter { it.isNotBlank() && it in installed }.distinct().take(capacity.coerceAtLeast(0))

    /** Returns the updated list, or null when the app is unavailable or the Home has no free slot. */
    fun toggle(ids: List<String>, packageName: String, installed: Set<String>, capacity: Int): List<String>? {
        if (packageName !in installed || capacity < 0) return null
        val current = normalize(ids, installed, capacity)
        if (packageName in current) return current.filterNot { it == packageName }
        if (current.size >= capacity) return null
        return current + packageName
    }
}
