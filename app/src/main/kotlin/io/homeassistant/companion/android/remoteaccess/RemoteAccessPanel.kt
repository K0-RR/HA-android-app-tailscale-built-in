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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import io.homeassistant.companion.android.common.compose.composable.HATextField
import io.homeassistant.companion.android.common.compose.theme.HADimens
import io.homeassistant.companion.android.common.compose.theme.HATextStyle
import io.homeassistant.companion.android.common.compose.theme.LocalHAColorScheme

/** Where Home Assistant listens unless the server was configured otherwise. */
private const val DEFAULT_SERVER_PORT = 8123

/**
 * Runs the embedded overlay-network node: switches it on, names the device, walks through the
 * sign-in, and lists what else is on the network.
 *
 * It is reachable from settings and, deliberately, from onboarding: the server address cannot even
 * resolve until the node is up, so a first-time user away from home has no other way in.
 *
 * @param onUseAddress Called with a server URL chosen from the peer list. When null, the URL is
 *  copied to the clipboard instead, which is all the settings screen can usefully do with it.
 */
@Composable
internal fun RemoteAccessPanel(
    modifier: Modifier = Modifier,
    onUseAddress: ((String) -> Unit)? = null,
    viewModel: RemoteAccessViewModel = hiltViewModel(),
) {
    val provider by viewModel.provider.collectAsStateWithLifecycle()
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val hostname by viewModel.hostname.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    var showKeyField by remember { mutableStateOf(false) }

    // The peer list is a round trip into the node, so it is read when the node reports a new state
    // rather than on every status poll.
    LaunchedEffect(status.state) { viewModel.refreshPeers() }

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

        if (viewModel.providers.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HADimens.SPACE2),
            ) {
                viewModel.providers.forEach { option ->
                    HAPlainButton(
                        text = option.displayName,
                        onClick = { viewModel.selectProvider(option) },
                        variant = if (option == provider) ButtonVariant.PRIMARY else ButtonVariant.NEUTRAL,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // One action rather than a switch to hunt for: connecting is what the user came here to do,
        // and the label says which network it joins.
        if (enabled) {
            HAPlainButton(
                text = stringResource(commonR.string.remote_access_disconnect),
                onClick = { viewModel.setEnabled(false) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            HAAccentButton(
                text = stringResource(commonR.string.remote_access_use, provider.displayName),
                onClick = { viewModel.setEnabled(true) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        HATextField(
            value = hostname,
            onValueChange = viewModel::setHostname,
            label = { Text(stringResource(commonR.string.remote_access_hostname)) },
            placeholder = { Text(viewModel.defaultHostname) },
            // This is a hostname: autocorrect happily rewrites it into something else.
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            maxLines = 1,
        )

        if (enabled) {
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

            // A key signs in without a browser, which is the only option on a device with no one to
            // approve it. Tucked away, since the interactive flow is the one to reach for first —
            // except on a network that has no browser sign-in at all (no auth URL), where the key
            // is the only way in.
            val keyFieldVisible = showKeyField ||
                (status.state == RemoteAccessState.LOGIN_REQUIRED && status.authUrl == null)
            if (keyFieldVisible) {
                HATextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(commonR.string.remote_access_auth_key)) },
                    placeholder = { Text(stringResource(commonR.string.remote_access_auth_key_default)) },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    maxLines = 1,
                )
                HAPlainButton(
                    text = stringResource(commonR.string.remote_access_auth_key_action),
                    onClick = { viewModel.connectWithKey(key) },
                    enabled = key.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                HAPlainButton(
                    text = stringResource(commonR.string.remote_access_use_auth_key),
                    onClick = { showKeyField = true },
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

            if (peers.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(HADimens.SPACE1)) {
                    Text(
                        // Device names repeat between networks, so the network is named here.
                        text = status.network?.let { stringResource(commonR.string.remote_access_peers, it) }
                            ?: stringResource(commonR.string.remote_access_peers_unknown),
                        style = HATextStyle.BodyMedium,
                        color = LocalHAColorScheme.current.colorOnNeutralNormal,
                    )
                    peers.forEach { peer ->
                        HAPlainButton(
                            text = peerLabel(peer),
                            // Almost always the server is the Linux machine; the rest stay visible
                            // but dimmed so they are not picked by mistake.
                            enabled = serverUrl(peer) != null && isServerCandidate(peer),
                            onClick = {
                                val url = serverUrl(peer) ?: return@HAPlainButton
                                if (onUseAddress != null) onUseAddress(url) else context.copyAddress(url)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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

/**
 * What to point this app at for [peer], or null while it is unreachable. The port is Home
 * Assistant's default, and the field the address lands in is editable, so a server on another port
 * is one tap away from being corrected.
 */
private fun serverUrl(peer: RemoteAccessPeer): String? =
    if (peer.online) peer.reachableName?.let { "http://$it:$DEFAULT_SERVER_PORT" } else null

/** The device name plus its type, so an entry says what the machine is. */
private fun peerLabel(peer: RemoteAccessPeer): String =
    listOfNotNull(
        peer.displayName.ifEmpty { null },
        peer.os?.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() },
    ).joinToString(" · ")

/** Home Assistant itself runs on Linux; a device we know nothing about is not held against. */
private fun isServerCandidate(peer: RemoteAccessPeer): Boolean =
    peer.os.isNullOrEmpty() || peer.os.equals("linux", ignoreCase = true)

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
