plugins { kotlin("multiplatform") }

val bindings = file("src/nativeInterop/cinterop")
val tiles = providers.gradleProperty("markiTiles").getOrElse("false").toBoolean()
val retained = providers.gradleProperty("markiRetained").getOrElse("false").toBoolean()
val sysroot = providers.gradleProperty("linuxSysroot").getOrElse("")

fun gtkFlags(): List<String> {
    if (sysroot.isNotEmpty()) {
        val headers = listOf("gtk-3.0", "glib-2.0", "cairo", "pango-1.0", "harfbuzz", "gdk-pixbuf-2.0", "atk-1.0")
        return headers.map { "-I$sysroot/usr/include/$it" } +
            listOf("--sysroot=$sysroot", "-I$sysroot/usr/lib/x86_64-linux-gnu/glib-2.0/include")
    }
    if (!System.getProperty("os.name").startsWith("Linux")) return emptyList()
    val flags = providers.exec { commandLine("pkg-config", "--cflags", "gtk+-3.0") }.standardOutput.asText.get()
    return listOf("--sysroot=/") + flags.trim().split(Regex("\\s+"))
}

kotlin {
    for ((target, file) in listOf(macosArm64() to "appkit.m", mingwX64() to "windows.c", linuxX64() to "gtk.c")) {
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDirs("src/probe", if (tiles) "src/tiles" else "src/reference")
        if (tiles) main.defaultSourceSet.kotlin.srcDir(if (retained) "src/retained" else "src/stateless")
        val events = main.cinterops.create("events") {
            definitionFile.set(bindings.resolve("events.def"))
            includeDirs(bindings)
            extraOpts("-Xcompile-source", bindings.resolve(file).absolutePath)
            val flags = when (file) {
                "gtk.c" -> gtkFlags() + listOf("-xc", "-fPIC")
                "windows.c" -> listOf("-xc")
                else -> listOf("-xobjective-c")
            }
            for (flag in flags + listOf("-O2", "-Wall", "-Werror=implicit-function-declaration"))
                extraOpts("-Xsource-compiler-option", flag)
        }
        tasks.named(events.interopProcessingTaskName) { inputs.files(bindings.resolve(file), bindings.resolve("events.h")) }
        target.binaries.executable {
            baseName = "Validation"
            entryPoint = "validation.main"
            if (target.name == "mingwX64") linkerOpts("-lpsapi")
            if (target.name == "linuxX64") {
                linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed",
                    "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
            }
        }
    }
    sourceSets {
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
    }
}
