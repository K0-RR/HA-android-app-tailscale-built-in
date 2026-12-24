package io.homeassistant.companion.android.remoteaccess

/** Coarse lifecycle state of an [EmbeddedNode], independent of the provider's own state names. */
enum class RemoteAccessState {
    /** Not running. */
    STOPPED,

    /** The user has to sign in; [RemoteAccessStatus.authUrl] is where to do it. */
    LOGIN_REQUIRED,

    /** Signed in, but an administrator still has to approve the device. */
    APPROVAL_REQUIRED,

    /** Coming up. */
    STARTING,

    /** Connected and usable. */
    RUNNING,

    /** Something failed; [RemoteAccessStatus.error] says what. */
    ERROR,
}

/** Snapshot of an [EmbeddedNode] for the UI. */
data class RemoteAccessStatus(
    val state: RemoteAccessState = RemoteAccessState.STOPPED,
    /** Where the user signs in, when [state] is [RemoteAccessState.LOGIN_REQUIRED]. */
    val authUrl: String? = null,
    /** The node's addresses inside the network. */
    val addresses: List<String> = emptyList(),
    /** The node's fully qualified name inside the network. */
    val dnsName: String? = null,
    /** The network's name, when the provider has one. */
    val network: String? = null,
    /** The signed-in account, when known. */
    val loginName: String? = null,
    /** The last failure, when [state] is [RemoteAccessState.ERROR]. */
    val error: String? = null,
) {
    val isRunning: Boolean get() = state == RemoteAccessState.RUNNING
}
