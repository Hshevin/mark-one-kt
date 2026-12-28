plugins { kotlin("multiplatform") }

val sysroot = providers.gradleProperty("linuxSysroot").getOrElse("")
kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        if (providers.gradleProperty("largeImageCheck").orNull == "true") {
            target.compilations["test"].defaultSourceSet.kotlin.srcDir("src/largeTest/kotlin")
        }
        target.binaries.executable {
            baseName = "MarkIDrawing"
            entryPoint = "drawing.main"
        }
        if (target.name == "linuxX64") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
        }
    }
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
    }
}
