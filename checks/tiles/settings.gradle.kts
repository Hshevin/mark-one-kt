pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
rootProject.name = "marki-tiles"
includeBuild("../..")
dependencyResolutionManagement { repositories { mavenCentral() } }
