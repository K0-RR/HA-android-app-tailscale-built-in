plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.homeassistant.android.common)
}

android {
    namespace = "io.homeassistant.companion.android.remoteaccess"
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.webkit)

    // The userspace overlay-network node, built by native/build-aar.sh. Never committed.
    implementation(files("libs/overlay.aar"))
}
