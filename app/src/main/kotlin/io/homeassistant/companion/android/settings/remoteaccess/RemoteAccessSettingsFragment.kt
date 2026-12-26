package io.homeassistant.companion.android.settings.remoteaccess

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import dagger.hilt.android.AndroidEntryPoint
import io.homeassistant.companion.android.R
import io.homeassistant.companion.android.common.R as commonR
import io.homeassistant.companion.android.remoteaccess.RemoteAccessManager
import io.homeassistant.companion.android.remoteaccess.RemoteAccessState
import io.homeassistant.companion.android.remoteaccess.RemoteAccessStatus
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Settings for the embedded overlay-network node: turn it on, name it, watch its state, and
 * complete a sign-in or sign-out.
 */
@AndroidEntryPoint
class RemoteAccessSettingsFragment : PreferenceFragmentCompat() {

    @Inject
    lateinit var remoteAccessManager: RemoteAccessManager

    private var signInUrl: String? = null
    private var nodeAddress: String? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.remote_access, rootKey)

        findPreference<SwitchPreference>(KEY_ENABLED)?.let { enabled ->
            enabled.isChecked = remoteAccessManager.isEnabled
            enabled.setOnPreferenceChangeListener { _, value ->
                remoteAccessManager.setEnabled(value as Boolean)
                true
            }
        }

        findPreference<EditTextPreference>(KEY_HOSTNAME)?.let { hostname ->
            hostname.text = remoteAccessManager.hostname
            updateHostnameSummary(hostname, remoteAccessManager.hostname)
            hostname.setOnPreferenceChangeListener { preference, value ->
                val text = value as String
                remoteAccessManager.setHostname(text)
                updateHostnameSummary(preference as EditTextPreference, text)
                true
            }
        }

        findPreference<Preference>(KEY_SIGN_IN)?.setOnPreferenceClickListener {
            signInUrl?.let { startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) }
            true
        }

        findPreference<Preference>(KEY_ADDRESS)?.setOnPreferenceClickListener {
            copyAddress()
            true
        }

        findPreference<Preference>(KEY_LOGOUT)?.setOnPreferenceClickListener {
            remoteAccessManager.logout()
            true
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                remoteAccessManager.status.collect { updateStatus(it) }
            }
        }
    }

    private fun updateHostnameSummary(preference: EditTextPreference, hostname: String) {
        preference.summary = hostname.ifBlank { getString(commonR.string.remote_access_hostname_default) }
    }

    private fun updateStatus(status: RemoteAccessStatus) {
        signInUrl = status.authUrl
        findPreference<Preference>(KEY_STATUS)?.summary = when (status.state) {
            RemoteAccessState.RUNNING -> getString(commonR.string.remote_access_state_running)
            RemoteAccessState.STARTING -> getString(commonR.string.remote_access_state_starting)
            RemoteAccessState.LOGIN_REQUIRED -> getString(commonR.string.remote_access_state_login_required)
            RemoteAccessState.APPROVAL_REQUIRED -> getString(commonR.string.remote_access_state_approval_required)
            RemoteAccessState.ERROR -> getString(commonR.string.remote_access_state_error, status.error.orEmpty())
            RemoteAccessState.STOPPED -> getString(commonR.string.remote_access_state_stopped)
        }
        findPreference<Preference>(KEY_SIGN_IN)?.isVisible = status.authUrl != null
        nodeAddress = status.dnsName ?: status.addresses.firstOrNull()
        findPreference<Preference>(KEY_ADDRESS)?.let {
            it.isVisible = nodeAddress != null
            it.summary = nodeAddress
        }
    }

    /**
     * The address is long and nobody should retype it. It is this device's own tailnet name, so the
     * user can see the shape of the address their server has to be reached at.
     */
    private fun copyAddress() {
        val address = nodeAddress ?: return
        val clipboard = requireContext().getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(commonR.string.remote_access_address), address))
        Toast.makeText(requireContext(), getString(commonR.string.remote_access_address_copied, address), Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val KEY_ENABLED = "remote_access_enabled"
        const val KEY_HOSTNAME = "remote_access_hostname"
        const val KEY_STATUS = "remote_access_status"
        const val KEY_ADDRESS = "remote_access_address"
        const val KEY_SIGN_IN = "remote_access_sign_in"
        const val KEY_LOGOUT = "remote_access_logout"
    }
}
