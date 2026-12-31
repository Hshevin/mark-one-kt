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
rootProject.name = "mark-one-kt-scene3d-consumer"
if (artifacts == null) {
    includeBuild("../..")
    includeBuild("..")
}
