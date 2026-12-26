package io.homeassistant.companion.android.settings.remoteaccess

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import dagger.hilt.android.AndroidEntryPoint
import io.homeassistant.companion.android.common.compose.theme.HADimens
import io.homeassistant.companion.android.remoteaccess.RemoteAccessPanel
import io.homeassistant.companion.android.util.compose.HomeAssistantAppTheme

/**
 * Settings entry for the embedded overlay-network node.
 *
 * The fragment is only a host: the panel it shows is also reachable from onboarding, because a
 * first-time user away from home cannot get to settings before connecting to a server.
 */
@AndroidEntryPoint
class RemoteAccessSettingsFragment : Fragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        ComposeView(requireContext()).apply {
            setContent {
                HomeAssistantAppTheme {
                    RemoteAccessPanel(
                        modifier = Modifier.padding(top = HADimens.SPACE4, bottom = HADimens.SPACE6),
                    )
                }
            }
        }
}
