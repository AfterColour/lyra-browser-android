import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("org.jetbrains.kotlin.plugin.compose")
}

// The key of the releases stays outside the repository: -PlyraSigning=<file> names a properties file
// with storeFile, storePassword, keyAlias and keyPassword.
val signing = providers.gradleProperty("lyraSigning").orNull?.let { path ->
    Properties().apply { File(path).inputStream().use(::load) }
}

// The client id of Lyra at Google, for the synchronization, stays there too: -PlyraGoogle=<file> names the JSON file that Google
// gives for a "Desktop app". Without it Lyra offers a server of the user's own only.
val google = providers.gradleProperty("lyraGoogle").orNull?.let { path ->
    (groovy.json.JsonSlurper().parse(File(path)) as Map<*, *>)["installed"] as Map<*, *>
}
require(signing == null || google != null) { "A release needs -PlyraGoogle" }

// -Pabi=arm64-v8a builds for that processor only, and leaves the media plugins of the others out.
val abis = listOf("arm64-v8a", "x86_64")
val wantedAbis = providers.gradleProperty("abi").orNull?.split(",") ?: abis

// The plugins of GStreamer that pages can use. It comes with twice as many, for television, film equipment and effects. The first
// page after an update waits until all of them are copied and loaded once, and each is one more reader of untrusted files.
val mediaPlugins = """
    coreelements typefindfunctions playback app mse gio encoding transcode autoconvert autodetect switchbin insertbin inter
    isomp4 matroska ogg wavparse aiff avi flv asf mpegtsdemux mpegtsmux mpegpsdemux id3demux id3tag apetag icydemux xingmux
    androidmedia libav vpx svtav1 openh264 opus opusparse vorbis theora flac mpg123 voaacenc lame alaw mulaw adpcmdec wavpack
    speex amrnb amrwbdec sbc videoparsersbad audioparsers codecalpha alphacolor codectimestamper rawparse jpeg jpegformat png
    closedcaption subparse subenc
    aaudio opensles audioconvert audioresample audiorate audiomixer audiomixmatrix audiobuffersplit audiofx audiotestsrc interleave
    level soundtouch volume
    opengl videoconvertscale videorate videocrop videobox videofilter videotestsrc deinterlace compositor imagefreeze
""".split(Regex("\\s+")).filter(String::isNotEmpty).map { "libgst$it.so" }.toSet()
val unusedMediaPlugins = project(":wpeview").file("src/main/assets/gstreamer-1.0").walk().filter(File::isFile).map(File::getName)
    .toSet() - mediaPlugins

android {
    namespace = "io.github.aftercolour.lyra"
    compileSdk = libs.versions.target.android.sdk.get().toInt()
    buildToolsVersion = libs.versions.android.sdk.build.tools.get()

    defaultConfig {
        applicationId = "io.github.aftercolour.lyra"
        minSdk = libs.versions.min.android.sdk.get().toInt()
        targetSdk = libs.versions.target.android.sdk.get().toInt()
        versionCode = 21
        versionName = "0.8.1"
        // What the installed Lyra reads about new versions, written by tools/update.py. -PupdateUrl=<address> is for tests.
        val updateUrl = providers.gradleProperty("updateUrl")
            .getOrElse("https://raw.githubusercontent.com/AfterColour/lyra-browser-android/main/update.json")
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
        // -PsyncServer=http://127.0.0.1:8795 is for tests of the synchronization without Google.
        val syncServer = providers.gradleProperty("syncServer").getOrElse("")
        require(syncServer.isEmpty() || syncServer.startsWith("http://127.0.0.1:"))
        buildConfigField("String", "SYNC_SERVER", "\"$syncServer\"")
        buildConfigField("String", "GOOGLE_ID", "\"${google?.get("client_id") ?: ""}\"")
        buildConfigField("String", "GOOGLE_SECRET", "\"${google?.get("client_secret") ?: ""}\"")
        manifestPlaceholders["cleartext"] = syncServer.isNotEmpty()
        if (syncServer.isNotEmpty()) sourceSets["main"].java.srcDir("src/synctest/java")
    }

    signingConfigs {
        if (signing != null) create("release") {
            storeFile = File(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // -Pprofiling keeps the names of all methods, for tools/profile.sh.
            isMinifyEnabled = !providers.gradleProperty("profiling").isPresent
            isShrinkResources = isMinifyEnabled
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without the key the build can still be installed to try, but does not update a released Lyra.
            signingConfig = signingConfigs.getByName(if (signing != null) "release" else "debug")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
    // The AC-3 and DTS decoders of GStreamer are under the GPL, which does not go together with Lyra's license.
    // libltc reads time codes of film equipment, which no page needs, and is under the LGPL 3.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += listOf("**/liba52.so", "**/libdca.so", "**/libltc.so")
        }
    }
    androidResources { ignoreAssetsPatterns += unusedMediaPlugins.map { "!$it" } + (abis - wantedAbis).map { "!$it" } }
    splits { abi { isEnable = true; reset(); include(*wantedAbis.toTypedArray()) } }
}

// WireGuard itself, out of WireGuard's library for Android. The rest of the library is not in Lyra.
val wireGuard: Configuration by configurations.creating { isTransitive = false }
val takeWireGuard = tasks.register<Sync>("takeWireGuard") {
    from({ zipTree(wireGuard.singleFile) }) {
        include("jni/*/libwg-go.so")
        eachFile { path = path.removePrefix("jni/") }
    }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("wireguard"))
}
android.sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("wireguard"))
tasks.named("preBuild") { dependsOn(takeWireGuard) }

dependencies {
    wireGuard("com.wireguard.android:tunnel:1.0.20260102@aar")
    implementation(project(":wpeview"))
    implementation(libs.androidx.core.ktx)
    implementation("androidx.activity:activity-compose:${libs.versions.androidx.activity.get()}")
    implementation("androidx.compose.foundation:foundation:1.7.6")
    implementation("androidx.compose.animation:animation:1.7.6")
    implementation("androidx.compose.ui:ui:1.7.6")
    // Reads and draws the code with which a device joins the synchronization.
    implementation("com.google.zxing:core:3.5.3")
    runtimeOnly(libs.openxr.loader)
}
