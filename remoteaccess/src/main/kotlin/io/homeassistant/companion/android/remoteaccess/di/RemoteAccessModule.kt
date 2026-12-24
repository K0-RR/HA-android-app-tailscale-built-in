package io.homeassistant.companion.android.remoteaccess.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.homeassistant.companion.android.remoteaccess.EmbeddedNode
import io.homeassistant.companion.android.remoteaccess.tailscale.TailscaleNode

@Module
@InstallIn(SingletonComponent::class)
internal interface RemoteAccessModule {
    @Binds
    fun bindEmbeddedNode(node: TailscaleNode): EmbeddedNode
}
