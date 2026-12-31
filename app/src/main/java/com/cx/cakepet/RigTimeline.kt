package com.cx.cakepet

/**
 * Only the picture is sampled. Playback, physics, frame offsets and events always
 * use the original key index and actual delay (including random intervals).
 * The profile values come from RolePackage.Playback in rig/Package.cs.
 */
internal object RigTimeline {
    const val KEY = 1
    const val TWEEN = 2
    const val LIVE = 3
    const val STRIDE = 4
    const val PROCEDURAL = 5

    // Distinct visual samples per authored key. Hold the endpoint for long
    // delays. A short blink or a roll must still expose every authored key.
    fun count(profile: Int, index: Int, duration: Int): Int = when (profile) {
        STRIDE -> ((duration.coerceIn(1, 240) + 39) / 40).coerceAtLeast(2)
        TWEEN -> if (index == 0 || duration < 85) 1 else if (duration < 145) 2 else 3
        else -> 1
    }

    fun slot(profile: Int, index: Int, age: Long, delay: Long, duration: Int): Int {
        if (profile == LIVE) return (age / 50L).toInt()
        val n = count(profile, index, duration)
        if (n == 1) return 0
        val window = if (profile == STRIDE) delay else minOf(delay, 160L)
        return (age.coerceIn(0L, window) * n / window.coerceAtLeast(1)).toInt().coerceAtMost(n-1)
    }

    fun sampleAge(profile: Int, index: Int, slot: Int, duration: Int): Int {
        val n = count(profile, index, duration)
        return when {
            profile == STRIDE -> slot * duration / n
            slot == n - 1 -> duration
            else -> (slot + 1) * minOf(duration, 160) / n
        }
    }
}
