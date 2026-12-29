plugins {
    kotlin("multiplatform")
    `maven-publish`
}

val bindings = rootProject.file("src/nativeInterop/cinterop")
val publicHeaders = rootProject.file("include")
val linuxRoot = providers.gradleProperty("linuxSysroot").map { rootProject.file(it).absolutePath }.orElse("").get()

fun gtkIncludes(): List<String> {
    if (linuxRoot.isNotEmpty()) {
        val headers = listOf("gtk-3.0", "glib-2.0", "cairo", "pango-1.0", "harfbuzz", "gdk-pixbuf-2.0", "atk-1.0")
        return headers.map { "-I$linuxRoot/usr/include/$it" } +
            listOf("--sysroot=$linuxRoot", "-I$linuxRoot/usr/lib/x86_64-linux-gnu/glib-2.0/include")
    }
    if (!System.getProperty("os.name").startsWith("Linux")) return emptyList()
    val flags = providers.exec { commandLine("pkg-config", "--cflags", "gtk+-3.0") }.standardOutput.asText.get()
    return listOf("--sysroot=/") + flags.trim().split(Regex("\\s+"))
}

kotlin {
    val macView = macosArm64().compilations["main"].cinterops.create("macView") {
        definitionFile.set(bindings.resolve("macView.def"))
        includeDirs(bindings)
    }
    tasks.named(macView.interopProcessingTaskName) { inputs.files(bindings.resolve("macView.h"), bindings.resolve("macPrint.h")) }
    for ((target, source) in listOf(mingwX64() to "win32.cpp", linuxX64() to "gtk.c")) {
        val flags = if (source == "gtk.c") {
            listOf("-xc", "-std=gnu11", "-fPIC", "-Werror=implicit-function-declaration", "-I$publicHeaders") + gtkIncludes()
        } else listOf("-fno-exceptions", "-fno-rtti")
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir(rootProject.file("src/interopMain/kotlin"))
        // Let Kotlin/Native provision the target toolchain and carry the implementation in the klib.
        val bridge = main.cinterops.create("kitWindow") {
            definitionFile.set(bindings.resolve(source.substringBefore('.') + ".def"))
            includeDirs(bindings)
            extraOpts("-Xcompile-source", bindings.resolve(source).absolutePath)
            for (flag in flags + listOf("-O2", "-Wall", "-Wextra", "-ffunction-sections", "-fvisibility=hidden"))
                extraOpts("-Xsource-compiler-option", flag)
        }
        tasks.named(bridge.interopProcessingTaskName) {
            inputs.files(bindings.resolve("window.h"), bindings.resolve("drawing.h"), bindings.resolve(source))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkDrawing.h" else "winDrawing.h"))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkView.h" else "winView.h"))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkChild.h" else "winChild.h"))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkAccess.h" else "winAccess.h"))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkPrint.h" else "winPrint.h"))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkDesktop.h" else "winDesktop.h"))
            if (source == "gtk.c") inputs.files(bindings.resolve("gtkTextMeasurement.h"),
                bindings.resolve("gtkClipboard.h"), bindings.resolve("gtkTool.h"))
            inputs.files(bindings.resolve("frame.h"), bindings.resolve(if (source == "gtk.c") "gtkFrame.h" else "winFrame.h"))
            if (source == "gtk.c") inputs.file(publicHeaders.resolve("marki/gtk-host.h"))
            else inputs.files(bindings.resolve("winCanvas.h"), bindings.resolve("winTarget.h"), bindings.resolve("winDamage.h"),
                bindings.resolve("winClipboard.h"))
        }
    }
    val features = listOf("design", "workspace", "integration", "documents")
    val base = "io/github/hshevin/marki"
    sourceSets {
        configureEach {
            languageSettings.optIn("io.github.hshevin.marki.spi.FrameworkApi")
            kotlin.srcDir(rootProject.file("src/$name/kotlin"))
            if (name.endsWith("Main")) {
                // New feature directories need an explicit owner, even in Core's package.
                kotlin.include("$base/*.kt", "$base/drawing/*.kt", "$base/spi/*.kt")
            } else if (name.endsWith("Test")) {
                // White-box regression suite. Test code observes input, paint and native
                // lifetimes across layers. Compile the feature sources only into this
                // test executable, never into Core's published KLIB or any consumer.
                val production = name.removeSuffix("Test") + "Main"
                for (feature in features)
                    kotlin.srcDir(rootProject.file("src/$production/kotlin/$base/$feature"))
            }
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
        val targetName = name
        binaries.withType<org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable>().configureEach {
            outputDirectoryProperty.set(rootProject.layout.buildDirectory.dir("bin/$targetName/debugTest"))
        }
    }
}
