pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
rootProject.name = "marki-pdf-drawing"
includeBuild("../..")
includeBuild("../../pdfium")
dependencyResolutionManagement { repositories { mavenCentral() } }
