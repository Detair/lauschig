package io.wolftown.lauschig.ui.setup

/** The scheme in front of a server address field of the sign-in form: the person picks it, the field holds the rest. */
enum class AddressScheme(val prefix: String) {
    HTTP("http://"),
    HTTPS("https://"),
}

private val schemePrefix = Regex("^\\s*(https?)://", RegexOption.IGNORE_CASE)

/**
 * Splits what was typed or pasted into the scheme choice and the field text. A leading `http://` or `https://` (any case) moves
 * into the choice and the rest stays; without one the [current] choice and the text stay as they are. Another scheme
 * (`ftp://…`) stays in the text and ends as an invalid address when signing in.
 */
fun splitAddress(text: String, current: AddressScheme): Pair<AddressScheme, String> {
    val match = schemePrefix.find(text) ?: return current to text
    val scheme = if (match.groupValues[1].equals("https", ignoreCase = true)) AddressScheme.HTTPS else AddressScheme.HTTP
    return scheme to text.substring(match.range.last + 1)
}
