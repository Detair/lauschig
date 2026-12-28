package io.wolftown.lauschig.tv

import android.content.Context
import android.content.Intent

/**
 * The request [incoming] that reached MainActivity on a television, addressed to [TvActivity] instead: action, data with
 * its type, categories, extras and clip data, so voice, player and launcher requests arrive unchanged. Of the flags only the
 * URI grants are kept, which go with the clip data; the others describe how the first activity was started (new task,
 * brought to front) and are the system's to set again.
 */
internal fun tvForwardIntent(context: Context, incoming: Intent): Intent =
    Intent(context, TvActivity::class.java).apply {
        action = incoming.action
        setDataAndType(incoming.data, incoming.type)
        incoming.categories?.forEach(::addCategory)
        incoming.extras?.let(::putExtras)
        clipData = incoming.clipData
        addFlags(incoming.flags and URI_GRANTS)
    }

private const val URI_GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
