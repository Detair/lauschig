package io.wolftown.lauschig

import android.content.Context
import android.content.Intent
import io.wolftown.lauschig.device.isTelevision
import io.wolftown.lauschig.tv.TvActivity

/**
 * Where "open the player" leads (the media session, the now-playing card): on a television the TV interface, as the phone
 * interface cannot be used with a remote; elsewhere the phone interface.
 */
fun playerScreenIntent(context: Context): Intent {
    val target = if (context.isTelevision()) TvActivity::class.java else MainActivity::class.java
    return Intent(context, target).putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_PLAYER)
}
