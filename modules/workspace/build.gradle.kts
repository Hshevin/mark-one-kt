plugins {
    kotlin("multiplatform")
    `maven-publish`
}

kotlin {
    macosArm64()
    mingwX64()
    linuxX64()
    sourceSets {
        configureEach {
            if (name.endsWith("Main")) kotlin.srcDir(rootProject.file("src/$name/kotlin/io/github/hshevin/marki/workspace"))
            languageSettings.optIn("io.github.hshevin.marki.spi.FrameworkApi")
        }
        commonMain.dependencies {
            api(project(":marki-core"))
        }
    }
}
