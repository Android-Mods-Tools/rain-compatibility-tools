pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://api.xposed.info/")
        maven { url = uri("https://raw.githubusercontent.com/Android-Mods-Tools/xposed-runtime-kit/maven") }
    }
}
rootProject.name = "RainCompatibilityTools"
include(":app")
