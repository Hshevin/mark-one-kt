plugins { kotlin("multiplatform") }

val bindings = file("src/nativeInterop/cinterop")
val linuxRoot = providers.gradleProperty("linuxSysroot").map { file(it).absolutePath }.orElse("").get()
val sharedRoot = file("../../shared/src/commonMain/kotlin")
val primitives = listOf("com/rheniumnote/core/geometry/Pt.kt", "com/rheniumnote/core/geometry/Rect.kt",
    "com/rheniumnote/core/model/Rgba.kt")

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
        val flags = if (source == "gtk.c") listOf("-xc", "-std=gnu11", "-fPIC", "-Werror=implicit-function-declaration") + gtkIncludes()
                    else listOf("-fno-exceptions", "-fno-rtti")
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
            inputs.files(bindings.resolve("window.h"), bindings.resolve(source))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkView.h" else "winView.h"))
            inputs.file(bindings.resolve(if (source == "gtk.c") "gtkAccess.h" else "winAccess.h"))
            if (source == "gtk.c") inputs.files(bindings.resolve("gtkTheme.h"), bindings.resolve("gtkInput.h"))
        }
    }
    sourceSets {
        commonMain {
            kotlin.srcDir(sharedRoot)
            kotlin.include("com/rheniumnote/kit/**", *primitives.toTypedArray())
        }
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

val commonSources = kotlin.sourceSets["commonMain"].kotlin
val checkKitBoundary by tasks.registering {
    group = "verification"
    description = "Check the kit and standalone sample for dependencies on application code."
    val sources = files(commonSources, fileTree("src") { include("*Main/kotlin/**/*.kt") },
        fileTree("sample/src") { include("*Main/kotlin/**/*.kt") })
    inputs.files(sources)
    doLast {
        val shared = commonSources.files.filter { it.startsWith(sharedRoot) }.map { it.relativeTo(sharedRoot).invariantSeparatorsPath }
        check(shared.toSet() == primitives.toSet()) { "Unexpected shared files compiled into kit: $shared" }
        val types = primitives.map { it.removeSuffix(".kt").replace('/', '.') }
        val prefixes = listOf("kotlin.", "kotlinx.cinterop.", "platform.", "com.rheniumnote.kit.")
        for (source in sources.files) {
            val imports = source.readLines().map { it.trim() }.filter { it.startsWith("import ") }
            for (line in imports) {
                val name = line.removePrefix("import ").substringBefore(' ')
                check(name in types || prefixes.any { name.startsWith(it) }) {
                    "Unexpected import in ${source.name}: $name"
                }
            }
        }
    }
}
tasks.named("check") { dependsOn(checkKitBoundary) }
tasks.matching { it.name.startsWith("compileKotlin") }.configureEach { dependsOn(checkKitBoundary) }
