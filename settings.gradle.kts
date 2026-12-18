pluginManagement {
    repositories {
        // Prefer official repositories in CI; mirrors remain as fallbacks.
        google()
        mavenCentral()
        gradlePluginPortal()
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/central") }
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // AndroidX is published in Google Maven, not Maven Central.
        // Prefer official sources and keep mirrors as fallbacks.
        google()
        mavenCentral()
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/central")
            content { excludeGroupByRegex("androidx(\\\\..*)?") }
        }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
    }
}

rootProject.name = "CakePet"
include(":app")