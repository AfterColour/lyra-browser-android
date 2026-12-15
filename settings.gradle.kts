pluginManagement {
    repositories { gradlePluginPortal(); google(); mavenCentral() }
}

// WPEView, the Android view of our WebKit, is built from a checkout of wpe-android that holds the
// engine's libraries (its tools/scripts/bootstrap.py puts them there): -PwpeAndroidDir=<path>.
val wpeAndroidDir = File(providers.gradleProperty("wpeAndroidDir").orNull
    ?: "${System.getProperty("user.home")}/src/wpe-android")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
    versionCatalogs { create("libs") { from(files(File(wpeAndroidDir, "gradle/libs.versions.toml"))) } }
}

rootProject.name = "lyra-browser-android"
include(":app", ":wpeview")
project(":wpeview").projectDir = File(wpeAndroidDir, "wpeview")
