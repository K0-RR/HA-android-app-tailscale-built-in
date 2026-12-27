package io.homeassistant.companion.android.remoteaccess

import kotlinx.serialization.Serializable

/**
 * The bridge's status JSON. Kept separate from [RemoteAccessStatus] so the node's own state names
 * never leak into the rest of the app.
 */
@Serializable
internal data class RemoteAccessStatusWire(
    val state: String = "",
    val authUrl: String? = null,
    val ips: List<String> = emptyList(),
    val dnsName: String? = null,
    val tailnet: String? = null,
    val loginName: String? = null,
    val error: String? = null,
) {
    fun toStatus(): RemoteAccessStatus = RemoteAccessStatus(
        state = when (state) {
            "Running" -> RemoteAccessState.RUNNING
            "Starting" -> RemoteAccessState.STARTING
            "NeedsLogin" -> RemoteAccessState.LOGIN_REQUIRED
            "NeedsMachineAuth" -> RemoteAccessState.APPROVAL_REQUIRED
            else -> if (error.isNullOrEmpty()) RemoteAccessState.STOPPED else RemoteAccessState.ERROR
        },
        authUrl = authUrl.ifEmptyOrNull(),
        addresses = ips,
        // Tailscale reports fully qualified names with a trailing dot; nobody types that.
        dnsName = dnsName.ifEmptyOrNull()?.trimEnd('.'),
        network = tailnet.ifEmptyOrNull(),
        loginName = loginName.ifEmptyOrNull(),
        error = error.ifEmptyOrNull(),
    )

    private fun String?.ifEmptyOrNull(): String? = if (isNullOrEmpty()) null else this
}
