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
        maven {
            url = uri("local-maven")
            content {
                includeGroup("org.rustls")
            }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "Prism"
include(":app")
