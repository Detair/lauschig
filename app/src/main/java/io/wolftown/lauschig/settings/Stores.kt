package io.wolftown.lauschig.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import io.wolftown.lauschig.diagnostics.Log

/**
 * For every store whose content the app can do without: a damaged file (power loss, full storage) starts empty, so the
 * defaults apply. Without a handler each read throws, and one during the start of the app ends it every time.
 */
internal fun emptyWhenDamaged(name: String) = ReplaceFileCorruptionHandler { e ->
    Log.w("Stores", "$name was damaged and starts empty", e)
    emptyPreferences()
}
