package io.wolftown.lauschig.ui.nav

import androidx.annotation.Keep
import kotlinx.serialization.Serializable

@Serializable data object Start
@Serializable data object Library
@Serializable data object Discover
@Serializable data object Search
@Serializable data class ItemDetail(val itemId: String)

/** What an entity page lists: everything of one author, narrator, series, genre or tag. */
enum class BrowseKind { AUTHOR, NARRATOR, SERIES, GENRE, TAG }

@Serializable data class Browse(val kind: BrowseKind, val name: String)
/** A cached ABS collection or playlist (by id). */
@Serializable data class Collection(val id: String)
@Serializable data object Player
/** Why the sign-in form is open. */
@Keep
enum class SetupMode {
    /** The first sign-in, or a re-auth of the active account. */
    SIGN_IN,

    /** One more account: the active one is set aside and stays signed in. */
    ADD_PROFILE,

    /** A forgotten PIN: exactly the account [Setup.serverId] signs in; that takes the protection off and goes into it. */
    UNLOCK,

    /** Nobody signs in: the active account gets other server addresses. */
    ADDRESSES,
}

/**
 * The sign-in form. Its [mode], and for [SetupMode.UNLOCK] whose form it is, are in the route, so they survive a rotation, a
 * process death and the way through the SSO browser.
 */
@Serializable data class Setup(val mode: SetupMode = SetupMode.SIGN_IN, val serverId: String? = null) {
    companion object {
        fun unlock(serverId: String) = Setup(SetupMode.UNLOCK, serverId)
    }
}
/** The few pages of the very first start, before the sign-in. */
@Serializable data object Welcome
/** „Wer hört zu?“: nobody is active, saved profiles are there. */
@Serializable data object ProfilePicker
@Serializable data object Settings
/** Tab order, visibility and start screen (Einstellungen → Darstellung → Navigation anpassen). */
@Serializable data object NavigationSettings
@Serializable data object Cleanup
@Serializable data object Downloads
@Serializable data object ConnectionStatus
/** „Fernseher einrichten“ (Settings): hands a TV a session of the signed-in account. Only reached from Settings, never by a link. */
@Serializable data object TvSetup
@Serializable data object ServerAdmin
/** Listening statistics (from Start and Settings). */
@Serializable data object Stats
/**
 * The listening log („Logbuch“): from the player, a title's page and its contents sheet filtered to [itemKey] (a playable
 * key); from the statistics and Settings unfiltered.
 */
@Serializable data class Logbook(val itemKey: String? = null)
/** Achievements („Erfolge“), from the statistics and from the notice on Start. */
@Serializable data object AchievementsPage
/** The year in review („Jahresrückblick“) of [year], a story over the whole window (from Stats and Start). */
@Serializable data class YearReviewPage(val year: Int)
