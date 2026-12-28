package io.wolftown.lauschig.whatsnew

import androidx.annotation.ArrayRes
import io.wolftown.lauschig.R

/** One version's "Was ist neu": short, user-facing lines as a string array (German in values-de, English fallback). */
data class Release(val versionCode: Int, val versionName: String, @ArrayRes val notes: Int)

/** Every release with notes, newest first. A new version adds its entry on top (a test checks the current one has notes). */
val WHATS_NEW: List<Release> = listOf(
    Release(13, "0.10.0", R.array.whatsnew_0_10_0),
    Release(12, "0.9.0", R.array.whatsnew_0_9_0),
    Release(11, "0.8.0", R.array.whatsnew_0_8_0),
    Release(10, "0.7.0", R.array.whatsnew_0_7_0),
    Release(9, "0.6.1", R.array.whatsnew_0_6_1),
    Release(8, "0.6.0", R.array.whatsnew_0_6_0),
    Release(7, "0.5.2", R.array.whatsnew_0_5_2),
    Release(6, "0.5.1", R.array.whatsnew_0_5_1),
    Release(5, "0.5.0", R.array.whatsnew_0_5_0),
    Release(4, "0.4.0", R.array.whatsnew_0_4_0),
    Release(3, "0.3.0", R.array.whatsnew_0_3_0),
    Release(2, "0.2.0", R.array.whatsnew_0_2_0),
)

/** The last version before "Was ist neu" existed: an update without a stored version came from it. */
const val VERSION_BEFORE_WHATS_NEW = 1

/**
 * The releases to show after a start: none on a first install ([lastSeen] null and the package never [updated]);
 * after an update every release newer than [lastSeen] up to [current], newest first; none when up to date or
 * downgraded. Pure, for tests.
 */
fun releasesToShow(lastSeen: Int?, current: Int, updated: Boolean, releases: List<Release>): List<Release> {
    val since = lastSeen ?: if (updated) VERSION_BEFORE_WHATS_NEW else return emptyList()
    return releases.filter { it.versionCode in (since + 1)..current }.sortedByDescending { it.versionCode }
}
