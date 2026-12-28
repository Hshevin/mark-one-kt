pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "marki-ui-performance"
includeBuild(providers.gradleProperty("markiSource").getOrElse("../.."))
