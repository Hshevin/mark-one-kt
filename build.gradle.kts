plugins {
    kotlin("multiplatform")
    `maven-publish`
}

group = "io.github.hshevin"
version = "0.1.0-SNAPSHOT"

val bindings = file("src/nativeInterop/cinterop")
val publicHeaders = file("include")
val linuxRoot = providers.gradleProperty("linuxSysroot").map { file(it).absolutePath }.orElse("").get()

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
    tasks.named(macView.interopProcessingTaskName) { inputs.file(bindings.resolve("macView.h")) }
    for ((target, source) in listOf(mingwX64() to "win32.cpp", linuxX64() to "gtk.c")) {
        val flags = if (source == "gtk.c") {
            listOf("-xc", "-std=gnu11", "-fPIC", "-Werror=implicit-function-declaration", "-I$publicHeaders") + gtkIncludes()
        } else listOf("-fno-exceptions", "-fno-rtti")
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/interopMain/kotlin")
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
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkDesktop.h" else "winDesktop.h"))
            if (source == "gtk.c") inputs.files(bindings.resolve("gtkTextMeasurement.h"), bindings.resolve("gtkClipboard.h"))
            inputs.files(bindings.resolve("frame.h"), bindings.resolve(if (source == "gtk.c") "gtkFrame.h" else "winFrame.h"))
            if (source == "gtk.c") inputs.file(publicHeaders.resolve("marki/gtk-host.h"))
            else inputs.files(bindings.resolve("winCanvas.h"), bindings.resolve("winTarget.h"), bindings.resolve("winDamage.h"),
                bindings.resolve("winClipboard.h"))
        }
    }
    sourceSets {
        all { languageSettings.optIn("io.github.hshevin.marki.spi.FrameworkApi") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// The linker searches the consumer's sysroot. No absolute library paths are stored in the klib.
for (consumer in listOfNotNull(project, findProject(":sample"))) {
    consumer.plugins.withId("org.jetbrains.kotlin.multiplatform") {
        consumer.extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
            targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
                if (name == "linuxX64") binaries.all {
                    linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                        "-L$linuxRoot/usr/lib/x86_64-linux-gnu", "-L$linuxRoot/usr/lib64", "-L$linuxRoot/usr/lib")
                }
            }
        }
    }
}

apply(from = "gradle/layers.gradle.kts")

val commonSources = kotlin.sourceSets["commonMain"].kotlin
val checkMarkIBoundary by tasks.registering {
    dependsOn("checkMarkILayers")
    group = "verification"
    description = "Check MarkI and standalone sample for dependencies on application code."
    val sources = files(commonSources, fileTree("src") { include("*Main/kotlin/**/*.kt") },
        fileTree("sample/src") { include("*Main/kotlin/**/*.kt") })
    inputs.files(sources)
    doLast {
        val root = file("src/commonMain").canonicalFile.toPath()
        check(commonSources.files.all { it.canonicalFile.toPath().startsWith(root) }) {
            "MarkI must own its common sources"
        }
        val prefixes = listOf("kotlin.", "kotlinx.cinterop.", "platform.", "io.github.hshevin.marki.")
        for (source in sources.files) {
            val imports = source.readLines().map { it.trim() }.filter { it.startsWith("import ") }
            for (line in imports) {
                val name = line.removePrefix("import ").substringBefore(' ')
                check(prefixes.any { name.startsWith(it) }) {
                    "Unexpected import in ${source.name}: $name"
                }
            }
        }
    }
}
tasks.named("check") { dependsOn(checkMarkIBoundary) }
tasks.matching { it.name.startsWith("compileKotlin") }.configureEach { dependsOn(checkMarkIBoundary) }
