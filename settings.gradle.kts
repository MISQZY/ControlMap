pluginManagement {
    val shadowjarVersion = providers.gradleProperty("shadowjar_version").get()
    val pluginLombokVersion = providers.gradleProperty("plugin_lombok_version").get()

    repositories {
        gradlePluginPortal()
        mavenCentral()
    }

    plugins {
        id("com.gradleup.shadow") version shadowjarVersion
        id("io.freefair.lombok") version pluginLombokVersion
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = providers.gradleProperty("project_name").get()

include(
    "core",
    "source-towny",
    "source-poi",
    "source-worldguard",
    "source-warps",
    "source-shops",
    "source-banners",
    "source-skyblock",
    "source-griefprevention",
    "source-lands",
    "source-husktowns",
    "source-factions",
    "source-plotsquared",
    "map-bluemap",
    "map-squaremap",
    "map-pl3xmap",
    "map-dynmap",
    "plugin"
)
