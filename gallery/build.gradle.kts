plugins { kotlin("multiplatform") }

val root = providers.gradleProperty("linuxSysroot").getOrElse("")
val nativeExample = file("../checks/design/native")

// Include exactly the explicitly selected file. Never walk a consumer's source tree.
val recipe = providers.gradleProperty("markiRecipe").map { file(it) }.orElse(file("src/preview/Preview.kt"))
val stageRecipe by tasks.registering(Sync::class) {
    from(recipe)
    into(layout.buildDirectory.dir("generated/recipe"))
}

kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.compilations["main"].defaultSourceSet.kotlin.srcDir(nativeExample.resolve(target.name))
        target.binaries.executable {
            baseName = "MarkIGallery"
            entryPoint = "gallery.main"
        }
        if (target.name == "linuxX64") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$root/usr/lib/x86_64-linux-gnu", "-L$root/usr/lib64", "-L$root/usr/lib")
        }
    }
    linuxX64().compilations["main"].cinterops.create("entry") {
        definitionFile.set(nativeExample.resolve("entry.def"))
    }
    sourceSets {
        commonMain { kotlin.srcDir(nativeExample.resolve("common")) }
        commonMain { kotlin.srcDir(stageRecipe) }
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
