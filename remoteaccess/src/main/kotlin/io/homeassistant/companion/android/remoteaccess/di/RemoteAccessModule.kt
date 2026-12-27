package io.homeassistant.companion.android.remoteaccess.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.homeassistant.companion.android.remoteaccess.EmbeddedNode
import io.homeassistant.companion.android.remoteaccess.netbird.NetbirdNode
import io.homeassistant.companion.android.remoteaccess.tailscale.TailscaleNode

@Module
@InstallIn(SingletonComponent::class)
internal interface RemoteAccessModule {
    @Binds
    @IntoSet
    fun bindTailscaleNode(node: TailscaleNode): EmbeddedNode

    @Binds
    @IntoSet
    fun bindNetbirdNode(node: NetbirdNode): EmbeddedNode
}
