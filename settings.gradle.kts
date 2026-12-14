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
        mavenCentral()
    }
}
rootProject.name = "GalleryApp"
include(":app")

// Surface build failures as GitHub Actions annotations (CI log access is limited)
gradle.buildFinished { result ->
    result.failure?.let { f ->
        var e: Throwable? = f
        var depth = 0
        while (e != null && depth < 8) {
            println(
                "::error::BUILDFAIL[$depth]: " +
                    (e.message ?: e.toString()).replace("\n", " | ").take(1400)
            )
            e = e.cause
            depth++
        }
    }
}
