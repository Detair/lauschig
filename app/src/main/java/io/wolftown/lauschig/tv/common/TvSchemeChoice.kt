package io.wolftown.lauschig.tv.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.tv.material3.Button
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.ui.setup.AddressScheme

/**
 * The choice of http or https in front of an address field, for the remote: one button per scheme, the chosen one filled. Left and
 * right move between them, OK takes the focused one. The row is [tag]; its buttons are `[tag]_http` and `[tag]_https`.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvSchemeChoice(scheme: AddressScheme, onScheme: (AddressScheme) -> Unit, tag: String, modifier: Modifier = Modifier) {
    val requesters = remember { AddressScheme.entries.associateWith { FocusRequester() } }
    // Coming from the field below or above, the focus lands on the chosen scheme, not on whichever button is nearest.
    Row(
        modifier.focusProperties { enter = { requesters.getValue(scheme) } }.focusGroup().testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AddressScheme.entries.forEach { option ->
            val buttonModifier = Modifier.focusRequester(requesters.getValue(option)).testTag("${tag}_${option.name.lowercase()}")
            if (option == scheme) {
                Button(onClick = { onScheme(option) }, modifier = buttonModifier) { Text(option.prefix) }
            } else {
                OutlinedButton(onClick = { onScheme(option) }, modifier = buttonModifier) { Text(option.prefix) }
            }
        }
    }
}
