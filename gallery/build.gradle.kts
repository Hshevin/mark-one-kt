plugins { kotlin("multiplatform") }

val root = providers.gradleProperty("linuxSysroot").getOrElse("")
val interop = file("src/nativeInterop/cinterop")
val canvas = file("../src/nativeInterop/cinterop")

// Include exactly the explicitly selected file. Never walk a consumer's source tree.
val recipe = providers.gradleProperty("markiRecipe").map { file(it) }.orElse(file("src/preview/Preview.kt"))
val stageRecipe by tasks.registering(Sync::class) {
    from(recipe)
    into(layout.buildDirectory.dir("generated/recipe"))
}

kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.binaries.executable {
            baseName = "MarkIGallery"
            entryPoint = "gallery.main"
        }
        if (target.name == "macosArm64") continue
        val linux = target.name == "linuxX64"
        val source = interop.resolve(if (linux) "bitmap.c" else "bitmap.cpp")
        val flags = (if (linux) listOf("-xc", "-std=gnu11", "-fPIC") else emptyList()) + when {
            !linux -> listOf("-fno-exceptions", "-fno-rtti", "-I$canvas")
            root.isNotEmpty() -> listOf("--sysroot=$root", "-I$root/usr/include")
            else -> listOf("--sysroot=/")
        }
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/interopMain/kotlin")
        val bitmap = main.cinterops.create("bitmap") {
            definitionFile.set(interop.resolve(if (linux) "linux.def" else "windows.def"))
            includeDirs(interop)
            extraOpts("-Xcompile-source", source.absolutePath)
            for (flag in flags + listOf("-O2", "-Wall", "-Wextra", "-fvisibility=hidden")) {
                extraOpts("-Xsource-compiler-option", flag)
            }
        }
        tasks.named(bitmap.interopProcessingTaskName) {
            inputs.files(interop.resolve("bitmap.h"), source)
            if (!linux) inputs.files(canvas.resolve("winCanvas.h"), canvas.resolve("window.h"))
        }
        if (linux) target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$root/usr/lib/x86_64-linux-gnu", "-L$root/usr/lib64", "-L$root/usr/lib")
        }
    }
    sourceSets {
        commonMain { kotlin.srcDir(stageRecipe) }
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
