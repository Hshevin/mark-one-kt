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
            if (name.endsWith("Main")) kotlin.srcDir(rootProject.file("src/$name/kotlin/io/github/hshevin/marki/integration"))
        }
        commonMain.dependencies {
            api(project(":marki-design"))
            api(project(":marki-workspace"))
        }
    }
}
