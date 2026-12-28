plugins { kotlin("multiplatform") }

val sysroot = providers.gradleProperty("linuxSysroot").getOrElse("")
val nativeExample = file("native")
kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.compilations["main"].defaultSourceSet.kotlin.srcDir(nativeExample.resolve(target.name))
        target.binaries.executable {
            baseName = "MarkIStarter"
            entryPoint = "starter.main"
            if (target.name == "linuxX64") {
                linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed",
                    "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
            }
        }
    }
    linuxX64().compilations["main"].cinterops.create("entry") {
        definitionFile.set(nativeExample.resolve("entry.def"))
    }
    sourceSets {
        commonMain { kotlin.srcDir(nativeExample.resolve("common")) }
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
    }
}
