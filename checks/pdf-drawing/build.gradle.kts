plugins { kotlin("multiplatform") }

val sysroot = providers.gradleProperty("linuxSysroot").getOrElse("")
kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        target.binaries.executable {
            baseName = "PdfDrawing"
            entryPoint = "verification.main"
            if (target.name == "linuxX64") {
                linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed",
                    "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
            }
        }
    }
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT")
            implementation("io.github.hshevin:mark-one-kt-pdfium:0.1.0-SNAPSHOT")
        }
    }
}
