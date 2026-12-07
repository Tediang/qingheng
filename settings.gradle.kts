pluginManagement {
    val localMavenRepo = providers.gradleProperty("localMavenRepo").orNull
    repositories {
        localMavenRepo?.let { maven { url = uri(it) } }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    val localMavenRepo = providers.gradleProperty("localMavenRepo").orNull
    repositories {
        localMavenRepo?.let { maven { url = uri(it) } }
        google()
        mavenCentral()
    }
}

rootProject.name = "QingHeng"
include(":app")
