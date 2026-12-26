pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // Tesseract4Android (on-device Hebrew OCR) is published via JitPack
        maven("https://jitpack.io")
    }
}
rootProject.name = "My-gallery"
include(":app")
