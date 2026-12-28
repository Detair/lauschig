package io.wolftown.lauschig.tv.common

/**
 * A plain flag, read and written outside of snapshots: for what a composition decides about an element that is just leaving
 * (afterwards its focus is already gone), and for what is only read once.
 */
internal class Flag {
    var set = false

    /** Whether it was set; it no longer is. */
    fun take(): Boolean = set.also { set = false }
}
