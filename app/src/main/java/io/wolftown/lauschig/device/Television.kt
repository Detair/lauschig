package io.wolftown.lauschig.device

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * A television: the UI mode says so, or the device runs the TV launcher. The second covers boxes and projectors that
 * report a normal UI mode but have no touchscreen and only a remote.
 */
fun Context.isTelevision(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
