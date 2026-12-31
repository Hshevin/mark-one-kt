plugins { kotlin("multiplatform") }

val sysroot = providers.gradleProperty("linuxSysroot").getOrElse("")
kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        target.binaries.executable {
            baseName = "ModelViewer"
            entryPoint = "checks.main"
        }
        if (target.name == "linuxX64") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
        }
    }
    sourceSets {
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt-scene3d:0.1.0-SNAPSHOT") }
    }
}
