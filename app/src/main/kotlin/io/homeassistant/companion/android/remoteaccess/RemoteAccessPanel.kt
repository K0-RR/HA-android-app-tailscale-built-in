package io.homeassistant.companion.android.remoteaccess

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.homeassistant.companion.android.common.R as commonR
import io.homeassistant.companion.android.common.compose.composable.ButtonVariant
import io.homeassistant.companion.android.common.compose.composable.HAAccentButton
import io.homeassistant.companion.android.common.compose.composable.HAPlainButton
import io.homeassistant.companion.android.common.compose.composable.HASwitch
import io.homeassistant.companion.android.common.compose.composable.HATextField
import io.homeassistant.companion.android.common.compose.theme.HADimens
import io.homeassistant.companion.android.common.compose.theme.HATextStyle
import io.homeassistant.companion.android.common.compose.theme.LocalHAColorScheme

/**
 * Runs the embedded overlay-network node: switches it on, names the device, walks through the
 * sign-in, and shows the address this device answers on.
 *
 * It is reachable from settings and, deliberately, from onboarding: the server address cannot even
 * resolve until the node is up, so a first-time user away from home has no other way in.
 */
@Composable
internal fun RemoteAccessPanel(
    modifier: Modifier = Modifier,
    viewModel: RemoteAccessViewModel = hiltViewModel(),
) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val hostname by viewModel.hostname.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HADimens.SPACE4),
        verticalArrangement = Arrangement.spacedBy(HADimens.SPACE4),
    ) {
        Text(
            text = stringResource(commonR.string.remote_access_summary),
            style = HATextStyle.BodyMedium,
            color = LocalHAColorScheme.current.colorOnNeutralNormal,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(commonR.string.remote_access),
                style = HATextStyle.Body,
                modifier = Modifier.weight(1f),
            )
            HASwitch(checked = enabled, onCheckedChange = viewModel::setEnabled)
        }

        if (enabled) {
            HATextField(
                value = hostname,
                onValueChange = viewModel::setHostname,
                label = { Text(stringResource(commonR.string.remote_access_hostname)) },
                placeholder = { Text(stringResource(commonR.string.remote_access_hostname_default)) },
                // This is a hostname: autocorrect happily rewrites it into something else.
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                maxLines = 1,
            )
            Text(
                text = stateText(status),
                style = HATextStyle.BodyMedium,
                color = if (status.state == RemoteAccessState.ERROR) {
                    LocalHAColorScheme.current.colorBorderDangerNormal
                } else {
                    LocalHAColorScheme.current.colorOnNeutralNormal
                },
            )
            status.authUrl?.let { authUrl ->
                HAAccentButton(
                    text = stringResource(commonR.string.remote_access_sign_in),
                    onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, authUrl.toUri())) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            address(status)?.let { nodeAddress ->
                Column(verticalArrangement = Arrangement.spacedBy(HADimens.SPACE1)) {
                    Text(
                        text = stringResource(commonR.string.remote_access_address),
                        style = HATextStyle.BodyMedium,
                        color = LocalHAColorScheme.current.colorOnNeutralNormal,
                    )
                    HAPlainButton(
                        text = nodeAddress,
                        onClick = { context.copyAddress(nodeAddress) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            HAPlainButton(
                text = stringResource(commonR.string.remote_access_logout),
                onClick = viewModel::logout,
                variant = ButtonVariant.DANGER,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The address this device answers on, once the node is up. */
private fun address(status: RemoteAccessStatus): String? = status.dnsName ?: status.addresses.firstOrNull()

private fun Context.copyAddress(address: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(address, address))
    Toast.makeText(this, getString(commonR.string.remote_access_address_copied, address), Toast.LENGTH_SHORT).show()
}

@Composable
private fun stateText(status: RemoteAccessStatus): String = when (status.state) {
    RemoteAccessState.STOPPED -> stringResource(commonR.string.remote_access_state_stopped)
    RemoteAccessState.LOGIN_REQUIRED -> stringResource(commonR.string.remote_access_state_login_required)
    RemoteAccessState.APPROVAL_REQUIRED -> stringResource(commonR.string.remote_access_state_approval_required)
    RemoteAccessState.STARTING -> stringResource(commonR.string.remote_access_state_starting)
    RemoteAccessState.RUNNING -> stringResource(commonR.string.remote_access_state_running)
    RemoteAccessState.ERROR -> stringResource(commonR.string.remote_access_state_error, status.error.orEmpty())
}
