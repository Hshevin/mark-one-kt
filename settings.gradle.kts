pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "mark-one-kt"
include(":sample")

for (layer in listOf("core", "design", "workspace", "documents", "integration")) {
    include(":marki-$layer")
    project(":marki-$layer").projectDir = file("modules/$layer")
}
