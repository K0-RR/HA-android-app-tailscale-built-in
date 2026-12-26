plugins {
    alias(libs.plugins.homeassistant.android.application)
    alias(libs.plugins.homeassistant.android.flavor)
    alias(libs.plugins.homeassistant.android.dependencies)
    alias(libs.plugins.kotlin.parcelize)
}

android {
    useLibrary("android.car")

    defaultConfig {
        manifestPlaceholders["sentryRelease"] = "$applicationId@$versionName"
        manifestPlaceholders["sentryDsn"] = System.getenv("SENTRY_DSN") ?: ""

        testInstrumentationRunner = "io.homeassistant.companion.android.util.HAAndroidJUnitRunner"

        bundle {
            language {
                // We want to keep the translations in the final AAB for all the language
                enableSplit = false
            }
        }
    }

    // Fork builds must not collide with the F-Droid (`minimal`) or Play (`full`) packages, which
    // share the upstream application id.
    productFlavors {
        getByName("minimal") { applicationIdSuffix = ".minimal.fork" }
        getByName("full") { applicationIdSuffix = ".fork" }
    }

    buildTypes {
        debug {
            // See https://developer.android.com/ndk/guides/hwasan
            packaging {
                jniLibs {
                    useLegacyPackaging = true
                }
            }
        }
    }

    lint {
        // Until we fully migrate to Material3 this lint issue is too verbose https://github.com/home-assistant/android/issues/5420
        disable += listOf("UsingMaterialAndMaterial3Libraries")
    }
}

aboutLibraries {
    collect {
        // Third-party assets that are not Gradle dependencies (e.g. the Assist listening chime)
        configPath = rootProject.file("config/aboutlibraries")
    }
}

dependencies {
    // Most of the dependencies are coming from the convention plugin to avoid duplication with `:automotive` module.
    "fullImplementation"(libs.car.projected)
    ksp(project(":provides-sensor-processor"))

    // Fork: the embedded overlay-network node and its loopback proxies.
    implementation(project(":remoteaccess"))
}
