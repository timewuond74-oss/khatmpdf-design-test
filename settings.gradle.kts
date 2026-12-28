pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()

        // Maven Central mirror: fallback source for dependencies such as Robolectric.
        maven {
            url = uri("https://maven.aliyun.com/repository/central")
        }

        mavenCentral()
    }
}

rootProject.name = "ProtectionImagesDocuments"
include(":app", ":forensic-lab")
