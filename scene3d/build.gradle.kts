plugins {
    kotlin("multiplatform")
    `maven-publish`
}
group = "io.github.hshevin"
version = "0.1.0-SNAPSHOT"

val bridge = file("src/native")
val linuxRoot = providers.gradleProperty("linuxSysroot").getOrElse("")
val generated = layout.buildDirectory.dir("shaders")
val embedShaders by tasks.registering {
    val sources = fileTree(bridge.resolve("shaders"))
    inputs.files(sources)
    outputs.dir(generated)
    doLast {
        val dir = generated.get().asFile.apply { mkdirs() }
        sources.forEach { file ->
            dir.resolve(file.name + ".h").writeText(file.readLines().joinToString("\n") {
                "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\\n\""
            })
        }
    }
}

kotlin {
    for ((target, file) in listOf(macosArm64() to "metal.m", linuxX64() to "gl.c", mingwX64() to "d3d.cpp")) {
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/bindingsMain/kotlin")
        val lang = when (file) {
            "metal.m" -> listOf("-xobjective-c", "-fobjc-arc", "-fblocks")
            "d3d.cpp" -> listOf("-std=c++17", "-fms-extensions", "-fno-rtti", "-fno-exceptions")
            else -> listOf("-xc", "-std=gnu11", "-fPIC", "--sysroot=${linuxRoot.ifEmpty { "/" }}")
        }
        if (file == "gl.c") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$linuxRoot/usr/lib/x86_64-linux-gnu", "-L$linuxRoot/usr/lib64", "-L$linuxRoot/usr/lib")
        }
        val api = main.cinterops.create("model") {
            definitionFile.set(bridge.resolve("model.def"))
            includeDirs(bridge)
            extraOpts("-Xcompile-source", bridge.resolve(file).absolutePath)
            for (flag in lang + listOf("-I$bridge", "-I${generated.get().asFile}", "-O2", "-Wall", "-Wextra", "-fvisibility=hidden"))
                extraOpts("-Xsource-compiler-option", flag)
        }
        tasks.named(api.interopProcessingTaskName) {
            dependsOn(embedShaders)
            inputs.files(bridge.resolve("model.h"), bridge.resolve(file), generated)
        }
    }
    sourceSets {
        commonMain.dependencies { api("io.github.hshevin:marki-core:0.1.0-SNAPSHOT") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
