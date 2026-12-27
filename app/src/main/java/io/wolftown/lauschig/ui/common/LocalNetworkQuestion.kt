package io.wolftown.lauschig.ui.common

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import io.wolftown.lauschig.R
import io.wolftown.lauschig.connection.AndroidLocalNetworkPermission

/**
 * Asks Android for the local network and then calls [onAnswered], whatever the answer was. With [orSettings], for a button
 * the person pressed: if Android does not ask any more, the app's page in the system settings opens instead.
 */
@Composable
fun rememberLocalNetworkRequest(orSettings: Boolean = false, onAnswered: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val answered by rememberUpdatedState(onAnswered)
    // Before a request false means "never asked" or "no more questions"; if it is still false after a no, Android did not ask.
    var explainedBefore by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && orSettings && !explainedBefore && !context.mayExplainLocalNetwork()) context.openAppSettings()
        answered()
    }
    return {
        if (Build.VERSION.SDK_INT >= AndroidLocalNetworkPermission.FIRST_SDK) {
            explainedBefore = context.mayExplainLocalNetwork()
            launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            answered()
        }
    }
}

/** Says why, before Android's own question, whose words ("nearby devices") do not tell what it is for. */
@Composable
fun LocalNetworkQuestion(onAnswered: () -> Unit, orSettings: Boolean = false) {
    val request = rememberLocalNetworkRequest(orSettings, onAnswered)
    AlertDialog(
        onDismissRequest = onAnswered,
        title = { Text(stringResource(R.string.local_network_title)) },
        text = { Text(stringResource(R.string.local_network_message)) },
        confirmButton = { TextButton(onClick = request, modifier = Modifier.testTag("localNetworkContinue")) { Text(stringResource(R.string.local_network_continue)) } },
        dismissButton = { TextButton(onClick = onAnswered, modifier = Modifier.testTag("localNetworkLater")) { Text(stringResource(R.string.local_network_later)) } },
    )
}

private fun Context.mayExplainLocalNetwork(): Boolean =
    Build.VERSION.SDK_INT >= AndroidLocalNetworkPermission.FIRST_SDK &&
        activity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.ACCESS_LOCAL_NETWORK) } == true

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** The app's page in the system settings, where a refused permission can still be given. */
fun Context.openAppSettings() {
    try {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    } catch (_: ActivityNotFoundException) {
        // Some TVs have no such page; the text next to the button says what is missing.
    }
}
