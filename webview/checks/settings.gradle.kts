pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
val artifacts = providers.gradleProperty("markiRepo").orNull
dependencyResolutionManagement {
    repositories {
        if (artifacts != null) maven { url = uri(artifacts) }
        mavenCentral()
    }
}
rootProject.name = "marki-webview-consumer"
if (artifacts == null) {
    includeBuild("../..")
    includeBuild("..")
}
