plugins { kotlin("multiplatform") }

val sysroot = providers.gradleProperty("linuxSysroot").getOrElse("")
kotlin {
    for (target in listOf(macosArm64(), mingwX64(), linuxX64())) {
        target.binaries.executable {
            baseName = "Consumer"
            entryPoint = if (target.name == "macosArm64") "consumer.macMain" else "consumer.main"
        }
        if (target.name == "linuxX64") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed",
                "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
        }
    }
    // Only the native embedding test needs GTK headers. Production consumers need no test bindings.
    val headers = file("../../include")
    val area = linuxX64().compilations["test"].cinterops.create("area") {
        definitionFile.set(file("gtk/area.def"))
        includeDirs(headers)
        if (sysroot.isNotEmpty()) {
            compilerOpts("--sysroot=$sysroot", "-I$sysroot/usr/lib/x86_64-linux-gnu/glib-2.0/include")
            for (dir in listOf("gtk-3.0", "gtk-3.0/unix-print", "glib-2.0", "cairo", "pango-1.0", "harfbuzz", "gdk-pixbuf-2.0", "atk-1.0"))
                compilerOpts("-I$sysroot/usr/include/$dir")
        } else if (System.getProperty("os.name").startsWith("Linux")) {
            val flags = providers.exec { commandLine("pkg-config", "--cflags", "gtk+-unix-print-3.0") }.standardOutput.asText
            compilerOpts(listOf("--sysroot=/") + flags.get().trim().split(Regex("\\s+")))
        }
    }
    tasks.named(area.interopProcessingTaskName) { inputs.file(headers.resolve("marki/gtk-host.h")) }
    // A host-owned render target, built only for the Windows embedding tests.
    val host = file("win")
    val fixture = mingwX64().compilations["test"].cinterops.create("host") {
        definitionFile.set(host.resolve("host.def"))
        includeDirs(host)
        extraOpts("-Xcompile-source", host.resolve("host.cpp").absolutePath)
        for (flag in listOf("-fno-exceptions", "-fno-rtti", "-Wall", "-Wextra"))
            extraOpts("-Xsource-compiler-option", flag)
    }
    tasks.named(fixture.interopProcessingTaskName) {
        inputs.files(host.resolve("host.h"), host.resolve("host.cpp"))
    }
    sourceSets {
        commonMain.dependencies { implementation("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
