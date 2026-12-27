pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
rootProject.name = "marki-design-starter"
val artifacts = providers.gradleProperty("markiRepo").orNull
if (artifacts == null) includeBuild("../..")
dependencyResolutionManagement {
    repositories {
        if (artifacts != null) maven { url = uri(artifacts) }
        mavenCentral()
    }
}
