plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.aftercolour.lyra"
    compileSdk = libs.versions.target.android.sdk.get().toInt()
    buildToolsVersion = libs.versions.android.sdk.build.tools.get()

    defaultConfig {
        applicationId = "io.github.aftercolour.lyra"
        minSdk = libs.versions.min.android.sdk.get().toInt()
        targetSdk = libs.versions.target.android.sdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Until there is a release key, so that the build can be installed to try.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }
    java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
    packaging { jniLibs { useLegacyPackaging = true } }
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "x86_64") } }
}

dependencies {
    implementation(project(":wpeview"))
    implementation(libs.androidx.core.ktx)
    implementation("androidx.activity:activity-compose:${libs.versions.androidx.activity.get()}")
    implementation("androidx.compose.foundation:foundation:1.7.6")
    implementation("androidx.compose.animation:animation:1.7.6")
    implementation("androidx.compose.ui:ui:1.7.6")
    runtimeOnly(libs.openxr.loader)
}
